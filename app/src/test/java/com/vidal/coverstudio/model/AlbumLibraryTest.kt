package com.vidal.coverstudio.model

import android.net.TestUri
import com.vidal.coverstudio.cover.AnimatedAvailability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
            val (tree, counts) = lib.buildTreeAndCounts(tracks, Filter.PARENTS)
            assertEquals(4, tree.size)
            // Filter.PARENTS order: BOTH, ANIMATED, ANIMATED_AVAILABLE, STATIC
            assertEquals(3, counts.parentCounts[0]) // Both (any cover) = 3
            assertEquals(2, counts.parentCounts[1]) // Animated = 2 (both + animOnly)
            assertEquals(1, counts.parentCounts[2]) // Animated available = 1 (staticAvail)
            assertEquals(2, counts.parentCounts[3]) // Static = 2 (both + staticAvail)
            assertTrue(counts.formatChips.isEmpty())

            lib.setSort(Sort.MODIFIED, asc = false)
            val byModified = lib.buildTree(tracks)
            assertEquals("Album Two", byModified[0].row.tracks.first().albumName)
            assertEquals("Album Three", byModified[1].row.tracks.first().albumName)
            assertEquals("Album Four", byModified[2].row.tracks.first().albumName)
            assertEquals("Album One", byModified[3].row.tracks.first().albumName)
        } finally {
            AnimatedAvailability.clear()
        }
    }

    @Test
    fun formatSubChipsFollowSelectedParentAndNormalizeExtensions() {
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

            // Animated parent shows only animated formats (MP4, WEBP)
            assertTrue(lib.setParentFilter(Filter.ANIMATED))
            var counts = lib.counts(tracks)
            assertEquals(listOf("mp4" to 1, "webp" to 1), counts.formatChips.map { it.key to it.count })
            assertEquals(listOf("MP4", "WEBP"), counts.formatChips.map { it.label })
            assertEquals(listOf("Anim Webp", "Both Mp4 Jpeg"), AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName })

            assertTrue(lib.setFormatFilter("webp"))
            assertEquals(listOf("Anim Webp"), AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName })

            // Static parent shows only static formats (JPG includes .jpeg and .jpg, plus PNG)
            assertTrue(lib.setParentFilter(Filter.STATIC))
            assertNull(lib.formatFilter)
            counts = lib.counts(tracks)
            assertEquals(listOf("jpg" to 2, "png" to 1), counts.formatChips.map { it.key to it.count })
            assertTrue(lib.setFormatFilter("jpg"))
            assertEquals(listOf("Avail Jpg", "Both Mp4 Jpeg"), AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName })

            // Both parent shows all cover formats (animated + static) across albums with any cover
            assertTrue(lib.setParentFilter(Filter.BOTH))
            counts = lib.counts(tracks)
            assertEquals(listOf("mp4" to 1, "webp" to 1, "jpg" to 2, "png" to 1), counts.formatChips.map { it.key to it.count })

            // Animated available parent shows static formats of available albums
            assertTrue(lib.setParentFilter(Filter.ANIMATED_AVAILABLE))
            counts = lib.counts(tracks)
            assertEquals(listOf("jpg" to 1), counts.formatChips.map { it.key to it.count })

            // Query updates both parent and format counts
            assertTrue(lib.setParentFilter(Filter.STATIC))
            assertTrue(lib.updateQuery("avail"))
            counts = lib.counts(tracks)
            assertEquals(1, counts.parentCounts[0]) // Both
            assertEquals(1, counts.parentCounts[2]) // Animated available
            assertEquals(1, counts.parentCounts[3]) // Static
            assertEquals(listOf("jpg" to 1), counts.formatChips.map { it.key to it.count })

            // Clearing parent clears format filter
            assertTrue(lib.setParentFilter(null))
            assertNull(lib.formatFilter)
            assertFalse(lib.inverted)

            // Invert on Static returns albums without static covers and inverted format counts
            assertTrue(lib.updateQuery(""))
            assertTrue(lib.setParentFilter(Filter.STATIC))
            assertTrue(lib.setInverted(true))
            assertEquals(
                listOf("Anim Webp", "None"),
                AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName },
            )
            counts = lib.counts(tracks)
            assertEquals(listOf("jpg" to 3, "png" to 4), counts.formatChips.map { it.key to it.count })

            // Invert with format filter (Animated + mp4 inverted) keeps every album except Both Mp4 Jpeg
            assertTrue(lib.setParentFilter(Filter.ANIMATED))
            assertFalse(lib.inverted)
            assertTrue(lib.setFormatFilter("mp4"))
            assertTrue(lib.setInverted(true))
            assertEquals(
                listOf("Anim Webp", "Avail Jpg", "None", "Static Png"),
                AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName },
            )

            // Invert on Both (any cover) keeps only albums with no cover
            assertTrue(lib.setParentFilter(Filter.BOTH))
            assertTrue(lib.setInverted(true))
            assertEquals(
                listOf("None"),
                AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).map { it.albumName },
            )

            // Clearing parent resets inverted
            assertTrue(lib.setParentFilter(null))
            assertFalse(lib.inverted)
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
}
