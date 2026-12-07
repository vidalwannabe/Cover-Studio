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
 * Client for artwork.m8tec.top animated artwork API (`/api/v1/artwork/search`).
 * Fetches both Square and Tall master playlists so the user can switch variants in the card.
 */
object ArtworkM8tecApi {
    private const val BASE = "https://artwork.m8tec.top"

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

    private fun canonicalFallback(
        artist: String,
        album: String,
        tried: List<Pair<String, String>>,
        isCancelled: () -> Boolean,
    ): Pair<String, String>? {
        val cand = runCatching { StaticCoverApi.searchItunes(artist, album, isCancelled) }.getOrNull()
            ?: return null
        if (cand.matchScore < 2) return null
        val canonArt = cand.artist.trim()
        val canonAlb = cand.title.trim()
        if (canonArt.isEmpty() || canonAlb.isEmpty()) return null
        val alreadyTried = tried.any { (a, b) -> a.equals(canonArt, true) && b.equals(canonAlb, true) }
        return if (alreadyTried) null else (canonArt to canonAlb)
    }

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

    private fun querySearchJson(
        art: String,
        alb: String,
        pace: (() -> Boolean) -> Unit,
        isCancelled: () -> Boolean,
    ): QueryResponse {
        if (isCancelled()) return QueryResponse.Failed
        if (alb.isEmpty()) return QueryResponse.Empty
        val encArt = URLEncoder.encode(art, "UTF-8")
        val encAlb = URLEncoder.encode(alb, "UTF-8")
        val body = try {
            Net.getText(
                "$BASE/api/v1/artwork/search?artist=$encArt&album=$encAlb",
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

    private fun <T> forEachSearchHit(
        artist: String,
        album: String,
        pace: (() -> Boolean) -> Unit,
        isCancelled: () -> Boolean,
        handle: (QueryResponse.Json) -> T?,
    ): SearchOutcome<T> {
        val tried = buildAttempts(artist, album)
        var failed = false
        fun queryPair(art: String, alb: String): Pair<Boolean, T?> =
            when (val res = querySearchJson(art, alb, pace, isCancelled)) {
                QueryResponse.RateLimited -> true to null
                QueryResponse.Failed -> { failed = true; false to null }
                QueryResponse.Empty -> false to null
                is QueryResponse.Json -> false to handle(res)
            }
        for ((art, alb) in tried) {
            val (rateLimited, value) = queryPair(art, alb)
            if (rateLimited) return SearchOutcome.RateLimited
            if (value != null) return SearchOutcome.Hit(value)
        }
        // Collab/multi-artist albums tagged under one main artist miss exact cache lookup on artwork.m8tec.top;
        // resolve Apple Music's canonical artist/album via iTunes Search and retry once on genuine 404 misses
        if (!failed && !isCancelled()) {
            val fallback = canonicalFallback(artist, album, tried, isCancelled)
            if (fallback != null) {
                val (rateLimited, value) = queryPair(fallback.first, fallback.second)
                if (rateLimited) return SearchOutcome.RateLimited
                if (value != null) return SearchOutcome.Hit(value)
            }
        }
        return if (failed || isCancelled()) SearchOutcome.Failed else SearchOutcome.NotFound
    }

    /**
     * Only asks whether the album has animated artwork: up to two search attempts, plus an iTunes
     * canonical artist/album fallback on genuine misses, without loading the HLS playlists.
     * [pace] runs before each m8tec request.
     */
    fun checkAvailability(
        artist: String,
        album: String,
        pace: (() -> Boolean) -> Unit,
        isCancelled: () -> Boolean = { false },
    ): Availability = when (
        val outcome = forEachSearchHit(artist, album, pace, isCancelled) { res ->
            val hasUrl = !res.json.optNonBlank("url").isNullOrBlank() || !res.json.optNonBlank("url_tall").isNullOrBlank()
            if (hasUrl) Availability.AVAILABLE else null
        }
    ) {
        is SearchOutcome.Hit -> outcome.value
        SearchOutcome.RateLimited -> Availability.RATE_LIMITED
        SearchOutcome.Failed -> Availability.FAILED
        SearchOutcome.NotFound -> Availability.MISSING
    }

    fun lookup(
        artist: String,
        album: String,
        isCancelled: () -> Boolean = { false },
    ): Lookup = when (
        val outcome = forEachSearchHit(artist, album, {}, isCancelled) { res ->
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
