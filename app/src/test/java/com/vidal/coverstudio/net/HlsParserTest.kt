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
            listOf("2160x2160 HEVC", "1080x1080 H.264", "1080x1080 HEVC", "768x768 H.264", "768x768 HEVC"),
            variants.map { it.dropdownLabel },
        )
        assertEquals("2160p (4K)", variants[0].qualityLabel)
        // Same resolution and codec keeps only the highest bitrate
        assertEquals("https://example.com/768_avc.m3u8", variants[3].streamUrl)

        // Automatic pick prefers H.264 at the target height, and falls back to HEVC when that's all there is
        assertEquals("1080x1080 H.264", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1080)?.dropdownLabel)
        assertEquals("768x768 H.264", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q768)?.dropdownLabel)
        assertEquals("2160x2160 HEVC", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.BEST)?.dropdownLabel)
        // Codec-specific defaults from Settings
        assertEquals(AnimatedQualityPref.Q2160_HEVC, AnimatedQualityPref.of(null))
        assertEquals("1080x1080 HEVC", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q1080_HEVC)?.dropdownLabel)
        assertEquals("2160x2160 HEVC", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q2160_HEVC)?.dropdownLabel)
        // No HEVC at 486: nearest height (768) in the requested codec
        assertEquals("768x768 HEVC", AnimatedQualityPref.pickVariant(variants, AnimatedQualityPref.Q486_HEVC)?.dropdownLabel)
    }

    @Test
    fun dropdownLabelPutsHeightFirst() {
        val tall = AnimatedVariant(width = 1080, height = 1920, bitrate = 1, codecs = "avc1.640028", streamUrl = "u")
        assertEquals("1920x1080 H.264", tall.dropdownLabel)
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
}
