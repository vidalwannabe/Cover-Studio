package com.vidal.coverstudio.scan

object CoverFiles {
    val STATIC_COVER_NAMES = listOf(
        "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
        "folder.jpg", "folder.jpeg", "folder.png", "folder.webp",
        "front.jpg", "front.png", "album.jpg", "albumart.jpg",
    )

    val ANIMATED_COVER_NAMES = listOf(
        "cover.mp4", "cover.webp", "folder.mp4", "folder.webp",
    )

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
}
