package com.vidal.coverstudio.cover

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.scan.CoverMeta
import com.vidal.coverstudio.scan.CoverMetadata
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.SafeWrite
import com.vidal.coverstudio.util.daemonThreads
import java.util.concurrent.Executors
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
    private val deletePool = Executors.newSingleThreadExecutor(daemonThreads("cover-deleter"))

    private val _deleteState = MutableStateFlow(DeleteTaskState())
    val deleteState: StateFlow<DeleteTaskState> = _deleteState.asStateFlow()

    fun list(ctx: Context, album: AlbumItem): List<CoverFile> = list(ctx, listOf(album))

    /** Cover files in the folders of [albums]; a folder shared by several albums is listed once. */
    fun list(ctx: Context, albums: List<AlbumItem>): List<CoverFile> {
        val prefs = AppPrefs.of(ctx)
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

    /**
     * Re-reads the folders of [album] and updates its tracks' covers in place; true when any changed.
     * A folder that can't be read keeps the covers the last scan found.
     */
    fun syncAlbumFolderCovers(ctx: Context, album: AlbumItem): Boolean {
        val prefs = AppPrefs.of(ctx)
        val staticNames = CoverFiles.staticCoverNames(prefs)
        val animNames = CoverFiles.animatedCoverNames(prefs)
        val resolver = ctx.contentResolver
        var changed = false
        for ((tree, dirId) in album.dirs) {
            val children = runCatching { SafeWrite.listChildren(resolver, tree, dirId) }.getOrNull() ?: continue
            val byName = children.filter { !it.isDir }.associateBy { it.name.lowercase() }
            fun uriOf(e: SafeWrite.DocChild) = DocumentsContract.buildDocumentUriUsingTree(tree, e.id)
            val animatedWebps = byName.filter { (n, e) -> n.endsWith(".webp") && CoverFiles.isAnimatedWebp(resolver, uriOf(e)) }.keys

            val static = staticNames.firstNotNullOfOrNull { n -> byName[n]?.takeIf { n !in animatedWebps } }
            val animated = animNames.firstNotNullOfOrNull { n -> byName[n]?.takeIf { n.endsWith(".mp4") || n in animatedWebps } }
            val tracks = album.tracks.filter { it.tree == tree && it.dirId == dirId }

            // Reading a file's size and codec is slow, so only files the tracks don't describe yet are opened
            val staticMeta = static
                ?.takeIf { e -> tracks.any { it.staticCoverId != e.id || it.staticCoverWidth <= 0 || it.staticCoverHeight <= 0 } }
                ?.let { CoverMetadata.probeImage(resolver, uriOf(it)) }
            val isMp4 = animated?.name?.endsWith(".mp4", ignoreCase = true) == true
            val animatedMeta = animated
                ?.takeIf { e ->
                    tracks.any {
                        it.animatedCoverId != e.id || it.animatedCoverWidth <= 0 || it.animatedCoverHeight <= 0 ||
                            (isMp4 && it.animatedCoverCodec.isNullOrBlank())
                    }
                }
                ?.let { if (isMp4) CoverMetadata.probeVideo(ctx, uriOf(it)) else CoverMetadata.probeImage(resolver, uriOf(it)) }

            for (t in tracks) {
                val before = t.coverFields()
                val after = before.withStatic(static, staticMeta).withAnimated(animated, animatedMeta)
                if (after != before) {
                    t.applyCoverFields(after)
                    changed = true
                }
            }
        }
        return changed
    }

    /** The static cover is now [e] (null: none); [meta] is its size when the file was read. */
    private fun Track.CoverFields.withStatic(e: SafeWrite.DocChild?, meta: CoverMeta?): Track.CoverFields {
        if (e == null) {
            return copy(staticCoverId = null, staticCoverName = null, staticMediaId = null, staticCoverWidth = 0, staticCoverHeight = 0)
        }
        val same = staticCoverId == e.id && staticCoverName == e.name
        val sized = meta != null && meta.width > 0 && meta.height > 0
        return copy(
            staticCoverId = e.id,
            staticCoverName = e.name,
            // The media id belonged to the old file; the thumbnail loader would otherwise show the
            // old (maybe deleted) image first
            staticMediaId = if (same) staticMediaId else null,
            staticCoverWidth = if (sized) meta.width else if (same) staticCoverWidth else 0,
            staticCoverHeight = if (sized) meta.height else if (same) staticCoverHeight else 0,
        )
    }

    /** The animated cover is now [e] (null: none); [meta] is its size and codec when the file was read. */
    private fun Track.CoverFields.withAnimated(e: SafeWrite.DocChild?, meta: CoverMeta?): Track.CoverFields {
        if (e == null) {
            return copy(
                animatedCoverId = null, animatedCoverName = null,
                animatedCoverWidth = 0, animatedCoverHeight = 0, animatedCoverCodec = null,
            )
        }
        val same = animatedCoverId == e.id && animatedCoverName == e.name
        val sized = meta != null && meta.width > 0 && meta.height > 0
        return copy(
            animatedCoverId = e.id,
            animatedCoverName = e.name,
            animatedCoverWidth = if (sized) meta.width else if (same) animatedCoverWidth else 0,
            animatedCoverHeight = if (sized) meta.height else if (same) animatedCoverHeight else 0,
            animatedCoverCodec = meta?.codec?.takeIf { it.isNotBlank() } ?: animatedCoverCodec.takeIf { same },
        )
    }
}
