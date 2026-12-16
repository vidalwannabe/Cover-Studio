package com.vidal.coverstudio.model

import android.net.TestUri
import com.vidal.coverstudio.cover.AnimatedAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumLibraryTest {

    @Test
    fun countsParentChipsAndBuildsTree() {
        val uri = TestUri("content://test/tree")
        val both = Track(
            uri, "d1", "t1", "01.flac", "Artist A  ·  Album One",
            staticCoverId = "c1", staticCoverName = "cover.jpg",
            animatedCoverId = "a1", animatedCoverName = "cover.mp4",
            mtime = 100L, trackCount = 12,
        )
        val animOnly = Track(
            uri, "d2", "t3", "01.flac", "Artist B  ·  Album Two",
            animatedCoverId = "a2", animatedCoverName = "cover.webp",
            mtime = 300L, trackCount = 5,
        )
        val staticAvail = Track(
            uri, "d3", "t4", "01.flac", "Artist C  ·  Album Three",
            staticCoverId = "c3", staticCoverName = "cover.png",
            mtime = 200L, trackCount = 8,
        )
        val noCover = Track(
            uri, "d4", "t5", "01.flac", "Artist D  ·  Album Four",
            mtime = 150L, trackCount = 4,
        )
        val tracks = listOf(both, animOnly, staticAvail, noCover)
        AnimatedAvailability.markAvailable(AlbumLibrary.allAlbums(listOf(staticAvail)).first())

        try {
            val lib = AlbumLibrary()
            assertEquals(Filter.ALL, lib.parentFilter)
            assertEquals(Sort.MODIFIED, lib.sort)
            assertFalse(lib.ascending)
            assertEquals(Sort.MODIFIED, Sort.of(null))
            assertFalse(Sort.MODIFIED.natural)

            val (tree, counts) = lib.buildTreeAndCounts(tracks, Filter.PARENTS)
            assertEquals(4, tree.size)
            assertFalse(lib.narrowed)
            // Default sort is Date modified descending
            assertEquals("Album Two", tree[0].row.tracks.first().albumName)
            assertEquals("Album Three", tree[1].row.tracks.first().albumName)
            assertEquals("Album Four", tree[2].row.tracks.first().albumName)
            assertEquals("Album One", tree[3].row.tracks.first().albumName)

            // Filter.PARENTS order: ALL, ANIMATED_AVAILABLE, ANIMATED, STATIC, BOTH, ANIMATED_NOT_FOUND
            assertEquals(6, counts.parentCounts.size)
            assertEquals(4, counts.parentCounts[0]) // All = 4
            assertEquals(1, counts.parentCounts[1]) // Available = 1 (staticAvail)
            assertEquals(2, counts.parentCounts[2]) // Animated = 2 (both, animOnly)
            assertEquals(2, counts.parentCounts[3]) // Static = 2 (both, staticAvail)
            assertEquals(1, counts.parentCounts[4]) // Both = 1 (both)
            assertEquals(0, counts.parentCounts[5]) // Animation not found = 0
            assertEquals(listOf("mp4", "webp", "png", "jpg"), counts.formatChips.map { it.key })

            lib.setSort(Sort.ALBUM, asc = true)
            val byAlbum = lib.buildTree(tracks)
            assertEquals("Album Four", byAlbum[0].row.tracks.first().albumName)
            assertEquals("Album One", byAlbum[1].row.tracks.first().albumName)
            assertEquals("Album Three", byAlbum[2].row.tracks.first().albumName)
            assertEquals("Album Two", byAlbum[3].row.tracks.first().albumName)
        } finally {
            AnimatedAvailability.clear()
        }
    }

    @Test
    fun formatChipsStackAsIntersectionAndNormalizeExtensions() {
        val uri = TestUri("content://test/tree")
        val bothMp4Jpeg = Track(
            uri, "d1", "t1", "01.flac", "A  ·  Both Mp4 Jpeg",
            staticCoverId = "c1", staticCoverName = "cover.jpeg",
            animatedCoverId = "a1", animatedCoverName = "cover.mp4",
        )
        val animWebp = Track(
            uri, "d2", "t2", "01.flac", "B  ·  Anim Webp",
            animatedCoverId = "a2", animatedCoverName = "cover.webp",
        )
        val staticPng = Track(
            uri, "d3", "t3", "01.flac", "C  ·  Static Png",
            staticCoverId = "c3", staticCoverName = "cover.png",
        )
        val availJpg = Track(
            uri, "d4", "t4", "01.flac", "D  ·  Avail Jpg",
            staticCoverId = "c4", staticCoverName = "cover.jpg",
        )
        val none = Track(uri, "d5", "t5", "01.flac", "E  ·  None")
        val tracks = listOf(bothMp4Jpeg, animWebp, staticPng, availJpg, none)
        AnimatedAvailability.markAvailable(AlbumLibrary.allAlbums(listOf(availJpg)).first())

        try {
            val lib = AlbumLibrary()
            lib.setSort(Sort.ALBUM, asc = true)
            fun shown() = AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName }

            // Format chips cover the whole library, animated and static (JPG includes .jpeg)
            var counts = lib.counts(tracks)
            assertEquals(listOf("mp4" to 1, "webp" to 1, "png" to 1, "jpg" to 2), counts.formatChips.map { it.key to it.count })
            assertEquals(listOf("MP4", "WEBP", "PNG", "JPG"), counts.formatChips.map { it.label })
            assertEquals(5, shown().size)

            // One format chip
            assertTrue(lib.toggleFormatFilter("png"))
            assertEquals(listOf("png"), lib.formatFilters)
            assertTrue(lib.narrowed)
            assertEquals(listOf("Static Png"), shown())

            // Stacked format chips narrow together (AND); other chips count only albums that also match
            assertTrue(lib.toggleFormatFilter("png"))
            assertTrue(lib.toggleFormatFilter("jpg"))
            assertEquals(listOf("jpg"), lib.formatFilters)
            assertEquals(listOf("Avail Jpg", "Both Mp4 Jpeg"), shown())
            counts = lib.counts(tracks)
            assertEquals(listOf("mp4" to 1, "webp" to 0, "png" to 0, "jpg" to 2), counts.formatChips.map { it.key to it.count })
            assertTrue(lib.toggleFormatFilter("mp4"))
            assertEquals(listOf("jpg", "mp4"), lib.formatFilters)
            assertEquals(listOf("Both Mp4 Jpeg"), shown())
            assertTrue(lib.toggleFormatFilter("webp"))
            assertTrue(shown().isEmpty())

            // Tapping a chosen chip removes it
            assertTrue(lib.toggleFormatFilter("webp"))
            assertTrue(lib.toggleFormatFilter("mp4"))
            assertEquals(listOf("jpg"), lib.formatFilters)
            assertEquals(listOf("Avail Jpg", "Both Mp4 Jpeg"), shown())

            // Picking a parent clears the format chips
            assertTrue(lib.setParentFilter(Filter.ANIMATED_AVAILABLE))
            assertTrue(lib.formatFilters.isEmpty())
            assertEquals(listOf("Avail Jpg"), shown())

            // A format chip sends the parent back to All
            assertTrue(lib.toggleFormatFilter("mp4"))
            assertEquals(Filter.ALL, lib.parentFilter)
            assertEquals(listOf("Both Mp4 Jpeg"), shown())

            // Query updates parent and format counts; chosen chips stay listed with 0
            assertTrue(lib.updateQuery("avail"))
            counts = lib.counts(tracks)
            assertEquals(1, counts.parentCounts[0]) // All
            assertEquals(1, counts.parentCounts[1]) // Available
            assertEquals(listOf("mp4" to 0, "jpg" to 0), counts.formatChips.map { it.key to it.count })

            // Clearing parent clears format chips
            assertTrue(lib.setParentFilter(null))
            assertTrue(lib.formatFilters.isEmpty())
            assertFalse(lib.setParentFilter(null))
        } finally {
            AnimatedAvailability.clear()
        }
    }

    @Test
    fun formatChipsStackOnAnimatedStaticAndNotFound() {
        val uri = TestUri("content://test/tree")
        val bothMp4Jpg = Track(
            uri, "d1", "t1", "01.flac", "A  ·  Both Mp4 Jpg",
            staticCoverId = "c1", staticCoverName = "cover.jpg",
            animatedCoverId = "a1", animatedCoverName = "cover.mp4",
        )
        val animWebp = Track(
            uri, "d2", "t2", "01.flac", "B  ·  Anim Webp",
            animatedCoverId = "a2", animatedCoverName = "cover.webp",
        )
        val staticPng = Track(
            uri, "d3", "t3", "01.flac", "C  ·  Static Png",
            staticCoverId = "c3", staticCoverName = "cover.png",
        )
        val availJpg = Track(
            uri, "d4", "t4", "01.flac", "D  ·  Avail Jpg",
            staticCoverId = "c4", staticCoverName = "cover.jpg",
        )
        val tracks = listOf(bothMp4Jpg, animWebp, staticPng, availJpg)
        AnimatedAvailability.markAvailable(AlbumLibrary.allAlbums(listOf(availJpg)).first())
        AnimatedAvailability.markMissing(AlbumLibrary.allAlbums(listOf(staticPng)).first())

        try {
            val lib = AlbumLibrary()
            lib.setSort(Sort.ALBUM, asc = true)
            fun shown() = AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName }

            // With Static picked, format chips count only albums with a static cover
            assertTrue(lib.setParentFilter(Filter.STATIC))
            assertEquals(listOf("Avail Jpg", "Both Mp4 Jpg", "Static Png"), shown())
            var counts = lib.counts(tracks)
            assertEquals(listOf("mp4" to 1, "webp" to 0, "png" to 1, "jpg" to 2), counts.formatChips.map { it.key to it.count })

            // A format chip stacks on Static, which stays picked
            assertTrue(lib.toggleFormatFilter("jpg"))
            assertEquals(Filter.STATIC, lib.parentFilter)
            assertEquals(listOf("Avail Jpg", "Both Mp4 Jpg"), shown())
            counts = lib.counts(tracks)
            assertEquals(1, counts.parentCounts[2]) // Animated with JPG: Both Mp4 Jpg
            assertEquals(2, counts.parentCounts[3]) // Static with JPG
            assertEquals(0, counts.parentCounts[5]) // Animation not found with JPG

            // Switching to another stackable parent keeps the format chips
            assertTrue(lib.setParentFilter(Filter.ANIMATED))
            assertEquals(listOf("jpg"), lib.formatFilters)
            assertEquals(listOf("Both Mp4 Jpg"), shown())

            // Turning it off keeps them too
            assertTrue(lib.setParentFilter(Filter.ALL, keepFormats = true))
            assertEquals(listOf("jpg"), lib.formatFilters)
            assertEquals(listOf("Avail Jpg", "Both Mp4 Jpg"), shown())

            // A parent that doesn't stack clears them
            assertTrue(lib.setParentFilter(Filter.ANIMATED_AVAILABLE))
            assertTrue(lib.formatFilters.isEmpty())
            assertTrue(lib.setParentFilter(Filter.ANIMATED_NOT_FOUND))
            assertEquals(listOf("Static Png"), shown())
            assertTrue(lib.toggleFormatFilter("png"))
            assertEquals(Filter.ANIMATED_NOT_FOUND, lib.parentFilter)
            assertEquals(listOf("Static Png"), shown())
        } finally {
            AnimatedAvailability.clear()
        }
    }

    @Test
    fun groupsByArtistAndSearchFiltersVisibleAlbums() {
        val uri = TestUri("content://test/tree")
        val t1 = Track(uri, "d1", "t1", "01.flac", "Folder1", trackCount = 10).apply {
            setMedia(Track.Media(1L, "Track 1", "Linkin Park", "Linkin Park", "Living Things", 1, 200_000L))
        }
        val t2 = Track(uri, "d2", "t2", "01.flac", "Folder2", trackCount = 12).apply {
            setMedia(Track.Media(2L, "Track 1", "Linkin Park", "Linkin Park", "Meteora", 1, 200_000L))
        }
        val t3 = Track(uri, "d3", "t3", "01.flac", "Folder3", trackCount = 9).apply {
            setMedia(Track.Media(3L, "Track 1", "Coldplay", "Coldplay", "Parachutes", 1, 200_000L))
        }

        val lib = AlbumLibrary()
        lib.updateGroupByArtist(true)
        val artistTree = lib.buildTree(listOf(t1, t2, t3))
        assertEquals(2, artistTree.size)
        assertTrue(artistTree.all { it.row.artist })

        val visible = AlbumLibrary.visibleAlbums(artistTree)
        assertEquals(3, visible.size)

        lib.updateQuery("meteora")
        val searched = AlbumLibrary.visibleAlbums(lib.buildTree(listOf(t1, t2, t3)))
        assertEquals(1, searched.size)
        assertEquals("Meteora", searched.first().albumName)
    }

    @Test
    fun sortedAlbumsFollowActiveSortAndGrouping() {
        val uri = TestUri("content://test/tree")
        val a = Track(uri, "d1", "t1", "01.flac", "Zed  ·  Alpha", mtime = 200L)
        val b = Track(uri, "d2", "t2", "01.flac", "Amy  ·  Gamma", mtime = 100L)
        val c = Track(uri, "d3", "t3", "01.flac", "Amy  ·  Beta", mtime = 300L)
        val all = listOf(a, b, c)

        assertEquals(
            listOf("Alpha", "Beta", "Gamma"),
            AlbumLibrary.allAlbumsSorted(all, Sort.ALBUM, ascending = true).map { it.albumName },
        )
        assertEquals(
            listOf("Gamma", "Beta", "Alpha"),
            AlbumLibrary.allAlbumsSorted(all, Sort.ALBUM, ascending = false).map { it.albumName },
        )
        assertEquals(
            listOf("Beta", "Gamma", "Alpha"),
            AlbumLibrary.allAlbumsSorted(all, Sort.ARTIST, ascending = true).map { it.albumName },
        )
        assertEquals(
            listOf("Beta", "Alpha", "Gamma"),
            AlbumLibrary.allAlbumsSorted(all, Sort.MODIFIED, ascending = false).map { it.albumName },
        )
        // Filtered subset preserves sort order
        val lib = AlbumLibrary().apply {
            setSort(Sort.MODIFIED, asc = true)
        }
        assertEquals(
            listOf("Gamma", "Beta"),
            lib.sortedAlbums(all, keys = setOf(b.albumKey, c.albumKey)).map { it.albumName },
        )
        // Grouped by artist sorts artists and albums inside each artist
        assertEquals(
            listOf("Beta", "Gamma", "Alpha"),
            AlbumLibrary.allAlbumsSorted(all, Sort.ALBUM, ascending = true, groupByArtist = true).map { it.albumName },
        )
    }

    @Test
    fun missingChipInvertsAnimatedStaticAndBoth() {
        val uri = TestUri("content://test/tree")
        val both = Track(
            uri, "d1", "t1", "01.flac", "Artist A  ·  Album One",
            staticCoverId = "c1", staticCoverName = "cover.jpg",
            animatedCoverId = "a1", animatedCoverName = "cover.mp4",
        )
        val animOnly = Track(
            uri, "d2", "t2", "01.flac", "Artist B  ·  Album Two",
            animatedCoverId = "a2", animatedCoverName = "cover.mp4",
        )
        val staticOnly = Track(
            uri, "d3", "t3", "01.flac", "Artist C  ·  Album Three",
            staticCoverId = "c3", staticCoverName = "cover.jpg",
        )
        val noCover = Track(uri, "d4", "t4", "01.flac", "Artist D  ·  Album Four")
        val tracks = listOf(both, animOnly, staticOnly, noCover)

        val lib = AlbumLibrary()
        lib.setSort(Sort.ALBUM, asc = true)
        fun shown() = AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName }

        // All has no Missing chip
        assertFalse(lib.setMissing(true))

        assertTrue(lib.setParentFilter(Filter.BOTH))
        assertEquals(listOf("Album One"), shown())
        assertEquals(1, lib.counts(tracks).missingCount)
        // Both + Missing: albums with no cover at all
        assertTrue(lib.setMissing(true))
        assertEquals(listOf("Album Four"), shown())

        // A new parent starts without Missing
        assertTrue(lib.setParentFilter(Filter.STATIC))
        assertFalse(lib.missing)
        assertEquals(2, lib.counts(tracks).missingCount)
        assertTrue(lib.setMissing(true))
        assertEquals(listOf("Album Four", "Album Two"), shown())

        // Format chips stay and stack on Missing: no static cover, but an MP4
        assertTrue(lib.toggleFormatFilter("mp4"))
        assertTrue(lib.missing)
        assertEquals(listOf("Album Two"), shown())
        assertEquals(1, lib.counts(tracks).missingCount)

        assertTrue(lib.setParentFilter(Filter.ANIMATED, keepFormats = false))
        assertTrue(lib.setMissing(true))
        assertEquals(listOf("Album Four", "Album Three"), shown())
    }

    @Test
    fun codecChipsAndQualitySort() {
        val uri = TestUri("content://test/tree")
        fun anim(dir: String, name: String, codec: String?, h: Int, w: Int) = Track(
            uri, dir, "t$dir", "01.flac", "Artist  ·  $name",
            animatedCoverId = "a$dir", animatedCoverName = "cover.mp4",
            animatedCoverWidth = w, animatedCoverHeight = h, animatedCoverCodec = codec,
            mtime = 1L, trackCount = 1,
        )
        fun still(dir: String, name: String, file: String, px: Int) = Track(
            uri, dir, "t$dir", "01.flac", "Artist  ·  $name",
            staticCoverId = "c$dir", staticCoverName = file,
            staticCoverWidth = px, staticCoverHeight = px,
            mtime = 1L, trackCount = 1,
        )
        val tracks = listOf(
            still("d1", "Jpg 3000", "cover.jpg", 3000),
            anim("d2", "Hevc 1440", "HEVC", 1440, 1080),
            anim("d3", "Avc 1440", "H.264", 1440, 1080),
            still("d4", "Png 3000", "cover.png", 3000),
            anim("d5", "Hevc 2732", "HEVC", 2732, 2048),
            Track(uri, "d6", "t6", "01.flac", "Artist  ·  None", mtime = 1L, trackCount = 1),
        )
        val lib = AlbumLibrary()
        val (_, counts) = lib.buildTreeAndCounts(tracks, Filter.PARENTS)
        assertEquals(listOf("HEVC" to 2, "H.264" to 1, "PNG" to 1, "JPG" to 1), counts.formatChips.map { it.label to it.count })

        assertTrue(lib.toggleFormatFilter("hevc"))
        assertEquals(listOf("Hevc 2732", "Hevc 1440").sorted(), lib.buildTree(tracks).map { it.row.tracks.first().albumName }.sorted())
        assertTrue(lib.toggleFormatFilter("hevc"))

        assertFalse(Sort.QUALITY.natural)
        lib.setSort(Sort.QUALITY, asc = false)
        assertEquals(
            listOf("Hevc 2732", "Hevc 1440", "Avc 1440", "Png 3000", "Jpg 3000", "None"),
            lib.buildTree(tracks).map { it.row.tracks.first().albumName },
        )
    }
}
