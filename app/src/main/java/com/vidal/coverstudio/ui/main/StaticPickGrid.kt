package com.vidal.coverstudio.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.provider.DocumentsContract
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.StaticPrefetch
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.net.Net
import com.vidal.coverstudio.net.StaticCoverCandidate
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.scan.CoverMetadata
import com.vidal.coverstudio.ui.components.PanelHeader
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.LocalAppTones
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * "Pick up on the go": every static cover found, two per row with its real size below,
 * scrolling when there are many. Tapping one saves it right away.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StaticPickGrid(
    candidates: List<StaticCoverCandidate>,
    current: Track?,
    quality: StaticQuality,
    format: StaticFormat,
    fileNameBase: String,
    onBack: () -> Unit,
    onPick: (StaticCoverCandidate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxWidth()) {
        PanelHeader(
            title = "Pick a cover",
            subtitle = (if (candidates.size == 1) "1 cover found" else "${candidates.size} covers found") + "  ·  saves as $fileNameBase.${format.ext}",
            onBack = onBack,
        )
        Spacer(Modifier.height(10.dp))
        // The last row rests as far up as the card's side inset
        StaticPickGridBody(candidates, quality, onPick, bottomPadding = 16.dp, current = current)
    }
}

/**
 * Scrolling grid of static covers with their real size, in [PICK_COLUMNS] columns; shared with the
 * batch dock.
 * Before the grid shows, only the first bytes of each file are read, enough for its width and
 * height, so the covers are listed from the largest to the smallest (3000×3000 before
 * 1400×1400). Thumbnails come from the small preview images; the full file is downloaded only
 * for the cover that is picked.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StaticPickGridBody(
    candidates: List<StaticCoverCandidate>,
    quality: StaticQuality,
    onPick: (StaticCoverCandidate) -> Unit,
    maxHeightFraction: Float = 0.6f,
    bottomPadding: Dp = 0.dp,
    /** A track holding the album's current static cover; it shows first, set apart from the results. */
    current: Track? = null,
) {
    val maxH = LocalConfiguration.current.screenHeightDp.dp * maxHeightFraction
    // Sizes come from the session cache: the card starts reading them right after its search, so
    // the grid usually opens at once; otherwise it waits for the last one, to order the covers
    val cachedSizes = remember(candidates, quality) { StaticPickCache.cachedSizes(candidates, quality) }
    val sizes by produceState(cachedSizes, candidates, quality) {
        value = cachedSizes
        if (cachedSizes != null) return@produceState
        value = coroutineScope {
            candidates
                .map { it.urlFor(quality) to it.source.label }
                .distinctBy { it.first }
                .map { (url, label) -> async { url to StaticPickCache.size(url, label).await() } }
                .awaitAll()
                .toMap()
        }
    }
    val loaded = sizes
    if (loaded == null) {
        Box(
            Modifier.fillMaxWidth().padding(bottom = bottomPadding).height(160.dp),
            contentAlignment = Alignment.Center,
        ) {
            LoadingIndicator(modifier = Modifier.size(40.dp))
        }
        return
    }
    // Largest first, then covers of unknown size, then those that failed. Ties keep the source order
    val ordered = remember(candidates, quality, loaded) {
        candidates.sortedByDescending { c ->
            val size = loaded[c.urlFor(quality)]
            when {
                size == null || !size.reachable -> -1L
                size.known -> size.width.toLong() * size.height
                else -> 0L
            }
        }
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(PICK_COLUMNS),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = bottomPadding),
        modifier = Modifier.fillMaxWidth().heightIn(max = maxH),
    ) {
        if (current != null) {
            item(key = "current") { CurrentPickCell(current) }
        }
        items(ordered, key = { it.urlFor(StaticQuality.ORIGINAL) }) { cand ->
            PickCell(cand, quality, loaded[cand.urlFor(quality)] ?: PickSize.UNREACHABLE, onPick)
        }
    }
}

/** Column count of the static pick grid. */
private const val PICK_COLUMNS = 2

/** Size line of a pick cell: "3000×3000", or "Size unknown". */
private fun pickSizeLabel(width: Int, height: Int): String =
    if (width <= 0 || height <= 0) "Size unknown" else "$width×$height"

/** Real size of a cover file, read from its first bytes; [reachable] is false when it couldn't be read. */
internal class PickSize(val width: Int, val height: Int, val reachable: Boolean) {
    val known: Boolean get() = width > 0 && height > 0

    companion object {
        val UNREACHABLE = PickSize(0, 0, reachable = false)
    }
}

/**
 * Session cache of what the pick grid shows for each static cover: its real size and its preview
 * thumbnail, by URL. The card fills it in the background as soon as its search ends ([prefetch]),
 * so Browse opens ready; the grid, the card header and the batch dock all read from it. Requests
 * run a few at a time on their own scope, so a fetch keeps going (and lands here) when the screen
 * that asked for it closes. Failed reads aren't kept, so they're tried again next time.
 */
internal object StaticPickCache {
    /** Thumbnails kept in memory; about 0.5 MB each at [THUMB_PX]. */
    private const val MAX_THUMB_BYTES = 24 * 1024 * 1024
    private const val THUMB_PX = 360

    // A few requests at a time, so a long list doesn't open a connection per cover at once
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(6))

    private val sizes = ConcurrentHashMap<String, PickSize>()
    private val sizesInFlight = ConcurrentHashMap<String, Deferred<PickSize>>()

    private val lock = Any()
    private val thumbs = LinkedHashMap<String, ImageBitmap>(16, 0.75f, true)
    private var thumbBytes = 0
    private val thumbsInFlight = ConcurrentHashMap<String, Deferred<ImageBitmap?>>()

    /** Every size [candidates] need at [quality], or null while one is still unknown. */
    fun cachedSizes(candidates: List<StaticCoverCandidate>, quality: StaticQuality): Map<String, PickSize>? {
        val out = HashMap<String, PickSize>()
        for (c in candidates) {
            val url = c.urlFor(quality)
            out[url] = sizes[url] ?: return null
        }
        return out
    }

    fun size(url: String, label: String): Deferred<PickSize> {
        sizes[url]?.let { return CompletableDeferred(it) }
        val job = sizesInFlight.computeIfAbsent(url) {
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    probePickSize(url, label).also { if (it.reachable) sizes[url] = it }
                } finally {
                    sizesInFlight.remove(url)
                }
            }
        }
        job.start()
        return job
    }

    fun cachedThumb(url: String): ImageBitmap? = synchronized(lock) { thumbs[url] }

    /** The preview thumbnail at [url]; null when it couldn't be loaded. */
    fun thumb(url: String, label: String): Deferred<ImageBitmap?> {
        if (url.isBlank()) return CompletableDeferred(null)
        cachedThumb(url)?.let { return CompletableDeferred(it) }
        val job = thumbsInFlight.computeIfAbsent(url) {
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    loadPickThumb(url, label)?.let { bmp ->
                        val img = bmp.asImageBitmap()
                        putThumb(url, img)
                        img
                    }
                } finally {
                    thumbsInFlight.remove(url)
                }
            }
        }
        job.start()
        return job
    }

    private fun putThumb(url: String, img: ImageBitmap) = synchronized(lock) {
        fun bytesOf(i: ImageBitmap) = i.asAndroidBitmap().byteCount
        thumbs.put(url, img)?.let { thumbBytes -= bytesOf(it) }
        thumbBytes += bytesOf(img)
        val it = thumbs.entries.iterator()
        while (thumbBytes > MAX_THUMB_BYTES && it.hasNext()) {
            val oldest = it.next()
            if (oldest.key == url) continue
            thumbBytes -= bytesOf(oldest.value)
            it.remove()
        }
    }

    /**
     * Starts reading the sizes and thumbnails of [candidates] in the background, [first]'s
     * thumbnail ahead of the rest (it's the one the card header shows).
     */
    fun prefetch(candidates: List<StaticCoverCandidate>, quality: StaticQuality, first: StaticCoverCandidate) {
        thumb(first.previewUrl, first.source.label)
        for (c in candidates) {
            thumb(c.previewUrl, c.source.label)
            size(c.urlFor(quality), c.source.label)
        }
    }

    /** Downloads the small preview image (500–600 px) and scales it to about [THUMB_PX]. */
    private fun loadPickThumb(url: String, label: String): Bitmap? {
        val bytes = runCatching { Net.getBytes(url, label = label) }.getOrNull() ?: return null
        val bmp = CoverFiles.decodeSampled(bytes, THUMB_PX) ?: return null
        val side = minOf(bmp.width, bmp.height)
        if (side <= THUMB_PX * 5 / 4) return bmp
        val k = THUMB_PX.toFloat() / side
        return Bitmap.createScaledBitmap(bmp, (bmp.width * k).roundToInt(), (bmp.height * k).roundToInt(), true)
    }
}

/** A thumbnail read from [StaticPickCache]; [image] is null when it couldn't be loaded. */
internal class PickThumb(val image: ImageBitmap?)

/** The preview thumbnail at [url]: null while it loads, then the image or a failure. */
@Composable
internal fun rememberPickThumb(url: String, label: String): PickThumb? {
    val cached = remember(url) { StaticPickCache.cachedThumb(url)?.let { PickThumb(it) } }
    val thumb by produceState(cached, url) {
        value = cached
        if (cached != null) return@produceState
        value = PickThumb(StaticPickCache.thumb(url, label).await())
    }
    return thumb
}

/**
 * Reads the start of the file to learn its width and height. 64 KB is enough for PNG and for
 * most JPEGs; a JPEG with large metadata before its size gets a second, longer read, and as a
 * last resort the whole file is downloaded (kept for the pick, so it isn't fetched twice).
 */
private fun probePickSize(url: String, label: String): PickSize {
    fun read(bytes: ByteArray) = CoverMetadata.probeImageBytes(bytes).let { PickSize(it.width, it.height, reachable = true) }
    for (limit in intArrayOf(64 * 1024, 512 * 1024)) {
        val head = runCatching { Net.getHead(url, limit, label) }.getOrNull() ?: return PickSize.UNREACHABLE
        val size = read(head)
        // The whole file fit and still has no readable size: a longer read won't help
        if (size.known || head.size < limit) return size
    }
    return read(runCatching { StaticPrefetch.fetch(url, label) }.getOrNull() ?: ByteArray(0))
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PickCell(
    cand: StaticCoverCandidate,
    quality: StaticQuality,
    size: PickSize,
    onPick: (StaticCoverCandidate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    val thumb = rememberPickThumb(cand.previewUrl, cand.source.label)
    val failed = !size.reachable
    val sizeLabel = when {
        failed -> "Not available"
        else -> {
            val max = quality.maxPx
            val big = maxOf(size.width, size.height)
            val k = if (max != null && big > max) max.toFloat() / big else 1f
            pickSizeLabel((size.width * k).toInt(), (size.height * k).toInt())
        }
    }
    Surface(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onPick(cand)
        },
        enabled = !failed,
        shape = RoundedCornerShape(18.dp),
        color = surfaces.inset,
        modifier = Modifier.fillMaxWidth().semantics {
            contentDescription = listOf(cand.source.label, cand.title, sizeLabel).filter { it.isNotBlank() }.joinToString(", ")
        },
    ) {
        PickCellContent(
            loaded = thumb != null,
            thumb = thumb?.image,
            sizeLabel = sizeLabel,
            sizeColor = colors.onSurface,
            source = cand.source.label,
            title = cand.title,
            sourceColor = colors.onSurfaceVariant,
        )
    }
}

/**
 * Inside of a pick-grid cell: square thumbnail, then the size with the source on the right, and
 * the release title below.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PickCellContent(
    loaded: Boolean,
    thumb: ImageBitmap?,
    sizeLabel: String,
    sizeColor: Color,
    source: String,
    title: String,
    sourceColor: Color,
) {
    val surfaces = LocalAppSurfaces.current
    Column(Modifier.padding(6.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(13.dp)).background(surfaces.card),
            contentAlignment = Alignment.Center,
        ) {
            if (!loaded) {
                LoadingIndicator(modifier = Modifier.size(36.dp))
            } else if (thumb == null) {
                Icon(painterResource(R.drawable.ic_image), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            FadeInImage(thumb)
        }
        val sizeStyle = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, top = 6.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(sizeLabel, style = sizeStyle, color = sizeColor, maxLines = 1)
            Spacer(Modifier.width(6.dp))
            Text(
                source,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = sourceColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f),
            )
        }
        // Always one line, empty when there's no title, so cells in a row keep the same height
        Text(
            title,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
            color = sourceColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp),
        )
    }
}

/** The album's static cover already saved in its folder, read from the file itself. */
private class CurrentCover(val thumb: ImageBitmap?, val width: Int, val height: Int)

private fun loadCurrentCover(ctx: Context, t: Track): CurrentCover {
    val id = t.staticCoverId ?: return CurrentCover(null, 0, 0)
    val uri = DocumentsContract.buildDocumentUriUsingTree(t.tree, id)
    val decoded = runCatching {
        CoverFiles.decodeSampledStreamWithSize({ ctx.contentResolver.openInputStream(uri) }, 360)
    }.getOrNull() ?: return CurrentCover(null, t.staticCoverWidth, t.staticCoverHeight)
    return CurrentCover(decoded.bitmap?.asImageBitmap(), decoded.width, decoded.height)
}

/**
 * First cell of the pick grid: the cover the album has now, so the results can be compared with
 * it. A different card color sets it apart, and its source reads "Current". It isn't a pick.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CurrentPickCell(track: Track) {
    val tones = LocalAppTones.current
    val ctx = LocalContext.current
    val cover by produceState<CurrentCover?>(initialValue = null, track.tree, track.staticCoverId) {
        value = withContext(Dispatchers.IO) { loadCurrentCover(ctx, track) }
    }
    val loaded = cover
    val sizeLabel = if (loaded == null) "" else pickSizeLabel(loaded.width, loaded.height)
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = tones.infoContainer,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Current cover, $sizeLabel" },
    ) {
        PickCellContent(
            loaded = loaded != null,
            thumb = loaded?.thumb,
            sizeLabel = sizeLabel,
            sizeColor = tones.info,
            source = "Current",
            title = "",
            sourceColor = tones.info.copy(alpha = 0.8f),
        )
    }
}

/** Fills its parent with [img], fading in once it's loaded. */
@Composable
internal fun FadeInImage(img: ImageBitmap?) {
    val alphaState = animateFloatAsState(if (img != null) 1f else 0f, tween(180), label = "image fade")
    if (img != null) {
        Image(
            img,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = alphaState.value },
        )
    }
}
