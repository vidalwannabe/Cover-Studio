package com.vidal.coverstudio.scan

import android.content.ContentResolver
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import com.vidal.coverstudio.util.AppPrefs
import java.io.InputStream
import java.util.Locale

object CoverFiles {
    val STATIC_COVER_NAMES = listOf(
        "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
        "folder.jpg", "folder.jpeg", "folder.png", "folder.webp",
        "front.jpg", "front.png", "album.jpg", "albumart.jpg",
    )

    val ANIMATED_COVER_NAMES = listOf(
        "cover.mp4", "cover.webp", "folder.mp4", "folder.webp",
    )

    fun staticCoverNames(customBase: String? = null): List<String> {
        val base = customBase?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (base.isEmpty()) return STATIC_COVER_NAMES
        return (listOf("$base.jpg", "$base.jpeg", "$base.png", "$base.webp") + STATIC_COVER_NAMES).distinct()
    }

    fun animatedCoverNames(customBase: String? = null): List<String> {
        val base = customBase?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (base.isEmpty()) return ANIMATED_COVER_NAMES
        return (listOf("$base.mp4", "$base.webp") + ANIMATED_COVER_NAMES).distinct()
    }

    fun staticCoverNames(prefs: SharedPreferences): List<String> = staticCoverNames(AppPrefs.staticName(prefs))

    fun animatedCoverNames(prefs: SharedPreferences): List<String> = animatedCoverNames(AppPrefs.animName(prefs))

    fun allCoverNames(prefs: SharedPreferences): Set<String> =
        (staticCoverNames(prefs) + animatedCoverNames(prefs)).toSet()

    fun mimeOrNull(fileName: String?): String? = when (fileName?.substringAfterLast('.', "")?.lowercase()) {
        "mp4" -> "video/mp4"
        "webp" -> "image/webp"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        else -> null
    }

    fun mimeFor(fileName: String?, fallback: String = "application/octet-stream"): String =
        mimeOrNull(fileName) ?: fallback

    /** Reads the first 32 bytes from [uri] and checks whether it is an animated WebP. */
    fun isAnimatedWebp(resolver: ContentResolver, uri: Uri): Boolean = runCatching {
        resolver.openInputStream(uri)?.use { stream ->
            val buf = ByteArray(32)
            var total = 0
            while (total < buf.size) {
                val n = stream.read(buf, total, buf.size - total)
                if (n <= 0) break
                total += n
            }
            isAnimatedWebpHeader(buf, total)
        } ?: false
    }.getOrDefault(false)

    /** Checks the first 32 bytes of a WebP file for the VP8X animation flag (bit 1 = 0x02). */
    fun isAnimatedWebpHeader(header: ByteArray, len: Int): Boolean {
        if (len < 21) return false
        if (header[0] != 'R'.code.toByte() || header[1] != 'I'.code.toByte() ||
            header[2] != 'F'.code.toByte() || header[3] != 'F'.code.toByte()
        ) return false
        if (header[8] != 'W'.code.toByte() || header[9] != 'E'.code.toByte() ||
            header[10] != 'B'.code.toByte() || header[11] != 'P'.code.toByte()
        ) return false
        if (header[12] != 'V'.code.toByte() || header[13] != 'P'.code.toByte() ||
            header[14] != '8'.code.toByte() || header[15] != 'X'.code.toByte()
        ) return false
        return (header[20].toInt() and 0x02) != 0
    }

    /**
     * The one downsampling rule for every cover decode: halve while both sides stay at or above
     * [targetPx], so a square crop of the result is never blurrier than [targetPx].
     */
    private fun sampleSize(width: Int, height: Int, targetPx: Int): Int {
        var sample = 1
        while (minOf(width, height) / (sample * 2) >= targetPx) sample *= 2
        return sample
    }

    /** Decodes [bytes] downsampled for [targetPx] without allocating full-resolution bitmaps. */
    fun decodeSampled(bytes: ByteArray, targetPx: Int, config: Bitmap.Config? = null): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetPx)
            if (config != null) inPreferredConfig = config
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    /** A downsampled decode plus the full size of the source image. */
    class SampledImage(val bitmap: Bitmap?, val width: Int, val height: Int)

    /** Decodes a stream opened twice via [open], downsampled for [targetPx]; null when the size can't be read. */
    fun decodeSampledStreamWithSize(open: () -> InputStream?, targetPx: Int): SampledImage? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, targetPx) }
        val bmp = open()?.use { BitmapFactory.decodeStream(it, null, opts) }
        return SampledImage(bmp, bounds.outWidth, bounds.outHeight)
    }

    fun decodeSampledStream(open: () -> InputStream?, targetPx: Int): Bitmap? =
        decodeSampledStreamWithSize(open, targetPx)?.bitmap
}
