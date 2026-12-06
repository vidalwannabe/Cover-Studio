package com.vidal.coverstudio.cover

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.util.SafeWrite

/** Lists and deletes cover files (cover.jpg, folder.png, cover.mp4…) in album folders. */
object CoverDeleter {

    /** Cover file kinds offered when deleting covers from many albums at once. */
    enum class FormatGroup(val label: String, val exts: Set<String>) {
        JPEG("JPEG", setOf("jpg", "jpeg")),
        PNG("PNG", setOf("png")),
        WEBP("WebP", setOf("webp")),
        MP4("MP4", setOf("mp4")),
        ;

        companion object {
            fun of(ext: String): FormatGroup? = entries.firstOrNull { ext.lowercase() in it.exts }
        }
    }

    data class CoverFile(val tree: Uri, val dirId: String, val id: String, val name: String) {
        val ext: String get() = name.substringAfterLast('.', "").lowercase()
        val group: FormatGroup? get() = FormatGroup.of(ext)

        /** Last folder of the document path, e.g. "primary:Music/Artist/Album" -> "Album". */
        val folderName: String get() = dirId.substringAfterLast(':').trimEnd('/').substringAfterLast('/').ifBlank { dirId }
    }

    private val COVER_NAMES = (CoverFiles.STATIC_COVER_NAMES + CoverFiles.ANIMATED_COVER_NAMES).toSet()

    fun list(ctx: Context, album: AlbumItem): List<CoverFile> = list(ctx, listOf(album))

    /** Cover files in the folders of [albums]; a folder shared by several albums is listed once. */
    fun list(ctx: Context, albums: List<AlbumItem>): List<CoverFile> {
        val seenDirs = HashSet<Pair<Uri, String>>()
        val out = ArrayList<CoverFile>()
        for (album in albums) {
            for ((tree, dirId) in album.dirs) {
                if (!seenDirs.add(tree to dirId)) continue
                val children = runCatching { SafeWrite.listChildren(ctx.contentResolver, tree, dirId) }.getOrNull() ?: continue
                for (c in children) {
                    if (!c.isDir && c.name.lowercase() in COVER_NAMES) out += CoverFile(tree, dirId, c.id, c.name)
                }
            }
        }
        return out.sortedBy { it.name.lowercase() }
    }

    /** Deletes [file] right away and drops it from the media index. */
    fun delete(ctx: Context, file: CoverFile): Boolean {
        val ok = runCatching {
            DocumentsContract.deleteDocument(ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(file.tree, file.id))
        }.getOrDefault(false)
        if (ok) CoverDownloadManager.forgetIndexedFile(ctx, file.id, file.dirId, file.name)
        return ok
    }
}
