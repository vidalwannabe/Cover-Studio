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
    private val searchPool = Executors.newFixedThreadPool(6, ThreadFactory { r ->
        Thread(r, "static-cover").apply { isDaemon = true }
    })
    private const val ARTIST_ALBUMS_CACHE_MAX = 64
    private val artistAlbumsCache = object : LinkedHashMap<Long, List<ItunesArtistCollection>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<ItunesArtistCollection>>): Boolean =
            size > ARTIST_ALBUMS_CACHE_MAX
    }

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
        perSource: Int = 8,
        isCancelled: () -> Boolean = { false },
    ): List<StaticCoverCandidate> =
        searchAllCandidatesWithStatus(artist, album, enabledSources, perSource, isCancelled).candidates

    /** Same as [searchAllCandidates] plus whether any enabled source failed (so empty failures aren't cached). */
    fun searchAllCandidatesWithStatus(
        artist: String,
        album: String,
        enabledSources: Set<StaticSource>,
        perSource: Int = 8,
        isCancelled: () -> Boolean = { false },
        caaReleases: Boolean = false,
    ): StaticSearchResult {
        // The pick grid also gets other iTunes editions (one more request) and, when [caaReleases]
        // is on, the cover of each Cover Art Archive release (one more, slower MusicBrainz request)
        val (lists, hadError) = searchEverySource(
            artist, album, enabledSources, isCancelled, itunesEditions = true, caaReleases = caaReleases,
        )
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
        itunesEditions: Boolean = false,
        caaReleases: Boolean = false,
    ): Pair<List<List<StaticCoverCandidate>>, Boolean> {
        if (enabledSources.isEmpty()) return emptyList<List<StaticCoverCandidate>>() to false
        val hadError = AtomicBoolean(false)
        val tasks = mutableListOf<Callable<List<StaticCoverCandidate>>>()
        if (StaticSource.ITUNES in enabledSources) {
            tasks += Callable {
                runCatching { searchItunesAll(artist, album, isCancelled, withEditions = itunesEditions) }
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
                runCatching {
                    if (caaReleases) searchCoverArtArchiveAll(artist, album, isCancelled)
                    else listOfNotNull(searchCoverArtArchive(artist, album, isCancelled))
                }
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

    fun searchItunesAll(
        artist: String,
        album: String,
        isCancelled: () -> Boolean = { false },
        withEditions: Boolean = false,
    ): List<StaticCoverCandidate> {
        val main = AlbumQueryUtil.mainArtist(artist)
        val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
        val term = if (main.isNotEmpty()) "$main $cleanAlb" else cleanAlb
        if (term.isBlank()) return emptyList()
        val url = "https://itunes.apple.com/search?term=${URLEncoder.encode(term, "UTF-8")}&media=music&entity=album&limit=10"
        val body = Net.getText(url, label = "iTunes", pace = itunesPacer, isCancelled = isCancelled) ?: return emptyList()
        val found = parseItunesAll(body, artist, album)
        if (!withEditions || isCancelled()) return found
        // Other editions of the same album (deluxe, remaster, explicit) from the artist's catalog,
        // which the search often leaves out; only titles that match once edition tags are removed
        val artistId = runCatching { parseItunesSearchLookup(body, artist, album).fallbackArtistId }.getOrNull()
            ?: return found
        val lookupUrl = "https://itunes.apple.com/lookup?id=$artistId&entity=album&limit=200"
        val lookupBody = runCatching { Net.getText(lookupUrl, label = "iTunes", pace = itunesPacer, isCancelled = isCancelled) }
            .getOrNull() ?: return found
        val editions = runCatching { parseItunesAll(lookupBody, artist, album, minScore = 2) }.getOrDefault(emptyList())
        return (found + editions)
            .distinctBy { it.urlFor(StaticQuality.ORIGINAL) }
            .sortedByDescending { it.matchScore }
    }

    fun parseItunesResponse(body: String, artist: String, album: String): StaticCoverCandidate? =
        parseItunesAll(body, artist, album).firstOrNull()

    /** All matching iTunes albums, best match first. */
    fun parseItunesAll(body: String, artist: String, album: String, minScore: Int = 0): List<StaticCoverCandidate> {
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
            if (score < minScore) continue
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

    private fun normalizeAppleMusicUrl(rawUrl: String?): String? =
        rawUrl?.substringBefore('?')?.takeIf { it.contains("music.apple.com/") }

    internal fun searchItunesSearchLookup(
        artist: String,
        album: String,
        isCancelled: () -> Boolean = { false },
    ): ItunesSearchLookup {
        val main = AlbumQueryUtil.mainArtist(artist)
        val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
        val term = if (main.isNotEmpty()) "$main $cleanAlb" else cleanAlb
        if (term.isBlank()) return ItunesSearchLookup(emptyList(), null)
        val url = "https://itunes.apple.com/search?term=${URLEncoder.encode(term, "UTF-8")}&media=music&entity=album&limit=10"
        val body = Net.getText(url, label = "iTunes", pace = itunesPacer, isCancelled = isCancelled)
            ?: return ItunesSearchLookup(emptyList(), null)
        return parseItunesSearchLookup(body, artist, album)
    }

    internal fun parseItunesAlbumRefs(body: String, artist: String, album: String): List<ItunesAlbumRef> =
        parseItunesSearchLookup(body, artist, album).refs

    internal fun parseItunesSearchLookup(body: String, artist: String, album: String): ItunesSearchLookup {
        val arr = runCatching { JSONObject(body).optJSONArray("results") }.getOrNull()
            ?: return ItunesSearchLookup(emptyList(), null)
        val out = ArrayList<ItunesAlbumRef>()
        var fallbackArtistId: Long? = null
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val wrapper = o.optNonBlank("wrapperType")
            if (wrapper != null && wrapper != "collection") continue
            val collectionId = o.optLong("collectionId", -1L)
            if (collectionId <= 0L) continue
            val candAlbum = o.optNonBlank("collectionName") ?: continue
            val candArtist = o.optNonBlank("artistName") ?: continue
            if (!AlbumQueryUtil.sameArtist(candArtist, artist)) continue
            val artistId = o.optLong("artistId", -1L).takeIf { it > 0L }
            if (fallbackArtistId == null && artist.isNotBlank() && artistId != null) {
                fallbackArtistId = artistId
            }
            val score = AlbumQueryUtil.albumMatchScore(candAlbum, album)
            if (score < 2) continue
            out += ItunesAlbumRef(
                collectionId = collectionId,
                artistId = artistId,
                artist = candArtist,
                title = candAlbum,
                viewUrl = normalizeAppleMusicUrl(o.optNonBlank("collectionViewUrl")),
                isCleaned = o.optNonBlank("collectionExplicitness").equals("cleaned", ignoreCase = true),
                matchScore = score,
            )
        }
        val sorted = out.sortedWith(
            compareByDescending<ItunesAlbumRef> { it.matchScore }
                .thenBy { it.isCleaned }
                .thenByDescending { it.collectionId },
        )
        return ItunesSearchLookup(sorted, fallbackArtistId)
    }

    internal fun lookupArtistAlbums(
        artistId: Long,
        isCancelled: () -> Boolean = { false },
    ): List<ItunesArtistCollection> {
        synchronized(artistAlbumsCache) {
            artistAlbumsCache[artistId]?.let { return it }
        }
        val url = "https://itunes.apple.com/lookup?id=$artistId&entity=album&limit=200"
        val body = Net.getText(url, label = "iTunes", pace = itunesPacer, isCancelled = isCancelled)
            ?: return emptyList()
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
            val score = AlbumQueryUtil.albumMatchScore(col.title, album)
            if (score < 2) continue
            if (col.collectionId !in merged) {
                merged[col.collectionId] = ItunesAlbumRef(
                    collectionId = col.collectionId,
                    artistId = col.artistId,
                    artist = col.artist,
                    title = col.title,
                    viewUrl = col.viewUrl,
                    isCleaned = col.isCleaned,
                    matchScore = score,
                )
            }
        }
        val sorted = merged.values.sortedWith(
            compareBy<ItunesAlbumRef> { it.isCleaned }
                .thenByDescending { ref ->
                    !AlbumQueryUtil.cleanAlbum(ref.title).equals(ref.title.trim(), ignoreCase = true)
                }
                .thenByDescending { it.collectionId },
        )
        val seenTitles = HashSet<String>()
        val out = ArrayList<ItunesAlbumRef>()
        for (ref in sorted) {
            val normTitle = AlbumQueryUtil.norm(ref.title)
            if (seenTitles.add(normTitle)) {
                out += ref
                if (out.size >= maxUrls) break
            }
        }
        return out
    }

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

    /**
     * Front covers of the best matching release group: the group's own cover first, then the front
     * cover of each of its releases (other countries, reissues, deluxe editions), up to [maxReleases].
     */
    fun searchCoverArtArchiveAll(
        artist: String,
        album: String,
        isCancelled: () -> Boolean = { false },
        maxReleases: Int = 8,
    ): List<StaticCoverCandidate> {
        val main = AlbumQueryUtil.mainArtist(artist)
        val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
        if (cleanAlb.isBlank()) return emptyList()
        val q = if (main.isNotEmpty()) {
            "artist:\"${escapeMb(main)}\" AND releasegroup:\"${escapeMb(cleanAlb)}\""
        } else {
            "releasegroup:\"${escapeMb(cleanAlb)}\""
        }
        val mbUrl = "https://musicbrainz.org/ws/2/release-group/?query=${URLEncoder.encode(q, "UTF-8")}&fmt=json&limit=5"
        val mbBody = Net.getText(mbUrl, label = "MusicBrainz", pace = mbPacer, isCancelled = isCancelled) ?: return emptyList()
        val rg = parseMusicBrainzReleaseGroup(mbBody, artist, album) ?: return emptyList()
        val caaBody = Net.getText("https://coverartarchive.org/release-group/${rg.id}", label = "Cover Art Archive", isCancelled = isCancelled)
        val groupCover = caaBody?.let { runCatching { parseCaaImages(it, rg.title, rg.artist, rg.score) }.getOrNull() }
        if (isCancelled()) return listOfNotNull(groupCover)
        val relUrl = "https://musicbrainz.org/ws/2/release?release-group=${rg.id}&fmt=json&limit=50"
        val relBody = runCatching { Net.getText(relUrl, label = "MusicBrainz", pace = mbPacer, isCancelled = isCancelled) }.getOrNull()
        val releases = relBody?.let { runCatching { parseMusicBrainzReleaseCovers(it, rg) }.getOrNull() }.orEmpty()
        // The group's cover belongs to one of its releases: skip that release so it isn't listed twice
        val groupRelease = groupCover?.urlFor(StaticQuality.ORIGINAL)?.let { caaReleaseId.find(it)?.groupValues?.get(1) }
        return listOfNotNull(groupCover) + releases
            .filter { it.first != groupRelease }
            .take(maxReleases)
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
