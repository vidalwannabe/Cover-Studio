package com.vidal.coverstudio.net

import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

enum class StaticSource(val id: String, val label: String) {
    ITUNES("itunes", "iTunes"),
    DEEZER("deezer", "Deezer"),
    COVER_ART_ARCHIVE("caa", "Cover Art Archive"),
}

enum class StaticQuality(val key: String, val label: String, val maxPx: Int?) {
    ORIGINAL("original", "Original", null),
    Q1500("1500", "1500×1500", 1500),
    Q1000("1000", "1000×1000", 1000),
    Q600("600", "600×600", 600),
    ;

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: ORIGINAL
    }
}

enum class StaticFormat(val key: String, val label: String, val ext: String) {
    JPG("jpg", "JPG", "jpg"),
    PNG("png", "PNG", "png"),
    WEBP("webp", "WebP", "webp"),
    ;

    companion object {
        fun of(key: String?) = entries.firstOrNull { it.key == key } ?: PNG
    }
}

data class StaticCoverCandidate(
    val source: StaticSource,
    val title: String,
    val artist: String,
    val previewUrl: String,
    val urlsByQuality: Map<StaticQuality, String>,
    val matchScore: Int,
) {
    fun urlFor(quality: StaticQuality): String =
        urlsByQuality[quality]
            ?: urlsByQuality[StaticQuality.ORIGINAL]
            ?: urlsByQuality.values.first()
}

/**
 * Searches static album covers across iTunes, Deezer, and Cover Art Archive (MusicBrainz).
 */
object StaticCoverApi {
    private val itunesPacer = Net.pacer(400L)
    private val mbPacer = Net.pacer(1100L)
    private val searchPool = Executors.newFixedThreadPool(6, ThreadFactory { r ->
        Thread(r, "static-cover").apply { isDaemon = true }
    })

    data class StaticSearchResult(val candidates: List<StaticCoverCandidate>, val hadError: Boolean)

    /** Best match per source, in source order. */
    fun searchAll(
        artist: String,
        album: String,
        enabledSources: Set<StaticSource>,
        isCancelled: () -> Boolean = { false },
    ): List<StaticCoverCandidate> =
        searchEverySource(artist, album, enabledSources, isCancelled).first.mapNotNull { it.firstOrNull() }

    /**
     * Every matching cover, up to [perSource] per source (best first within each source), for the
     * pick grid. Same image URLs are listed once.
     */
    fun searchAllCandidates(
        artist: String,
        album: String,
        enabledSources: Set<StaticSource>,
        perSource: Int = 6,
        isCancelled: () -> Boolean = { false },
    ): List<StaticCoverCandidate> =
        searchAllCandidatesWithStatus(artist, album, enabledSources, perSource, isCancelled).candidates

    /** Same as [searchAllCandidates] plus whether any enabled source failed (so empty failures aren't cached). */
    fun searchAllCandidatesWithStatus(
        artist: String,
        album: String,
        enabledSources: Set<StaticSource>,
        perSource: Int = 6,
        isCancelled: () -> Boolean = { false },
    ): StaticSearchResult {
        val (lists, hadError) = searchEverySource(artist, album, enabledSources, isCancelled)
        val candidates = lists
            .flatMap { it.take(perSource) }
            .distinctBy { it.urlFor(StaticQuality.ORIGINAL) }
        return StaticSearchResult(candidates, hadError)
    }

    private fun searchEverySource(
        artist: String,
        album: String,
        enabledSources: Set<StaticSource>,
        isCancelled: () -> Boolean,
    ): Pair<List<List<StaticCoverCandidate>>, Boolean> {
        if (enabledSources.isEmpty()) return emptyList<List<StaticCoverCandidate>>() to false
        val hadError = AtomicBoolean(false)
        val tasks = mutableListOf<Callable<List<StaticCoverCandidate>>>()
        if (StaticSource.ITUNES in enabledSources) {
            tasks += Callable {
                runCatching { searchItunesAll(artist, album, isCancelled) }
                    .onFailure { hadError.set(true) }
                    .getOrDefault(emptyList())
            }
        }
        if (StaticSource.DEEZER in enabledSources) {
            tasks += Callable {
                runCatching { searchDeezerAll(artist, album, isCancelled) }
                    .onFailure { hadError.set(true) }
                    .getOrDefault(emptyList())
            }
        }
        if (StaticSource.COVER_ART_ARCHIVE in enabledSources) {
            tasks += Callable {
                runCatching { listOfNotNull(searchCoverArtArchive(artist, album, isCancelled)) }
                    .onFailure { hadError.set(true) }
                    .getOrDefault(emptyList())
            }
        }
        val futures = tasks.map { searchPool.submit(it) }
        val results = futures
            .mapNotNull { runCatching { it.get() }.onFailure { hadError.set(true) }.getOrNull() }
            .filter { it.isNotEmpty() }
            .sortedBy { it.first().source.ordinal }
        return results to (hadError.get() || isCancelled())
    }

    fun searchItunes(artist: String, album: String, isCancelled: () -> Boolean = { false }): StaticCoverCandidate? =
        searchItunesAll(artist, album, isCancelled).firstOrNull()

    fun searchItunesAll(artist: String, album: String, isCancelled: () -> Boolean = { false }): List<StaticCoverCandidate> {
        val main = AlbumQueryUtil.mainArtist(artist)
        val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
        val term = if (main.isNotEmpty()) "$main $cleanAlb" else cleanAlb
        if (term.isBlank()) return emptyList()
        val url = "https://itunes.apple.com/search?term=${URLEncoder.encode(term, "UTF-8")}&media=music&entity=album&limit=10"
        val body = Net.getText(url, label = "iTunes", pace = itunesPacer, isCancelled = isCancelled) ?: return emptyList()
        return parseItunesAll(body, artist, album)
    }

    fun parseItunesResponse(body: String, artist: String, album: String): StaticCoverCandidate? =
        parseItunesAll(body, artist, album).firstOrNull()

    /** All matching iTunes albums, best match first. */
    fun parseItunesAll(body: String, artist: String, album: String): List<StaticCoverCandidate> {
        val arr = JSONObject(body).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<StaticCoverCandidate>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val candAlbum = o.optNonBlank("collectionName") ?: continue
            val candArtist = o.optNonBlank("artistName") ?: continue
            val art100 = o.optNonBlank("artworkUrl100") ?: o.optNonBlank("artworkUrl60") ?: continue
            if (!AlbumQueryUtil.sameArtist(candArtist, artist)) continue
            val score = AlbumQueryUtil.albumMatchScore(candAlbum, album)
            if (score <= 0 && artist.isNotBlank()) continue
            val urls = mapOf(
                StaticQuality.ORIGINAL to replaceItunesSize(art100, 3000),
                StaticQuality.Q1500 to replaceItunesSize(art100, 1500),
                StaticQuality.Q1000 to replaceItunesSize(art100, 1000),
                StaticQuality.Q600 to replaceItunesSize(art100, 600),
            )
            val cand = StaticCoverCandidate(
                source = StaticSource.ITUNES,
                title = candAlbum,
                artist = candArtist,
                previewUrl = replaceItunesSize(art100, 600),
                urlsByQuality = urls,
                matchScore = score,
            )
            out += cand
        }
        return out.sortedByDescending { it.matchScore }
    }

    private fun replaceItunesSize(url: String, size: Int): String =
        url.replace(Regex("""\d+x\d+bb\.(jpg|png|webp)$""", RegexOption.IGNORE_CASE), "${size}x${size}bb.$1")

    fun searchDeezer(artist: String, album: String, isCancelled: () -> Boolean = { false }): StaticCoverCandidate? =
        searchDeezerAll(artist, album, isCancelled).firstOrNull()

    fun searchDeezerAll(artist: String, album: String, isCancelled: () -> Boolean = { false }): List<StaticCoverCandidate> {
        val main = AlbumQueryUtil.mainArtist(artist)
        val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
        if (cleanAlb.isBlank()) return emptyList()
        val queries = buildList {
            if (main.isNotEmpty()) add("artist:\"$main\" album:\"$cleanAlb\"")
            add(if (main.isNotEmpty()) "$main $cleanAlb" else cleanAlb)
        }
        for (q in queries) {
            if (isCancelled()) return emptyList()
            val url = "https://api.deezer.com/search/album?q=${URLEncoder.encode(q, "UTF-8")}&limit=10"
            val body = Net.getText(url, label = "Deezer", isCancelled = isCancelled) ?: continue
            parseDeezerAll(body, artist, album).takeIf { it.isNotEmpty() }?.let { return it }
        }
        return emptyList()
    }

    fun parseDeezerResponse(body: String, artist: String, album: String): StaticCoverCandidate? =
        parseDeezerAll(body, artist, album).firstOrNull()

    /** All matching Deezer albums, best match first. */
    fun parseDeezerAll(body: String, artist: String, album: String): List<StaticCoverCandidate> {
        val arr = JSONObject(body).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<StaticCoverCandidate>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val candAlbum = o.optNonBlank("title") ?: continue
            val candArtist = o.optJSONObject("artist")?.optNonBlank("name") ?: ""
            val md5 = o.optNonBlank("md5_image")
            val xl = o.optNonBlank("cover_xl")
            if (md5 == null && xl == null) continue
            if (candArtist.isNotEmpty() && !AlbumQueryUtil.sameArtist(candArtist, artist)) continue
            val score = AlbumQueryUtil.albumMatchScore(candAlbum, album)
            if (score <= 0 && artist.isNotBlank()) continue
            val urlOrig = md5?.let { "https://cdn-images.dzcdn.net/images/cover/$it/1400x1400-000000-80-0-0.jpg" } ?: xl!!
            val url1000 = md5?.let { "https://cdn-images.dzcdn.net/images/cover/$it/1000x1000-000000-80-0-0.jpg" } ?: xl!!
            val url600 = md5?.let { "https://cdn-images.dzcdn.net/images/cover/$it/600x600-000000-80-0-0.jpg" } ?: o.optNonBlank("cover_big") ?: url1000
            val cand = StaticCoverCandidate(
                source = StaticSource.DEEZER,
                title = candAlbum,
                artist = candArtist.ifEmpty { artist },
                previewUrl = url600,
                urlsByQuality = mapOf(
                    StaticQuality.ORIGINAL to urlOrig,
                    StaticQuality.Q1500 to urlOrig,
                    StaticQuality.Q1000 to url1000,
                    StaticQuality.Q600 to url600,
                ),
                matchScore = score,
            )
            out += cand
        }
        return out.sortedByDescending { it.matchScore }
    }

    fun searchCoverArtArchive(artist: String, album: String, isCancelled: () -> Boolean = { false }): StaticCoverCandidate? {
        val main = AlbumQueryUtil.mainArtist(artist)
        val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
        if (cleanAlb.isBlank()) return null
        val q = if (main.isNotEmpty()) {
            "artist:\"${escapeMb(main)}\" AND releasegroup:\"${escapeMb(cleanAlb)}\""
        } else {
            "releasegroup:\"${escapeMb(cleanAlb)}\""
        }
        val mbUrl = "https://musicbrainz.org/ws/2/release-group/?query=${URLEncoder.encode(q, "UTF-8")}&fmt=json&limit=5"
        val mbBody = Net.getText(mbUrl, label = "MusicBrainz", pace = mbPacer, isCancelled = isCancelled) ?: return null
        val rg = parseMusicBrainzReleaseGroup(mbBody, artist, album) ?: return null
        val caaUrl = "https://coverartarchive.org/release-group/${rg.id}"
        val caaBody = Net.getText(caaUrl, label = "Cover Art Archive", isCancelled = isCancelled) ?: return null
        return parseCaaImages(caaBody, rg.title, rg.artist, rg.score)
    }

    private fun escapeMb(s: String): String = s.replace("\"", "\\\"")

    internal data class MbReleaseGroup(val id: String, val title: String, val artist: String, val score: Int)

    internal fun parseMusicBrainzReleaseGroup(body: String, artist: String, album: String): MbReleaseGroup? {
        val arr = JSONObject(body).optJSONArray("release-groups") ?: return null
        var best: MbReleaseGroup? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optNonBlank("id") ?: continue
            val title = o.optNonBlank("title") ?: continue
            val credits = o.optJSONArray("artist-credit")
            val candArtist = credits?.optJSONObject(0)?.optString("name")?.takeIf { it.isNotBlank() } ?: ""
            if (candArtist.isNotEmpty() && !AlbumQueryUtil.sameArtist(candArtist, artist)) continue
            val score = AlbumQueryUtil.albumMatchScore(title, album)
            if (score <= 0 && artist.isNotBlank()) continue
            val cand = MbReleaseGroup(id, title, candArtist.ifEmpty { artist }, score)
            if (best == null || cand.score > best.score) best = cand
        }
        return best
    }

    fun parseCaaImages(body: String, title: String, artist: String, matchScore: Int): StaticCoverCandidate? {
        val arr = JSONObject(body).optJSONArray("images") ?: return null
        var chosen: JSONObject? = null
        for (i in 0 until arr.length()) {
            val img = arr.optJSONObject(i) ?: continue
            if (img.optBoolean("front", false)) {
                chosen = img
                break
            }
            if (chosen == null) chosen = img
        }
        val imgObj = chosen ?: return null
        val orig = imgObj.optNonBlank("image")?.replace("http://", "https://") ?: return null
        val thumbs = imgObj.optJSONObject("thumbnails")
        val t1200 = (thumbs?.optNonBlank("1200") ?: thumbs?.optNonBlank("large") ?: orig).replace("http://", "https://")
        val t500 = (thumbs?.optNonBlank("500") ?: thumbs?.optNonBlank("small") ?: t1200).replace("http://", "https://")
        return StaticCoverCandidate(
            source = StaticSource.COVER_ART_ARCHIVE,
            title = title,
            artist = artist,
            previewUrl = t500,
            urlsByQuality = mapOf(
                StaticQuality.ORIGINAL to orig,
                StaticQuality.Q1500 to orig,
                StaticQuality.Q1000 to t1200,
                StaticQuality.Q600 to t500,
            ),
            matchScore = matchScore,
        )
    }
}
