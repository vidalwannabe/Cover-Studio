package com.vidal.coverstudio.net

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StaticCoverApiTest {

    @Test
    fun cleansEditionSuffixesAndMatchesAlbum() {
        assertEquals("Back to Black", AlbumQueryUtil.cleanAlbum("Back to Black (Deluxe Edition)"))
        assertEquals("Paranoid", AlbumQueryUtil.cleanAlbum("Paranoid (2009 Remaster)"))
        assertEquals("Linkin Park", AlbumQueryUtil.mainArtist("Linkin Park feat. Jay-Z"))
    }

    @Test
    fun editionSuffixesOnlyMatchWholeWords() {
        assertEquals("Homework", AlbumQueryUtil.cleanAlbum("Homework - EP"))
        assertEquals("Homework", AlbumQueryUtil.cleanAlbum("Homework - Single"))
        assertEquals("Homework", AlbumQueryUtil.cleanAlbum("Homework - Remastered 2011"))
        assertEquals("Semi-Epic Songs", AlbumQueryUtil.cleanAlbum("Semi-Epic Songs"))
        assertEquals("Live - Singles Collection", AlbumQueryUtil.cleanAlbum("Live - Singles Collection"))
    }

    @Test
    fun albumsWithoutArtistStillNeedAMatchingTitle() {
        val body = """{"results":[{"wrapperType":"collection","artistName":"Someone","collectionName":"Unrelated","artworkUrl100":"https://x/100x100bb.jpg"}]}"""
        assertTrue(StaticCoverApi.parseItunesAll(body, "", "Living Things").isEmpty())
        assertEquals(1, StaticCoverApi.parseItunesAll(body, "", "Unrelated").size)
    }

    @Test
    fun parsesItunesDeezerAndCoverArtArchiveResponses() {
        val itunesJson = """
            {"resultCount":1,"results":[{"wrapperType":"collection","artistName":"LINKIN PARK","collectionName":"LIVING THINGS","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/x/100x100bb.jpg"}]}
        """.trimIndent()
        val itunes = StaticCoverApi.parseItunesAll(itunesJson, "Linkin Park", "Living Things").firstOrNull()
        assertNotNull(itunes)
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/x/3000x3000bb.jpg", itunes!!.urlFor(StaticQuality.ORIGINAL))
        assertEquals("https://is1-ssl.mzstatic.com/image/thumb/x/1000x1000bb.jpg", itunes.urlFor(StaticQuality.Q1000))

        val deezerJson = """
            {"data":[{"id":3666371,"title":"LIVING THINGS","md5_image":"0ce480e7723712dee352c68fdfef2599","cover_xl":"https://cdn-images.dzcdn.net/images/cover/0ce480e7723712dee352c68fdfef2599/1000x1000-000000-80-0-0.jpg","artist":{"name":"Linkin Park"}}]}
        """.trimIndent()
        val deezer = StaticCoverApi.parseDeezerAll(deezerJson, "Linkin Park", "Living Things").firstOrNull()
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
    fun artistCatalogEditionsKeepOnlySameAlbum() {
        val lookupJson = """
            {"resultCount":4,"results":[
              {"wrapperType":"artist","artistName":"Eminem","artistId":111051},
              {"wrapperType":"collection","artistName":"Eminem","collectionName":"The Marshall Mathers LP (25th Anniversary)","artworkUrl100":"https://x/a/100x100bb.jpg"},
              {"wrapperType":"collection","artistName":"Eminem","collectionName":"The Marshall Mathers LP","artworkUrl100":"https://x/b/100x100bb.jpg"},
              {"wrapperType":"collection","artistName":"Eminem","collectionName":"The Marshall Mathers LP2","artworkUrl100":"https://x/c/100x100bb.jpg"}
            ]}
        """.trimIndent()
        val editions = StaticCoverApi.parseItunesAll(lookupJson, "Eminem", "The Marshall Mathers LP", minScore = 2)
        assertEquals(
            listOf("The Marshall Mathers LP", "The Marshall Mathers LP (25th Anniversary)"),
            editions.map { it.title },
        )
    }

    @Test
    fun releaseCoversListOnlyReleasesWithFrontArt() {
        val body = """
            {"releases":[
              {"id":"11111111-1111-1111-1111-111111111111","title":"Living Things","cover-art-archive":{"front":true,"count":2}},
              {"id":"22222222-2222-2222-2222-222222222222","title":"Living Things","cover-art-archive":{"front":false,"count":0}},
              {"id":"33333333-3333-3333-3333-333333333333","title":"Living Things (Japan)","cover-art-archive":{"front":true,"count":1}}
            ]}
        """.trimIndent()
        val rg = StaticCoverApi.MbReleaseGroup("rg", "Living Things", "Linkin Park", 3)
        val covers = StaticCoverApi.parseMusicBrainzReleaseCovers(body, rg)
        assertEquals(listOf("11111111-1111-1111-1111-111111111111", "33333333-3333-3333-3333-333333333333"), covers.map { it.first })
        val (_, japan) = covers[1]
        assertEquals(StaticSource.COVER_ART_ARCHIVE, japan.source)
        assertEquals("Living Things (Japan)", japan.title)
        assertEquals("https://coverartarchive.org/release/33333333-3333-3333-3333-333333333333/front", japan.urlFor(StaticQuality.ORIGINAL))
        assertEquals("https://coverartarchive.org/release/33333333-3333-3333-3333-333333333333/front-1200", japan.urlFor(StaticQuality.Q1000))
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
        assertEquals(all.first(), StaticCoverApi.parseItunesAll(itunesJson, "Linkin Park", "Living Things").firstOrNull())
        assertEquals(true, all[0].matchScore >= all[1].matchScore)
    }

    @Test
    fun itunesResolvesCollabCanonicalArtistForAnimatedFallback() {
        val json = """
            {"resultCount":1,"results":[{"wrapperType":"collection","artistName":"PARTYNEXTDOOR & Drake","collectionName":"${'$'}ome ${'$'}exy ${'$'}ongs 4 U","artworkUrl100":"https://is1-ssl.mzstatic.com/image/thumb/x/100x100bb.jpg"}]}
        """.trimIndent()
        val cand = StaticCoverApi.parseItunesAll(json, "PARTYNEXTDOOR", "\$ome \$exy \$ongs 4 U").firstOrNull()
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
        val refs = StaticCoverApi.parseItunesSearchLookup(searchJson, "Eminem", "The Marshall Mathers LP2").refs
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

    @Test
    fun distinguishesSymbolOnlyAndNonLatinAlbumTitles() {
        assertEquals(0, AlbumQueryUtil.albumMatchScore("", ""))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("   ", "÷"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("÷", "   "))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("- (Deluxe)", "÷ (Deluxe)"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("- (Deluxe)", "÷"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("=", "÷"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("+", "-"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("+", "="))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("+-=÷× (Tour Collection)", "÷"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("+-=÷× (Tour Collection)", "×"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("?", "!"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("( )", "÷"))

        assertEquals(3, AlbumQueryUtil.albumMatchScore("÷ (Deluxe)", "÷ (Deluxe)"))
        assertEquals(2, AlbumQueryUtil.albumMatchScore("÷ (Deluxe)", "÷"))
        assertEquals(2, AlbumQueryUtil.albumMatchScore("÷", "÷ (Deluxe)"))

        // Unicode minus / dashes match ASCII hyphen
        assertEquals(3, AlbumQueryUtil.albumMatchScore("-", "−"))
        assertEquals(2, AlbumQueryUtil.albumMatchScore("- (Deluxe)", "−"))

        // Standalone multiplication sign matches 'x' without colliding with remixes or tour collection
        assertEquals(3, AlbumQueryUtil.albumMatchScore("x", "×"))
        assertEquals(1, AlbumQueryUtil.albumMatchScore("x (Wembley Edition)", "×"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("Shape of You (Latin Remix)", "×"))

        // Non-Latin titles (e.g. Japanese) are preserved rather than collapsing to ""
        assertEquals(3, AlbumQueryUtil.albumMatchScore("初恋", "初恋"))
        assertEquals(0, AlbumQueryUtil.albumMatchScore("初恋", "宇多田"))
    }

    @Test
    fun ranksEdSheeranSymbolEditionsWithoutCrossAlbumCollisions() {
        val searchJson = """
            {"resultCount":5,"results":[
              {"wrapperType":"collection","collectionId":1193701079,"artistId":183313439,"artistName":"Ed Sheeran","collectionName":"÷ (Deluxe)","collectionViewUrl":"https://music.apple.com/us/album/deluxe/1193701079?uo=4","collectionExplicitness":"notExplicit"},
              {"wrapperType":"collection","collectionId":1193700601,"artistId":183313439,"artistName":"Ed Sheeran","collectionName":"÷","collectionViewUrl":"https://music.apple.com/us/album/1193700601?uo=4","collectionExplicitness":"notExplicit"},
              {"wrapperType":"collection","collectionId":1673804537,"artistId":183313439,"artistName":"Ed Sheeran","collectionName":"- (Deluxe)","collectionViewUrl":"https://music.apple.com/us/album/deluxe/1673804537?uo=4","collectionExplicitness":"notExplicit"},
              {"wrapperType":"collection","collectionId":1581087024,"artistId":183313439,"artistName":"Ed Sheeran","collectionName":"=","collectionViewUrl":"https://music.apple.com/us/album/1581087024?uo=4","collectionExplicitness":"notExplicit"},
              {"wrapperType":"collection","collectionId":1766261100,"artistId":183313439,"artistName":"Ed Sheeran","collectionName":"+-=÷× (Tour Collection)","collectionViewUrl":"https://music.apple.com/us/album/tour-collection/1766261100?uo=4","collectionExplicitness":"explicit"}
            ]}
        """.trimIndent()
        val lookupDivide = StaticCoverApi.parseItunesSearchLookup(searchJson, "Ed Sheeran", "÷")
        assertEquals(listOf(1193700601L, 1193701079L), lookupDivide.refs.map { it.collectionId })

        val edCollections = listOf(
            ItunesArtistCollection(1193701079L, 183313439L, "Ed Sheeran", "÷ (Deluxe)", "https://music.apple.com/us/album/deluxe/1193701079", false),
            ItunesArtistCollection(1193700601L, 183313439L, "Ed Sheeran", "÷", "https://music.apple.com/us/album/1193700601", false),
            ItunesArtistCollection(1673804537L, 183313439L, "Ed Sheeran", "- (Deluxe)", "https://music.apple.com/us/album/deluxe/1673804537", false),
            ItunesArtistCollection(1673798437L, 183313439L, "Ed Sheeran", "-", "https://music.apple.com/us/album/1673798437", false),
            ItunesArtistCollection(1581087024L, 183313439L, "Ed Sheeran", "=", "https://music.apple.com/us/album/1581087024", false),
            ItunesArtistCollection(448213992L, 183313439L, "Ed Sheeran", "+ (Deluxe Version)", "https://music.apple.com/us/album/deluxe-version/448213992", false),
            ItunesArtistCollection(448214084L, 183313439L, "Ed Sheeran", "+", "https://music.apple.com/us/album/448214084", false),
            ItunesArtistCollection(858518077L, 183313439L, "Ed Sheeran", "x", "https://music.apple.com/us/album/x/858518077", false),
            ItunesArtistCollection(1766261100L, 183313439L, "Ed Sheeran", "+-=÷× (Tour Collection)", "https://music.apple.com/us/album/tour-collection/1766261100", false),
        )

        val rankedDivide = StaticCoverApi.rankEditionUrls(lookupDivide.refs, edCollections, "Ed Sheeran", "÷")
        assertEquals(listOf(1193701079L, 1193700601L), rankedDivide.map { it.collectionId })

        val rankedSubtract = StaticCoverApi.rankEditionUrls(emptyList(), edCollections, "Ed Sheeran", "-")
        assertEquals(listOf(1673804537L, 1673798437L), rankedSubtract.map { it.collectionId })

        val rankedEquals = StaticCoverApi.rankEditionUrls(emptyList(), edCollections, "Ed Sheeran", "=")
        assertEquals(listOf(1581087024L), rankedEquals.map { it.collectionId })

        val rankedPlus = StaticCoverApi.rankEditionUrls(emptyList(), edCollections, "Ed Sheeran", "+")
        assertEquals(listOf(448213992L, 448214084L), rankedPlus.map { it.collectionId })

        val rankedMultiply = StaticCoverApi.rankEditionUrls(emptyList(), edCollections, "Ed Sheeran", "×")
        assertEquals(listOf(858518077L), rankedMultiply.map { it.collectionId })
    }

    @Test
    fun validatesM8tecSearchResponsesAgainstRequestedArtistAndAlbum() {
        val wrongSubtract = JSONObject("""{"artist":"Ed Sheeran","album":"- (Deluxe)","url":"https://x/y.m3u8"}""")
        assertFalse(ArtworkM8tecApi.matchesSearchResponse(wrongSubtract, "Ed Sheeran", "÷ (Deluxe)"))
        assertFalse(ArtworkM8tecApi.matchesSearchResponse(wrongSubtract, "Ed Sheeran", "÷"))

        val rightDivide = JSONObject("""{"artist":"Ed Sheeran","album":"÷ (Deluxe)","url":"https://x/y.m3u8"}""")
        assertTrue(ArtworkM8tecApi.matchesSearchResponse(rightDivide, "Ed Sheeran", "÷"))

        val collab = JSONObject("""{"artist":"PARTYNEXTDOOR & Drake","album":"${'$'}ome ${'$'}exy ${'$'}ongs 4 U","url":"https://x/y.m3u8"}""")
        assertTrue(ArtworkM8tecApi.matchesSearchResponse(collab, "PARTYNEXTDOOR", "\$ome \$exy \$ongs 4 U"))

        val wrongArtist = JSONObject("""{"artist":"TobyMac","album":"Life After Death","url":"https://x/y.m3u8"}""")
        assertFalse(ArtworkM8tecApi.matchesSearchResponse(wrongArtist, "The Notorious B.I.G.", "Life After Death"))

        val sequelMismatch = JSONObject("""{"artist":"Eminem","album":"The Marshall Mathers LP2","url":"https://x/y.m3u8"}""")
        assertFalse(ArtworkM8tecApi.matchesSearchResponse(sequelMismatch, "Eminem", "The Marshall Mathers LP"))
    }
}
