package com.vidal.coverstudio.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsParserTest {

    @Test
    fun parseMasterKeepsEveryCodecPerResolution() {
        val master = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=548783,CODECS="avc1.64001f",RESOLUTION=486x486,URI="https://example.com/iframes.m3u8"
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=2131276,BANDWIDTH=2319795,CODECS="avc1.64001f",RESOLUTION=768x768
            https://example.com/768_avc.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=1526948,BANDWIDTH=1791820,CODECS="hvc1.2.20000000.L123.B0",RESOLUTION=768x768
            https://example.com/768_hevc.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=900000,BANDWIDTH=1000000,CODECS="avc1.64001f",RESOLUTION=768x768
            https://example.com/768_avc_low.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=4934338,BANDWIDTH=5765897,CODECS="hvc1.2.20000000.L123.B0",RESOLUTION=1080x1080
            https://example.com/1080_hevc.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=5000000,BANDWIDTH=5500000,CODECS="avc1.640020",RESOLUTION=1080x1080
            https://example.com/1080_avc.m3u8
            #EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=16245018,BANDWIDTH=19588169,CODECS="hvc1.2.20000000.H150.B0",RESOLUTION=2160x2160
            https://example.com/2160_hevc.m3u8
        """.trimIndent()

        val variants = HlsParser.parseMaster("https://mvod.itunes.apple.com/master.m3u8", master)
        assertEquals(
            listOf("2160x2160 HEVC MP4", "1080x1080 H.264 MP4", "1080x1080 HEVC MP4", "768x768 H.264 MP4", "768x768 HEVC MP4"),
            variants.map { it.dropdownLabel },
        )
        assertEquals("2160p (4K)", variants[0].qualityLabel)
        // Same resolution and codec keeps only the highest bitrate
        assertEquals("https://example.com/768_avc.m3u8", variants[3].streamUrl)

        // Exact size in the requested codec
        assertEquals("1080x1080 H.264 MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1080, tall = false)?.dropdownLabel)
        assertEquals("768x768 H.264 MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q768, tall = false)?.dropdownLabel)
        assertEquals("2160x2160 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.BEST, tall = false)?.dropdownLabel)
        assertEquals(AnimatedQualityPref.Q1920_HEVC, AnimatedQualityPref.of(null))
        assertEquals("1080x1080 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1080_HEVC, tall = false)?.dropdownLabel)
        assertEquals("2160x2160 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q2160_HEVC, tall = false)?.dropdownLabel)
        // Missing 1920: smaller by default, bigger when inverted, same codec
        assertEquals("1080x1080 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1920_HEVC, tall = false)?.dropdownLabel)
        assertEquals("2160x2160 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1920_HEVC, tall = false, preferHigher = true)?.dropdownLabel)
        // Nothing smaller in the codec: turns to the bigger side
        assertEquals("768x768 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q486_HEVC, tall = false)?.dropdownLabel)
        assertEquals("768x768 H.264 MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q486, tall = false)?.dropdownLabel)
    }

    @Test
    fun tallPickUsesTallSizesAndStandIns() {
        fun v(h: Int, w: Int, codecs: String) = AnimatedVariant(width = w, height = h, bitrate = 1, codecs = codecs, streamUrl = "${h}x$w$codecs")
        val hevc = "hvc1.2.20000000.L123.B0"
        val avc = "avc1.640028"
        // Like GUTS: no 2216x1662, no 1440x1080 HEVC, no 1108x830
        val variants = listOf(v(2732, 2048, hevc), v(1438, 1078, avc), v(1438, 1078, hevc), v(1106, 830, avc), v(648, 486, avc))

        assertEquals("1440x1080 HEVC MP4", AnimatedQualityPref.Q1080_HEVC.label(tall = true))
        assertEquals("1080x1080 HEVC MP4", AnimatedQualityPref.Q1080_HEVC.label(tall = false))
        assertEquals("Best available", AnimatedQualityPref.BEST.label(tall = true))
        // Near-identical stand-ins count as the same option
        assertEquals("1438x1078 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1080_HEVC, tall = true, preferHigher = true)?.dropdownLabel)
        assertEquals("1106x830 H.264 MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q768, tall = true)?.dropdownLabel)
        // Missing 2216x1662 HEVC
        assertEquals("1438x1078 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1920_HEVC, tall = true)?.dropdownLabel)
        assertEquals("2732x2048 HEVC MP4", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1920_HEVC, tall = true, preferHigher = true)?.dropdownLabel)
        // Inverted, but no bigger H.264: turns to the smaller side and keeps the codec
        val noTallAvc = listOf(v(2732, 2048, hevc), v(1106, 830, avc))
        assertEquals("1106x830 H.264 MP4", AnimatedQualityPref.pickVariant(noTallAvc, AnimatedQualityPref.Q1080, tall = true, preferHigher = true)?.dropdownLabel)
        // No variant in the codec at all: any codec, same direction rule
        assertEquals("648x486 H.264 MP4", AnimatedQualityPref.pickVariant(listOf(v(648, 486, avc)), AnimatedQualityPref.Q486_HEVC, tall = true)?.dropdownLabel)
    }

    @Test
    fun dropdownLabelPutsHeightFirst() {
        val tall = AnimatedVariant(width = 1080, height = 1920, bitrate = 1, codecs = "avc1.640028", streamUrl = "u")
        assertEquals("1920x1080 H.264 MP4", tall.dropdownLabel)
    }

    @Test
    fun parseVariantDetectsSingleFileAndMultiSegments() {
        val singlePlaylist = """
            #EXTM3U
            #EXT-X-MAP:URI="video_768-.mp4",BYTERANGE="896@0"
            #EXTINF:2.83333,
            #EXT-X-BYTERANGE:662307@896
            video_768-.mp4
            #EXTINF:2.83333,
            #EXT-X-BYTERANGE:764684@663203
            video_768-.mp4
        """.trimIndent()

        val single = HlsParser.parseVariant("https://mvod.itunes.apple.com/dir/video_768.m3u8", singlePlaylist)
        assertTrue(single is HlsMedia.SingleFile)
        assertEquals("https://mvod.itunes.apple.com/dir/video_768-.mp4", (single as HlsMedia.SingleFile).mp4Url)

        val multiPlaylist = """
            #EXTM3U
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:2.0,
            seg1.m4s
            #EXTINF:2.0,
            seg2.m4s
        """.trimIndent()

        val multi = HlsParser.parseVariant("https://cdn.example.com/hls/v.m3u8", multiPlaylist)
        assertTrue(multi is HlsMedia.Segments)
        val segs = multi as HlsMedia.Segments
        assertEquals("https://cdn.example.com/hls/init.mp4", segs.initUrl)
        assertEquals(listOf("https://cdn.example.com/hls/seg1.m4s", "https://cdn.example.com/hls/seg2.m4s"), segs.segmentUrls)
    }

    @Test
    fun switchingAspectKeepsTheNearestSizeAndTheCodec() {
        fun v(h: Int, w: Int, codecs: String) = AnimatedVariant(width = w, height = h, bitrate = 1, codecs = codecs, streamUrl = "https://x/$h-$codecs")
        val tall = listOf(v(2732, 2048, "hvc1"), v(1440, 1080, "avc1"), v(1440, 1080, "hvc1"), v(648, 486, "avc1"))
        assertEquals("1440x1080 HEVC MP4", AnimatedQualityPref.pickLike(tall, v(1080, 1080, "hvc1"))?.dropdownLabel)
        assertEquals("1440x1080 H.264 MP4", AnimatedQualityPref.pickLike(tall, v(1080, 1080, "avc1"))?.dropdownLabel)
        assertEquals("648x486 H.264 MP4", AnimatedQualityPref.pickLike(tall, v(486, 486, "hvc1"))?.dropdownLabel)
        assertEquals(null, AnimatedQualityPref.pickLike(emptyList(), v(486, 486, "hvc1")))

        val onlyTall = AnimatedArtworkResult("a", "b", null, "https://x", emptyList(), tall)
        assertTrue(onlyTall.aspectFor(preferTall = false))
        assertTrue(onlyTall.aspectFor(preferTall = true))
    }
}
