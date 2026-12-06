package com.vidal.coverstudio.model

import android.net.TestUri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumLibraryTest {

    @Test
    fun countsFiltersPerAlbumAndBuildsTree() {
        val uri = TestUri("content://test/tree")
        val tracks = listOf(
            Track(uri, "d1", "t1", "01.flac", "Artist A  ·  Album One", staticCoverId = "c1", staticCoverName = "cover.jpg", trackCount = 12),
            Track(uri, "d2", "t3", "01.flac", "Artist B  ·  Album Two", animatedCoverId = "a1", animatedCoverName = "cover.mp4", trackCount = 5),
            Track(uri, "d3", "t4", "01.flac", "Artist C  ·  Album Three", trackCount = 8),
        )
        val lib = AlbumLibrary()
        val (tree, counts) = lib.buildTreeAndCounts(tracks, Filter.FIXED)
        assertEquals(3, tree.size)
        // Filter.FIXED order: ALL, WITH_COVER, MISSING, ANIMATED, STATIC, MP4, WEBP
        assertEquals(3, counts[0]) // All = 3 albums
        assertEquals(2, counts[1]) // Any cover = 2 albums
        assertEquals(1, counts[2]) // Missing = 1 album
        assertEquals(1, counts[3]) // Animated = 1 album
        assertEquals(1, counts[4]) // Static = 1 album
        assertEquals(1, counts[5]) // MP4 = 1 album
        assertEquals(0, counts[6]) // WebP = 0 albums

        lib.setSort(Sort.TRACKS, asc = false)
        val byTracks = lib.buildTree(tracks)
        assertEquals("Album One", byTracks[0].row.tracks.first().albumName)
        assertEquals("Album Three", byTracks[1].row.tracks.first().albumName)
        assertEquals("Album Two", byTracks[2].row.tracks.first().albumName)
    }

    @Test
    fun chipsStackAndCountsFollowSelection() {
        val uri = TestUri("content://test/tree")
        val both = Track(uri, "d1", "t1", "01.flac", "A  ·  Both", staticCoverId = "c1", staticCoverName = "cover.jpg",
            animatedCoverId = "a1", animatedCoverName = "cover.mp4")
        val anim = Track(uri, "d2", "t2", "01.flac", "B  ·  Anim", animatedCoverId = "a2", animatedCoverName = "cover.webp")
        val stat = Track(uri, "d3", "t3", "01.flac", "C  ·  Static", staticCoverId = "c3", staticCoverName = "cover.jpg")
        val tracks = listOf(both, anim, stat)
        val lib = AlbumLibrary()

        lib.setFilters(Filter.ALL, listOf(Filter.ANIMATED, Filter.STATIC))
        val shown = AlbumLibrary.visibleAlbums(lib.buildTree(tracks))
        assertEquals(listOf("Both"), shown.map { it.albumName })

        // With Animated selected, Static counts the albums that have both
        lib.setFilters(Filter.ALL, listOf(Filter.ANIMATED))
        val counts = lib.counts(tracks, Filter.FIXED)
        assertEquals(3, counts[0]) // All keeps the library total
        assertEquals(2, counts[3]) // Animated = current result
        assertEquals(1, counts[4]) // Static on top of Animated
        assertEquals(1, counts[5]) // MP4 on top of Animated
        assertEquals(1, counts[6]) // WebP on top of Animated

        lib.setFilters(Filter.ALL, listOf(Filter.MP4, Filter.WEBP))
        assertEquals(0, AlbumLibrary.visibleAlbums(lib.buildTree(tracks)).size)

        // None of: albums with neither chip; counts show what's left if a chip is excluded too
        val none = Track(uri, "d4", "t4", "01.flac", "D  ·  None")
        val all = tracks + none
        lib.setFilters(Filter.ALL, listOf(Filter.ANIMATED))
        assertTrue(lib.setNoneOf(true))
        assertEquals(listOf("None", "Static"), AlbumLibrary.visibleAlbums(lib.buildTree(all)).map { it.albumName }.sorted())
        val noneCounts = lib.counts(all, Filter.FIXED)
        assertEquals(4, noneCounts[0]) // All keeps the library total
        assertEquals(2, noneCounts[3]) // Animated = current result
        assertEquals(1, noneCounts[4]) // excluding Static too leaves only "None"

        // Clearing the chips goes back to All of
        lib.setFilters(Filter.ALL, emptyList())
        assertEquals(false, lib.noneOf)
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
}
