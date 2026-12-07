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

    @Test
    fun cleansAnniversaryAndColonEditionSuffixesWithoutTouchingLpVsLp2() {
        assertEquals("The Marshall Mathers LP", AlbumQueryUtil.cleanAlbum("The Marshall Mathers LP (25th Anniversary)"))
        assertEquals(
            "The Death of Slim Shady (Coup De Grâce)",
            AlbumQueryUtil.cleanAlbum("The Death of Slim Shady (Coup De Grâce): Expanded Mourner’s Edition"),
        )
        assertEquals("Curtain Call: The Hits", AlbumQueryUtil.cleanAlbum("Curtain Call: The Hits"))
        assertEquals(
            1,
            AlbumQueryUtil.albumMatchScore("The Marshall Mathers LP2 (Expanded Edition)", "The Marshall Mathers LP"),
        )
    }

    @Test
    fun parsesItunesAlbumRefsAndArtistCollections() {
        val searchJson = """
            {"resultCount":3,"results":[
              {"wrapperType":"track","collectionId":999,"artistId":111051,"artistName":"Eminem","collectionName":"The Marshall Mathers LP2"},
              {"wrapperType":"collection","collectionId":1440862900,"artistId":111051,"artistName":"Eminem","collectionName":"The Marshall Mathers LP2 (Deluxe)","collectionViewUrl":"https://music.apple.com/us/album/the-marshall-mathers-lp2-deluxe/1440862900?uo=4","collectionExplicitness":"cleaned"},
              {"wrapperType":"collection","collectionId":1440906504,"artistId":111051,"artistName":"Eminem","collectionName":"The Marshall Mathers LP","collectionViewUrl":"https://music.apple.com/us/album/the-marshall-mathers-lp/1440906504?uo=4","collectionExplicitness":"cleaned"}
            ]}
        """.trimIndent()
        val refs = StaticCoverApi.parseItunesAlbumRefs(searchJson, "Eminem", "The Marshall Mathers LP2")
        assertEquals(1, refs.size)
        assertEquals(1440862900L, refs[0].collectionId)
        assertEquals(111051L, refs[0].artistId)
        assertEquals("https://music.apple.com/us/album/the-marshall-mathers-lp2-deluxe/1440862900", refs[0].viewUrl)
        assertEquals(true, refs[0].isCleaned)

        val lookupJson = """
            {"resultCount":3,"results":[
              {"wrapperType":"artist","artistId":111051,"artistName":"Eminem"},
              {"wrapperType":"collection","collectionId":1711706285,"artistId":111051,"artistName":"Eminem","collectionName":"The Marshall Mathers LP2 (Expanded Edition)","collectionViewUrl":"https://music.apple.com/us/album/the-marshall-mathers-lp2-expanded-edition/1711706285?uo=4","collectionExplicitness":"explicit"},
              {"wrapperType":"collection","collectionId":1440858761,"artistId":111051,"artistName":"Eminem","collectionName":"The Marshall Mathers LP2","collectionViewUrl":"https://music.apple.com/us/album/the-marshall-mathers-lp2/1440858761?uo=4","collectionExplicitness":"cleaned"}
            ]}
        """.trimIndent()
        val collections = StaticCoverApi.parseArtistCollections(lookupJson)
        assertEquals(2, collections.size)
        assertEquals(false, collections[0].isCleaned)
        assertEquals(true, collections[1].isCleaned)
    }

    @Test
    fun ranksExplicitAndAlternateEditionsAheadOfCleanedAndBase() {
        val artistCollections = listOf(
            ItunesArtistCollection(1440866782L, 111051L, "Eminem", "The Marshall Mathers LP", "https://music.apple.com/us/album/the-marshall-mathers-lp/1440866782", false),
            ItunesArtistCollection(1440906504L, 111051L, "Eminem", "The Marshall Mathers LP", "https://music.apple.com/us/album/the-marshall-mathers-lp/1440906504", true),
            ItunesArtistCollection(1815859171L, 111051L, "Eminem", "The Marshall Mathers LP (25th Anniversary)", "https://music.apple.com/us/album/the-marshall-mathers-lp-25th-anniversary/1815859171", false),
            ItunesArtistCollection(1440819356L, 111051L, "Eminem", "The Marshall Mathers LP2", "https://music.apple.com/us/album/the-marshall-mathers-lp2/1440819356", false),
            ItunesArtistCollection(1440858761L, 111051L, "Eminem", "The Marshall Mathers LP2", "https://music.apple.com/us/album/the-marshall-mathers-lp2/1440858761", true),
            ItunesArtistCollection(1440862963L, 111051L, "Eminem", "The Marshall Mathers LP2 (Deluxe)", "https://music.apple.com/us/album/the-marshall-mathers-lp2-deluxe/1440862963", false),
            ItunesArtistCollection(1440862900L, 111051L, "Eminem", "The Marshall Mathers LP2 (Deluxe)", "https://music.apple.com/us/album/the-marshall-mathers-lp2-deluxe/1440862900", true),
            ItunesArtistCollection(1711706285L, 111051L, "Eminem", "The Marshall Mathers LP2 (Expanded Edition)", "https://music.apple.com/us/album/the-marshall-mathers-lp2-expanded-edition/1711706285", false),
            ItunesArtistCollection(1755022177L, 111051L, "Eminem", "The Death of Slim Shady (Coup De Grâce)", "https://music.apple.com/us/album/the-death-of-slim-shady-coup-de-gr%C3%A2ce/1755022177", false),
            ItunesArtistCollection(1767753621L, 111051L, "Eminem", "The Death of Slim Shady (Coup De Grâce): Expanded Mourner’s Edition", "https://music.apple.com/us/album/the-death-of-slim-shady-coup-de-gr%C3%A2ce/1767753621", false),
        )
        val searchRefsLp2 = listOf(
            ItunesAlbumRef(1440862900L, 111051L, "Eminem", "The Marshall Mathers LP2 (Deluxe)", "https://music.apple.com/us/album/the-marshall-mathers-lp2-deluxe/1440862900", true, 2),
            ItunesAlbumRef(1440858761L, 111051L, "Eminem", "The Marshall Mathers LP2", "https://music.apple.com/us/album/the-marshall-mathers-lp2/1440858761", true, 3),
        )

        val rankedLp2 = StaticCoverApi.rankEditionUrls(searchRefsLp2, artistCollections, "Eminem", "The Marshall Mathers LP2")
        assertEquals(listOf(1711706285L, 1440862963L, 1440819356L), rankedLp2.map { it.collectionId })

        val rankedLp2Deluxe = StaticCoverApi.rankEditionUrls(searchRefsLp2, artistCollections, "Eminem", "The Marshall Mathers LP2 (Deluxe)")
        assertEquals(1711706285L, rankedLp2Deluxe.first().collectionId)

        val rankedLp1 = StaticCoverApi.rankEditionUrls(emptyList(), artistCollections, "Eminem", "The Marshall Mathers LP")
        assertEquals(listOf(1815859171L, 1440866782L), rankedLp1.map { it.collectionId })

        val rankedTdoSS = StaticCoverApi.rankEditionUrls(emptyList(), artistCollections, "Eminem", "The Death of Slim Shady (Coup De Grâce)")
        assertEquals(listOf(1767753621L, 1755022177L), rankedTdoSS.map { it.collectionId })
    }

    @Test
    fun cleansAmendedEditedCensoredAndResolvesFallbackArtistIdForExplicitOnlyAlbums() {
        assertEquals(
            "Life After Death",
            AlbumQueryUtil.cleanAlbum("Life After Death [Amended Version] (2014 Remaster)"),
        )
        assertEquals("Album Title", AlbumQueryUtil.cleanAlbum("Album Title (Edited)"))
        assertEquals("Album Title", AlbumQueryUtil.cleanAlbum("Album Title [Censored]"))

        val searchJson = """
            {"resultCount":3,"results":[
              {"wrapperType":"collection","collectionId":1652915746,"artistId":635550,"artistName":"TobyMac","collectionName":"Life After Death","collectionViewUrl":"https://music.apple.com/us/album/life-after-death/1652915746?uo=4","collectionExplicitness":"notExplicit"},
              {"wrapperType":"collection","collectionId":204669415,"artistId":5499810,"artistName":"The Notorious B.I.G.","collectionName":"Ready To Die the Remaster","collectionViewUrl":"https://music.apple.com/us/album/ready-to-die-the-remaster/204669415?uo=4","collectionExplicitness":"cleaned"},
              {"wrapperType":"collection","collectionId":217613303,"artistId":5499810,"artistName":"The Notorious B.I.G.","collectionName":"Greatest Hits","collectionViewUrl":"https://music.apple.com/us/album/greatest-hits/217613303?uo=4","collectionExplicitness":"cleaned"}
            ]}
        """.trimIndent()
        val lookup = StaticCoverApi.parseItunesSearchLookup(searchJson, "The Notorious B.I.G.", "Life After Death")
        assertEquals(0, lookup.refs.size)
        assertEquals(5499810L, lookup.fallbackArtistId)

        val blankArtistLookup = StaticCoverApi.parseItunesSearchLookup(searchJson, "", "Life After Death")
        assertEquals(null, blankArtistLookup.fallbackArtistId)

        val bigCollections = listOf(
            ItunesArtistCollection(1627155341L, 5499810L, "The Notorious B.I.G.", "Life After Death (25th Anniversary Super Deluxe Edition)", "https://music.apple.com/us/album/life-after-death-25th-anniversary-super-deluxe-edition/1627155341", false),
            ItunesArtistCollection(906888433L, 5499810L, "The Notorious B.I.G.", "Life After Death (2014 Remaster)", "https://music.apple.com/us/album/life-after-death-2014-remaster/906888433", false),
            ItunesArtistCollection(906586710L, 5499810L, "The Notorious B.I.G.", "Life After Death [Amended Version] (2014 Remaster)", "https://music.apple.com/us/album/life-after-death-amended-version-2014-remaster/906586710", true),
        )
        val rankedBig = StaticCoverApi.rankEditionUrls(
            emptyList(),
            bigCollections,
            "The Notorious B.I.G.",
            "Life After Death",
        )
        assertEquals(listOf(1627155341L, 906888433L, 906586710L), rankedBig.map { it.collectionId })
    }
}
