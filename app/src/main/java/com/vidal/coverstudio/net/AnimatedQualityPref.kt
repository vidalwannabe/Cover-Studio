package com.vidal.coverstudio.net

import kotlin.math.abs
/** One resolution Apple lists for animated artwork, height first like the album card labels. */
data class AnimatedSize(val height: Int, val width: Int)

/**
 * Default animated quality: one row per tier, with its size in each aspect plus a codec. Labels
 * follow the album card (`[height]x[width] [codec] MP4`). Square and Tall rows line up, so switching
 * the aspect keeps the equivalent option. Entry names follow the Square size; stored keys are the
 * ones older versions saved, so existing preferences keep their meaning.
 *
 * Each aspect lists the shown size first, then near-identical sizes Apple serves instead on some
 * albums (`1438x1078` for `1440x1080`), tried before any fallback.
 */
enum class AnimatedQualityPref(
    val key: String,
    private val squareSizes: List<AnimatedSize>,
    private val tallSizes: List<AnimatedSize>,
    val codec: String?,
) {
    BEST("best", emptyList(), emptyList(), null),
    Q2160_HEVC("2160h", listOf(AnimatedSize(2160, 2160)), listOf(AnimatedSize(2732, 2048)), "HEVC"),
    Q1920_HEVC("1920h", listOf(AnimatedSize(1920, 1920)), listOf(AnimatedSize(2216, 1662)), "HEVC"),
    Q1080_HEVC("1080h", listOf(AnimatedSize(1080, 1080)), listOf(AnimatedSize(1440, 1080), AnimatedSize(1438, 1078)), "HEVC"),
    Q1080("1080", listOf(AnimatedSize(1080, 1080)), listOf(AnimatedSize(1440, 1080), AnimatedSize(1438, 1078)), "H.264"),
    Q768_HEVC("768h", listOf(AnimatedSize(768, 768)), listOf(AnimatedSize(1108, 830), AnimatedSize(1106, 830)), "HEVC"),
    Q768("768", listOf(AnimatedSize(768, 768)), listOf(AnimatedSize(1108, 830), AnimatedSize(1106, 830)), "H.264"),
    Q486_HEVC("486h", listOf(AnimatedSize(486, 486)), listOf(AnimatedSize(648, 486)), "HEVC"),
    Q486("486", listOf(AnimatedSize(486, 486)), listOf(AnimatedSize(648, 486)), "H.264"),
    ;

    /** Sizes this option accepts in the given aspect; empty for [BEST]. */
    fun sizesFor(tall: Boolean): List<AnimatedSize> = if (tall) tallSizes else squareSizes

    fun label(tall: Boolean): String =
        sizesFor(tall).firstOrNull()?.let { "${it.height}x${it.width} $codec MP4" } ?: "Best available"

    companion object {
        /** Default: 2216x1662 HEVC in Tall, 1920x1920 HEVC in Square. */
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: Q1920_HEVC

        /**
         * Picks the variant for [pref] among [variants] of one aspect ([tall]). An exact size in the
         * same codec wins, then its near-identical stand-in. Otherwise it falls back to the nearest
         * smaller size in the same codec ([preferHigher] off) or the nearest bigger one (on); when that
         * direction has nothing in the codec, it turns to the other direction. Another codec is used
         * only when the album has none in the chosen one.
         */
        fun pickVariant(
            variants: List<AnimatedVariant>,
            pref: AnimatedQualityPref,
            tall: Boolean,
            preferHigher: Boolean = false,
        ): AnimatedVariant? {
            if (variants.isEmpty()) return null
            val sizes = pref.sizesFor(tall)
            if (sizes.isEmpty()) return variants.first()
            for (s in sizes) {
                variants.firstOrNull { it.height == s.height && it.width == s.width && it.codecLabel == pref.codec }
                    ?.let { return it }
            }
            val target = sizes.first().height
            val pool = variants.filter { it.codecLabel == pref.codec }.ifEmpty { variants }
            pool.firstOrNull { it.height == target }?.let { return it }
            // Variants come sorted by height (descending) with H.264 first, so ties keep that order
            val below = pool.filter { it.height < target }.maxByOrNull { it.height }
            val above = pool.filter { it.height > target }.minByOrNull { it.height }
            return if (preferHigher) above ?: below else below ?: above
        }

        /**
         * The variant of [variants] closest in height to [prev], for when the user switches aspect:
         * in the same codec when that size has it, otherwise H.264, which plays on more devices.
         */
        fun pickLike(variants: List<AnimatedVariant>, prev: AnimatedVariant): AnimatedVariant? {
            val height = variants.minByOrNull { abs(it.height - prev.height) }?.height ?: return null
            val same = variants.filter { it.height == height }
            return same.firstOrNull { it.codecLabel == prev.codecLabel } ?: same.firstOrNull { it.isAvc } ?: same.first()
        }
    }
}
