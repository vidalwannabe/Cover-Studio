package com.vidal.coverstudio.scan

import android.content.ContentResolver
import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import com.vidal.coverstudio.model.Track
import java.io.File
import java.util.Locale

data class CoverMeta(
    val width: Int = 0,
    val height: Int = 0,
    val codec: String? = null,
)

/**
 * Probes local cover files for dimensions and video codec, and formats album-row cover pills.
 */
object CoverMetadata {

    fun codecFromMime(mime: String?): String? = when (mime?.trim()?.lowercase(Locale.ROOT)) {
        "video/hevc" -> "HEVC"
        "video/avc" -> "H.264"
        "video/av01" -> "AV1"
        "video/x-vnd.on2.vp9" -> "VP9"
        "video/mp4v-es" -> "MPEG-4"
        else -> null
    }

    fun formatAnimatedPill(fileName: String, width: Int, height: Int, codec: String?): String {
        val ext = Track.normalizeFormat(fileName)?.let { Track.formatLabel(it) }
            ?: fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)
        return buildList {
            if (width > 0 && height > 0) add("${height}x${width}")
            if (ext == "MP4" && !codec.isNullOrBlank()) add(codec)
            if (ext.isNotEmpty()) add(ext)
        }.joinToString(" ")
    }

    fun formatStaticPill(fileName: String, width: Int, height: Int): String {
        val ext = Track.normalizeFormat(fileName)?.let { Track.formatLabel(it) }
            ?: fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)
        return buildList {
            if (width > 0 && height > 0) add("${width}x${height}")
            if (ext.isNotEmpty()) add(ext)
        }.joinToString(" ")
    }

    fun probeImage(resolver: ContentResolver, uri: Uri): CoverMeta = runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeStream(stream, null, bounds)
            if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                CoverMeta(width = bounds.outWidth, height = bounds.outHeight)
            } else {
                CoverMeta()
            }
        } ?: CoverMeta()
    }.getOrDefault(CoverMeta())

    fun probeImageBytes(bytes: ByteArray): CoverMeta = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            CoverMeta(width = bounds.outWidth, height = bounds.outHeight)
        } else {
            CoverMeta()
        }
    }.getOrDefault(CoverMeta())

    fun probeImageFile(file: File): CoverMeta = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            CoverMeta(width = bounds.outWidth, height = bounds.outHeight)
        } else {
            CoverMeta()
        }
    }.getOrDefault(CoverMeta())

    fun probeVideo(ctx: Context, uri: Uri): CoverMeta = probeExtractor {
        it.setDataSource(ctx, uri, null)
    }

    fun probeVideoFile(file: File): CoverMeta = probeExtractor {
        it.setDataSource(file.absolutePath)
    }

    private fun probeExtractor(configure: (MediaExtractor) -> Unit): CoverMeta {
        val extractor = MediaExtractor()
        return try {
            configure(extractor)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (!mime.startsWith("video/", ignoreCase = true)) continue
                val w = if (format.containsKey(MediaFormat.KEY_WIDTH)) format.getInteger(MediaFormat.KEY_WIDTH) else 0
                val h = if (format.containsKey(MediaFormat.KEY_HEIGHT)) format.getInteger(MediaFormat.KEY_HEIGHT) else 0
                return CoverMeta(
                    width = w.coerceAtLeast(0),
                    height = h.coerceAtLeast(0),
                    codec = codecFromMime(mime),
                )
            }
            CoverMeta()
        } catch (_: Throwable) {
            CoverMeta()
        } finally {
            runCatching { extractor.release() }
        }
    }
}
