package com.vidal.coverstudio.ui.main

import android.content.SharedPreferences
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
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
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.AnimatedVariant
import com.vidal.coverstudio.net.ArtworkM8tecApi
import com.vidal.coverstudio.net.StaticCoverApi
import com.vidal.coverstudio.net.StaticCoverCandidate
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.net.StaticSource
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.ui.components.AppDropdownMenu
import com.vidal.coverstudio.ui.components.FloatingReportCard
import com.vidal.coverstudio.ui.components.FloatingTogglePill
import com.vidal.coverstudio.ui.components.PanelHeader
import com.vidal.coverstudio.ui.components.SegmentedTwoOptionBar
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.Appearance
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.isDarkSync
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.rememberPref
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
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
 * - Animated section: 2 rows — top row [Quality dropdown, Aspect dropdown], bottom row [Download / Replace | Pick]
 * - Static section: 2 rows — top row [Quality dropdown, Format 'JPG'/'PNG' dropdown], bottom row [Download / Replace | Pick]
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
    onCoverFilesSynced: () -> Unit,
    onBeforeDownload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val visible = album != null
    val shownAlbum = rememberLastWhile(visible, album)
    val extraSlidePx = with(LocalDensity.current) { 48.dp.roundToPx() }
    val ctx = LocalContext.current

    val close = {
        if (!taskState.running) {
            MusicHoardersPicker.cancel(ctx)
            onDismiss()
        }
    }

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
                    onClick = close,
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
                    onClose = close,
                    onStartAnimated = { variant ->
                        onBeforeDownload()
                        CoverDownloadManager.downloadAnimated(ctx, shownAlbum, variant, covers, onDownloadCompleted)
                    },
                    onPickAnimatedManually = {
                        MusicHoardersPicker.start(
                            ctx = ctx,
                            album = shownAlbum,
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
    onStartAnimated: (AnimatedVariant) -> Unit,
    onPickAnimatedManually: () -> Unit,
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
    // Settings > Invert fallback direction: a missing quality falls back to a bigger size
    val fallbackUp = rememberPref(prefs) { AppPrefs.animFallbackUp(this) }

    val defaultStaticName = rememberPref(prefs) { AppPrefs.staticName(this) }
    val defaultStaticQual = rememberPref(prefs) { AppPrefs.staticQuality(this) }
    val defaultStaticFmt = rememberPref(prefs) { AppPrefs.staticFormat(this) }
    // Settings > Static cover: Cover Art Archive on or off for every static search (more results, slower)
    val caaOnPick = rememberPref(prefs) { AppPrefs.staticCaaPick(this) }
    var picking by remember(album.key) { mutableStateOf(false) }
    var prefsOpen by remember(album.key) { mutableStateOf(false) }
    DisposableEffect(album.key) { onDispose { StaticPrefetch.clear() } }

    val cacheKey = remember(album.key) { SessionCoverLookupCache.animatedKey(album) }
    val initialAnimResult = remember(album.key) { SessionCoverLookupCache.animated[cacheKey] }
    val initialAnimTall = initialAnimResult?.aspectFor(defaultAnimTall) ?: defaultAnimTall
    var animLoading by remember(album.key, noAnimated, cacheKey) {
        mutableStateOf(!noAnimated && cacheKey !in SessionCoverLookupCache.animatedAttempted)
    }
    var animResult by remember(album.key) { mutableStateOf(initialAnimResult) }
    var selectedAnimTall by remember(album.key, defaultAnimTall) { mutableStateOf(initialAnimTall) }
    var selectedAnimVariant by remember(album.key, defaultAnimQual, fallbackUp) {
        mutableStateOf(
            initialAnimResult?.let { AnimatedQualityPref.pickVariant(it.variantsFor(initialAnimTall), defaultAnimQual, initialAnimTall, fallbackUp) },
        )
    }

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

    // On its own: a manual pick takes the album off the "not found" list as it ends, and clearing the
    // outcome on that change would take its report away
    LaunchedEffect(album.key, animLookupGen) { CoverDownloadManager.clearOutcome() }

    LaunchedEffect(album.key, animLookupGen, noAnimated) {
        if (!noAnimated && (animLookupGen > 0 || cacheKey !in SessionCoverLookupCache.animatedAttempted)) {
            animLoading = true
            val lookup = withContext(Dispatchers.IO) {
                // Closing the card cancels this effect, and the search with it
                ArtworkM8tecApi.lookup(album.artistName, album.albumName, isCancelled = { !isActive })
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
            selectedAnimTall = r.aspectFor(selectedAnimTall)
            if (selectedAnimVariant == null) {
                selectedAnimVariant = AnimatedQualityPref.pickVariant(r.variantsFor(selectedAnimTall), defaultAnimQual, selectedAnimTall, fallbackUp)
            }
        }
    }

    LaunchedEffect(album.key, staticCacheKey, staticLookupGen) {
        if (staticLookupGen > 0 || staticCacheKey !in SessionCoverLookupCache.staticAttempted) {
            staticLoading = true
            val searchResult = withContext(Dispatchers.IO) {
                StaticCoverApi.searchAllCandidates(
                    album.artistName, album.albumName, StaticSource.enabled(caaOnPick),
                    isCancelled = { !isActive }, caaReleases = caaOnPick,
                )
            }
            if (!searchResult.hadError) SessionCoverLookupCache.staticAttempted += staticCacheKey
            if (searchResult.candidates.isNotEmpty()) SessionCoverLookupCache.staticResults[staticCacheKey] = searchResult.candidates
            staticCandidates = searchResult.candidates
            staticLoading = false
        }
        if (selectedStaticCandidate == null) selectedStaticCandidate = staticCandidates.firstOrNull()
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
    val animVariants = animResult?.variantsFor(selectedAnimTall).orEmpty()
    val effectiveAnimVariant = selectedAnimVariant ?: animVariants.firstOrNull()
    val animManualOnly = noAnimated || (!animLoading && effectiveAnimVariant == null)
    val manualOnlyAnimated = mode == CoverMode.ANIMATED && animManualOnly
    // Manual pick on the Animated tab has no options, so Preferences hides there
    val prefsAvailable = phase == CardPhase.OPTIONS && !manualOnlyAnimated
    LaunchedEffect(phase) { if (phase != CardPhase.OPTIONS) prefsOpen = false }
    BackHandler(enabled = prefsAvailable && prefsOpen) { prefsOpen = false }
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
            visible = prefsAvailable,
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
                                            FadeInImage(img)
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
                                val existingLabel = listOfNotNull(album.animatedCoverName, album.staticCoverName).joinToString("  ·  ")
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
                                    fileNameBase = defaultAnimName,
                                    busy = isDownloadingThis,
                                    onSelectVariant = { selectedAnimVariant = it },
                                    onSelectTall = { tall ->
                                        selectedAnimTall = tall
                                        val newList = animResult?.variantsFor(tall).orEmpty()
                                        val prev = selectedAnimVariant
                                        selectedAnimVariant = if (prev != null) {
                                            AnimatedQualityPref.pickLike(newList, prev)
                                        } else {
                                            AnimatedQualityPref.pickVariant(newList, defaultAnimQual, tall, fallbackUp)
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
                        // Download button shrinks away to the left (TTML Studio's side-button motion) and Browse
                        // takes the row as the manual pick; manualT drives its color, corners and label
                        val manualT by animateFloatAsState(
                            if (manualOnlyAnimated) 1f else 0f,
                            AppMotion.SpatialFloat,
                            label = "manual pick",
                        )
                        // The Download keeps its last look while it shrinks away (otherwise it turns
                        // into a disabled "Download" at the first frame of the exit)
                        val shownCanDownload = rememberLastWhile(!manualOnlyAnimated, canDownload)
                        val shownReplace = rememberLastWhile(!manualOnlyAnimated, hasExistingForMode)
                        CoverActionRow(
                            downloadVisible = !manualOnlyAnimated,
                            download = {
                                Button(
                                    onClick = {
                                        if (mode == CoverMode.ANIMATED) {
                                            effectiveAnimVariant?.let { onStartAnimated(it) }
                                        } else {
                                            effectiveStaticCandidate?.let { onStartStatic(it, selectedStaticQuality, selectedStaticFormat) }
                                        }
                                    },
                                    enabled = shownCanDownload,
                                    shapes = ButtonDefaults.shapes(
                                        shape = RoundedCornerShape(topStart = 25.dp, bottomStart = 25.dp, topEnd = 8.dp, bottomEnd = 8.dp),
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    modifier = Modifier.fillMaxWidth().height(50.dp),
                                ) {
                                    Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (shownReplace) "Replace" else "Download",
                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                            pick = {
                                val t = manualT.coerceIn(0f, 1f)
                                val staticPick = mode == CoverMode.STATIC
                                val pickEnabled = !isDownloadingThis &&
                                    (if (staticPick) staticCandidates.isNotEmpty() else !waitingManualPick)
                                if (staticPick && t == 0f) {
                                    PickCoverButton(
                                        onClick = { picking = true },
                                        enabled = pickEnabled,
                                        height = 50.dp,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    // Back on Static the wide button shrinks the way it grew and becomes the
                                    // static pick button only at the end (both look the same at 0)
                                    ManualPickButton(
                                        progress = t,
                                        onClick = {
                                            if (staticPick) {
                                                picking = true
                                            } else {
                                                // The cover comes from Music Hoarders now: searching m8tec again
                                                // once it's saved would only put "not found" back
                                                SessionCoverLookupCache.animatedAttempted += cacheKey
                                                onPickAnimatedManually()
                                            }
                                        },
                                        enabled = pickEnabled,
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
    fileNameBase: String,
    busy: Boolean,
    onSelectVariant: (AnimatedVariant) -> Unit,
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
                        manualOnly -> "No automatic match · saves as $fileNameBase.mp4"
                        else -> "artwork.m8tec.top · ${variants.size} qualities"
                    },
                    showRetry = !loading && !noAnimated && !waitingManualPick && (result == null || (!result.hasSquare && !result.hasTall)),
                    onRetry = onRetry,
                )
                Spacer(Modifier.height(10.dp))
            }
        }

        // Manual pick has nothing to choose here: animated covers are always saved as MP4
        AnimatedVisibility(
            visible = showPickers && !manualOnly,
            enter = AppMotion.expandVertical(Alignment.Top),
            exit = AppMotion.shrinkVertical(Alignment.Top),
        ) {
            Column(Modifier.fillMaxWidth()) {
                // Quality ('[height]x[width] [codec] MP4') 3/5 | Aspect ('Square'/'Tall') 2/5
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PickerDropdownButton(
                        label = effectiveVariant?.dropdownLabel ?: if (loading) "Loading…" else "Quality",
                        enabled = !busy && variants.isNotEmpty(),
                        options = variants.map { it.dropdownLabel },
                        selectedIndex = variants.indexOfFirst { it.streamUrl == effectiveVariant?.streamUrl }.coerceAtLeast(0),
                        onPick = { idx -> onSelectVariant(variants[idx]) },
                        modifier = Modifier.weight(3f),
                    )
                    PickerDropdownButton(
                        label = if (selectedTall) "Tall" else "Square",
                        enabled = !busy && aspectChoices.size > 1,
                        options = aspectChoices.map { it.second },
                        selectedIndex = aspectChoices.indexOfFirst { it.first == selectedTall }.coerceAtLeast(0),
                        onPick = { idx -> onSelectTall(aspectChoices[idx].first) },
                        modifier = Modifier.weight(2f),
                    )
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
                enter = AppMotion.sideButtonEnter,
                exit = AppMotion.sideButtonExit,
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
        contentPadding = PaddingValues(0.dp),
        modifier = modifier
            .width(height)
            .height(height)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Icon(
            painterResource(R.drawable.ic_image_search),
            contentDescription = null,
            modifier = Modifier.size(20.dp).offset(x = (-1.5).dp),
        )
    }
}

/**
 * Download button and pick button side by side, as TTML Studio's Download + side button. When
 * [downloadVisible] turns false the Download button shrinks away towards the start and the pick
 * button takes the whole row; it comes back the same way.
 */
@Composable
private fun CoverActionRow(
    downloadVisible: Boolean,
    download: @Composable () -> Unit,
    pick: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val pickMin = 50.dp
        val gap = 2.dp
        val downloadWidth = maxWidth - pickMin - gap
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // Clip only, no fade: a fade ends long before the shrink and left an empty gap
            // beside the pick button
            AnimatedVisibility(
                visible = downloadVisible,
                enter = expandHorizontally(AppMotion.SpatialIntSize, expandFrom = Alignment.Start, clip = true),
                exit = shrinkHorizontally(AppMotion.SpatialIntSize, shrinkTowards = Alignment.Start, clip = true),
            ) {
                Row {
                    Box(Modifier.width(downloadWidth)) { download() }
                    Spacer(Modifier.width(gap))
                }
            }
            Box(Modifier.weight(1f)) { pick() }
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
        val labelT = ((progress - 0.5f) * 2f).coerceIn(0f, 1f)
        if (labelT > 0f) {
            // The label fades in over the second half, once the button has room for it; its width
            // grows with it, so the icon slides from the center instead of sitting at the left edge
            Text(
                "Pick animated artwork manually",
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                modifier = Modifier
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints.copy(minWidth = 0))
                        layout((placeable.width * labelT).roundToInt(), placeable.height) { placeable.place(0, 0) }
                    }
                    .padding(start = 8.dp)
                    .graphicsLayer { alpha = labelT },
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
    colors: ButtonColors = ButtonDefaults.filledTonalButtonColors(),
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

/** The 56 dp rounded square of the card header, for the search indicator and the source's preview. */
@Composable
private fun HeaderThumbBox(content: @Composable BoxScope.() -> Unit) {
    Box(
        Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(LocalAppSurfaces.current.inset),
        contentAlignment = Alignment.Center,
        content = content,
    )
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
        PanelHeader("Downloaded covers", if (files.size == 1) "1 file" else "${files.size} files", onBack, enabled = !busy)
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
