package com.vidal.coverstudio.ui.main

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.DocumentsContract
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.AnimatedAvailability
import com.vidal.coverstudio.cover.BatchCoverMode
import com.vidal.coverstudio.cover.CoverDeleter
import com.vidal.coverstudio.cover.CoverDownloadManager
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.cover.CoverTaskState
import com.vidal.coverstudio.cover.MusicHoardersPicker
import com.vidal.coverstudio.cover.ReportKind
import com.vidal.coverstudio.cover.StaticPrefetch
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.net.AnimatedArtworkResult
import com.vidal.coverstudio.net.AnimatedFormat
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.AnimatedVariant
import com.vidal.coverstudio.net.ArtworkM8tecApi
import com.vidal.coverstudio.net.Net
import com.vidal.coverstudio.net.StaticCoverApi
import com.vidal.coverstudio.net.StaticCoverCandidate
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.net.StaticSource
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.ui.components.AppDropdownMenu
import com.vidal.coverstudio.ui.components.FloatingReportCard
import com.vidal.coverstudio.ui.components.FloatingTogglePill
import com.vidal.coverstudio.ui.components.SegmentedTwoOptionBar
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.Appearance
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.LocalAppTones
import com.vidal.coverstudio.ui.theme.isDarkSync
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.rememberPref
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

private enum class CoverMode { ANIMATED, STATIC }

private enum class CardPhase { OPTIONS, PICK, PROGRESS, DELETE }

internal object SessionCoverLookupCache {
    val animated = ConcurrentHashMap<String, AnimatedArtworkResult>()
    val animatedAttempted = ConcurrentHashMap.newKeySet<String>()
    val staticResults = ConcurrentHashMap<String, List<StaticCoverCandidate>>()
    val staticAttempted = ConcurrentHashMap.newKeySet<String>()

    fun animatedKey(album: AlbumItem) = "${album.artistName}|${album.albumName}"

    /** Forgets animated lookups, so the card searches again after the availability cache is reset. */
    fun clearAnimated() {
        animated.clear()
        animatedAttempted.clear()
    }
}

/**
 * Floating card shown when an album is clicked:
 * - Mode switch: Animated artwork (artwork.m8tec.top) | Static cover (iTunes / Deezer / Cover Art Archive)
 * - Animated section: 2 rows — top row [Quality dropdown, Format 'MP4'/'WebP' dropdown], bottom row [Download / Replace]
 * - Static section: 2 rows — top row [Quality dropdown, Format 'JPG'/'PNG'/'WebP' dropdown], bottom row [Download / Replace | Pick]
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AlbumCoverCard(
    album: AlbumItem?,
    covers: CoverLoader,
    prefs: SharedPreferences,
    taskState: CoverTaskState,
    onDismiss: () -> Unit,
    onDownloadCompleted: () -> Unit,
    onCoverFilesSynced: () -> Unit = {},
    onBeforeDownload: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val visible = album != null
    val shownAlbum = rememberLastWhile(visible, album)
    val extraSlidePx = with(LocalDensity.current) { 48.dp.roundToPx() }
    val ctx = LocalContext.current

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(140)),
        modifier = modifier.fillMaxSize(),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.48f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {
                        if (!taskState.running) {
                            MusicHoardersPicker.cancel(ctx)
                            onDismiss()
                        }
                    },
                ),
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = AppMotion.sheetEnter(extraSlidePx),
        exit = AppMotion.sheetExit(extraSlidePx),
        modifier = modifier.fillMaxSize(),
    ) {
        if (shownAlbum != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                CoverCardContent(
                    album = shownAlbum,
                    covers = covers,
                    prefs = prefs,
                    taskState = taskState,
                    onClose = {
                        if (!taskState.running) {
                            MusicHoardersPicker.cancel(ctx)
                            onDismiss()
                        }
                    },
                    onStartAnimated = { variant, format ->
                        onBeforeDownload()
                        CoverDownloadManager.downloadAnimated(ctx, shownAlbum, variant, format, covers, onDownloadCompleted)
                    },
                    onPickAnimatedManually = { format ->
                        MusicHoardersPicker.start(
                            ctx = ctx,
                            album = shownAlbum,
                            format = format,
                            darkTheme = Appearance.load(ctx).isDarkSync(ctx),
                            covers = covers,
                            onBeforeDownload = onBeforeDownload,
                            onDownloadCompleted = onDownloadCompleted,
                        )
                    },
                    onStartStatic = { cand, quality, format ->
                        onBeforeDownload()
                        CoverDownloadManager.downloadStatic(ctx, shownAlbum, cand, quality, format, covers, onDownloadCompleted)
                    },
                    onCancelDownload = { CoverDownloadManager.cancel() },
                    onCoverFilesSynced = onCoverFilesSynced,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CoverCardContent(
    album: AlbumItem,
    covers: CoverLoader,
    prefs: SharedPreferences,
    taskState: CoverTaskState,
    onClose: () -> Unit,
    onStartAnimated: (AnimatedVariant, AnimatedFormat) -> Unit,
    onPickAnimatedManually: (AnimatedFormat) -> Unit,
    onStartStatic: (StaticCoverCandidate, StaticQuality, StaticFormat) -> Unit,
    onCancelDownload: () -> Unit,
    onCoverFilesSynced: () -> Unit,
) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current

    // Albums marked "Animation not found" start on Static, while keeping the Animated tab open for manual picking
    val missingAnimated by AnimatedAvailability.missing.collectAsState()
    val noAnimated = AnimatedAvailability.keyOf(album) in missingAnimated
    val waitingPickKey by MusicHoardersPicker.waitingAlbumKey.collectAsState()
    val waitingManualPick = waitingPickKey == album.key
    var mode by remember(album.key) { mutableStateOf(if (noAnimated) CoverMode.STATIC else CoverMode.ANIMATED) }
    // Retry counters, one per tab, so Retry only reruns the search that failed
    var animLookupGen by remember(album.key) { mutableIntStateOf(0) }
    var staticLookupGen by remember(album.key) { mutableIntStateOf(0) }

    LaunchedEffect(album.key) {
        val changed = withContext(Dispatchers.IO) {
            CoverDeleter.syncAlbumFolderCovers(ctx, album)
        }
        if (changed) onCoverFilesSynced()
    }

    val defaultAnimName = rememberPref(prefs) { AppPrefs.animName(this) }
    val defaultAnimTall = rememberPref(prefs) { AppPrefs.animTall(this) }
    val defaultAnimQual = rememberPref(prefs) { AppPrefs.animQuality(this) }
    val defaultAnimFmt = rememberPref(prefs) { AppPrefs.animFormat(this) }
    // Settings > Deep search: extra fallbacks in the animated search (slower)
    val deepSearch = rememberPref(prefs) { AppPrefs.animDeepSearch(this) }

    val defaultStaticName = rememberPref(prefs) { AppPrefs.staticName(this) }
    val defaultStaticQual = rememberPref(prefs) { AppPrefs.staticQuality(this) }
    val defaultStaticFmt = rememberPref(prefs) { AppPrefs.staticFormat(this) }
    // Settings > Static cover: Cover Art Archive on or off for every static search (more results, slower)
    val caaOnPick = rememberPref(prefs) { AppPrefs.staticCaaPick(this) }
    // With the setting off, the card doesn't query Cover Art Archive at all
    val enabledStaticSources = remember(caaOnPick) { StaticSource.enabled(caaOnPick) }
    var picking by remember(album.key) { mutableStateOf(false) }
    var prefsOpen by remember(album.key) { mutableStateOf(false) }
    DisposableEffect(album.key) { onDispose { StaticPrefetch.clear() } }

    // A search without the deep fallbacks doesn't count as done once Deep search is on
    val cacheKey = remember(album.key, deepSearch) {
        SessionCoverLookupCache.animatedKey(album) + if (deepSearch) "|deep" else ""
    }
    val initialAnimResult = remember(album.key) { SessionCoverLookupCache.animated[cacheKey] }
    val initialAnimTall = remember(album.key, defaultAnimTall, initialAnimResult) {
        if (initialAnimResult != null && initialAnimResult.variantsFor(defaultAnimTall).isEmpty() && initialAnimResult.variantsFor(!defaultAnimTall).isNotEmpty()) {
            !defaultAnimTall
        } else {
            defaultAnimTall
        }
    }
    var animLoading by remember(album.key, noAnimated, cacheKey) {
        mutableStateOf(!noAnimated && cacheKey !in SessionCoverLookupCache.animatedAttempted)
    }
    var animResult by remember(album.key) { mutableStateOf(initialAnimResult) }
    var selectedAnimTall by remember(album.key, defaultAnimTall) { mutableStateOf(initialAnimTall) }
    var selectedAnimVariant by remember(album.key, defaultAnimQual) {
        mutableStateOf(
            initialAnimResult?.variantsFor(initialAnimTall)?.let { list ->
                if (list.isNotEmpty()) AnimatedQualityPref.pickVariant(list, defaultAnimQual) else null
            },
        )
    }
    var selectedAnimFormat by remember(album.key, defaultAnimFmt) { mutableStateOf(defaultAnimFmt) }

    val staticCacheKey = remember(album.key, caaOnPick) {
        "${album.artistName}|${album.albumName}|all" + if (caaOnPick) "|caa" else ""
    }
    var staticLoading by remember(album.key, staticCacheKey) {
        mutableStateOf(staticCacheKey !in SessionCoverLookupCache.staticAttempted)
    }
    var staticCandidates by remember(album.key, staticCacheKey) {
        mutableStateOf(SessionCoverLookupCache.staticResults[staticCacheKey].orEmpty())
    }
    var selectedStaticCandidate by remember(album.key, staticCacheKey) {
        mutableStateOf(SessionCoverLookupCache.staticResults[staticCacheKey]?.firstOrNull())
    }
    var selectedStaticQuality by remember(album.key, defaultStaticQual) { mutableStateOf(defaultStaticQual) }
    var selectedStaticFormat by remember(album.key, defaultStaticFmt) { mutableStateOf(defaultStaticFmt) }

    LaunchedEffect(album.key, animLookupGen, noAnimated, cacheKey) {
        CoverDownloadManager.clearOutcome()
        if (!noAnimated && (animLookupGen > 0 || cacheKey !in SessionCoverLookupCache.animatedAttempted)) {
            animLoading = true
            val lookup = withContext(Dispatchers.IO) {
                ArtworkM8tecApi.lookup(album.artistName, album.albumName, deep = deepSearch)
            }
            val res = (lookup as? ArtworkM8tecApi.Lookup.Found)?.result
            if (lookup == ArtworkM8tecApi.Lookup.NotFound) {
                // The card stays on Animated: the action row turns into the manual pick button
                AnimatedAvailability.markMissing(album)
            }
            if (res != null) AnimatedAvailability.markAvailable(album)
            if (lookup != ArtworkM8tecApi.Lookup.Failed) {
                SessionCoverLookupCache.animatedAttempted += cacheKey
            }
            if (res != null) SessionCoverLookupCache.animated[cacheKey] = res
            animResult = res
            animLoading = false
        }
        val r = animResult
        if (r != null) {
            if (r.variantsFor(selectedAnimTall).isEmpty() && r.variantsFor(!selectedAnimTall).isNotEmpty()) {
                selectedAnimTall = !selectedAnimTall
            }
            val currentVariants = r.variantsFor(selectedAnimTall)
            if (currentVariants.isNotEmpty() && selectedAnimVariant == null) {
                selectedAnimVariant = AnimatedQualityPref.pickVariant(currentVariants, defaultAnimQual)
            }
        }
    }

    LaunchedEffect(album.key, staticCacheKey, staticLookupGen) {
        if (staticLookupGen > 0 || staticCacheKey !in SessionCoverLookupCache.staticAttempted) {
            staticLoading = true
            val searchResult = withContext(Dispatchers.IO) {
                StaticCoverApi.searchAllCandidatesWithStatus(album.artistName, album.albumName, enabledStaticSources, caaReleases = caaOnPick)
            }
            if (!searchResult.hadError) {
                SessionCoverLookupCache.staticAttempted += staticCacheKey
                SessionCoverLookupCache.staticResults[staticCacheKey] = searchResult.candidates
            } else if (searchResult.candidates.isNotEmpty()) {
                SessionCoverLookupCache.staticResults[staticCacheKey] = searchResult.candidates
            }
            staticCandidates = searchResult.candidates
            staticLoading = false
        }
        if (staticCandidates.isNotEmpty() && selectedStaticCandidate == null) {
            selectedStaticCandidate = staticCandidates.first()
        }
    }

    // Browse opens ready: once the search is done, the sizes and thumbnails of what it found load in
    // the background (the selected source's thumbnail first, for the header)
    LaunchedEffect(staticCandidates, selectedStaticQuality) {
        if (staticCandidates.isNotEmpty()) {
            StaticPickCache.prefetch(staticCandidates, selectedStaticQuality, selectedStaticCandidate ?: staticCandidates.first())
        }
    }

    // The header shows the album's current cover (refreshed when a download replaces it), except on
    // Static, where it shows the selected source's cover once the search is done
    val coverVersion by CoverLoader.version.collectAsState()

    val isDownloadingThis = taskState.running && taskState.albumKey == album.key
    val reportHere = taskState.report?.takeIf { !taskState.running && taskState.albumKey == album.key }
    LaunchedEffect(isDownloadingThis) { if (isDownloadingThis) picking = false }

    // Cover files already in the album folders: they show the delete button and fill its list
    val deleteState by CoverDeleter.deleteState.collectAsState()
    var deleting by remember(album.key) { mutableStateOf(false) }
    var filesGen by remember(album.key) { mutableIntStateOf(0) }
    val coverFiles by produceState<List<CoverDeleter.CoverFile>?>(null, album.key, filesGen, taskState.running) {
        value = withContext(Dispatchers.IO) { CoverDeleter.list(ctx, album) }
    }
    val canDelete = coverFiles?.isNotEmpty() ?: album.hasAnyCover
    val deleteCover: (CoverDeleter.CoverFile) -> Unit = { file ->
        CoverDeleter.deleteSingle(ctx, album, file, covers) { changed, remaining ->
            if (changed) onCoverFilesSynced()
            filesGen++
            if (remaining.isEmpty()) deleting = false
        }
    }

    val phase = when {
        isDownloadingThis -> CardPhase.PROGRESS
        deleting -> CardPhase.DELETE
        picking && mode == CoverMode.STATIC -> CardPhase.PICK
        else -> CardPhase.OPTIONS
    }
    LaunchedEffect(phase) { if (phase != CardPhase.OPTIONS) prefsOpen = false }
    BackHandler(enabled = phase == CardPhase.OPTIONS && prefsOpen) { prefsOpen = false }
    val shownPrefsOpen = rememberLastWhile(phase == CardPhase.OPTIONS, prefsOpen)
    val shownDeleteFiles = rememberLastWhile(phase == CardPhase.DELETE, coverFiles.orEmpty())
    val shownPickCandidates = rememberLastWhile(phase == CardPhase.PICK, staticCandidates)
    // As in TTML Studio, the whole card turns into the progress view while a cover downloads
    val cardBg by animateColorAsState(
        if (phase == CardPhase.PROGRESS) colors.primaryContainer else surfaces.dock,
        tween(180),
        label = "card bg",
    )

    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(12.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
    ) {
        // The report is its own card above this one and stays until closed; the card below
        // goes back to its options, ready for another download
        val report = reportHere.orEmpty()
        val failed = report.any { it.kind == ReportKind.ERROR }
        FloatingReportCard(
            visible = reportHere != null,
            title = if (failed) "Download failed" else "Cover saved",
            subtitle = album.albumName,
            entries = report,
            covers = covers,
            onClose = { CoverDownloadManager.clearOutcome() },
            reportKey = taskState.runId,
        )
        FloatingTogglePill(
            visible = phase == CardPhase.OPTIONS,
            expanded = prefsOpen,
            onClick = { prefsOpen = !prefsOpen },
            modifier = Modifier.align(Alignment.End),
        )
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = cardBg,
            shadowElevation = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            AnimatedContent(
                targetState = phase,
                transitionSpec = {
                    (fadeIn(tween(160, delayMillis = 40)) togetherWith fadeOut(tween(90)))
                        .using(AppMotion.panelSizeTransform())
                },
                contentAlignment = Alignment.TopCenter,
                label = "card phase",
            ) { cardPhase ->
                when (cardPhase) {
                    CardPhase.PROGRESS -> Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        CardMiniHeader(album, covers, colors.onPrimaryContainer)
                        Spacer(Modifier.height(8.dp))
                        CoverProgressPanel(
                            fraction = taskState.progress,
                            title = if (taskState.mode == BatchCoverMode.ANIMATED) "Downloading animated artwork…" else "Downloading static cover…",
                            detail = cleanStep(taskState.status),
                            indeterminate = taskState.indeterminate,
                        )
                        CancelDownloadButton(onCancelDownload)
                    }
                    CardPhase.DELETE -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        DeleteCoversList(
                            files = shownDeleteFiles,
                            busy = deleteState.busy,
                            onBack = { if (!deleteState.busy) deleting = false },
                            onDelete = deleteCover,
                        )
                    }
                    // No bottom inset: the grid runs to the card's edge, like the report list
                    CardPhase.PICK -> Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp)) {
                        StaticPickGrid(
                            candidates = shownPickCandidates,
                            current = album.tracks.firstOrNull { it.staticCoverId != null },
                            quality = selectedStaticQuality,
                            format = selectedStaticFormat,
                            fileNameBase = defaultStaticName,
                            onBack = { picking = false },
                            onPick = { c -> onStartStatic(c, selectedStaticQuality, selectedStaticFormat) },
                        )
                    }
                    CardPhase.OPTIONS -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        // Header: thumbnail + album/artist + existing badges + close button
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            val headerCandidate = if (mode == CoverMode.STATIC) selectedStaticCandidate ?: staticCandidates.firstOrNull() else null
                            when {
                                mode == CoverMode.STATIC && staticLoading -> HeaderThumbBox { LoadingIndicator(Modifier.size(32.dp)) }
                                headerCandidate != null -> {
                                    val thumb = rememberPickThumb(headerCandidate.previewUrl, headerCandidate.source.label)
                                    val img = thumb?.image
                                    if (thumb != null && img == null) {
                                        // The preview didn't load: the current cover stands in
                                        TrackCover(album.representative, covers, size = 56.dp, corner = 12.dp, coverVersion = coverVersion)
                                    } else {
                                        HeaderThumbBox {
                                            if (img == null) LoadingIndicator(Modifier.size(32.dp))
                                            val alphaState = animateFloatAsState(if (img != null) 1f else 0f, tween(180), label = "header preview fade")
                                            if (img != null) {
                                                Image(
                                                    img,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = alphaState.value },
                                                )
                                            }
                                        }
                                    }
                                }
                                else -> TrackCover(album.representative, covers, size = 56.dp, corner = 12.dp, coverVersion = coverVersion)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    album.albumName,
                                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                                    color = colors.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (album.artistName.isNotEmpty()) {
                                    Text(
                                        album.artistName,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                val existingLabel = buildList {
                                    album.animatedCoverName?.let { add(it) }
                                    album.staticCoverName?.let { add(it) }
                                }.joinToString("  ·  ")
                                if (existingLabel.isNotEmpty()) {
                                    Text(
                                        "In folder: $existingLabel",
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                                        color = colors.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            IconButton(
                                onClick = onClose,
                                enabled = !isDownloadingThis,
                                shapes = IconButtonDefaults.shapes(),
                            ) {
                                Icon(painterResource(R.drawable.ic_close), contentDescription = "Close", tint = colors.onSurfaceVariant)
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        val animVariants = animResult?.variantsFor(selectedAnimTall).orEmpty()
                        val effectiveAnimVariant = selectedAnimVariant ?: animVariants.firstOrNull()
                        val animManualOnly = noAnimated || (!animLoading && effectiveAnimVariant == null)
                        val manualOnlyAnimated = mode == CoverMode.ANIMATED && animManualOnly
                        val uniqueStaticCandidates = remember(staticCandidates) { staticCandidates.distinctBy { it.source } }
                        val effectiveStaticCandidate = selectedStaticCandidate ?: uniqueStaticCandidates.firstOrNull()

                        // Expandable preferences & status (mode selector sits below, right above Download)
                        AnimatedContent(
                            targetState = mode,
                            transitionSpec = {
                                // Sub-panel swap: the old panel leaves first, then the new one fades in
                                (fadeIn(tween(140, delayMillis = 40)) togetherWith fadeOut(tween(80)))
                                    .using(AppMotion.panelSizeTransform())
                            },
                            contentAlignment = Alignment.TopCenter,
                            label = "cover mode panel",
                        ) { activeMode ->
                            when (activeMode) {
                                CoverMode.ANIMATED -> AnimatedPreferencesSection(
                                    showPickers = shownPrefsOpen,
                                    loading = animLoading,
                                    noAnimated = noAnimated,
                                    manualOnly = animManualOnly,
                                    waitingManualPick = waitingManualPick,
                                    result = animResult,
                                    variants = animVariants,
                                    selectedTall = selectedAnimTall,
                                    effectiveVariant = effectiveAnimVariant,
                                    selectedFormat = selectedAnimFormat,
                                    fileNameBase = defaultAnimName,
                                    busy = isDownloadingThis,
                                    onSelectVariant = { selectedAnimVariant = it },
                                    onSelectFormat = { selectedAnimFormat = it },
                                    onSelectTall = { tall ->
                                        selectedAnimTall = tall
                                        val newList = animResult?.variantsFor(tall).orEmpty()
                                        val prev = selectedAnimVariant
                                        selectedAnimVariant = if (prev != null) {
                                            // Keeps the codec the user picked when the other aspect offers it
                                            val nearestH = newList.minByOrNull { kotlin.math.abs(it.height - prev.height) }?.height
                                            newList.firstOrNull { it.height == nearestH && it.codecLabel == prev.codecLabel }
                                                ?: nearestH?.let { AnimatedQualityPref.pickAtHeight(newList, it) }
                                        } else {
                                            AnimatedQualityPref.pickVariant(newList, defaultAnimQual)
                                        }
                                    },
                                    onRetry = { animLookupGen++ },
                                )
                                CoverMode.STATIC -> StaticPreferencesSection(
                                    showPickers = shownPrefsOpen,
                                    loading = staticLoading,
                                    candidates = uniqueStaticCandidates,
                                    effectiveCandidate = effectiveStaticCandidate,
                                    selectedQuality = selectedStaticQuality,
                                    selectedFormat = selectedStaticFormat,
                                    busy = isDownloadingThis,
                                    withCoverArtArchive = caaOnPick,
                                    onSelectCandidate = { selectedStaticCandidate = it },
                                    onSelectQuality = { selectedStaticQuality = it },
                                    onSelectFormat = { selectedStaticFormat = it },
                                    onRetry = { staticLookupGen++ },
                                )
                            }
                        }

                        // 2-option selector: always visible above the Download/Browse row
                        SegmentedTwoOptionBar(
                            firstSelected = mode == CoverMode.ANIMATED,
                            onSelectFirst = { if (!isDownloadingThis) mode = CoverMode.ANIMATED },
                            onSelectSecond = { if (!isDownloadingThis) mode = CoverMode.STATIC },
                            firstLabel = "Animated artwork",
                            secondLabel = "Static cover",
                            firstIconRes = R.drawable.ic_motion,
                            secondIconRes = R.drawable.ic_image,
                            pillColor = surfaces.inset,
                            buttonHeight = 42.dp,
                            iconSize = 18.dp,
                            fontSize = 13.5.sp,
                            horizontalPadding = 10.dp,
                            hapticOnSelect = false,
                        )

                        Spacer(Modifier.height(10.dp))

                        val hasExistingForMode = if (mode == CoverMode.ANIMATED) {
                            album.hasAnimatedCover
                        } else {
                            album.hasStaticCover
                        }
                        val canDownload = !isDownloadingThis && if (mode == CoverMode.ANIMATED) {
                            effectiveAnimVariant != null
                        } else {
                            effectiveStaticCandidate != null
                        }

                        // Shared Action Row: Download/Replace + icon-only Browse. Without an automatic match the
                        // Download button leaves to the left and Browse grows into the full-width manual pick
                        val manualT by animateFloatAsState(
                            if (manualOnlyAnimated) 1f else 0f,
                            AppMotion.SpatialFloat,
                            label = "manual pick",
                        )
                        CoverActionRow(
                            progress = { manualT.coerceIn(0f, 1f) },
                            download = {
                                Button(
                                    onClick = {
                                        if (mode == CoverMode.ANIMATED) {
                                            effectiveAnimVariant?.let { onStartAnimated(it, selectedAnimFormat) }
                                        } else {
                                            effectiveStaticCandidate?.let { onStartStatic(it, selectedStaticQuality, selectedStaticFormat) }
                                        }
                                    },
                                    enabled = canDownload,
                                    shapes = ButtonDefaults.shapes(
                                        shape = RoundedCornerShape(topStart = 25.dp, bottomStart = 25.dp, topEnd = 8.dp, bottomEnd = 8.dp),
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier.fillMaxWidth().height(50.dp),
                                ) {
                                    Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (hasExistingForMode) "Replace" else "Download",
                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            pick = { t ->
                                if (mode == CoverMode.STATIC) {
                                    PickCoverButton(
                                        onClick = { picking = true },
                                        enabled = !isDownloadingThis && staticCandidates.isNotEmpty(),
                                        height = 50.dp,
                                    )
                                } else {
                                    ManualPickButton(
                                        progress = t,
                                        onClick = { onPickAnimatedManually(selectedAnimFormat) },
                                        enabled = !isDownloadingThis && !waitingManualPick,
                                    )
                                }
                            },
                        )

                        // Cancelled downloads leave a short note; finished ones show the report instead
                        val showErr = !isDownloadingThis && taskState.albumKey == album.key && taskState.error != null && taskState.report == null
                        val shownErr = rememberLastWhile(showErr, taskState.error)
                        AnimatedVisibility(
                            visible = showErr,
                            enter = AppMotion.expandVertical(Alignment.Top),
                            exit = AppMotion.shrinkVertical(Alignment.Top),
                        ) {
                            Column {
                                Spacer(Modifier.height(10.dp))
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = colors.errorContainer,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        shownErr.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
                                        color = colors.error,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        // Albums with covers get a card below with a button for each current one and Delete
        val staticTrack = album.tracks.firstOrNull { it.staticCoverId != null }
        val animatedTrack = album.tracks.firstOrNull { it.animatedCoverId != null }
        val showCurrentCard = phase == CardPhase.OPTIONS && reportHere == null &&
            (staticTrack != null || animatedTrack != null || canDelete)
        val shownStaticTrack = rememberLastWhile(showCurrentCard, staticTrack)
        val shownAnimatedTrack = rememberLastWhile(showCurrentCard, animatedTrack)
        val shownCanDelete = rememberLastWhile(showCurrentCard, canDelete)
        AnimatedVisibility(
            visible = showCurrentCard,
            enter = AppMotion.expandVertical(Alignment.Top),
            exit = AppMotion.shrinkVertical(Alignment.Top),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(10.dp))
                CurrentCoversCard(
                    staticTrack = shownStaticTrack,
                    animatedTrack = shownAnimatedTrack,
                    showDelete = shownCanDelete,
                    deleteEnabled = !isDownloadingThis && !coverFiles.isNullOrEmpty(),
                    onDelete = { deleting = true },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AnimatedPreferencesSection(
    showPickers: Boolean,
    loading: Boolean,
    noAnimated: Boolean,
    manualOnly: Boolean,
    waitingManualPick: Boolean,
    result: AnimatedArtworkResult?,
    variants: List<AnimatedVariant>,
    selectedTall: Boolean,
    effectiveVariant: AnimatedVariant?,
    selectedFormat: AnimatedFormat,
    fileNameBase: String,
    busy: Boolean,
    onSelectVariant: (AnimatedVariant) -> Unit,
    onSelectFormat: (AnimatedFormat) -> Unit,
    onSelectTall: (Boolean) -> Unit,
    onRetry: () -> Unit,
) {
    val aspectChoices = remember(result) {
        if (result == null) {
            listOf(false to "Square", true to "Tall")
        } else {
            buildList {
                if (result.hasSquare) add(false to "Square")
                if (result.hasTall) add(true to "Tall")
                if (isEmpty()) add(false to "Square")
            }
        }
    }

    val needsAttention = loading || manualOnly || waitingManualPick
    Column(Modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = showPickers || needsAttention,
            enter = AppMotion.expandVertical(Alignment.Top),
            exit = AppMotion.shrinkVertical(Alignment.Top),
        ) {
            Column(Modifier.fillMaxWidth()) {
                CardStatusRow(
                    text = when {
                        waitingManualPick -> "Waiting for your pick on Music Hoarders…"
                        loading -> "Searching artwork.m8tec.top…"
                        manualOnly -> "No automatic match · saves as $fileNameBase.${selectedFormat.ext}"
                        else -> "artwork.m8tec.top · ${variants.size} qualities"
                    },
                    showRetry = !loading && !noAnimated && !waitingManualPick && (result == null || (!result.hasSquare && !result.hasTall)),
                    onRetry = onRetry,
                )
                Spacer(Modifier.height(10.dp))
            }
        }

        AnimatedVisibility(
            visible = showPickers,
            enter = AppMotion.expandVertical(Alignment.Top),
            exit = AppMotion.shrinkVertical(Alignment.Top),
        ) {
            Column(Modifier.fillMaxWidth()) {
                if (manualOnly) {
                    PickerDropdownButton(
                        label = selectedFormat.label,
                        enabled = !busy && !waitingManualPick,
                        options = AnimatedFormat.entries.map { it.label },
                        selectedIndex = AnimatedFormat.entries.indexOf(selectedFormat),
                        onPick = { idx -> onSelectFormat(AnimatedFormat.entries[idx]) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    // Row 1: Quality ('[height]x[width] [codec]'), full width so the codec stays readable
                    PickerDropdownButton(
                        label = effectiveVariant?.dropdownLabel ?: if (loading) "Loading…" else "Quality",
                        enabled = !busy && variants.isNotEmpty(),
                        options = variants.map { it.dropdownLabel },
                        selectedIndex = variants.indexOfFirst { it.streamUrl == effectiveVariant?.streamUrl }.coerceAtLeast(0),
                        onPick = { idx -> onSelectVariant(variants[idx]) },
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Spacer(Modifier.height(6.dp))

                    // Row 2: Format ('MP4'/'WebP') | Aspect ('Square'/'Tall')
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        PickerDropdownButton(
                            label = selectedFormat.label,
                            enabled = !busy,
                            options = AnimatedFormat.entries.map { it.label },
                            selectedIndex = AnimatedFormat.entries.indexOf(selectedFormat),
                            onPick = { idx -> onSelectFormat(AnimatedFormat.entries[idx]) },
                            modifier = Modifier.weight(0.95f),
                        )
                        PickerDropdownButton(
                            label = if (selectedTall) "Tall" else "Square",
                            enabled = !busy && aspectChoices.size > 1,
                            options = aspectChoices.map { it.second },
                            selectedIndex = aspectChoices.indexOfFirst { it.first == selectedTall }.coerceAtLeast(0),
                            onPick = { idx -> onSelectTall(aspectChoices[idx].first) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StaticPreferencesSection(
    showPickers: Boolean,
    loading: Boolean,
    candidates: List<StaticCoverCandidate>,
    effectiveCandidate: StaticCoverCandidate?,
    selectedQuality: StaticQuality,
    selectedFormat: StaticFormat,
    busy: Boolean,
    withCoverArtArchive: Boolean,
    onSelectCandidate: (StaticCoverCandidate) -> Unit,
    onSelectQuality: (StaticQuality) -> Unit,
    onSelectFormat: (StaticFormat) -> Unit,
    onRetry: () -> Unit,
) {
    val surfaces = LocalAppSurfaces.current
    val needsAttention = loading || candidates.isEmpty()

    Column(Modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = showPickers || needsAttention,
            enter = AppMotion.expandVertical(Alignment.Top),
            exit = AppMotion.shrinkVertical(Alignment.Top),
        ) {
            Column(Modifier.fillMaxWidth()) {
                CardStatusRow(
                    text = when {
                        loading && withCoverArtArchive -> "Searching iTunes, Deezer & Cover Art Archive…"
                        loading -> "Searching iTunes & Deezer…"
                        candidates.isEmpty() -> "No static cover found"
                        else -> "Select source:"
                    },
                    showRetry = !loading && candidates.isEmpty(),
                    onRetry = onRetry,
                )
                if (!showPickers) {
                    Spacer(Modifier.height(10.dp))
                }
            }
        }

        AnimatedVisibility(
            visible = showPickers,
            enter = AppMotion.expandVertical(Alignment.Top),
            exit = AppMotion.shrinkVertical(Alignment.Top),
        ) {
            Column(Modifier.fillMaxWidth()) {
                val shownCandidates = rememberLastWhile(candidates.isNotEmpty(), candidates)
                AnimatedVisibility(
                    visible = candidates.isNotEmpty(),
                    enter = AppMotion.expandVertical(Alignment.Top),
                    exit = AppMotion.shrinkVertical(Alignment.Top),
                ) {
                    Column {
                        Spacer(Modifier.height(6.dp))
                        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (cand in shownCandidates) {
                                    val isSel = cand.source == effectiveCandidate?.source
                                    FilterChip(
                                        selected = isSel,
                                        onClick = { if (!busy) onSelectCandidate(cand) },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = surfaces.selection,
                                            selectedLabelColor = surfaces.onSelection,
                                        ),
                                        label = {
                                            Text(cand.source.label, style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp))
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Row 1: Left = Quality dropdown, Right = Format dropdown
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PickerDropdownButton(
                        label = selectedQuality.label,
                        enabled = !busy && effectiveCandidate != null,
                        options = StaticQuality.entries.map { it.label },
                        selectedIndex = StaticQuality.entries.indexOf(selectedQuality),
                        onPick = { idx -> onSelectQuality(StaticQuality.entries[idx]) },
                        modifier = Modifier.weight(1f),
                    )
                    PickerDropdownButton(
                        label = selectedFormat.label,
                        enabled = !busy,
                        options = StaticFormat.entries.map { it.label },
                        selectedIndex = StaticFormat.entries.indexOf(selectedFormat),
                        onPick = { idx -> onSelectFormat(StaticFormat.entries[idx]) },
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/** Card below the album card: buttons that open the current animated artwork and static cover in the phone's viewer, side by side, with Delete at the end. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CurrentCoversCard(
    staticTrack: Track?,
    animatedTrack: Track?,
    showDelete: Boolean,
    deleteEnabled: Boolean,
    onDelete: () -> Unit,
) {
    val surfaces = LocalAppSurfaces.current
    val ctx = LocalContext.current
    val view = LocalView.current
    fun open(t: Track, id: String, name: String?) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val fileName = name ?: id.substringAfterLast('/')
        val mime = CoverFiles.mimeFor(fileName, "*/*")
        val uri = DocumentsContract.buildDocumentUriUsingTree(t.tree, id)
        openCoverUri(ctx, uri, mime, fileName)
    }
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = surfaces.dock,
        shadowElevation = 12.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        // Each current-cover button takes an equal share of the row; Delete closes it
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val animatedId = animatedTrack?.animatedCoverId
            if (animatedTrack != null && animatedId != null) {
                CurrentCoverButton("Animated", R.drawable.ic_play) {
                    open(animatedTrack, animatedId, animatedTrack.animatedCoverName)
                }
            }
            val staticId = staticTrack?.staticCoverId
            if (staticTrack != null && staticId != null) {
                CurrentCoverButton("Static", R.drawable.ic_image) {
                    open(staticTrack, staticId, staticTrack.staticCoverName)
                }
            }
            if (animatedId == null && staticId == null) Spacer(Modifier.weight(1f))
            AnimatedVisibility(
                visible = showDelete,
                enter = expandHorizontally(AppMotion.SpatialIntSize, expandFrom = Alignment.Start, clip = true) + fadeIn(tween(140)),
                exit = shrinkHorizontally(AppMotion.SpatialIntSize, shrinkTowards = Alignment.Start, clip = true) + fadeOut(tween(90)),
            ) {
                DeleteCoversButton(enabled = deleteEnabled, onClick = onDelete)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RowScope.CurrentCoverButton(label: String, iconRes: Int, onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(shape = CircleShape),
        contentPadding = PaddingValues(horizontal = 12.dp),
        modifier = Modifier.weight(1f).height(50.dp),
    ) {
        Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * "Pick up on the go" button: sits right of a Download button as its connected trailing half and
 * opens every cover found, so the user chooses which one to save. Same look as TTML Studio's
 * Clean download button.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PickCoverButton(
    onClick: () -> Unit,
    enabled: Boolean,
    height: Dp,
    modifier: Modifier = Modifier,
    label: String? = null,
    contentDescription: String = "Choose the cover to download",
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val trailing = ButtonGroupDefaults.connectedTrailingButtonShapes()
    Button(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        },
        enabled = enabled,
        shapes = ButtonDefaults.shapes(shape = trailing.shape, pressedShape = trailing.pressedShape),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
        ),
        contentPadding = if (label != null) PaddingValues(horizontal = 12.dp) else PaddingValues(0.dp),
        modifier = (if (label != null) modifier else modifier.width(height))
            .height(height)
            .semantics { this.contentDescription = contentDescription },
    ) {
        if (label != null) {
            Icon(
                painterResource(R.drawable.ic_image_search),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Icon(
                painterResource(R.drawable.ic_image_search),
                contentDescription = null,
                modifier = Modifier.size(20.dp).offset(x = (-1.5).dp),
            )
        }
    }
}

/**
 * Download button and pick button side by side. As [progress] goes from 0 to 1 the Download
 * button keeps its width and leaves to the left, and the pick button grows to the full row.
 */
@Composable
private fun CoverActionRow(
    progress: () -> Float,
    download: @Composable () -> Unit,
    pick: @Composable (Float) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val t = progress()
        val pickMin = 50.dp
        val gap = 2.dp
        val downloadWidth = maxWidth - pickMin - gap
        val pickWidth = lerp(pickMin, maxWidth, t)
        val slotWidth = (maxWidth - pickWidth - gap * (1f - t)).coerceAtLeast(0.dp)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (slotWidth > 0.dp) {
                Box(
                    Modifier
                        .width(slotWidth)
                        .clipToBounds()
                        .graphicsLayer { alpha = 1f - t },
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Box(Modifier.wrapContentWidth(Alignment.End, unbounded = true).requiredWidth(downloadWidth)) { download() }
                }
                Spacer(Modifier.width(gap * (1f - t)))
            }
            Box(Modifier.width(pickWidth)) { pick(t) }
        }
    }
}

/**
 * Browse button of the Animated tab: icon-only next to Download at [progress] 0, the full-width
 * "Pick animated artwork manually" button at 1 (no automatic match).
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ManualPickButton(
    progress: Float,
    onClick: () -> Unit,
    enabled: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val shapes = if (progress <= 0f) {
        val trailing = ButtonGroupDefaults.connectedTrailingButtonShapes()
        ButtonDefaults.shapes(shape = trailing.shape, pressedShape = trailing.pressedShape)
    } else {
        val start = lerp(8.dp, 25.dp, progress)
        ButtonDefaults.shapes(shape = RoundedCornerShape(topStart = start, bottomStart = start, topEnd = 25.dp, bottomEnd = 25.dp))
    }
    val labelShown = progress >= 0.5f
    Button(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        },
        enabled = enabled,
        shapes = shapes,
        colors = ButtonDefaults.buttonColors(
            containerColor = lerp(colors.tertiaryContainer, colors.primary, progress),
            contentColor = lerp(colors.onTertiaryContainer, colors.onPrimary, progress),
        ),
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .semantics { contentDescription = if (labelShown) "Pick animated artwork manually" else "Browse animated artwork" },
    ) {
        Icon(
            painterResource(R.drawable.ic_image_search),
            contentDescription = null,
            modifier = Modifier.size(lerp(20.dp, 18.dp, progress)).offset(x = lerp((-1.5).dp, 0.dp, progress)),
        )
        if (progress > 0f) {
            // The label fades in over the second half, once the button has room for it
            Text(
                "Pick animated artwork manually",
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .padding(start = 8.dp)
                    .graphicsLayer { alpha = ((progress - 0.5f) * 2f).coerceIn(0f, 1f) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PickerDropdownButton(
    label: String,
    enabled: Boolean,
    options: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    colors: androidx.compose.material3.ButtonColors = ButtonDefaults.filledTonalButtonColors(),
) {
    var open by remember { mutableStateOf(false) }

    Box(modifier) {
        FilledTonalButton(
            onClick = { open = true },
            enabled = enabled,
            colors = colors,
            shapes = ButtonDefaults.shapes(shape = CircleShape),
            contentPadding = PaddingValues(start = 14.dp, end = 10.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(4.dp))
            Icon(painterResource(R.drawable.ic_arrow_down), contentDescription = null, modifier = Modifier.size(18.dp))
        }
        AppDropdownMenu(
            expanded = open,
            onDismiss = { open = false },
            options = options,
            selectedIndex = selectedIndex,
            onPick = { i -> open = false; onPick(i) },
        )
    }
}

/** Album thumbnail and names in one compact row, for the progress view. */
@Composable
private fun CardMiniHeader(album: AlbumItem, covers: CoverLoader, color: Color) {
    val coverVersion by CoverLoader.version.collectAsState()
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TrackCover(album.representative, covers, size = 40.dp, corner = 10.dp, coverVersion = coverVersion)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                album.albumName,
                style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold),
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (album.artistName.isNotEmpty()) {
                Text(
                    album.artistName,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                    color = color.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The card's main button while downloading: same place and size as Download, red like the dock's Stop. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CancelDownloadButton(onCancel: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    Button(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onCancel()
        },
        shapes = ButtonDefaults.shapes(shape = RoundedCornerShape(28.dp)),
        colors = ButtonDefaults.buttonColors(containerColor = colors.errorContainer, contentColor = colors.error),
        contentPadding = PaddingValues(horizontal = 18.dp),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        Icon(painterResource(R.drawable.ic_stop), contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Cancel", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp))
    }
}

/**
 * "Pick up on the go": every static cover found, two per row with its real size below,
 * scrolling when there are many. Tapping one saves it right away.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StaticPickGrid(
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
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(40.dp)) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back", tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Pick a cover",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                )
                Text(
                    (if (candidates.size == 1) "1 cover found" else "${candidates.size} covers found") + "  ·  saves as $fileNameBase.${format.ext}",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        // The last row rests as far up as the card's side inset
        StaticPickGridBody(candidates, quality, onPick, bottomPadding = 16.dp, current = current)
    }
}

/**
 * Scrolling grid of static covers with their real size; shared with the batch dock. Its column
 * count comes from "Browse grid" in Settings (2 to 6); from [COMPACT_PICK_COLUMNS] on, cells show
 * only a short size.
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
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences(AppPrefs.PREFS_NAME, android.content.Context.MODE_PRIVATE) }
    val columns = rememberPref(prefs) { AppPrefs.browseGrid(this) }
    val compact = columns >= COMPACT_PICK_COLUMNS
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
        columns = GridCells.Fixed(columns),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = bottomPadding),
        modifier = Modifier.fillMaxWidth().heightIn(max = maxH),
    ) {
        if (current != null) {
            item(key = "current") { CurrentPickCell(current, compact) }
        }
        items(ordered, key = { it.urlFor(StaticQuality.ORIGINAL) }) { cand ->
            PickCell(cand, quality, loaded[cand.urlFor(quality)] ?: PickSize.UNREACHABLE, compact, onPick)
        }
    }
}

/** The 56 dp rounded square of the card header, for the search indicator and the source's preview. */
@Composable
private fun HeaderThumbBox(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(LocalAppSurfaces.current.inset),
        contentAlignment = Alignment.Center,
        content = content,
    )
}

/** From this many columns on, pick cells are too narrow for the source and title: they show only a short size. */
private const val COMPACT_PICK_COLUMNS = 4

/**
 * Size line of a pick cell: "3000×3000", or in [compact] cells "3000²" for a square and
 * "3000×2000" otherwise, with "N/A" and "?" in place of the longer texts.
 */
private fun pickSizeLabel(width: Int, height: Int, compact: Boolean): String = when {
    width <= 0 || height <= 0 -> if (compact) "?" else "Size unknown"
    compact && width == height -> "$width²"
    else -> "$width×$height"
}

/** Real size of a cover file, read from its first bytes; [reachable] is false when it couldn't be read. */
private class PickSize(val width: Int, val height: Int, val reachable: Boolean) {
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
private object StaticPickCache {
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
                        putThumb(url, img, bmp.byteCount)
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

    private fun putThumb(url: String, img: ImageBitmap, bytes: Int) = synchronized(lock) {
        thumbs.remove(url)?.let { thumbBytes -= it.asAndroidBitmap().byteCount }
        thumbs[url] = img
        thumbBytes += bytes
        val it = thumbs.entries.iterator()
        while (thumbBytes > MAX_THUMB_BYTES && it.hasNext()) {
            val oldest = it.next()
            if (oldest.key == url) continue
            thumbBytes -= oldest.value.asAndroidBitmap().byteCount
            it.remove()
        }
    }

    /**
     * Starts reading the sizes and thumbnails of [candidates] in the background, [first]'s
     * thumbnail ahead of the rest (it's the one the card header shows).
     */
    fun prefetch(candidates: List<StaticCoverCandidate>, quality: StaticQuality, first: StaticCoverCandidate?) {
        first?.let { thumb(it.previewUrl, it.source.label) }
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
private class PickThumb(val image: ImageBitmap?)

/** The preview thumbnail at [url]: null while it loads, then the image or a failure. */
@Composable
private fun rememberPickThumb(url: String, label: String): PickThumb? {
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
    for (limit in intArrayOf(64 * 1024, 512 * 1024)) {
        val head = runCatching { Net.getHead(url, limit, label) }.getOrNull() ?: return PickSize.UNREACHABLE
        boundsOf(head)?.let { (w, h) -> return PickSize(w, h, reachable = true) }
        // The whole file fit and still has no readable size: a longer read won't help
        if (head.size < limit) return PickSize(0, 0, reachable = true)
    }
    val full = runCatching { StaticPrefetch.fetch(url, label) }.getOrNull() ?: return PickSize(0, 0, reachable = true)
    return boundsOf(full)?.let { (w, h) -> PickSize(w, h, reachable = true) } ?: PickSize(0, 0, reachable = true)
}

private fun boundsOf(bytes: ByteArray): Pair<Int, Int>? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    return if (bounds.outWidth > 0 && bounds.outHeight > 0) bounds.outWidth to bounds.outHeight else null
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PickCell(
    cand: StaticCoverCandidate,
    quality: StaticQuality,
    size: PickSize,
    compact: Boolean,
    onPick: (StaticCoverCandidate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    val thumb = rememberPickThumb(cand.previewUrl, cand.source.label)
    val failed = !size.reachable
    val sizeLabel = when {
        failed -> if (compact) "N/A" else "Not available"
        !size.known -> pickSizeLabel(0, 0, compact)
        else -> {
            val max = quality.maxPx
            val big = maxOf(size.width, size.height)
            if (max != null && big > max) {
                val k = max.toFloat() / big
                pickSizeLabel((size.width * k).toInt(), (size.height * k).toInt(), compact)
            } else {
                pickSizeLabel(size.width, size.height, compact)
            }
        }
    }
    Surface(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onPick(cand)
        },
        enabled = !failed,
        shape = RoundedCornerShape(if (compact) 14.dp else 18.dp),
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
            compact = compact,
        )
    }
}

/** Status line above a section's pickers, with a Retry button when the search came back empty. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CardStatusRow(text: String, showRetry: Boolean, onRetry: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        AnimatedVisibility(
            visible = showRetry,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(100)),
        ) {
            FilledTonalButton(
                onClick = onRetry,
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                contentPadding = PaddingValues(horizontal = 12.dp),
                modifier = Modifier.height(30.dp),
            ) { Text("Retry", style = MaterialTheme.typography.labelSmall) }
        }
    }
}

/**
 * Inside of a pick-grid cell: square thumbnail, then the size with the source on the right, and
 * the release title below. [compact] cells (narrow columns) show only the size, centered.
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
    compact: Boolean,
) {
    val surfaces = LocalAppSurfaces.current
    Column(Modifier.padding(if (compact) 4.dp else 6.dp)) {
        val thumbAlphaState = animateFloatAsState(if (thumb != null) 1f else 0f, tween(180), label = "pick thumb fade")
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(if (compact) 10.dp else 13.dp)).background(surfaces.card),
            contentAlignment = Alignment.Center,
        ) {
            if (!loaded) {
                LoadingIndicator(modifier = Modifier.size(if (compact) 24.dp else 36.dp))
            } else if (thumb == null) {
                Icon(painterResource(R.drawable.ic_image), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (thumb != null) {
                Image(
                    thumb,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { alpha = thumbAlphaState.value },
                )
            }
        }
        val sizeStyle = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
        if (compact) {
            Text(
                sizeLabel,
                style = sizeStyle.copy(fontSize = 11.5.sp),
                color = sizeColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 1.dp),
            )
        } else {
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
}

/** The album's static cover already saved in its folder, read from the file itself. */
private class CurrentCover(val thumb: ImageBitmap?, val width: Int, val height: Int)

private fun loadCurrentCover(ctx: android.content.Context, t: Track): CurrentCover {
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
private fun CurrentPickCell(track: Track, compact: Boolean) {
    val tones = LocalAppTones.current
    val ctx = LocalContext.current
    val cover by produceState<CurrentCover?>(initialValue = null, track.tree, track.staticCoverId) {
        value = withContext(Dispatchers.IO) { loadCurrentCover(ctx, track) }
    }
    val loaded = cover
    val sizeLabel = if (loaded == null) "" else pickSizeLabel(loaded.width, loaded.height, compact)
    Surface(
        shape = RoundedCornerShape(if (compact) 14.dp else 18.dp),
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
            compact = compact,
        )
    }
}

/** Trash button beside Download; red so it reads as destructive. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DeleteCoversButton(enabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        shapes = IconButtonDefaults.shapes(),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = colors.errorContainer,
            contentColor = colors.onErrorContainer,
        ),
        modifier = Modifier.size(50.dp),
    ) {
        Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete covers", modifier = Modifier.size(20.dp))
    }
}

/** Cover files of one album; each delete button removes its file right away, without asking. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeleteCoversList(
    files: List<CoverDeleter.CoverFile>,
    busy: Boolean,
    onBack: () -> Unit,
    onDelete: (CoverDeleter.CoverFile) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    BackHandler(enabled = !busy, onBack = onBack)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = !busy, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(40.dp)) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back", tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Downloaded covers",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                )
                Text(
                    if (files.size == 1) "1 file" else "${files.size} files",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        val maxH = LocalConfiguration.current.screenHeightDp.dp * 0.5f
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = maxH),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            lazyItems(files, key = { it.tree.toString() + "|" + it.id }) { file ->
                Surface(shape = RoundedCornerShape(16.dp), color = surfaces.inset, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painterResource(if (file.ext == "mp4") R.drawable.ic_motion else R.drawable.ic_image),
                            contentDescription = null,
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                file.name,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                file.group?.label ?: file.ext.uppercase(),
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                color = colors.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onDelete(file) }, enabled = !busy, shapes = IconButtonDefaults.shapes()) {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete ${file.name}", tint = colors.error)
                        }
                    }
                }
            }
        }
    }
}
