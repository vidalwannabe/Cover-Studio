package com.vidal.coverstudio.scan

import com.vidal.coverstudio.model.MusicFolder
import java.util.Locale

data class FolderPrefix(
    val folder: MusicFolder,
    val fsPath: String,
    val fsLower: String,
)

/**
 * Pure-Kotlin conversions between SAF document IDs (`primary:Music/Artist/Album`) and
 * filesystem paths (`/storage/emulated/0/Music/Artist/Album`).
 */
object PathDocMapper {

    fun normalizeRoot(path: String): String = path.trimEnd('/')

    fun docIdToFsPath(docId: String, extStorageRoot: String, docsRoot: String): String? {
        val idx = docId.indexOf(':')
        if (idx <= 0) return null
        val volume = docId.substring(0, idx)
        val rest = docId.substring(idx + 1).trimStart('/').trimEnd('/')
        val base = when {
            volume.equals("primary", ignoreCase = true) -> normalizeRoot(extStorageRoot)
            volume.equals("home", ignoreCase = true) -> normalizeRoot(docsRoot)
            else -> "/storage/$volume"
        }
        return if (rest.isEmpty()) base else "$base/$rest"
    }

    fun fsPathToDocId(
        fsPath: String,
        extStorageRoot: String,
        docsRoot: String,
        preferHome: Boolean = false,
    ): String? {
        val clean = normalizeRoot(fsPath)
        val ext = normalizeRoot(extStorageRoot)
        val extLower = ext.lowercase(Locale.ROOT)
        val docs = normalizeRoot(docsRoot)
        val docsLower = docs.lowercase(Locale.ROOT)
        val cleanLower = clean.lowercase(Locale.ROOT)

        fun matchHome(): String? = when {
            cleanLower == docsLower -> "home:"
            cleanLower.startsWith("$docsLower/") -> "home:" + clean.substring(docs.length + 1)
            else -> null
        }

        fun matchPrimary(): String? = when {
            cleanLower == extLower -> "primary:"
            cleanLower.startsWith("$extLower/") -> "primary:" + clean.substring(ext.length + 1)
            else -> null
        }

        if (preferHome) {
            matchHome()?.let { return it }
            matchPrimary()?.let { return it }
        } else {
            matchPrimary()?.let { return it }
            matchHome()?.let { return it }
        }
        if (cleanLower.startsWith("/storage/")) {
            val after = clean.substring("/storage/".length)
            val slash = after.indexOf('/')
            return if (slash < 0) "$after:" else after.substring(0, slash) + ":" + after.substring(slash + 1)
        }
        return null
    }

    fun buildPrefixes(folders: List<MusicFolder>, extStorageRoot: String, docsRoot: String): List<FolderPrefix> =
        folders.mapNotNull { f ->
            val p = docIdToFsPath(f.docId, extStorageRoot, docsRoot) ?: return@mapNotNull null
            FolderPrefix(f, p, p.lowercase(Locale.ROOT))
        }.sortedByDescending { it.fsLower.length }

    fun matchFolder(fileDirPath: String, prefixes: List<FolderPrefix>): FolderPrefix? {
        val dirClean = normalizeRoot(fileDirPath)
        val dirLower = dirClean.lowercase(Locale.ROOT)
        for (p in prefixes) {
            val matches = dirLower == p.fsLower || dirLower.startsWith("${p.fsLower}/")
            if (!matches) continue
            val rel = if (dirClean.length == p.fsPath.length) "" else dirClean.substring(p.fsPath.length + 1)
            if (rel.isNotEmpty()) {
                val segments = rel.split('/')
                if (segments.any { seg -> seg.startsWith(".") }) {
                    continue
                }
            }
            return p
        }
        return null
    }

    fun folderLabel(dirPath: String, prefix: FolderPrefix): String {
        val dirClean = normalizeRoot(dirPath)
        if (dirClean.length <= prefix.fsPath.length) return prefix.folder.name
        val rel = dirClean.substring(prefix.fsPath.length + 1)
        val parts = listOf(prefix.folder.name) + rel.split('/').filter { it.isNotEmpty() }
        return parts.takeLast(2).joinToString("  ·  ")
    }
}
