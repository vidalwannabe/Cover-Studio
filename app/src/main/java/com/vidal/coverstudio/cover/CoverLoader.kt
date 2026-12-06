package com.vidal.coverstudio.cover

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Point
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.LruCache
import com.vidal.coverstudio.model.Track
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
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
        private val missing = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        private val knownKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())
        private val _version = MutableStateFlow(0L)
        val version: StateFlow<Long> get() = _version
        private val inFlight = java.util.concurrent.ConcurrentHashMap<String, Any>()
        private fun bgFactory(name: String, priority: Int = android.os.Process.THREAD_PRIORITY_BACKGROUND) = ThreadFactory { r ->
            Thread({ android.os.Process.setThreadPriority(priority); r.run() }, name)
        }
        private val pool = Executors.newFixedThreadPool(2, bgFactory("cover-load"))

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
        Thread {
            val workers = Executors.newFixedThreadPool(4, bgFactory("cover-preload", android.os.Process.THREAD_PRIORITY_LESS_FAVORABLE))
            for (t in albums) {
                workers.execute {
                    try {
                        fetch(t.albumKey, t.tree, t.coverId, t.docId, t.media?.id, t.staticMediaId)
                    } catch (_: Throwable) { }
                }
            }
            workers.shutdown()
            try { workers.awaitTermination(3, java.util.concurrent.TimeUnit.SECONDS) } catch (_: InterruptedException) { }
            main.post(done)
        }.start()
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
                val raw = fromDisk(k)
                    ?: (imageMediaThumb(staticMediaId) ?: fromFile(tree, coverId) ?: mediaThumb(mediaId) ?: embedded(tree, firstTrackId))
                        ?.let { square(it) }
                        ?.also { toDisk(k, it) }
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

    private fun file(k: String): File {
        val md = MessageDigest.getInstance("MD5").digest(k.toByteArray())
        return File(dir, md.joinToString("") { "%02x".format(it) } + ".jpg")
    }

    private fun fromDisk(k: String): Bitmap? {
        val f = file(k)
        return if (f.isFile) BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }) else null
    }

    private fun toDisk(k: String, bmp: Bitmap) {
        try {
            dir.mkdirs()
            val f = file(k)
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
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        } catch (_: Exception) {
            null
        }
    }

    private fun imageMediaThumb(imageId: Long?): Bitmap? {
        if (imageId == null || imageId < 0) return null
        return try {
            val uri = android.content.ContentUris.withAppendedId(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, imageId)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                try {
                    return ctx.contentResolver.loadThumbnail(uri, android.util.Size(sizePx, sizePx), null)
                } catch (_: Exception) { }
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        } catch (_: Exception) {
            null
        }
    }

    private fun mediaThumb(mediaId: Long?): Bitmap? {
        if (mediaId == null || mediaId < 0 || android.os.Build.VERSION.SDK_INT < 29) return null
        return try {
            val uri = android.content.ContentUris.withAppendedId(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaId)
            ctx.contentResolver.loadThumbnail(uri, android.util.Size(sizePx, sizePx), null)
        } catch (_: Exception) { null }
    }

    fun forgetAlbum(key: String) {
        val prefix = "$key|"
        val toRemove = synchronized(knownKeys) { knownKeys.filter { it.startsWith(prefix) } }
        for (k in toRemove) removeKey(k)
        if (toRemove.isNotEmpty()) _version.update { it + 1 }
    }

    fun forgetAll(items: Iterable<Pair<String, String?>>) {
        var any = false
        for ((key, coverId) in items) {
            forgetLocked(key, coverId)
            any = true
        }
        if (any) _version.update { it + 1 }
    }

    private fun forgetLocked(key: String, coverId: String?) {
        val prefix = "$key|${coverId ?: ""}|"
        val toRemove = (synchronized(knownKeys) { knownKeys.filter { it.startsWith(prefix) } } + cacheKey(key, coverId)).distinct()
        for (k in toRemove) removeKey(k)
    }

    private fun removeKey(k: String) {
        val lock = inFlight.computeIfAbsent(k) { Any() }
        try {
            synchronized(lock) {
                cache.remove(k)
                missing.remove(k)
                knownKeys.remove(k)
                try { file(k).delete() } catch (_: Exception) { }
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
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= sizePx && bounds.outHeight / (sample * 2) >= sizePx) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Throwable) {
            null
        } finally {
            try { r.release() } catch (_: Exception) { }
        }
    }
}
