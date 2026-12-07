package com.vidal.coverstudio.cover

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Point
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.scan.CoverFiles
import java.io.File
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Loads square album cover thumbnails in the background and caches them in memory + disk.
 */
class CoverLoader(context: Context, private val sizePx: Int) {

    private val ctx = context.applicationContext

    companion object {
        private val cache = object : LruCache<String, Bitmap>(maxOf(16 * 1024 * 1024, (Runtime.getRuntime().maxMemory() / 8).toInt())) {
            override fun sizeOf(key: String, value: Bitmap) = value.byteCount
        }
        private val missing = Collections.synchronizedSet(mutableSetOf<String>())
        private val knownKeys = Collections.synchronizedSet(mutableSetOf<String>())
        private val _version = MutableStateFlow(0L)
        val version: StateFlow<Long> get() = _version
        private val inFlight = ConcurrentHashMap<String, Any>()
        private fun bgFactory(name: String, priority: Int = android.os.Process.THREAD_PRIORITY_BACKGROUND) = ThreadFactory { r ->
            Thread({ android.os.Process.setThreadPriority(priority); r.run() }, name).apply { isDaemon = true }
        }
        private val pool = Executors.newFixedThreadPool(2, bgFactory("cover-load"))
        private val preloadPool = Executors.newFixedThreadPool(4, bgFactory("cover-preload", android.os.Process.THREAD_PRIORITY_LESS_FAVORABLE))

        fun listSize(ctx: Context) = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_DIP, 52f, ctx.resources.displayMetrics).toInt()
    }

    private val main = Handler(Looper.getMainLooper())
    private val dir = File(ctx.cacheDir, "covers")

    fun cached(key: String, coverId: String?): Bitmap? = cache.get(cacheKey(key, coverId))

    fun loadBitmap(
        key: String,
        tree: Uri,
        coverId: String?,
        firstTrackId: String,
        mediaId: Long? = null,
        staticMediaId: Long? = null,
        done: (Bitmap?) -> Unit,
    ) {
        val k = cacheKey(key, coverId)
        cache.get(k)?.let { done(it); return }
        if (k in missing) { done(null); return }
        pool.execute {
            val bmp = try { fetch(key, tree, coverId, firstTrackId, mediaId, staticMediaId) } catch (_: Throwable) { null }
            main.post { done(bmp) }
        }
    }

    fun preload(tracks: List<Track>, done: () -> Unit) {
        val albums = tracks.distinctBy { it.albumKey }
        if (albums.isEmpty()) {
            main.post(done)
            return
        }
        Thread {
            val latch = CountDownLatch(albums.size)
            for (t in albums) {
                preloadPool.execute {
                    try {
                        fetch(t.albumKey, t.tree, t.coverId, t.docId, t.media?.id, t.staticMediaId)
                    } catch (_: Throwable) {
                    } finally {
                        latch.countDown()
                    }
                }
            }
            try { latch.await(3, TimeUnit.SECONDS) } catch (_: InterruptedException) { }
            main.post(done)
        }.apply { isDaemon = true }.start()
    }

    private fun fetch(
        key: String,
        tree: Uri,
        coverId: String?,
        firstTrackId: String,
        mediaId: Long? = null,
        staticMediaId: Long? = null,
    ): Bitmap? {
        val k = cacheKey(key, coverId)
        cache.get(k)?.let { return it }
        if (k in missing) return null
        val lock = inFlight.computeIfAbsent(k) { Any() }
        return try {
            synchronized(lock) {
                cache.get(k)?.let { return it }
                if (k in missing) return null
                val raw = fromDisk(key, coverId)
                    ?: (imageMediaThumb(staticMediaId) ?: fromFile(tree, coverId) ?: mediaThumb(mediaId) ?: embedded(tree, firstTrackId))
                        ?.let { square(it) }
                        ?.also { toDisk(key, coverId, it) }
                val bmp = raw?.let { compact(it) }
                knownKeys += k
                if (bmp == null) missing += k else cache.put(k, bmp)
                bmp
            }
        } finally {
            inFlight.remove(k, lock)
        }
    }

    private fun compact(b: Bitmap): Bitmap = if (b.config == Bitmap.Config.RGB_565) b else b.copy(Bitmap.Config.RGB_565, false) ?: b

    private fun cacheKey(key: String, coverId: String?) = "$key|${coverId ?: ""}|$sizePx"

    private fun md5Hex(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun albumPrefix(key: String): String = md5Hex(key) + "_"

    private fun file(key: String, coverId: String?): File =
        File(dir, "${albumPrefix(key)}${md5Hex(coverId ?: "")}_$sizePx.jpg")

    private fun fromDisk(key: String, coverId: String?): Bitmap? {
        val f = file(key, coverId)
        return if (f.isFile) BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }) else null
    }

    private fun toDisk(key: String, coverId: String?, bmp: Bitmap) {
        try {
            dir.mkdirs()
            val f = file(key, coverId)
            val tmp = File(f.path + ".part")
            tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            tmp.renameTo(f)
        } catch (_: Exception) { }
    }

    private fun square(src: Bitmap): Bitmap {
        val side = minOf(src.width, src.height)
        if (side <= 0) return src
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val cropped = if (src.width == side && src.height == side) src else Bitmap.createBitmap(src, x, y, side, side)
        return if (side == sizePx) cropped else Bitmap.createScaledBitmap(cropped, sizePx, sizePx, true)
    }

    private fun fromFile(tree: Uri, id: String?): Bitmap? {
        if (id == null) return null
        return try {
            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
            try {
                DocumentsContract.getDocumentThumbnail(ctx.contentResolver, uri, Point(sizePx, sizePx), null)?.let { return it }
            } catch (_: Exception) { }
            CoverFiles.decodeSampledStream({ ctx.contentResolver.openInputStream(uri) }, sizePx)
        } catch (_: Exception) {
            null
        }
    }

    private fun imageMediaThumb(imageId: Long?): Bitmap? {
        if (imageId == null || imageId < 0) return null
        return try {
            val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, imageId)
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    return ctx.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
                } catch (_: Exception) { }
            }
            CoverFiles.decodeSampledStream({ ctx.contentResolver.openInputStream(uri) }, sizePx)
        } catch (_: Exception) {
            null
        }
    }

    private fun mediaThumb(mediaId: Long?): Bitmap? {
        if (mediaId == null || mediaId < 0 || Build.VERSION.SDK_INT < 29) return null
        return try {
            val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId)
            ctx.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
        } catch (_: Exception) { null }
    }

    fun forgetAlbum(key: String) {
        val prefix = "$key|"
        val toRemove = synchronized(knownKeys) { knownKeys.filter { it.startsWith(prefix) } }
        for (k in toRemove) removeKey(k)
        // Also clear disk files cached in prior sessions that aren't in knownKeys yet
        val diskPrefix = albumPrefix(key)
        val staleFiles = dir.listFiles { _, name -> name.startsWith(diskPrefix) }
        var removedAny = toRemove.isNotEmpty()
        staleFiles?.forEach {
            if (it.delete()) removedAny = true
        }
        if (removedAny) _version.update { it + 1 }
    }

    private fun removeKey(k: String) {
        val lock = inFlight.computeIfAbsent(k) { Any() }
        try {
            synchronized(lock) {
                cache.remove(k)
                missing.remove(k)
                knownKeys.remove(k)
            }
        } finally {
            inFlight.remove(k, lock)
        }
    }

    private fun embedded(tree: Uri, trackId: String): Bitmap? {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, DocumentsContract.buildDocumentUriUsingTree(tree, trackId))
            val bytes = r.embeddedPicture ?: return null
            CoverFiles.decodeSampled(bytes, sizePx)
        } catch (_: Throwable) {
            null
        } finally {
            try { r.release() } catch (_: Exception) { }
        }
    }
}
