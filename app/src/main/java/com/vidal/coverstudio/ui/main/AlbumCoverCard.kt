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
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

private enum class CoverMode { ANIMATED, STATIC }

private enum class CardPhase { OPTIONS, PICK, PROGRESS, DELETE }

internal object SessionCoverLookupCache {
    val animated = ConcurrentHashMap<String, AnimatedArtworkResult?>()
    val animatedAttempted = ConcurrentHashMap.newKeySet<String>()
    val staticResults = ConcurrentHashMap<String, List<StaticCoverCandidate>>()
    val staticAttempted = ConcurrentHashMap.newKeySet<String>()

    fun animatedKey(album: AlbumItem) = "${album.artistName}|${album.albumName}"

    /** Stores what the album-row check found, so the card opens without searching again. */
    fun rememberAnimated(album: AlbumItem, result: AnimatedArtworkResult) {
        val k = animatedKey(album)
        animated[k] = result
        animatedAttempted += k
    }

    fun hasAnimatedLookup(album: AlbumItem) = animatedKey(album) in animatedAttempted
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
    byTags: Boolean,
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
                    byTags = byTags,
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
    byTags: Boolean,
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

    // Albums marked unavailable start on Static, while keeping the Animated tab open for manual picking
    val missingAnimated by AnimatedAvailability.missing.collectAsState()
    val noAnimated = AnimatedAvailability.keyOf(album) in missingAnimated
    val waitingPickKey by MusicHoardersPicker.waitingAlbumKey.collectAsState()
    val waitingManualPick = waitingPickKey == album.key
    var mode by remember(album.key) { mutableStateOf(if (noAnimated) CoverMode.STATIC else CoverMode.ANIMATED) }
    // Set once the user picks a tab, so the lookup result doesn't switch it under them
    var modePicked by remember(album.key) { mutableStateOf(false) }
    var lookupGen by remember(album.key) { mutableIntStateOf(0) }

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

    val defaultStaticName = rememberPref(prefs) { AppPrefs.staticName(this) }
    val defaultStaticQual = rememberPref(prefs) { AppPrefs.staticQuality(this) }
    val defaultStaticFmt = rememberPref(prefs) { AppPrefs.staticFormat(this) }
    // Settings > Static cover: Cover Art Archive on or off for every static search (more results, slower)
    val caaOnPick = rememberPref(prefs) { AppPrefs.staticCaaPick(this) }
    // With the setting off, the card doesn't query Cover Art Archive at all
    val enabledStaticSources = remember(caaOnPick) {
        if (caaOnPick) StaticSource.entries.toSet() else StaticSource.entries.toSet() - StaticSource.COVER_ART_ARCHIVE
    }
    var picking by remember(album.key) { mutableStateOf(false) }
    var prefsOpen by remember(album.key) { mutableStateOf(false) }
    DisposableEffect(album.key) { onDispose { StaticPrefetch.clear() } }

    val cacheKey = remember(album.key) { SessionCoverLookupCache.animatedKey(album) }
    val initialAnimResult = remember(album.key) { SessionCoverLookupCache.animated[cacheKey] }
    val initialAnimTall = remember(album.key, defaultAnimTall, initialAnimResult) {
        if (initialAnimResult != null && initialAnimResult.variantsFor(defaultAnimTall).isEmpty() && initialAnimResult.variantsFor(!defaultAnimTall).isNotEmpty()) {
            !defaultAnimTall
        } else {
            defaultAnimTall
        }
    }
    var animLoading by remember(album.key, noAnimated) {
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

    LaunchedEffect(album.key, lookupGen, noAnimated) {
        CoverDownloadManager.clearOutcome()
        if (!noAnimated && (lookupGen > 0 || cacheKey !in SessionCoverLookupCache.animatedAttempted)) {
            animLoading = true
            val lookup = withContext(Dispatchers.IO) {
                ArtworkM8tecApi.lookup(album.artistName, album.albumName)
            }
            val res = (lookup as? ArtworkM8tecApi.Lookup.Found)?.result
            if (lookup == ArtworkM8tecApi.Lookup.NotFound) {
                AnimatedAvailability.markMissing(album)
                if (!modePicked) mode = CoverMode.STATIC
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

    LaunchedEffect(album.key, staticCacheKey, lookupGen) {
        if (lookupGen > 0 || staticCacheKey !in SessionCoverLookupCache.staticAttempted) {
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

    val previewUrl = selectedStaticCandidate?.previewUrl
    val previewBmp by produceState<Bitmap?>(initialValue = null, previewUrl) {
        value = null
        if (!previewUrl.isNullOrBlank()) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    Net.getBytes(previewUrl, label = "Preview")?.let { bytes ->
                        CoverFiles.decodeSampled(bytes, 256)
                    }
                }.getOrNull()
            }
        }
    }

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
    val shownReport = rememberLastWhile(reportHere != null, reportHere).orEmpty()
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
        val failed = shownReport.any { it.kind == ReportKind.ERROR }
        FloatingReportCard(
            visible = reportHere != null,
            title = if (failed) "Download failed" else "Cover saved",
            subtitle = album.albumName,
            entries = shownReport,
            byTags = byTags,
            covers = covers,
            onClose = { CoverDownloadManager.clearOutcome() },
            reportKey = taskState.runId,
        )
        // Albums that already have covers get a card above with a button for each current one
        val staticTrack = album.tracks.firstOrNull { it.staticCoverId != null }
        val animatedTrack = album.tracks.firstOrNull { it.animatedCoverId != null }
        val showCurrentCard = phase == CardPhase.OPTIONS && reportHere == null && (staticTrack != null || animatedTrack != null)
        val shownStaticTrack = rememberLastWhile(showCurrentCard, staticTrack)
        val shownAnimatedTrack = rememberLastWhile(showCurrentCard, animatedTrack)
        AnimatedVisibility(
            visible = showCurrentCard,
            enter = AppMotion.expandVertical(Alignment.Bottom),
            exit = AppMotion.shrinkVertical(Alignment.Bottom),
        ) {
            Column(Modifier.fillMaxWidth()) {
                CurrentCoversCard(staticTrack = shownStaticTrack, animatedTrack = shownAnimatedTrack)
                Spacer(Modifier.height(10.dp))
            }
        }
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
                        CardMiniHeader(album, byTags, covers, colors.onPrimaryContainer)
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
                            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(surfaces.inset)) {
                                TrackCover(album.representative, byTags, covers, size = 56.dp, corner = 12.dp)
                                val bmp = previewBmp
                                val previewAlphaState = animateFloatAsState(if (bmp != null) 1f else 0f, tween(180), label = "preview fade")
                                if (bmp != null) {
                                    val img = remember(bmp) { bmp.asImageBitmap() }
                                    Image(
                                        img,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = previewAlphaState.value },
                                    )
                                }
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
                                    onRetry = { lookupGen++ },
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
                                    onRetry = { lookupGen++ },
                                )
                            }
                        }

                        // 2-option selector: always visible above the Download/Delete row
                        SegmentedTwoOptionBar(
                            firstSelected = mode == CoverMode.ANIMATED,
                            onSelectFirst = { if (!isDownloadingThis) { mode = CoverMode.ANIMATED; modePicked = true } },
                            onSelectSecond = { if (!isDownloadingThis) { mode = CoverMode.STATIC; modePicked = true } },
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

                        // Shared Action Row: Download/Replace + icon-only Browse + Delete (or full-width manual pick when unavailable)
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (manualOnlyAnimated) {
                                Button(
                                    onClick = { onPickAnimatedManually(selectedAnimFormat) },
                                    enabled = !isDownloadingThis && !waitingManualPick,
                                    shapes = ButtonDefaults.shapes(shape = RoundedCornerShape(25.dp)),
                                    modifier = Modifier.weight(1f).height(50.dp),
                                ) {
                                    Icon(painterResource(R.drawable.ic_image_search), contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Pick animated artwork manually",
                                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.5.sp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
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
                                        modifier = Modifier.weight(1f).height(50.dp),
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
                                    Spacer(Modifier.width(2.dp))
                                    if (mode == CoverMode.STATIC) {
                                        PickCoverButton(
                                            onClick = { picking = true },
                                            enabled = !isDownloadingThis && staticCandidates.isNotEmpty(),
                                            height = 50.dp,
                                        )
                                    } else {
                                        PickCoverButton(
                                            onClick = { onPickAnimatedManually(selectedAnimFormat) },
                                            enabled = !isDownloadingThis && !waitingManualPick,
                                            height = 50.dp,
                                            contentDescription = "Browse animated artwork",
                                        )
                                    }
                                }
                            }
                            AnimatedVisibility(
                                visible = canDelete,
                                enter = expandHorizontally(AppMotion.SpatialIntSize, expandFrom = Alignment.Start, clip = true) + fadeIn(tween(140)),
                                exit = shrinkHorizontally(AppMotion.SpatialIntSize, shrinkTowards = Alignment.Start, clip = true) + fadeOut(tween(90)),
                            ) {
                                Row {
                                    Spacer(Modifier.width(8.dp))
                                    DeleteCoversButton(
                                        enabled = !isDownloadingThis && !coverFiles.isNullOrEmpty(),
                                        onClick = { deleting = true },
                                    )
                                }
                            }
                        }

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
    val colors = MaterialTheme.colorScheme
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
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val statusText = when {
                        waitingManualPick -> "Waiting for your pick on Music Hoarders…"
                        loading -> "Searching artwork.m8tec.top…"
                        manualOnly -> "No automatic match · saves as $fileNameBase.${selectedFormat.ext}"
                        else -> "artwork.m8tec.top · ${variants.size} qualities"
                    }
                    Text(
                        statusText,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AnimatedVisibility(
                        visible = !loading && !noAnimated && !waitingManualPick && (result == null || (!result.hasSquare && !result.hasTall)),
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
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val needsAttention = loading || candidates.isEmpty()

    Column(Modifier.fillMaxWidth()) {
        AnimatedVisibility(
            visible = showPickers || needsAttention,
            enter = AppMotion.expandVertical(Alignment.Top),
            exit = AppMotion.shrinkVertical(Alignment.Top),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val statusText = when {
                        loading && withCoverArtArchive -> "Searching iTunes, Deezer & Cover Art Archive…"
                        loading -> "Searching iTunes & Deezer…"
                        candidates.isEmpty() -> "No static cover found"
                        else -> "Select source:"
                    }
                    Text(
                        statusText,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AnimatedVisibility(
                        visible = !loading && candidates.isEmpty(),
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

/** Buttons that open the album's current static cover and animated artwork in the phone's viewer, stacked full width. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CurrentCoversCard(staticTrack: Track?, animatedTrack: Track?) {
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
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val staticId = staticTrack?.staticCoverId
            if (staticTrack != null && staticId != null) {
                FilledTonalButton(
                    onClick = { open(staticTrack, staticId, staticTrack.staticCoverName) },
                    shapes = ButtonDefaults.shapes(shape = CircleShape),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_image), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Current static cover", style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val animatedId = animatedTrack?.animatedCoverId
            if (animatedTrack != null && animatedId != null) {
                FilledTonalButton(
                    onClick = { open(animatedTrack, animatedId, animatedTrack.animatedCoverName) },
                    shapes = ButtonDefaults.shapes(shape = CircleShape),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_play), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Current animated artwork", style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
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
private fun CardMiniHeader(album: AlbumItem, byTags: Boolean, covers: CoverLoader, color: Color) {
    val coverVersion by CoverLoader.version.collectAsState()
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        TrackCover(album.representative, byTags, covers, size = 40.dp, corner = 10.dp, coverVersion = coverVersion)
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
 * Two-column, scrolling grid of static covers with their real size; shared with the batch dock.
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
    val sizes by produceState<Map<String, PickSize>?>(initialValue = null, candidates, quality) {
        value = null
        value = withContext(Dispatchers.IO) {
            coroutineScope {
                candidates
                    .map { it.urlFor(quality) to it.source.label }
                    .distinctBy { it.first }
                    .map { (url, label) -> async(pickFetchDispatcher) { url to probePickSize(url, label) } }
                    .awaitAll()
                    .toMap()
            }
        }
    }
    // Kept for the grid's lifetime so thumbnails don't reload when cells scroll back into view
    val thumbs = remember(candidates) { mutableStateMapOf<String, ImageBitmap?>() }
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
        columns = GridCells.Fixed(2),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = bottomPadding),
        modifier = Modifier.fillMaxWidth().heightIn(max = maxH),
    ) {
        if (current != null) {
            item(key = "current") { CurrentPickCell(current) }
        }
        items(ordered, key = { it.urlFor(StaticQuality.ORIGINAL) }) { cand ->
            PickCell(cand, quality, loaded[cand.urlFor(quality)] ?: PickSize.UNREACHABLE, thumbs, onPick)
        }
    }
}

/** Real size of a cover file, read from its first bytes; [reachable] is false when it couldn't be read. */
private class PickSize(val width: Int, val height: Int, val reachable: Boolean) {
    val known: Boolean get() = width > 0 && height > 0

    companion object {
        val UNREACHABLE = PickSize(0, 0, reachable = false)
    }
}

/** A few requests at a time, so a long list doesn't open a connection per cover at once. */
private val pickFetchDispatcher = Dispatchers.IO.limitedParallelism(6)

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

/** Downloads the small preview image (500–600 px) and decodes it at about 360 px or more. */
private fun loadPickThumb(url: String, label: String): ImageBitmap? {
    val bytes = runCatching { Net.getBytes(url, label = label) }.getOrNull() ?: return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 360) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        ?.asImageBitmap()
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PickCell(
    cand: StaticCoverCandidate,
    quality: StaticQuality,
    size: PickSize,
    thumbs: SnapshotStateMap<String, ImageBitmap?>,
    onPick: (StaticCoverCandidate) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    val previewKey = cand.previewUrl
    LaunchedEffect(previewKey) {
        if (previewKey !in thumbs) {
            thumbs[previewKey] = withContext(pickFetchDispatcher) { loadPickThumb(previewKey, cand.source.label) }
        }
    }
    val thumbLoaded = previewKey in thumbs
    val failed = !size.reachable
    val sizeLabel = when {
        failed -> "Not available"
        !size.known -> "Size unknown"
        else -> {
            val max = quality.maxPx
            val big = maxOf(size.width, size.height)
            if (max != null && big > max) {
                val k = max.toFloat() / big
                "${(size.width * k).toInt()}×${(size.height * k).toInt()}"
            } else {
                "${size.width}×${size.height}"
            }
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
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(6.dp)) {
            val thumb = thumbs[previewKey]
            val thumbAlphaState = animateFloatAsState(if (thumb != null) 1f else 0f, tween(180), label = "pick thumb fade")
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(13.dp)).background(surfaces.card),
                contentAlignment = Alignment.Center,
            ) {
                if (!thumbLoaded) {
                    LoadingIndicator(modifier = Modifier.size(36.dp))
                } else if (thumb == null) {
                    Icon(painterResource(R.drawable.ic_image), contentDescription = null, tint = colors.onSurfaceVariant)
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
            Text(
                sizeLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                color = colors.onSurface,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp, end = 4.dp),
            )
            Text(
                cand.source.label + if (cand.title.isNotBlank()) "  ·  ${cand.title}" else "",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = colors.onSurfaceVariant,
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
    val resolver = ctx.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    runCatching { resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return CurrentCover(null, t.staticCoverWidth, t.staticCoverHeight)
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 360) sample *= 2
    val bmp = runCatching {
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }.getOrNull()
    return CurrentCover(bmp?.asImageBitmap(), bounds.outWidth, bounds.outHeight)
}

/**
 * First cell of the pick grid: the cover the album has now, so the results can be compared with
 * it. A different card color sets it apart, and its source reads "Current". It isn't a pick.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CurrentPickCell(track: Track) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val tones = LocalAppTones.current
    val ctx = LocalContext.current
    val cover by produceState<CurrentCover?>(initialValue = null, track.tree, track.staticCoverId) {
        value = withContext(Dispatchers.IO) { loadCurrentCover(ctx, track) }
    }
    val loaded = cover
    val sizeLabel = when {
        loaded == null -> ""
        loaded.width > 0 && loaded.height > 0 -> "${loaded.width}×${loaded.height}"
        else -> "Size unknown"
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = tones.infoContainer,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Current cover, $sizeLabel" },
    ) {
        Column(Modifier.padding(6.dp)) {
            val thumb = loaded?.thumb
            val thumbAlphaState = animateFloatAsState(if (thumb != null) 1f else 0f, tween(180), label = "current thumb fade")
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(13.dp)).background(surfaces.card),
                contentAlignment = Alignment.Center,
            ) {
                if (loaded == null) {
                    LoadingIndicator(modifier = Modifier.size(36.dp))
                } else if (thumb == null) {
                    Icon(painterResource(R.drawable.ic_image), contentDescription = null, tint = colors.onSurfaceVariant)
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
            Text(
                sizeLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                color = tones.info,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp, end = 4.dp),
            )
            Text(
                "Current",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = tones.info.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 2.dp),
            )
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
