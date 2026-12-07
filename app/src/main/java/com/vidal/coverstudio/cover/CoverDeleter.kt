package com.vidal.coverstudio.cover

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.util.SafeWrite
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DeleteTaskState(
    val busy: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val folder: String = "",
)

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
    private val mainHandler = Handler(Looper.getMainLooper())
    private val deletePool = Executors.newSingleThreadExecutor(ThreadFactory { r ->
        Thread(r, "cover-deleter").apply { isDaemon = true }
    })

    private val _deleteState = MutableStateFlow(DeleteTaskState())
    val deleteState: StateFlow<DeleteTaskState> = _deleteState.asStateFlow()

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

    /** Runs single-file deletion on an app-scoped worker so UI dismissal can't leave tracks out of sync. */
    fun deleteSingle(
        ctx: Context,
        album: AlbumItem,
        file: CoverFile,
        covers: CoverLoader,
        onDone: (changed: Boolean, remaining: List<CoverFile>) -> Unit,
    ) {
        if (_deleteState.value.busy) return
        val app = ctx.applicationContext
        _deleteState.value = DeleteTaskState(busy = true, done = 0, total = 1, folder = file.folderName)
        deletePool.execute {
            var changed = false
            var remaining = emptyList<CoverFile>()
            try {
                delete(app, file)
                changed = syncAlbumFolderCovers(app, album)
                covers.forgetAlbum(album.key)
                remaining = list(app, album)
            } finally {
                mainHandler.post {
                    _deleteState.value = DeleteTaskState()
                    onDone(changed, remaining)
                }
            }
        }
    }

    /** Runs batch deletion on an app-scoped worker so navigating away won't cancel mid-sync. */
    fun deleteBatch(
        ctx: Context,
        targets: List<AlbumItem>,
        files: List<CoverFile>,
        covers: CoverLoader,
        onDone: () -> Unit,
    ) {
        if (_deleteState.value.busy) return
        val app = ctx.applicationContext
        _deleteState.value = DeleteTaskState(busy = true, done = 0, total = files.size, folder = files.firstOrNull()?.folderName.orEmpty())
        deletePool.execute {
            try {
                for ((i, f) in files.withIndex()) {
                    _deleteState.value = DeleteTaskState(busy = true, done = i, total = files.size, folder = f.folderName)
                    delete(app, f)
                }
                _deleteState.value = DeleteTaskState(busy = true, done = files.size, total = files.size, folder = files.lastOrNull()?.folderName.orEmpty())
                val dirs = files.map { it.tree to it.dirId }.toSet()
                for (album in targets) {
                    if (album.dirs.any { it in dirs }) {
                        syncAlbumFolderCovers(app, album)
                        covers.forgetAlbum(album.key)
                    }
                }
            } finally {
                mainHandler.post {
                    _deleteState.value = DeleteTaskState()
                    onDone()
                }
            }
        }
    }

    /** Re-reads SAF folder children for [album] and updates each track's cover pointers in place. */
    fun syncAlbumFolderCovers(ctx: Context, album: AlbumItem): Boolean {
        var changed = false
        for ((tree, dirId) in album.dirs) {
            val children = runCatching { SafeWrite.listChildren(ctx.contentResolver, tree, dirId) }.getOrNull() ?: continue
            val byName = children.filter { !it.isDir }.associateBy { it.name.lowercase() }
            val webpAnim = HashMap<String, Boolean>()
            fun isAnimWebp(name: String, id: String): Boolean = webpAnim.getOrPut(name) {
                CoverFiles.isAnimatedWebp(ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, id))
            }

            val staticEntry = CoverFiles.STATIC_COVER_NAMES.firstNotNullOfOrNull { n ->
                val e = byName[n] ?: return@firstNotNullOfOrNull null
                if (n.endsWith(".webp") && isAnimWebp(n, e.id)) null else e
            }
            val animEntry = CoverFiles.ANIMATED_COVER_NAMES.firstNotNullOfOrNull { n ->
                val e = byName[n] ?: return@firstNotNullOfOrNull null
                when {
                    n.endsWith(".mp4") -> e
                    n.endsWith(".webp") && isAnimWebp(n, e.id) -> e
                    else -> null
                }
            }
            for (t in album.tracks) {
                if (t.tree == tree && t.dirId == dirId) {
                    if (t.staticCoverId != staticEntry?.id || t.staticCoverName != staticEntry?.name) {
                        t.staticCoverId = staticEntry?.id
                        t.staticCoverName = staticEntry?.name
                        if (staticEntry == null) t.staticMediaId = null
                        changed = true
                    }
                    if (t.animatedCoverId != animEntry?.id || t.animatedCoverName != animEntry?.name) {
                        t.animatedCoverId = animEntry?.id
                        t.animatedCoverName = animEntry?.name
                        changed = true
                    }
                }
            }
        }
        return changed
    }
}
