package com.vidal.coverstudio.scan

import com.vidal.coverstudio.util.AppPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoverMetadataTest {

    @Test
    fun formatAnimatedPillMatchesExpectedFormat() {
        assertEquals(
            "2216x1662 HEVC MP4",
            CoverMetadata.formatAnimatedPill("cover.mp4", width = 1662, height = 2216, codec = "HEVC"),
        )
        assertEquals(
            "2160x2160 H.264 MP4",
            CoverMetadata.formatAnimatedPill("cover.mp4", width = 2160, height = 2160, codec = "H.264"),
        )
        assertEquals(
            "1080x1080 WEBP",
            CoverMetadata.formatAnimatedPill("cover.webp", width = 1080, height = 1080, codec = null),
        )
        assertEquals(
            "MP4",
            CoverMetadata.formatAnimatedPill("cover.mp4", width = 0, height = 0, codec = null),
        )
        assertEquals(
            "HEVC MP4",
            CoverMetadata.formatAnimatedPill("cover.mp4", width = 0, height = 0, codec = "HEVC"),
        )
    }

    @Test
    fun formatStaticPillMatchesExpectedFormat() {
        assertEquals(
            "3000x3000 PNG",
            CoverMetadata.formatStaticPill("cover.png", width = 3000, height = 3000),
        )
        assertEquals(
            "1400x1400 JPG",
            CoverMetadata.formatStaticPill("folder.jpeg", width = 1400, height = 1400),
        )
        assertEquals(
            "PNG",
            CoverMetadata.formatStaticPill("cover.png", width = 0, height = 0),
        )
    }

    @Test
    fun codecFromMimeMapsKnownCodecs() {
        assertEquals("HEVC", CoverMetadata.codecFromMime("video/hevc"))
        assertEquals("H.264", CoverMetadata.codecFromMime("video/avc"))
        assertEquals("AV1", CoverMetadata.codecFromMime("video/av01"))
        assertEquals("VP9", CoverMetadata.codecFromMime("video/x-vnd.on2.vp9"))
        assertEquals("MPEG-4", CoverMetadata.codecFromMime("video/mp4v-es"))
        assertNull(CoverMetadata.codecFromMime("audio/aac"))
        assertNull(CoverMetadata.codecFromMime(null))
    }

    @Test
    fun sanitizeCoverNameHandlesBlankInvalidAndExtensions() {
        assertEquals("cover", AppPrefs.sanitizeCoverName(null))
        assertEquals("cover", AppPrefs.sanitizeCoverName(""))
        assertEquals("cover", AppPrefs.sanitizeCoverName("   "))
        assertEquals("cover", AppPrefs.sanitizeCoverName(".."))
        assertEquals("cover", AppPrefs.sanitizeCoverName("///"))
        assertEquals("album_art", AppPrefs.sanitizeCoverName("  album_art.png "))
        assertEquals("motion", AppPrefs.sanitizeCoverName("motion.MP4"))
        assertEquals("front", AppPrefs.sanitizeCoverName("front/\\:*?\"<>|"))
    }

    @Test
    fun customCoverNamesPrependToDefaultLists() {
        val staticNames = CoverFiles.staticCoverNames("artwork")
        assertEquals(listOf("artwork.jpg", "artwork.jpeg", "artwork.png", "artwork.webp"), staticNames.take(4))
        assertEquals(CoverFiles.STATIC_COVER_NAMES, staticNames.drop(4))

        val animNames = CoverFiles.animatedCoverNames("motion")
        assertEquals(listOf("motion.mp4", "motion.webp"), animNames.take(2))
        assertEquals(CoverFiles.ANIMATED_COVER_NAMES, animNames.drop(2))

        assertEquals(CoverFiles.STATIC_COVER_NAMES, CoverFiles.staticCoverNames("cover"))
        assertEquals(CoverFiles.ANIMATED_COVER_NAMES, CoverFiles.animatedCoverNames("cover"))
    }
}
