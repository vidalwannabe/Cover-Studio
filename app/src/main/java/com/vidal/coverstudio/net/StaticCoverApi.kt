package com.vidal.coverstudio.net

import com.vidal.coverstudio.util.daemonThreads
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.json.JSONObject

enum class StaticSource(val id: String, val label: String) {
    ITUNES("itunes", "iTunes"),
    DEEZER("deezer", "Deezer"),
    COVER_ART_ARCHIVE("caa", "Cover Art Archive"),
    ;

    companion object {
        /** Sources for a static search; Cover Art Archive only when it's on in Settings (card and batch alike). */
        fun enabled(withCoverArtArchive: Boolean): Set<StaticSource> =
            if (withCoverArtArchive) entries.toSet() else entries.toSet() - COVER_ART_ARCHIVE
    }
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

internal data class ItunesAlbumRef(
    val collectionId: Long,
    val artistId: Long?,
    val artist: String,
    val title: String,
    val viewUrl: String?,
    val isCleaned: Boolean,
    val matchScore: Int,
)

internal data class ItunesArtistCollection(
    val collectionId: Long,
    val artistId: Long?,
    val artist: String,
    val title: String,
    val viewUrl: String?,
    val isCleaned: Boolean,
)

internal data class ItunesSearchLookup(
    val refs: List<ItunesAlbumRef>,
    val fallbackArtistId: Long?,
)

/**
 * Searches static album covers across iTunes, Deezer, and Cover Art Archive (MusicBrainz).
 */
object StaticCoverApi {
    private val itunesPacer = Net.pacer(400L)
    private val mbPacer = Net.pacer(1100L)
    private val searchPool = Executors.newFixedThreadPool(6, daemonThreads("static-cover"))
    private const val ARTIST_ALBUMS_CACHE_MAX = 64
    private val artistAlbumsCache = object : LinkedHashMap<Long, List<ItunesArtistCollection>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<ItunesArtistCollection>>): Boolean =
            size > ARTIST_ALBUMS_CACHE_MAX
    }

    /** [hadError]: a source failed, so an empty list doesn't mean there's no cover. */
    data class StaticSearchResult(val candidates: List<StaticCoverCandidate>, val hadError: Boolean)

    /** Best match per source, in source order. */
    fun searchBest(
        artist: String,
        album: String,
        enabledSources: Set<StaticSource>,
        isCancelled: () -> Boolean = { false },
    ): StaticSearchResult {
        val (lists, hadError) = searchEverySource(artist, album, enabledSources, isCancelled)
        return StaticSearchResult(lists.map { it.first() }, hadError)
    }

    /**
     * Every matching cover, up to [MAX_PER_SOURCE] per source (best first within each source), for
     * the pick grid. Same image URLs are listed once. The grid also gets other iTunes editions (one
     * more request) and, when [caaReleases] is on, the cover of each Cover Art Archive release (one
     * more, slower MusicBrainz request).
     */
    fun searchAllCandidates(
        artist: String,
        album: String,
        enabledSources: Set<StaticSource>,
        isCancelled: () -> Boolean = { false },
        caaReleases: Boolean = false,
    ): StaticSearchResult {
        val (lists, hadError) = searchEverySource(
            artist, album, enabledSources, isCancelled, itunesEditions = true, caaReleases = caaReleases,
        )
        val candidates = lists
            .flatMap { it.take(MAX_PER_SOURCE) }
            .distinctBy { it.urlFor(StaticQuality.ORIGINAL) }
        return StaticSearchResult(candidates, hadError)
    }

    private const val MAX_PER_SOURCE = 8

    /** The non-empty result lists of [enabledSources], searched in parallel, and whether any failed. */
    private fun searchEverySource(
        artist: String,
        album: String,
        enabledSources: Set<StaticSource>,
        isCancelled: () -> Boolean,
        itunesEditions: Boolean = false,
        caaReleases: Boolean = false,
    ): Pair<List<List<StaticCoverCandidate>>, Boolean> {
        val searches = enabledSources.sorted().map { source ->
            searchPool.submit(
                Callable {
                    when (source) {
                        StaticSource.ITUNES -> searchItunesAll(artist, album, isCancelled, withEditions = itunesEditions)
                        StaticSource.DEEZER -> searchDeezerAll(artist, album, isCancelled)
                        StaticSource.COVER_ART_ARCHIVE -> searchCoverArtArchive(artist, album, isCancelled, withReleases = caaReleases)
                    }
                },
            )
        }
        val results = searches.map { runCatching { it.get() } }
        return results.mapNotNull { it.getOrNull()?.ifEmpty { null } } to (results.any { it.isFailure } || isCancelled())
    }

    /** Raw iTunes album search for the main artist and the title without edition tags. */
    private fun fetchItunesSearchBody(artist: String, album: String, isCancelled: () -> Boolean): String? {
        val term = "${AlbumQueryUtil.mainArtist(artist)} ${AlbumQueryUtil.cleanAlbum(album)}".trim()
        if (term.isEmpty()) return null
        val url = "https://itunes.apple.com/search?term=${URLEncoder.encode(term, "UTF-8")}&media=music&entity=album&limit=10"
        return Net.getText(url, label = "iTunes", pace = itunesPacer, isCancelled = isCancelled)
    }

    private fun searchItunesAll(
        artist: String,
        album: String,
        isCancelled: () -> Boolean,
        withEditions: Boolean,
    ): List<StaticCoverCandidate> {
        val body = fetchItunesSearchBody(artist, album, isCancelled) ?: return emptyList()
        val found = parseItunesAll(body, artist, album)
        if (!withEditions || isCancelled()) return found
        // Other editions of the same album (deluxe, remaster, explicit) from the artist's catalog,
        // which the search often leaves out; only titles that match once edition tags are removed
        val artistId = runCatching { parseItunesSearchLookup(body, artist, album).fallbackArtistId }.getOrNull()
            ?: return found
        val lookupBody = runCatching { fetchArtistAlbumsBody(artistId, isCancelled) }.getOrNull() ?: return found
        val editions = runCatching { parseItunesAll(lookupBody, artist, album, minScore = 2) }.getOrDefault(emptyList())
        return (found + editions)
            .distinctBy { it.urlFor(StaticQuality.ORIGINAL) }
            .sortedByDescending { it.matchScore }
    }

    /** All matching iTunes albums, best match first. */
    fun parseItunesAll(body: String, artist: String, album: String, minScore: Int = 1): List<StaticCoverCandidate> {
        val arr = JSONObject(body).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<StaticCoverCandidate>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val candAlbum = o.optNonBlank("collectionName") ?: continue
            val candArtist = o.optNonBlank("artistName") ?: continue
            val art100 = o.optNonBlank("artworkUrl100") ?: o.optNonBlank("artworkUrl60") ?: continue
            if (!AlbumQueryUtil.sameArtist(candArtist, artist)) continue
            val score = AlbumQueryUtil.albumMatchScore(candAlbum, album)
            if (score < minScore) continue
            val urls = mapOf(
                StaticQuality.ORIGINAL to replaceItunesSize(art100, 3000),
                StaticQuality.Q1500 to replaceItunesSize(art100, 1500),
                StaticQuality.Q1000 to replaceItunesSize(art100, 1000),
                StaticQuality.Q600 to replaceItunesSize(art100, 600),
            )
            out += StaticCoverCandidate(
                source = StaticSource.ITUNES,
                title = candAlbum,
                artist = candArtist,
                previewUrl = urls.getValue(StaticQuality.Q600),
                urlsByQuality = urls,
                matchScore = score,
            )
        }
        return out.sortedByDescending { it.matchScore }
    }

    private val ITUNES_SIZE = Regex("""\d+x\d+bb\.(jpg|png|webp)$""", RegexOption.IGNORE_CASE)

    private fun replaceItunesSize(url: String, size: Int): String =
        url.replace(ITUNES_SIZE, "${size}x${size}bb.$1")

    private fun normalizeAppleMusicUrl(rawUrl: String?): String? =
        rawUrl?.substringBefore('?')?.takeIf { it.contains("music.apple.com/") }

    internal fun searchItunesSearchLookup(
        artist: String,
        album: String,
        isCancelled: () -> Boolean = { false },
    ): ItunesSearchLookup {
        val body = fetchItunesSearchBody(artist, album, isCancelled) ?: return ItunesSearchLookup(emptyList(), null)
        return parseItunesSearchLookup(body, artist, album)
    }

    internal fun parseItunesSearchLookup(body: String, artist: String, album: String): ItunesSearchLookup {
        val sameArtist = parseArtistCollections(body).filter { AlbumQueryUtil.sameArtist(it.artist, artist) }
        val refs = sameArtist.mapNotNull { it.refFor(album) }.sortedWith(
            compareByDescending<ItunesAlbumRef> { it.matchScore }
                .thenBy { it.isCleaned }
                .thenByDescending { it.collectionId },
        )
        val fallbackArtistId = if (artist.isBlank()) null else sameArtist.firstNotNullOfOrNull { it.artistId }
        return ItunesSearchLookup(refs, fallbackArtistId)
    }

    /** This collection as a match for [album]; null when it's another album. */
    private fun ItunesArtistCollection.refFor(album: String): ItunesAlbumRef? {
        val score = AlbumQueryUtil.albumMatchScore(title, album)
        if (score < 2) return null
        return ItunesAlbumRef(collectionId, artistId, artist, title, viewUrl, isCleaned, score)
    }

    /** Raw iTunes lookup of an artist's album catalog (up to 200 albums). */
    private fun fetchArtistAlbumsBody(artistId: Long, isCancelled: () -> Boolean): String? =
        Net.getText(
            "https://itunes.apple.com/lookup?id=$artistId&entity=album&limit=200",
            label = "iTunes", pace = itunesPacer, isCancelled = isCancelled,
        )

    internal fun lookupArtistAlbums(
        artistId: Long,
        isCancelled: () -> Boolean = { false },
    ): List<ItunesArtistCollection> {
        synchronized(artistAlbumsCache) {
            artistAlbumsCache[artistId]?.let { return it }
        }
        val body = fetchArtistAlbumsBody(artistId, isCancelled) ?: return emptyList()
        val parsed = parseArtistCollections(body)
        synchronized(artistAlbumsCache) {
            artistAlbumsCache[artistId] = parsed
        }
        return parsed
    }

    internal fun parseArtistCollections(body: String): List<ItunesArtistCollection> {
        val arr = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull() ?: return emptyList()
        val out = ArrayList<ItunesArtistCollection>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val wrapper = o.optNonBlank("wrapperType")
            if (wrapper != null && wrapper != "collection") continue
            val collectionId = o.optLong("collectionId", -1L)
            if (collectionId <= 0L) continue
            val candAlbum = o.optNonBlank("collectionName") ?: continue
            val candArtist = o.optNonBlank("artistName") ?: continue
            out += ItunesArtistCollection(
                collectionId = collectionId,
                artistId = o.optLong("artistId", -1L).takeIf { it > 0L },
                artist = candArtist,
                title = candAlbum,
                viewUrl = normalizeAppleMusicUrl(o.optNonBlank("collectionViewUrl")),
                isCleaned = o.optNonBlank("collectionExplicitness").equals("cleaned", ignoreCase = true),
            )
        }
        return out
    }

    /**
     * Merges iTunes search results and artist-lookup collections for [artist]/[album] and returns
     * candidate Apple Music URLs ordered to surface explicit and alternate editions (e.g. Expanded,
     * Deluxe, Anniversary) before base/cleaned releases.
     */
    internal fun rankEditionUrls(
        searchRefs: List<ItunesAlbumRef>,
        artistCollections: List<ItunesArtistCollection>,
        artist: String,
        album: String,
        maxUrls: Int = 4,
    ): List<ItunesAlbumRef> {
        val merged = LinkedHashMap<Long, ItunesAlbumRef>()
        for (ref in searchRefs) {
            if (!ref.viewUrl.isNullOrBlank()) merged[ref.collectionId] = ref
        }
        for (col in artistCollections) {
            if (col.viewUrl.isNullOrBlank()) continue
            if (!AlbumQueryUtil.sameArtist(col.artist, artist)) continue
            col.refFor(album)?.let { merged.putIfAbsent(col.collectionId, it) }
        }
        val sorted = merged.values.sortedWith(
            compareBy<ItunesAlbumRef> { it.isCleaned }
                .thenByDescending { ref ->
                    !AlbumQueryUtil.cleanAlbum(ref.title).equals(ref.title.trim(), ignoreCase = true)
                }
                .thenByDescending { it.collectionId },
        )
        return sorted.distinctBy { AlbumQueryUtil.norm(it.title) }.take(maxUrls)
    }

    private fun searchDeezerAll(artist: String, album: String, isCancelled: () -> Boolean): List<StaticCoverCandidate> {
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
            if (score <= 0) continue
            fun sized(px: Int) = md5?.let { "https://cdn-images.dzcdn.net/images/cover/$it/${px}x$px-000000-80-0-0.jpg" }
            val urlOrig = sized(1400) ?: xl!!
            val url1000 = sized(1000) ?: xl!!
            val url600 = sized(600) ?: o.optNonBlank("cover_big") ?: url1000
            out += StaticCoverCandidate(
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
        }
        return out.sortedByDescending { it.matchScore }
    }

    /** The release group on MusicBrainz that best matches the album. */
    private fun findReleaseGroup(artist: String, album: String, isCancelled: () -> Boolean): MbReleaseGroup? {
        val main = AlbumQueryUtil.mainArtist(artist)
        val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
        if (cleanAlb.isBlank()) return null
        val q = listOfNotNull(
            main.takeIf { it.isNotEmpty() }?.let { "artist:\"${escapeMb(it)}\"" },
            "releasegroup:\"${escapeMb(cleanAlb)}\"",
        ).joinToString(" AND ")
        val url = "https://musicbrainz.org/ws/2/release-group/?query=${URLEncoder.encode(q, "UTF-8")}&fmt=json&limit=5"
        val body = Net.getText(url, label = "MusicBrainz", pace = mbPacer, isCancelled = isCancelled) ?: return null
        return parseMusicBrainzReleaseGroup(body, artist, album)
    }

    /**
     * Front cover of the best matching release group. [withReleases] adds the front cover of each of
     * its releases (other countries, reissues, deluxe editions), up to [MAX_PER_SOURCE].
     */
    private fun searchCoverArtArchive(
        artist: String,
        album: String,
        isCancelled: () -> Boolean,
        withReleases: Boolean,
    ): List<StaticCoverCandidate> {
        val rg = findReleaseGroup(artist, album, isCancelled) ?: return emptyList()
        val caaBody = Net.getText("https://coverartarchive.org/release-group/${rg.id}", label = "Cover Art Archive", isCancelled = isCancelled)
        val groupCover = caaBody?.let { parseCaaImages(it, rg.title, rg.artist, rg.score) }
        if (!withReleases || isCancelled()) return listOfNotNull(groupCover)
        val relUrl = "https://musicbrainz.org/ws/2/release?release-group=${rg.id}&fmt=json&limit=50"
        val relBody = runCatching { Net.getText(relUrl, label = "MusicBrainz", pace = mbPacer, isCancelled = isCancelled) }.getOrNull()
        val releases = relBody?.let { runCatching { parseMusicBrainzReleaseCovers(it, rg) }.getOrNull() }.orEmpty()
        // The group's cover belongs to one of its releases: skip that release so it isn't listed twice
        val groupRelease = groupCover?.urlFor(StaticQuality.ORIGINAL)?.let { caaReleaseId.find(it)?.groupValues?.get(1) }
        return listOfNotNull(groupCover) + releases
            .filter { it.first != groupRelease }
            .take(MAX_PER_SOURCE)
            .map { it.second }
    }

    private val caaReleaseId = Regex("coverartarchive\\.org/release/([0-9a-f-]{36})/")

    /** Releases of [rg] with a front cover on Cover Art Archive, as (release id, candidate). */
    internal fun parseMusicBrainzReleaseCovers(body: String, rg: MbReleaseGroup): List<Pair<String, StaticCoverCandidate>> {
        val arr = JSONObject(body).optJSONArray("releases") ?: return emptyList()
        val out = ArrayList<Pair<String, StaticCoverCandidate>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optNonBlank("id") ?: continue
            if (o.optJSONObject("cover-art-archive")?.optBoolean("front", false) != true) continue
            val base = "https://coverartarchive.org/release/$id"
            out += id to StaticCoverCandidate(
                source = StaticSource.COVER_ART_ARCHIVE,
                title = o.optNonBlank("title") ?: rg.title,
                artist = rg.artist,
                previewUrl = "$base/front-500",
                urlsByQuality = mapOf(
                    StaticQuality.ORIGINAL to "$base/front",
                    StaticQuality.Q1500 to "$base/front",
                    StaticQuality.Q1000 to "$base/front-1200",
                    StaticQuality.Q600 to "$base/front-500",
                ),
                matchScore = rg.score,
            )
        }
        return out
    }

    private fun escapeMb(s: String): String = s.replace("\\", "\\\\").replace("\"", "\\\"")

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
            if (score <= 0) continue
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
