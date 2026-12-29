package com.vidal.coverstudio.net

import java.net.URL

data class AnimatedVariant(
    val width: Int,
    val height: Int,
    val bitrate: Long,
    val codecs: String,
    val streamUrl: String,
) {
    val codecLabel: String
        get() = when {
            codecs.startsWith("avc1", ignoreCase = true) -> "H.264"
            codecs.startsWith("hvc1", ignoreCase = true) || codecs.startsWith("hev1", ignoreCase = true) -> "HEVC"
            else -> codecs.substringBefore('.').uppercase()
        }

    val qualityLabel: String
        get() = when {
            height >= 2160 -> "2160p (4K)"
            else -> "${height}p"
        }

    val isAvc: Boolean
        get() = codecs.startsWith("avc1", ignoreCase = true)

    /** Quality selector label: `[height]x[width] [codec] MP4`, for example `2160x2160 HEVC MP4`. */
    val dropdownLabel: String
        get() = "${height}x${width} $codecLabel MP4"
}

sealed class HlsMedia {
    data class SingleFile(val mp4Url: String) : HlsMedia()
    data class Segments(val initUrl: String?, val segmentUrls: List<String>) : HlsMedia()
}

object HlsParser {
    private val ATTR_RES = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val ATTR_BW = Regex("""(?:^|,)BANDWIDTH=(\d+)""")
    private val ATTR_AVG_BW = Regex("""AVERAGE-BANDWIDTH=(\d+)""")
    private val ATTR_CODECS = Regex("""CODECS="([^"]+)"""")
    private val ATTR_MAP_URI = Regex("""URI="([^"]+)"""")

    /**
     * Parses an Apple Music HLS master playlist into video variants, one per resolution and codec
     * (highest bitrate wins), sorted by height descending with H.264 (`avc1`) before other codecs.
     */
    fun parseMaster(masterUrl: String, body: String): List<AnimatedVariant> {
        val raw = mutableListOf<AnimatedVariant>()
        val lines = body.lineSequence().map { it.trim() }.toList()
        val base = URL(masterUrl)
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val res = ATTR_RES.find(line)
                val w = res?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val h = res?.groupValues?.get(2)?.toIntOrNull() ?: 0
                val avgBw = ATTR_AVG_BW.find(line)?.groupValues?.get(1)?.toLongOrNull()
                val bw = avgBw ?: ATTR_BW.find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val codecs = ATTR_CODECS.find(line)?.groupValues?.get(1) ?: ""
                var j = i + 1
                while (j < lines.size && (lines[j].isEmpty() || lines[j].startsWith("#"))) j++
                if (j < lines.size && w > 0 && h > 0) {
                    val resolved = URL(base, lines[j]).toString()
                    raw += AnimatedVariant(w, h, bw, codecs, resolved)
                }
                i = j + 1
                continue
            }
            i++
        }
        return raw
            .groupBy { Triple(it.height, it.width, it.codecLabel) }
            .values
            .map { candidates -> candidates.maxBy { it.bitrate } }
            .sortedWith(compareByDescending<AnimatedVariant> { it.height }.thenByDescending { it.width }.thenBy { if (it.isAvc) 0 else 1 })
    }

    /**
     * Parses a variant m3u8 playlist. Standard Apple animated artwork playlists point every
     * byte-range segment to one fMP4 file (`SingleFile`), which can be downloaded directly.
     */
    fun parseVariant(variantUrl: String, body: String): HlsMedia {
        val base = URL(variantUrl)
        var initUrl: String? = null
        val segments = mutableListOf<String>()
        for (rawLine in body.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#EXT-X-MAP:")) {
                val uri = ATTR_MAP_URI.find(line)?.groupValues?.get(1)
                if (!uri.isNullOrBlank()) initUrl = URL(base, uri).toString()
            } else if (!line.startsWith("#")) {
                segments += URL(base, line).toString()
            }
        }
        if (initUrl != null && segments.isNotEmpty() && segments.all { it == initUrl }) {
            return HlsMedia.SingleFile(initUrl)
        }
        if (initUrl == null && segments.size == 1) {
            return HlsMedia.SingleFile(segments.first())
        }
        return HlsMedia.Segments(initUrl, segments.distinct())
    }
}
