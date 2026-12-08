package com.vidal.coverstudio.cover

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.scan.CoverMeta
import com.vidal.coverstudio.scan.CoverMetadata
import com.vidal.coverstudio.util.AppPrefs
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

    private val mainHandler = Handler(Looper.getMainLooper())
    private val deletePool = Executors.newSingleThreadExecutor(ThreadFactory { r ->
        Thread(r, "cover-deleter").apply { isDaemon = true }
    })

    private val _deleteState = MutableStateFlow(DeleteTaskState())
    val deleteState: StateFlow<DeleteTaskState> = _deleteState.asStateFlow()

    fun list(ctx: Context, album: AlbumItem): List<CoverFile> = list(ctx, listOf(album))

    /** Cover files in the folders of [albums]; a folder shared by several albums is listed once. */
    fun list(ctx: Context, albums: List<AlbumItem>): List<CoverFile> {
        val prefs = ctx.applicationContext.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        val coverNames = CoverFiles.allCoverNames(prefs)
        val seenDirs = HashSet<Pair<Uri, String>>()
        val out = ArrayList<CoverFile>()
        for (album in albums) {
            for ((tree, dirId) in album.dirs) {
                if (!seenDirs.add(tree to dirId)) continue
                val children = runCatching { SafeWrite.listChildren(ctx.contentResolver, tree, dirId) }.getOrNull() ?: continue
                for (c in children) {
                    if (!c.isDir && c.name.lowercase() in coverNames) out += CoverFile(tree, dirId, c.id, c.name)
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
        val prefs = ctx.applicationContext.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        val staticNames = CoverFiles.staticCoverNames(prefs)
        val animNames = CoverFiles.animatedCoverNames(prefs)
        var changed = false
        for ((tree, dirId) in album.dirs) {
            val children = runCatching { SafeWrite.listChildren(ctx.contentResolver, tree, dirId) }.getOrNull() ?: continue
            val byName = children.filter { !it.isDir }.associateBy { it.name.lowercase() }
            val webpAnim = HashMap<String, Boolean>()
            fun isAnimWebp(name: String, id: String): Boolean = webpAnim.getOrPut(name) {
                CoverFiles.isAnimatedWebp(ctx.contentResolver, DocumentsContract.buildDocumentUriUsingTree(tree, id))
            }

            val staticEntry = staticNames.firstNotNullOfOrNull { n ->
                val e = byName[n] ?: return@firstNotNullOfOrNull null
                if (n.endsWith(".webp") && isAnimWebp(n, e.id)) null else e
            }
            val animEntry = animNames.firstNotNullOfOrNull { n ->
                val e = byName[n] ?: return@firstNotNullOfOrNull null
                when {
                    n.endsWith(".mp4") -> e
                    n.endsWith(".webp") && isAnimWebp(n, e.id) -> e
                    else -> null
                }
            }

            var staticMeta: CoverMeta? = null
            if (staticEntry != null && album.tracks.any {
                    it.tree == tree && it.dirId == dirId && (it.staticCoverId != staticEntry.id || it.staticCoverWidth <= 0 || it.staticCoverHeight <= 0)
                }
            ) {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, staticEntry.id)
                staticMeta = CoverMetadata.probeImage(ctx.contentResolver, uri)
            }
            var animMeta: CoverMeta? = null
            if (animEntry != null && album.tracks.any {
                    it.tree == tree && it.dirId == dirId && (
                        it.animatedCoverId != animEntry.id ||
                            it.animatedCoverWidth <= 0 ||
                            it.animatedCoverHeight <= 0 ||
                            (animEntry.name.endsWith(".mp4", ignoreCase = true) && it.animatedCoverCodec.isNullOrBlank())
                        )
                }
            ) {
                val uri = DocumentsContract.buildDocumentUriUsingTree(tree, animEntry.id)
                animMeta = if (animEntry.name.endsWith(".mp4", ignoreCase = true)) {
                    CoverMetadata.probeVideo(ctx, uri)
                } else {
                    CoverMetadata.probeImage(ctx.contentResolver, uri)
                }
            }

            for (t in album.tracks) {
                if (t.tree == tree && t.dirId == dirId) {
                    if (staticEntry == null) {
                        if (t.staticCoverId != null || t.staticCoverName != null || t.staticCoverWidth != 0 || t.staticCoverHeight != 0) {
                            t.staticCoverId = null
                            t.staticCoverName = null
                            t.staticMediaId = null
                            t.staticCoverWidth = 0
                            t.staticCoverHeight = 0
                            changed = true
                        }
                    } else {
                        val sm = staticMeta
                        val ptrChanged = t.staticCoverId != staticEntry.id || t.staticCoverName != staticEntry.name
                        if (ptrChanged) {
                            t.staticCoverId = staticEntry.id
                            t.staticCoverName = staticEntry.name
                            t.staticCoverWidth = sm?.width ?: 0
                            t.staticCoverHeight = sm?.height ?: 0
                            changed = true
                        } else if (sm != null && sm.width > 0 && sm.height > 0 &&
                            (t.staticCoverWidth != sm.width || t.staticCoverHeight != sm.height)
                        ) {
                            t.staticCoverWidth = sm.width
                            t.staticCoverHeight = sm.height
                            changed = true
                        }
                    }

                    if (animEntry == null) {
                        if (t.animatedCoverId != null || t.animatedCoverName != null || t.animatedCoverWidth != 0 || t.animatedCoverHeight != 0 || t.animatedCoverCodec != null) {
                            t.animatedCoverId = null
                            t.animatedCoverName = null
                            t.animatedCoverWidth = 0
                            t.animatedCoverHeight = 0
                            t.animatedCoverCodec = null
                            changed = true
                        }
                    } else {
                        val am = animMeta
                        val ptrChanged = t.animatedCoverId != animEntry.id || t.animatedCoverName != animEntry.name
                        if (ptrChanged) {
                            t.animatedCoverId = animEntry.id
                            t.animatedCoverName = animEntry.name
                            t.animatedCoverWidth = am?.width ?: 0
                            t.animatedCoverHeight = am?.height ?: 0
                            t.animatedCoverCodec = am?.codec
                            changed = true
                        } else if (am != null && (
                                (am.width > 0 && am.height > 0 && (t.animatedCoverWidth != am.width || t.animatedCoverHeight != am.height)) ||
                                    (!am.codec.isNullOrBlank() && t.animatedCoverCodec != am.codec)
                                )
                        ) {
                            if (am.width > 0 && am.height > 0) {
                                t.animatedCoverWidth = am.width
                                t.animatedCoverHeight = am.height
                            }
                            if (!am.codec.isNullOrBlank()) t.animatedCoverCodec = am.codec
                            changed = true
                        }
                    }
                }
            }
        }
        return changed
    }
}
