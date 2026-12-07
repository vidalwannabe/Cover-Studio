package com.vidal.coverstudio.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class StaticCoverApiTest {

    @Test
    fun cleansEditionSuffixesAndMatchesAlbum() {
        assertEquals("Back to Black", AlbumQueryUtil.cleanAlbum("Back to Black (Deluxe Edition)"))
        assertEquals("Paranoid", AlbumQueryUtil.cleanAlbum("Paranoid (2009 Remaster)"))
        assertEquals("Linkin Park", AlbumQueryUtil.mainArtist("Linkin Park feat. Jay-Z"))
    }

    @Test
    fun parsesItunesDeezerAndCoverArtArchiveResponses() {
        val itunesJson = """
            {"resultCount":1,"results":[{"wrapperType":"collection","artistName":"LINKIN PARK","collectionName":"LIVING THINGS","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/x/100x100bb.jpg"}]}
        """.trimIndent()
        val itunes = StaticCoverApi.parseItunesResponse(itunesJson, "Linkin Park", "Living Things")
        assertNotNull(itunes)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/x/3000x3000bb.jpg", itunes!!.urlFor(StaticQuality.ORIGINAL))
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/x/1000x1000bb.jpg", itunes.urlFor(StaticQuality.Q1000))

        val deezerJson = """
            {"data":[{"id":3666371,"title":"LIVING THINGS","md5_image":"0ce480e7723712dee352c68fdfef2599","cover_xl":"https://cdn-images.dzcdn.net/images/cover/0ce480e7723712dee352c68fdfef2599/1000x1000-000000-80-0-0.jpg","artist":{"name":"Linkin Park"}}]}
        """.trimIndent()
        val deezer = StaticCoverApi.parseDeezerResponse(deezerJson, "Linkin Park", "Living Things")
        assertNotNull(deezer)
        assertEquals("https://cdn-images.dzcdn.net/images/cover/0ce480e7723712dee352c68fdfef2599/1400x1400-000000-80-0-0.jpg", deezer!!.urlFor(StaticQuality.ORIGINAL))

        val caaJson = """
            {"images":[{"front":true,"image":"http://coverartarchive.org/release/abc/123.jpg","thumbnails":{"1200":"http://coverartarchive.org/release/abc/123-1200.jpg","500":"http://coverartarchive.org/release/abc/123-500.jpg"}}]}
        """.trimIndent()
        val caa = StaticCoverApi.parseCaaImages(caaJson, "Living Things", "Linkin Park", 3)
        assertNotNull(caa)
        assertEquals("https://coverartarchive.org/release/abc/123.jpg", caa!!.urlFor(StaticQuality.ORIGINAL))
        assertEquals("https://coverartarchive.org/release/abc/123-1200.jpg", caa.urlFor(StaticQuality.Q1000))
    }

    @Test
    fun parseAllKeepsEveryMatchBestFirst() {
        val itunesJson = """
            {"resultCount":3,"results":[
              {"artistName":"Linkin Park","collectionName":"Living Things (Deluxe)","artworkUrl100":"https://x/a/100x100bb.jpg"},
              {"artistName":"Linkin Park","collectionName":"Living Things","artworkUrl100":"https://x/b/100x100bb.jpg"},
              {"artistName":"Someone Else","collectionName":"Living Things","artworkUrl100":"https://x/c/100x100bb.jpg"}
            ]}
        """.trimIndent()
        val all = StaticCoverApi.parseItunesAll(itunesJson, "Linkin Park", "Living Things")
        assertEquals(2, all.size)
        assertEquals(all.first(), StaticCoverApi.parseItunesResponse(itunesJson, "Linkin Park", "Living Things"))
        assertEquals(true, all[0].matchScore >= all[1].matchScore)
    }

    @Test
    fun itunesResolvesCollabCanonicalArtistForAnimatedFallback() {
        val json = """
            {"resultCount":1,"results":[{"wrapperType":"collection","artistName":"PARTYNEXTDOOR & Drake","collectionName":"${'$'}ome ${'$'}exy ${'$'}ongs 4 U","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/x/100x100bb.jpg"}]}
        """.trimIndent()
        val cand = StaticCoverApi.parseItunesResponse(json, "PARTYNEXTDOOR", "\$ome \$exy \$ongs 4 U")
        assertNotNull(cand)
        assertEquals("PARTYNEXTDOOR & Drake", cand!!.artist)
        assertEquals("\$ome \$exy \$ongs 4 U", cand.title)
        assertEquals(true, cand.matchScore >= 2)
    }
}
