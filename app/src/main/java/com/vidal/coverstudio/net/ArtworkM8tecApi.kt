package com.vidal.coverstudio.net

import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import org.json.JSONObject

data class AnimatedArtworkResult(
    val artist: String,
    val album: String,
    val squareUrl: String?,
    val tallUrl: String?,
    val squareVariants: List<AnimatedVariant>,
    val tallVariants: List<AnimatedVariant>,
) {
    val hasSquare: Boolean get() = squareVariants.isNotEmpty()
    val hasTall: Boolean get() = tallVariants.isNotEmpty()
    fun variantsFor(tall: Boolean): List<AnimatedVariant> = if (tall) tallVariants else squareVariants
}

/**
 * Client for artwork.m8tec.top animated artwork API (`/api/v1/artwork/search` and `/api/v1/artwork/url`).
 * Fetches both Square and Tall master playlists so the user can switch variants in the card.
 */
object ArtworkM8tecApi {
    private const val BASE = "https://artwork.m8tec.top"

    /** Minimum gap between m8tec requests in long runs (availability check, batch download). */
    const val REQUEST_INTERVAL_MS = 334L

    private val playlistPool = Executors.newFixedThreadPool(4, ThreadFactory { r ->
        Thread(r, "m8tec-hls").apply { isDaemon = true }
    })

    /** Result of a lookup that tells "not on the server" apart from "couldn't reach it". */
    sealed class Lookup {
        data class Found(val result: AnimatedArtworkResult) : Lookup()
        data object NotFound : Lookup()
        data object Failed : Lookup()
    }

    enum class Availability { AVAILABLE, MISSING, FAILED, RATE_LIMITED }

    private fun buildAttempts(artist: String, album: String): List<Pair<String, String>> = buildList {
        add(artist.trim() to album.trim())
        val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
        val mainArt = AlbumQueryUtil.mainArtist(artist)
        if (cleanAlb != album.trim() || mainArt != artist.trim()) {
            add(mainArt to cleanAlb)
        }
    }.distinct()

    private sealed class QueryResponse {
        data class Json(val artist: String, val album: String, val json: JSONObject) : QueryResponse()
        data object Empty : QueryResponse()
        data object Failed : QueryResponse()
        data object RateLimited : QueryResponse()
    }

    private sealed class SearchOutcome<out T> {
        data class Hit<T>(val value: T) : SearchOutcome<T>()
        data object NotFound : SearchOutcome<Nothing>()
        data object Failed : SearchOutcome<Nothing>()
        data object RateLimited : SearchOutcome<Nothing>()
    }

    private fun fetchArtworkJson(
        endpointUrl: String,
        art: String,
        alb: String,
        pace: (() -> Boolean) -> Unit,
        isCancelled: () -> Boolean,
    ): QueryResponse {
        if (isCancelled()) return QueryResponse.Failed
        val body = try {
            Net.getText(
                endpointUrl,
                label = "artwork.m8tec.top",
                pace = pace,
                isCancelled = isCancelled,
            )
        } catch (e: HttpStatusException) {
            return if (e.code == 429) QueryResponse.RateLimited else QueryResponse.Failed
        } catch (_: Exception) {
            return QueryResponse.Failed
        } ?: return QueryResponse.Empty
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return QueryResponse.Empty
        return QueryResponse.Json(art, alb, json)
    }

    private fun querySearchJson(
        art: String,
        alb: String,
        pace: (() -> Boolean) -> Unit,
        isCancelled: () -> Boolean,
    ): QueryResponse {
        if (alb.isEmpty()) return QueryResponse.Empty
        val encArt = URLEncoder.encode(art, "UTF-8")
        val encAlb = URLEncoder.encode(alb, "UTF-8")
        return fetchArtworkJson(
            "$BASE/api/v1/artwork/search?artist=$encArt&album=$encAlb",
            art,
            alb,
            pace,
            isCancelled,
        )
    }

    private fun queryUrlJson(
        appleMusicUrl: String,
        art: String,
        alb: String,
        pace: (() -> Boolean) -> Unit,
        isCancelled: () -> Boolean,
    ): QueryResponse {
        val encUrl = URLEncoder.encode(appleMusicUrl, "UTF-8")
        return fetchArtworkJson(
            "$BASE/api/v1/artwork/url?url=$encUrl",
            art,
            alb,
            pace,
            isCancelled,
        )
    }

    internal fun matchesSearchResponse(json: JSONObject, targetArtist: String, targetAlbum: String): Boolean {
        val respArtist = json.optNonBlank("artist")
        if (respArtist != null && targetArtist.isNotBlank() && !AlbumQueryUtil.sameArtist(respArtist, targetArtist)) {
            return false
        }
        val respAlbum = json.optNonBlank("album")
        if (respAlbum != null && targetAlbum.isNotBlank() && AlbumQueryUtil.albumMatchScore(respAlbum, targetAlbum) < 2) {
            return false
        }
        return true
    }

    /**
     * Searches `/search` with the tagged and the cleaned names. With [deep] on, a genuine miss also
     * tries the iTunes canonical names and up to 4 Apple Music edition URLs on `/url`.
     */
    private fun <T> forEachSearchHit(
        artist: String,
        album: String,
        pace: (() -> Boolean) -> Unit,
        isCancelled: () -> Boolean,
        deep: Boolean,
        handle: (QueryResponse.Json) -> T?,
    ): SearchOutcome<T> {
        val tried = buildAttempts(artist, album)
        var failed = false
        fun handleResponse(res: QueryResponse): Pair<Boolean, T?> =
            when (res) {
                QueryResponse.RateLimited -> true to null
                QueryResponse.Failed -> { failed = true; false to null }
                QueryResponse.Empty -> false to null
                is QueryResponse.Json -> false to handle(res)
            }
        fun handleSearchResponse(res: QueryResponse): Pair<Boolean, T?> =
            if (res is QueryResponse.Json && !matchesSearchResponse(res.json, artist, album)) {
                false to null
            } else {
                handleResponse(res)
            }
        for ((art, alb) in tried) {
            val (rateLimited, value) = handleSearchResponse(querySearchJson(art, alb, pace, isCancelled))
            if (rateLimited) return SearchOutcome.RateLimited
            if (value != null) return SearchOutcome.Hit(value)
        }
        // Deep search: collab/multi-artist albums and alternate editions (e.g. Expanded Edition) can miss
        // `/search` on artwork.m8tec.top: retry `/search` with canonical iTunes artist/album once, then probe
        // ranked Apple Music edition URLs via `/api/v1/artwork/url` on genuine 404 misses.
        if (deep && !failed && !isCancelled()) {
            val search = runCatching {
                StaticCoverApi.searchItunesSearchLookup(artist, album, isCancelled)
            }.getOrDefault(ItunesSearchLookup(emptyList(), null))
            val searchRefs = search.refs
            val canonical = searchRefs.firstOrNull()
            if (canonical != null) {
                val canonArt = canonical.artist.trim()
                val canonAlb = canonical.title.trim()
                val alreadyTried = tried.any { (a, b) -> a.equals(canonArt, true) && b.equals(canonAlb, true) }
                if (!alreadyTried && canonArt.isNotEmpty() && canonAlb.isNotEmpty()) {
                    val (rateLimited, value) = handleSearchResponse(querySearchJson(canonArt, canonAlb, pace, isCancelled))
                    if (rateLimited) return SearchOutcome.RateLimited
                    if (value != null) return SearchOutcome.Hit(value)
                }
            }
            if (!failed && !isCancelled()) {
                val artistId = searchRefs.firstNotNullOfOrNull { it.artistId } ?: search.fallbackArtistId
                val artistCollections = if (artistId != null) {
                    runCatching { StaticCoverApi.lookupArtistAlbums(artistId, isCancelled) }
                        .getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                val editionUrls = StaticCoverApi.rankEditionUrls(searchRefs, artistCollections, artist, album)
                for (ref in editionUrls) {
                    val url = ref.viewUrl ?: continue
                    val (rateLimited, value) = handleResponse(queryUrlJson(url, ref.artist, ref.title, pace, isCancelled))
                    if (rateLimited) return SearchOutcome.RateLimited
                    if (value != null) return SearchOutcome.Hit(value)
                    if (failed || isCancelled()) break
                }
            }
        }
        return if (failed || isCancelled()) SearchOutcome.Failed else SearchOutcome.NotFound
    }

    /**
     * Only asks whether the album has animated artwork: up to two `/search` attempts, plus with [deep]
     * the iTunes canonical retry and Apple Music edition `/url` fallback on genuine misses, without
     * loading HLS playlists. [pace] runs before each m8tec request.
     */
    fun checkAvailability(
        artist: String,
        album: String,
        pace: (() -> Boolean) -> Unit,
        deep: Boolean,
        isCancelled: () -> Boolean = { false },
    ): Availability = when (
        val outcome = forEachSearchHit(artist, album, pace, isCancelled, deep) { res ->
            val hasUrl = !res.json.optNonBlank("url").isNullOrBlank() || !res.json.optNonBlank("url_tall").isNullOrBlank()
            if (hasUrl) Availability.AVAILABLE else null
        }
    ) {
        is SearchOutcome.Hit -> outcome.value
        SearchOutcome.RateLimited -> Availability.RATE_LIMITED
        SearchOutcome.Failed -> Availability.FAILED
        SearchOutcome.NotFound -> Availability.MISSING
    }

    /**
     * [pace] runs before each m8tec search request; long runs pass a shared [Net.pacer].
     * [deep] adds the iTunes and Apple Music edition fallbacks (Settings > Deep search).
     */
    fun lookup(
        artist: String,
        album: String,
        deep: Boolean,
        isCancelled: () -> Boolean = { false },
        pace: (() -> Boolean) -> Unit = {},
    ): Lookup = when (
        val outcome = forEachSearchHit(artist, album, pace, isCancelled, deep) { res ->
            val json = res.json
            val square = json.optNonBlank("url")
            val tall = json.optNonBlank("url_tall")
            if (square.isNullOrBlank() && tall.isNullOrBlank()) return@forEachSearchHit null

            val (squareVariants, tallVariants) = fetchVariantsPair(square, tall, isCancelled)
            // The server lists artwork but its playlists didn't load: not proof the album has none
            if (squareVariants.isEmpty() && tallVariants.isEmpty()) return@forEachSearchHit Lookup.Failed

            Lookup.Found(
                AnimatedArtworkResult(
                    artist = json.optNonBlank("artist") ?: res.artist,
                    album = json.optNonBlank("album") ?: res.album,
                    squareUrl = square,
                    tallUrl = tall,
                    squareVariants = squareVariants,
                    tallVariants = tallVariants,
                ),
            )
        }
    ) {
        is SearchOutcome.Hit -> outcome.value
        SearchOutcome.RateLimited, SearchOutcome.Failed -> Lookup.Failed
        SearchOutcome.NotFound -> Lookup.NotFound
    }

    private fun fetchVariantsPair(
        squareUrl: String?,
        tallUrl: String?,
        isCancelled: () -> Boolean,
    ): Pair<List<AnimatedVariant>, List<AnimatedVariant>> {
        if (!squareUrl.isNullOrBlank() && !tallUrl.isNullOrBlank()) {
            val fSq = playlistPool.submit(Callable { parseMasterUrl(squareUrl, isCancelled) })
            val fTall = playlistPool.submit(Callable { parseMasterUrl(tallUrl, isCancelled) })
            return (runCatching { fSq.get() }.getOrDefault(emptyList())) to
                (runCatching { fTall.get() }.getOrDefault(emptyList()))
        }
        return parseMasterUrl(squareUrl, isCancelled) to parseMasterUrl(tallUrl, isCancelled)
    }

    private fun parseMasterUrl(masterUrl: String?, isCancelled: () -> Boolean): List<AnimatedVariant> {
        if (masterUrl.isNullOrBlank() || isCancelled()) return emptyList()
        val masterBody = runCatching {
            Net.getText(masterUrl, label = "Apple HLS", isCancelled = isCancelled)
        }.getOrNull() ?: return emptyList()
        return HlsParser.parseMaster(masterUrl, masterBody)
    }

    fun downloadMp4(
        variant: AnimatedVariant,
        destFile: File,
        onProgress: (Float) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val variantBody = Net.getText(variant.streamUrl, label = "Apple HLS Variant", isCancelled = isCancelled)
            ?: error("Could not load stream playlist")
        when (val media = HlsParser.parseVariant(variant.streamUrl, variantBody)) {
            is HlsMedia.SingleFile -> {
                Net.downloadToFile(
                    url = media.mp4Url,
                    destFile = destFile,
                    label = "Animated Artwork MP4",
                    onProgress = { done, total ->
                        if (total > 0) onProgress((done.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                    },
                    isCancelled = isCancelled,
                )
            }
            is HlsMedia.Segments -> {
                val allUrls = listOfNotNull(media.initUrl) + media.segmentUrls
                if (allUrls.isEmpty()) error("No media segments found in playlist")
                destFile.parentFile?.mkdirs()
                FileOutputStream(destFile).use { out ->
                    allUrls.forEachIndexed { idx, segUrl ->
                        Net.appendUrlToStream(segUrl, out, label = "HLS Segment", isCancelled = isCancelled)
                        onProgress(((idx + 1).toFloat() / allUrls.size.toFloat()).coerceIn(0f, 1f))
                    }
                }
            }
        }
    }
}
