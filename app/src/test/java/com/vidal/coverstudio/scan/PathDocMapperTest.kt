package com.vidal.coverstudio.scan

import android.net.TestUri
import com.vidal.coverstudio.model.MusicFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PathDocMapperTest {

    private val extRoot = "/storage/emulated/0"
    private val docsRoot = "/storage/emulated/0/Documents"

    @Test
    fun mapsDocIdsAndFilesystemPaths() {
        assertEquals("/storage/emulated/0/Music/Rock", PathDocMapper.docIdToFsPath("primary:Music/Rock", extRoot, docsRoot))
        assertEquals("/storage/emulated/0/Documents/MyMusic", PathDocMapper.docIdToFsPath("home:MyMusic", extRoot, docsRoot))
        assertEquals("/storage/1234-5678/Music", PathDocMapper.docIdToFsPath("1234-5678:Music", extRoot, docsRoot))

        assertEquals("primary:Music/Linkin Park/Living Things", PathDocMapper.fsPathToDocId("/storage/emulated/0/Music/Linkin Park/Living Things", extRoot, docsRoot))
        assertEquals("primary:Documents/MyMusic/Album", PathDocMapper.fsPathToDocId("/storage/emulated/0/Documents/MyMusic/Album", extRoot, docsRoot, preferHome = false))
        assertEquals("home:MyMusic/Album", PathDocMapper.fsPathToDocId("/storage/emulated/0/Documents/MyMusic/Album", extRoot, docsRoot, preferHome = true))
        assertEquals("1234-5678:Albums/Test", PathDocMapper.fsPathToDocId("/storage/1234-5678/Albums/Test", extRoot, docsRoot))
    }

    @Test
    fun matchesFolderWithBoundariesAndSkipsHidden() {
        val tree = TestUri("content://test/tree")
        val prefixes = PathDocMapper.buildPrefixes(
            listOf(
                MusicFolder(tree, "primary:Music"),
                MusicFolder(tree, "primary:Music/Special"),
            ),
            extRoot,
            docsRoot,
        )

        val exact = PathDocMapper.matchFolder("/storage/emulated/0/Music/Special/Album", prefixes)
        assertNotNull(exact)
        assertEquals("primary:Music/Special", exact!!.folder.docId)
        assertEquals("Special  ·  Album", PathDocMapper.folderLabel("/storage/emulated/0/Music/Special/Album", exact))

        val normal = PathDocMapper.matchFolder("/storage/emulated/0/music/Artist/Album", prefixes)
        assertNotNull(normal)
        assertEquals("primary:Music", normal!!.folder.docId)
        assertEquals("Artist  ·  Album", PathDocMapper.folderLabel("/storage/emulated/0/music/Artist/Album", normal))

        // Boundary check: Music2 must not match Music
        assertNull(PathDocMapper.matchFolder("/storage/emulated/0/Music2/Artist/Album", prefixes))
        // Hidden skipped
        assertNull(PathDocMapper.matchFolder("/storage/emulated/0/Music/.hidden/Album", prefixes))
    }
}
