package com.vidal.coverstudio.model

import android.content.ContentResolver
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract

data class MusicFolder(val tree: Uri, val docId: String) {

    val path: String get() = docId.substringAfter(':').ifEmpty { "/" }

    val name: String get() = path.substringAfterLast('/').ifEmpty { "Storage" }

    fun encode(): String = tree.toString() + SEP + docId

    companion object {
        private const val SEP = "|"
        const val KEY = "folders"

        fun openTreeIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
        )

        fun fromTreeResult(resolver: ContentResolver, uri: Uri, flags: Int): MusicFolder {
            val modeFlags = (flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                .takeIf { it != 0 }
                ?: (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            try {
                resolver.takePersistableUriPermission(uri, modeFlags)
            } catch (_: SecurityException) { }
            return MusicFolder(uri, DocumentsContract.getTreeDocumentId(uri))
        }

        fun decode(s: String): MusicFolder? = try {
            if (SEP in s) {
                MusicFolder(Uri.parse(s.substringBefore(SEP)), s.substringAfter(SEP))
            } else {
                val tree = Uri.parse(s)
                MusicFolder(tree, DocumentsContract.getTreeDocumentId(tree))
            }
        } catch (_: Exception) { null }

        fun load(prefs: SharedPreferences): List<MusicFolder> =
            (prefs.getStringSet(KEY, emptySet()) ?: emptySet()).mapNotNull(::decode).distinctBy { it.docId }.sortedBy { it.path.lowercase() }

        fun normalize(folders: List<MusicFolder>): List<MusicFolder> {
            val list = folders.distinctBy { it.docId }
            fun inside(f: MusicFolder, o: MusicFolder): Boolean {
                if (f.docId == o.docId) return false
                val prefix = if (o.docId.endsWith(":") || o.docId.endsWith("/")) o.docId else o.docId + "/"
                return f.docId.startsWith(prefix)
            }
            return list.filter { f -> list.none { o -> inside(f, o) } }.sortedBy { it.path.lowercase() }
        }

        fun save(prefs: SharedPreferences, folders: List<MusicFolder>) {
            prefs.edit().putStringSet(KEY, normalize(folders).map { it.encode() }.toSet()).apply()
        }

        fun releaseUnused(resolver: ContentResolver, prefs: SharedPreferences, keep: Collection<MusicFolder> = emptyList()) {
            val used = (load(prefs) + keep).map { it.tree.toString() }.toSet()
            for (perm in resolver.persistedUriPermissions) {
                if (perm.uri.toString() !in used) {
                    try {
                        resolver.releasePersistableUriPermission(
                            perm.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                        )
                    } catch (_: SecurityException) { }
                }
            }
        }
    }
}
