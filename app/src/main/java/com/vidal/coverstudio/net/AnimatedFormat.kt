package com.vidal.coverstudio.net

enum class AnimatedFormat(val key: String, val label: String, val ext: String) {
    MP4("mp4", "MP4", "mp4"),
    WEBP("webp", "WebP", "webp"),
    ;

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: MP4
    }
}

/**
 * Default animated quality: a target height plus a preferred codec, mirroring what the album card
 * lists for each album (`[height]x[width] [codec]`). Old keys ("1080", "768", "486") stay H.264.
 */
enum class AnimatedQualityPref(val key: String, val label: String, val targetHeight: Int?, val codec: String?) {
    BEST("best", "Best available", null, null),
    Q2160_HEVC("2160h", "2160p · HEVC", 2160, "HEVC"),
    Q1080("1080", "1080p · H.264", 1080, "H.264"),
    Q1080_HEVC("1080h", "1080p · HEVC", 1080, "HEVC"),
    Q768("768", "768p · H.264", 768, "H.264"),
    Q768_HEVC("768h", "768p · HEVC", 768, "HEVC"),
    Q486("486", "486p · H.264", 486, "H.264"),
    Q486_HEVC("486h", "486p · HEVC", 486, "HEVC"),
    ;

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: Q1080_HEVC

        fun pickVariant(variants: List<AnimatedVariant>, pref: AnimatedQualityPref): AnimatedVariant? {
            if (variants.isEmpty()) return null
            val target = pref.targetHeight ?: return variants.first()
            val height = variants.minByOrNull { kotlin.math.abs(it.height - target) }?.height ?: return variants.first()
            return variants.firstOrNull { it.height == height && it.codecLabel == pref.codec }
                ?: pickAtHeight(variants, height)
        }

        /** Among variants of [height], prefers H.264 (`avc1`), which plays on more devices. */
        fun pickAtHeight(variants: List<AnimatedVariant>, height: Int): AnimatedVariant? {
            val same = variants.filter { it.height == height }
            return same.firstOrNull { it.isAvc } ?: same.firstOrNull()
        }
    }
}

/** How the floating batch dock gets quality, size and format: asked on the dock, or taken from Settings. */
enum class BatchOptionsPref(val key: String, val label: String) {
    ASK("ask", "Ask every time"),
    USER_PREFS("prefs", "User preferences"),
    ;

    companion object {
        const val KEY = "batch_options"
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: ASK
    }
}
