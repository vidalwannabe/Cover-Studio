package com.vidal.coverstudio.net

import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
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
 * Client for artwork.m8tec.top animated cover API (`/api/v1/artwork/search`).
 * Fetches both Square and Tall master playlists so the user can switch variants in the card.
 */
object ArtworkM8tecApi {
    private const val BASE = "https://artwork.m8tec.top"

    /** Result of a lookup that tells "not on the server" apart from "couldn't reach it". */
    sealed class Lookup {
        data class Found(val result: AnimatedArtworkResult) : Lookup()
        data object NotFound : Lookup()
        data object Failed : Lookup()
    }

    enum class Availability { AVAILABLE, MISSING, FAILED, RATE_LIMITED }

    /**
     * Only asks whether the album has animated artwork: one search request (two when a cleaned-up
     * name is worth a second try), without loading the HLS playlists. [pace] runs before each request.
     */
    fun checkAvailability(
        artist: String,
        album: String,
        pace: () -> Unit,
        isCancelled: () -> Boolean = { false },
    ): Availability {
        val attempts = buildList {
            add(artist.trim() to album.trim())
            val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
            val mainArt = AlbumQueryUtil.mainArtist(artist)
            if (cleanAlb != album.trim() || mainArt != artist.trim()) add(mainArt to cleanAlb)
        }.distinct()
        var failed = false
        for ((art, alb) in attempts) {
            if (isCancelled()) return Availability.FAILED
            if (alb.isEmpty()) continue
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
                if (e.code == 429) return Availability.RATE_LIMITED
                failed = true
                null
            } catch (_: Exception) {
                failed = true
                null
            } ?: continue
            val json = runCatching { JSONObject(body) }.getOrNull() ?: continue
            if (!json.optNonBlank("url").isNullOrBlank() || !json.optNonBlank("url_tall").isNullOrBlank()) {
                return Availability.AVAILABLE
            }
        }
        return if (failed || isCancelled()) Availability.FAILED else Availability.MISSING
    }

    fun search(
        artist: String,
        album: String,
        isCancelled: () -> Boolean = { false },
    ): AnimatedArtworkResult? = (lookup(artist, album, isCancelled) as? Lookup.Found)?.result

    fun lookup(
        artist: String,
        album: String,
        isCancelled: () -> Boolean = { false },
    ): Lookup {
        var failed = false
        val attempts = buildList {
            add(artist.trim() to album.trim())
            val cleanAlb = AlbumQueryUtil.cleanAlbum(album)
            val mainArt = AlbumQueryUtil.mainArtist(artist)
            if (cleanAlb != album.trim() || mainArt != artist.trim()) {
                add(mainArt to cleanAlb)
            }
        }.distinct()

        for ((art, alb) in attempts) {
            if (isCancelled()) return Lookup.Failed
            if (alb.isEmpty()) continue
            val encArt = URLEncoder.encode(art, "UTF-8")
            val encAlb = URLEncoder.encode(alb, "UTF-8")
            val body = try {
                Net.getText(
                    "$BASE/api/v1/artwork/search?artist=$encArt&album=$encAlb",
                    label = "artwork.m8tec.top",
                    isCancelled = isCancelled,
                )
            } catch (_: Exception) {
                failed = true
                null
            } ?: continue

            val json = runCatching { JSONObject(body) }.getOrNull() ?: continue
            val square = json.optNonBlank("url")
            val tall = json.optNonBlank("url_tall")
            if (square.isNullOrBlank() && tall.isNullOrBlank()) continue

            val (squareVariants, tallVariants) = fetchVariantsPair(square, tall, isCancelled)
            // The server lists artwork but its playlists didn't load: not proof the album has none
            if (squareVariants.isEmpty() && tallVariants.isEmpty()) {
                failed = true
                continue
            }

            return Lookup.Found(
                AnimatedArtworkResult(
                    artist = json.optNonBlank("artist") ?: art,
                    album = json.optNonBlank("album") ?: alb,
                    squareUrl = square,
                    tallUrl = tall,
                    squareVariants = squareVariants,
                    tallVariants = tallVariants,
                ),
            )
        }
        return if (failed || isCancelled()) Lookup.Failed else Lookup.NotFound
    }

    private fun fetchVariantsPair(
        squareUrl: String?,
        tallUrl: String?,
        isCancelled: () -> Boolean,
    ): Pair<List<AnimatedVariant>, List<AnimatedVariant>> {
        if (!squareUrl.isNullOrBlank() && !tallUrl.isNullOrBlank()) {
            val pool = Executors.newFixedThreadPool(2)
            return try {
                val fSq = pool.submit(Callable { parseMasterUrl(squareUrl, isCancelled) })
                val fTall = pool.submit(Callable { parseMasterUrl(tallUrl, isCancelled) })
                (runCatching { fSq.get() }.getOrDefault(emptyList())) to
                    (runCatching { fTall.get() }.getOrDefault(emptyList()))
            } finally {
                pool.shutdownNow()
            }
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
                    label = "Animated Cover MP4",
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
