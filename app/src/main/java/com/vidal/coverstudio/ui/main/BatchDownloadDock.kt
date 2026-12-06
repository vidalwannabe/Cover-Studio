package com.vidal.coverstudio.ui.main

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.animateDpAsState
import android.content.SharedPreferences
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.vidal.coverstudio.net.StaticCoverCandidate
import com.vidal.coverstudio.cover.BatchPick
import com.vidal.coverstudio.cover.CoverDeleter
import com.vidal.coverstudio.cover.ReportKind
import com.vidal.coverstudio.cover.AvailabilityChecker
import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.BatchCoverMode
import com.vidal.coverstudio.cover.BatchTaskState
import com.vidal.coverstudio.cover.CoverDownloadManager
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.net.AnimatedFormat
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.BatchOptionsPref
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.net.StaticSource
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import kotlin.math.roundToInt

private enum class DockMode { SELECTION, RUNNING }
private enum class TopSlot { PROGRESS, SELECTION }

/**
 * Floating dock at the bottom of the screen for multi-selected albums (from list or search)
 * to run batch Animated or Static cover downloads, monitor progress, and view the summary report.
 * Mirrors the TTML Studio dock: primary-container surface, a top slot that swaps between the
 * selection row and the progress panel, and one main button that morphs between Download and Stop.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BatchDownloadDock(
    selectedAlbums: List<AlbumItem>,
    cardOpen: Boolean,
    batchState: BatchTaskState,
    prefs: SharedPreferences,
    covers: CoverLoader,
    byTags: Boolean,
    onSelectAll: () -> Unit,
    onInvertSelection: () -> Unit,
    onClearSelection: () -> Unit,
    onStartedBatch: () -> Unit,
    onAlbumUpdated: () -> Unit,
    onHeightChanged: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** Height of the screen and top of the album list, in px: the pick card stretches up to that top. */
    rootHeightPx: Int = 0,
    pickTopPx: Int = 0,
) {
    val ctx = LocalContext.current
    val surfaces = LocalAppSurfaces.current
    val colors = MaterialTheme.colorScheme
    val extraSlidePx = with(LocalDensity.current) { 48.dp.roundToPx() }

    // A bulk availability check (Settings, or after a scan) shows its progress here too
    val checkState by AvailabilityChecker.state.collectAsState()
    val anyRunning = batchState.running || checkState.running

    val rawDockMode = if (anyRunning) DockMode.RUNNING else DockMode.SELECTION
    // The report is its own card above the dock: it fills in live while the batch runs and
    // stays after it ends until closed; the dock below goes away once there's nothing to do
    // Only once something was saved or failed: a batch that saved nothing, or whose only album was
    // skipped, shows no report. Hidden too while the dock waits on a pick, so the grid gets the room
    val reportHasResults = batchState.entries.any { it.kind == ReportKind.ANIMATED || it.kind == ReportKind.STATIC || it.kind == ReportKind.ERROR }
    val waitingOnPick = batchState.running && batchState.pick != null
    val reportVisible = !cardOpen && reportHasResults && !waitingOnPick && (batchState.running || batchState.finished)
    val mainVisible = !cardOpen && (anyRunning || selectedAlbums.isNotEmpty())
    val visible = reportVisible || mainVisible

    // Freezes the content while the dock slides out, so buttons don't flicker on close
    val dockMode = rememberLastWhile(mainVisible, rawDockMode)
    val shownCount = rememberLastWhile(mainVisible && selectedAlbums.isNotEmpty(), selectedAlbums.size.coerceAtLeast(1))
    val running = rememberLastWhile(mainVisible, anyRunning)
    val checkingRun = rememberLastWhile(mainVisible, checkState.running && !batchState.running)

    var stopRequested by remember { mutableStateOf(false) }
    LaunchedEffect(anyRunning) { if (!anyRunning) stopRequested = false }

    // Settings live in another activity: follow them so the dock reflects changes without a restart
    val askEveryTime = rememberPref(prefs) { BatchOptionsPref.of(getString(BatchOptionsPref.KEY, null)) == BatchOptionsPref.ASK }
    val defAnimQuality = rememberPref(prefs) { AnimatedQualityPref.of(getString("anim_quality", "1080h")) }
    val defAnimFormat = rememberPref(prefs) { AnimatedFormat.of(getString("anim_format", "mp4")) }
    val defAnimTall = rememberPref(prefs) { getBoolean("anim_tall", false) }
    val defStaticQuality = rememberPref(prefs) { StaticQuality.of(getString("static_quality", "original")) }
    val defStaticFormat = rememberPref(prefs) { StaticFormat.of(getString("static_format", "png")) }
    val pickOnGo = rememberPref(prefs) { getBoolean("static_pick_on_go", false) }
    val enabledStaticSources = rememberPref(prefs) {
        buildSet {
            if (getBoolean("src_itunes", true)) add(StaticSource.ITUNES)
            if (getBoolean("src_deezer", true)) add(StaticSource.DEEZER)
            if (getBoolean("src_caa", true)) add(StaticSource.COVER_ART_ARCHIVE)
        }
    }

    var coverMode by remember { mutableStateOf(BatchCoverMode.ANIMATED) }
    // Picks made on the dock start from the Settings defaults and reset when those change
    var pickAnimQuality by remember(defAnimQuality) { mutableStateOf(defAnimQuality) }
    var pickAnimFormat by remember(defAnimFormat) { mutableStateOf(defAnimFormat) }
    var pickAnimTall by remember(defAnimTall) { mutableStateOf(defAnimTall) }
    var pickStaticQuality by remember(defStaticQuality) { mutableStateOf(defStaticQuality) }
    var pickStaticFormat by remember(defStaticFormat) { mutableStateOf(defStaticFormat) }

    // With "User preferences" the dock hides the pickers and always uses the Settings values
    val animQuality = if (askEveryTime) pickAnimQuality else defAnimQuality
    val animFormat = if (askEveryTime) pickAnimFormat else defAnimFormat
    val animTall = if (askEveryTime) pickAnimTall else defAnimTall
    val staticQuality = if (askEveryTime) pickStaticQuality else defStaticQuality
    val staticFormat = if (askEveryTime) pickStaticFormat else defStaticFormat

    val showPickButton = pickOnGo && !running && coverMode == BatchCoverMode.STATIC
    // pick: "Pick up on the go" button, the batch stops on each album so the user chooses its cover
    val startDownload: (Boolean) -> Unit = start@{ pick ->
        val targets = selectedAlbums.toList()
        if (targets.isEmpty()) return@start
        onStartedBatch()
        if (coverMode == BatchCoverMode.ANIMATED) {
            CoverDownloadManager.startBatchAnimated(
                ctx = ctx,
                albums = targets,
                qualityPref = animQuality,
                format = animFormat,
                preferTall = animTall,
                covers = covers,
                onAlbumUpdated = onAlbumUpdated,
            )
        } else {
            CoverDownloadManager.startBatchStatic(
                ctx = ctx,
                albums = targets,
                enabledSources = enabledStaticSources,
                quality = staticQuality,
                format = staticFormat,
                covers = covers,
                onAlbumUpdated = onAlbumUpdated,
                pickOnGo = pick,
            )
        }
    }

    // Static batch with "Pick up on the go": the dock waits here on each album for the user's pick
    val picking = mainVisible && batchState.running && batchState.pick != null
    val shownPick = rememberLastWhile(picking, batchState.pick)

    // Delete by format: lists the cover files of the selected albums grouped by JPEG, PNG, WebP, MP4
    val scope = rememberCoroutineScope()
    var deletePanel by remember { mutableStateOf(false) }
    var deleteBusy by remember { mutableStateOf(false) }
    var deleteGen by remember { mutableIntStateOf(0) }
    var deleteProgress by remember { mutableStateOf<DeleteProgress?>(null) }
    val selectionKey = selectedAlbums.map { it.key }
    LaunchedEffect(selectionKey.isEmpty(), batchState.running) { if (selectionKey.isEmpty() || batchState.running) deletePanel = false }
    val canDelete = selectedAlbums.any { it.hasAnyCover }
    val deleteFiles by produceState<List<CoverDeleter.CoverFile>?>(null, deletePanel, selectionKey, deleteGen) {
        if (!deletePanel) return@produceState
        if (deleteGen == 0) value = null
        val targets = selectedAlbums.toList()
        value = withContext(Dispatchers.IO) { CoverDeleter.list(ctx, targets) }
    }
    val deleteGroup: (CoverDeleter.FormatGroup) -> Unit = { group ->
        val files = deleteFiles.orEmpty().filter { it.group == group }
        val targets = selectedAlbums.toList()
        deleteBusy = true
        scope.launch {
            for ((i, f) in files.withIndex()) {
                deleteProgress = DeleteProgress(done = i, total = files.size, folder = f.folderName)
                withContext(Dispatchers.IO) { CoverDeleter.delete(ctx, f) }
            }
            deleteProgress = DeleteProgress(done = files.size, total = files.size, folder = files.lastOrNull()?.folderName.orEmpty())
            withContext(Dispatchers.IO) {
                val dirs = files.map { it.tree to it.dirId }.toSet()
                for (album in targets) {
                    if (album.dirs.any { it in dirs }) {
                        syncAlbumFolderCovers(ctx, album)
                        covers.forgetAlbum(album.key)
                    }
                }
            }
            onAlbumUpdated()
            deleteBusy = false
            deleteProgress = null
            deleteGen++
        }
    }
    val showDelete = mainVisible && deletePanel && !anyRunning && dockMode == DockMode.SELECTION

    // Selecting a second album folds the dock into a floating menu button; tapping it opens the dock again
    val view = LocalView.current
    val multiSelected = selectedAlbums.size > 1
    var dockExpanded by remember { mutableStateOf(false) }
    // Folds again whenever another album joins the selection, not only when it first passes one album
    var lastSelectedCount by remember { mutableIntStateOf(selectedAlbums.size) }
    if (selectedAlbums.size != lastSelectedCount) {
        if (selectedAlbums.size > lastSelectedCount || selectedAlbums.size <= 1) dockExpanded = false
        lastSelectedCount = selectedAlbums.size
    }
    val collapsed = dockMode == DockMode.SELECTION && multiSelected && !dockExpanded && !showDelete
    BackHandler(enabled = mainVisible && dockMode == DockMode.SELECTION && multiSelected && dockExpanded && !showDelete) {
        dockExpanded = false
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) { it + extraSlidePx } + fadeIn(tween(180)),
        exit = slideOutVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) { it + extraSlidePx } + fadeOut(tween(140)),
        modifier = modifier.fillMaxWidth().onSizeChanged { if (visible) onHeightChanged(it.height) },
    ) {
        DisposableEffect(Unit) {
            onDispose { onHeightChanged(0) }
        }
        val dockBg by animateColorAsState(
            targetValue = if (picking || showDelete) surfaces.dock else colors.primaryContainer,
            animationSpec = tween(180),
            label = "dock bg",
        )

        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            AnimatedVisibility(
                visible = reportVisible,
                enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), expandFrom = Alignment.Bottom) + fadeIn(tween(160)),
                exit = shrinkVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), shrinkTowards = Alignment.Bottom) + fadeOut(tween(110)),
            ) {
                val shownBatch = rememberLastWhile(reportVisible, batchState)
                Column(Modifier.fillMaxWidth()) {
                    Surface(
                        shape = RoundedCornerShape(32.dp),
                        color = surfaces.dock,
                        shadowElevation = 12.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        // No bottom padding: the report adds its own, and drops it while a list is open
                        Box(Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 12.dp)) {
                            CoverReportContent(
                                title = when {
                                    shownBatch.running -> "Downloading…"
                                    shownBatch.cancelled -> "Stopped"
                                    else -> "Download finished"
                                },
                                subtitle = "${shownBatch.done} of ${shownBatch.total} " + if (shownBatch.total == 1) "album" else "albums",
                                entries = shownBatch.entries,
                                byTags = byTags,
                                covers = covers,
                                running = shownBatch.running,
                                onClose = { CoverDownloadManager.dismissBatchReport() },
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
            }
            AnimatedVisibility(
                visible = mainVisible,
                enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), expandFrom = Alignment.Top) + fadeIn(tween(160)),
                exit = shrinkVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), shrinkTowards = Alignment.Top) + fadeOut(tween(110)),
            ) {
            BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.BottomEnd) {
            // With 2+ albums selected the dock folds into a menu button at the bottom right and grows back out of it.
            // One surface morphs its size and corners, so its outline and shadow stay whole the whole way.
            val fullWidth = maxWidth
            val openFraction by animateFloatAsState(
                if (collapsed) 0f else 1f,
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
                label = "dock open",
            )
            val corner by animateDpAsState(
                if (collapsed) 18.dp else 32.dp,
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
                label = "dock corner",
            )
            Surface(
                shape = RoundedCornerShape(corner),
                color = dockBg,
                shadowElevation = 12.dp,
            ) {
            // Size follows the same fraction as the fades: from the 56 dp button to the full dock height
            Box(
                Modifier.layout { measurable, constraints ->
                    val fullPx = fullWidth.roundToPx()
                    val minPx = 56.dp.roundToPx()
                    val placeable = measurable.measure(Constraints(maxWidth = fullPx, maxHeight = constraints.maxHeight))
                    val f = openFraction.coerceIn(0f, 1f)
                    val w = (minPx + (fullPx - minPx) * f).roundToInt()
                    val h = (minPx + (maxOf(placeable.height, minPx) - minPx) * f).roundToInt()
                    layout(w, h) { placeable.place(w - placeable.width, h - placeable.height) }
                },
                contentAlignment = Alignment.BottomEnd,
            ) {
            if (!collapsed || openFraction > 0.01f) {
                // Laid out at full width all along, so its text never reflows while the surface morphs
                Box(
                    Modifier
                        .requiredWidth(fullWidth)
                        .graphicsLayer { alpha = openFraction }
                        .padding(12.dp),
                ) {
                    AnimatedContent(
                        targetState = when {
                            picking -> 2
                            showDelete -> 3
                            else -> 0
                        },
                        // New content fades in while the old fades out; SizeTransform keeps outline and shadow in step
                        transitionSpec = {
                            (fadeIn(tween(160, delayMillis = 40)) togetherWith fadeOut(tween(90)))
                                .using(SizeTransform(clip = true) { _, _ -> spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium) })
                        },
                        contentAlignment = Alignment.TopCenter,
                        label = "dock report switch",
                    ) { kind ->
                        if (kind == 3) {
                            DeleteByFormatPanel(
                                files = deleteFiles,
                                busy = deleteBusy,
                                progress = deleteProgress,
                                albumCount = shownCount,
                                onDelete = deleteGroup,
                                onBack = { deletePanel = false },
                            )
                        } else if (kind == 2) {
                            if (shownPick != null) {
                                // Stretches from the list's top edge down to the dock's place, covering the rows behind
                                val density = LocalDensity.current
                                val navBottomPx = WindowInsets.navigationBars.getBottom(density)
                                val stretchedHeight = if (rootHeightPx > pickTopPx && pickTopPx > 0) {
                                    with(density) { (rootHeightPx - pickTopPx - navBottomPx).toDp() } - 12.dp - 24.dp
                                } else null
                                BatchPickPanel(
                                    modifier = if (stretchedHeight != null && stretchedHeight > 200.dp) Modifier.height(stretchedHeight) else Modifier,
                                    stretched = stretchedHeight != null && stretchedHeight > 200.dp,
                                    pick = shownPick,
                                    index = minOf(batchState.done + 1, batchState.total.coerceAtLeast(1)),
                                    total = batchState.total,
                                    quality = staticQuality,
                                    format = staticFormat,
                                    onPick = { CoverDownloadManager.pickBatchCover(it) },
                                    onSkip = { CoverDownloadManager.skipBatchCover() },
                                    onStop = {
                                        stopRequested = true
                                        CoverDownloadManager.stopBatch()
                                    },
                                )
                            }
                        } else {
                            Column(Modifier.fillMaxWidth()) {
                                // Single slot keeps Selection and Progress from stacking during the switch
                                AnimatedContent(
                                    targetState = if (running) TopSlot.PROGRESS else TopSlot.SELECTION,
                                    transitionSpec = {
                                        (fadeIn(tween(140, delayMillis = 40)) togetherWith fadeOut(tween(80))).using(
                                            SizeTransform(clip = true) { _, _ -> spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium) },
                                        )
                                    },
                                    contentAlignment = Alignment.TopCenter,
                                    label = "dock top slot",
                                ) { slot ->
                                    when (slot) {
                                        TopSlot.PROGRESS -> if (checkingRun) CoverProgressPanel(
                                            fraction = if (checkState.total == 0) 0f else checkState.done.toFloat() / checkState.total,
                                            title = if (checkState.stopping || stopRequested) "Stopping…" else "Checking animated artwork…",
                                            detail = "${minOf(checkState.done + 1, checkState.total.coerceAtLeast(1))} of ${checkState.total}" +
                                                (checkState.currentAlbum.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
                                            indeterminate = checkState.done == 0,
                                        ) else CoverProgressPanel(
                                            fraction = if (batchState.total == 0) 0f else (batchState.done + batchState.albumProgress) / batchState.total,
                                            title = when {
                                                stopRequested -> "Stopping after this album…"
                                                batchState.mode == BatchCoverMode.ANIMATED -> "Downloading animated covers…"
                                                else -> "Downloading static covers…"
                                            },
                                            detail = "${minOf(batchState.done + 1, batchState.total.coerceAtLeast(1))} of ${batchState.total}" +
                                                (batchState.currentAlbum.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
                                            indeterminate = batchState.done == 0 && batchState.albumProgress <= 0.01f,
                                        )
                                        TopSlot.SELECTION -> SelectionDockRow(
                                            selectedCount = shownCount,
                                            onClear = onClearSelection,
                                            onSelectAll = onSelectAll,
                                            onInvert = onInvertSelection,
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = !running,
                                    enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), expandFrom = Alignment.Bottom) + fadeIn(tween(140)),
                                    exit = shrinkVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), shrinkTowards = Alignment.Bottom) + fadeOut(tween(90)),
                                ) {
                                    CoverOptions(
                                        showPickers = askEveryTime,
                                        coverMode = coverMode,
                                        animQuality = animQuality,
                                        animFormat = animFormat,
                                        animTall = animTall,
                                        staticQuality = staticQuality,
                                        staticFormat = staticFormat,
                                        onSelectMode = { coverMode = it },
                                        onSelectAnimQuality = { pickAnimQuality = it },
                                        onSelectAnimFormat = { pickAnimFormat = it },
                                        onSelectAnimTall = { pickAnimTall = it },
                                        onSelectStaticQuality = { pickStaticQuality = it },
                                        onSelectStaticFormat = { pickStaticFormat = it },
                                    )
                                }

                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                DockMainButton(
                                    running = running,
                                    stopping = running && stopRequested,
                                    enabled = running || coverMode == BatchCoverMode.ANIMATED || enabledStaticSources.isNotEmpty(),
                                    label = when {
                                        coverMode == BatchCoverMode.STATIC && enabledStaticSources.isEmpty() -> "Static sources off in Settings"
                                        coverMode == BatchCoverMode.ANIMATED -> "Download $shownCount animated"
                                        else -> "Download $shownCount static"
                                    },
                                    onClick = {
                                        if (running) {
                                            if (!stopRequested) {
                                                stopRequested = true
                                                if (checkingRun) AvailabilityChecker.stop() else CoverDownloadManager.stopBatch()
                                            }
                                        } else {
                                            startDownload(false)
                                        }
                                    },
                                    partner = showPickButton,
                                )
                                }
                                AnimatedVisibility(
                                    visible = showPickButton,
                                    enter = expandHorizontally(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), expandFrom = Alignment.Start, clip = true) + fadeIn(tween(140)),
                                    exit = shrinkHorizontally(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), shrinkTowards = Alignment.Start, clip = true) + fadeOut(tween(90)),
                                ) {
                                    Row {
                                        Spacer(Modifier.width(2.dp))
                                        PickCoverButton(
                                            onClick = { startDownload(true) },
                                            enabled = enabledStaticSources.isNotEmpty(),
                                            height = 56.dp,
                                            contentDescription = "Choose the cover of each of the $shownCount albums",
                                        )
                                    }
                                }
                                AnimatedVisibility(visible = !running && canDelete) {
                                    Row {
                                        Spacer(Modifier.width(8.dp))
                                        IconButton(
                                            onClick = { deleteGen = 0; deletePanel = true },
                                            shapes = IconButtonDefaults.shapes(),
                                            colors = IconButtonDefaults.iconButtonColors(
                                                containerColor = colors.errorContainer,
                                                contentColor = colors.onErrorContainer,
                                            ),
                                            modifier = Modifier.size(56.dp),
                                        ) {
                                            Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete covers", modifier = Modifier.size(22.dp))
                                        }
                                    }
                                }
                                }
                            }
                        }
                    }
                }
            }
            if (collapsed || openFraction < 0.99f) {
                Box(
                    Modifier
                        .size(56.dp)
                        .graphicsLayer { alpha = 1f - openFraction }
                        .clickable(enabled = collapsed) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            dockExpanded = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_menu),
                        contentDescription = "Show selection options ($shownCount albums)",
                        tint = colors.onPrimaryContainer,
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
private fun SelectionDockRow(
    selectedCount: Int,
    onClear: () -> Unit,
    onSelectAll: () -> Unit,
    onInvert: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val fg = colors.onPrimaryContainer
    val btnBg = colors.onPrimaryContainer.copy(alpha = 0.12f)
    val iAll = remember { MutableInteractionSource() }
    val iInv = remember { MutableInteractionSource() }
    val lead = ButtonGroupDefaults.connectedLeadingButtonShapes().let { ButtonDefaults.shapes(shape = it.shape, pressedShape = it.pressedShape) }
    val trail = ButtonGroupDefaults.connectedTrailingButtonShapes().let { ButtonDefaults.shapes(shape = it.shape, pressedShape = it.pressedShape) }

    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, top = 2.dp, end = 2.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClear()
            },
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(36.dp),
        ) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear selection", tint = fg, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(4.dp))
        Text(
            "$selectedCount selected",
            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        ButtonGroup(
            overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
            expandedRatio = 0f,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            customItem(
                buttonGroupContent = {
                    FilledTonalButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onSelectAll()
                        },
                        shapes = lead,
                        interactionSource = iAll,
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = btnBg, contentColor = fg),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("Select all", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp), maxLines = 1)
                    }
                },
                menuContent = {},
            )
            customItem(
                buttonGroupContent = {
                    FilledTonalButton(
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            onInvert()
                        },
                        shapes = trail,
                        interactionSource = iInv,
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = btnBg, contentColor = fg),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("Invert", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp), maxLines = 1)
                    }
                },
                menuContent = {},
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CoverOptions(
    showPickers: Boolean,
    coverMode: BatchCoverMode,
    animQuality: AnimatedQualityPref,
    animFormat: AnimatedFormat,
    animTall: Boolean,
    staticQuality: StaticQuality,
    staticFormat: StaticFormat,
    onSelectMode: (BatchCoverMode) -> Unit,
    onSelectAnimQuality: (AnimatedQualityPref) -> Unit,
    onSelectAnimFormat: (AnimatedFormat) -> Unit,
    onSelectAnimTall: (Boolean) -> Unit,
    onSelectStaticQuality: (StaticQuality) -> Unit,
    onSelectStaticFormat: (StaticFormat) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val fg = colors.onPrimaryContainer
    val tint = colors.onPrimaryContainer.copy(alpha = 0.12f)
    val pickerColors = ButtonDefaults.filledTonalButtonColors(containerColor = tint, contentColor = fg)

    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
            Surface(shape = CircleShape, color = colors.onPrimaryContainer.copy(alpha = 0.08f), modifier = Modifier.fillMaxWidth()) {
                val modeColors = ToggleButtonDefaults.colors(
                    containerColor = Color.Transparent,
                    contentColor = fg,
                    checkedContainerColor = colors.onPrimaryContainer,
                    checkedContentColor = colors.primaryContainer,
                )
                ButtonGroup(
                    overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                    expandedRatio = 0f,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth().padding(3.dp),
                ) {
                    customItem(
                        buttonGroupContent = {
                            ToggleButton(
                                checked = coverMode == BatchCoverMode.ANIMATED,
                                onCheckedChange = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onSelectMode(BatchCoverMode.ANIMATED)
                                },
                                shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                                colors = modeColors,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.weight(1f).height(38.dp),
                            ) {
                                Icon(painterResource(R.drawable.ic_motion), contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Animated", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp), maxLines = 1)
                            }
                        },
                        menuContent = {},
                    )
                    customItem(
                        buttonGroupContent = {
                            ToggleButton(
                                checked = coverMode == BatchCoverMode.STATIC,
                                onCheckedChange = {
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    onSelectMode(BatchCoverMode.STATIC)
                                },
                                shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                                colors = modeColors,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.weight(1f).height(38.dp),
                            ) {
                                Icon(painterResource(R.drawable.ic_image), contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Static", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp), maxLines = 1)
                            }
                        },
                        menuContent = {},
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showPickers,
            enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), expandFrom = Alignment.Top) + fadeIn(tween(140)),
            exit = shrinkVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), shrinkTowards = Alignment.Top) + fadeOut(tween(90)),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(8.dp))

                AnimatedContent(
                    targetState = coverMode,
                    transitionSpec = {
                        (fadeIn(tween(140, delayMillis = 40)) togetherWith fadeOut(tween(80))).using(
                            SizeTransform(clip = true) { _, _ -> spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium) },
                        )
                    },
                    contentAlignment = Alignment.TopCenter,
                    label = "dock cover options",
                ) { mode ->
                    if (mode == BatchCoverMode.ANIMATED) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            PickerDropdownButton(
                                label = animQuality.label,
                                enabled = true,
                                options = AnimatedQualityPref.entries.map { it.label },
                                selectedIndex = AnimatedQualityPref.entries.indexOf(animQuality),
                                onPick = { onSelectAnimQuality(AnimatedQualityPref.entries[it]) },
                                colors = pickerColors,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PickerDropdownButton(
                                    label = animFormat.label,
                                    enabled = true,
                                    options = AnimatedFormat.entries.map { it.label },
                                    selectedIndex = AnimatedFormat.entries.indexOf(animFormat),
                                    onPick = { onSelectAnimFormat(AnimatedFormat.entries[it]) },
                                    colors = pickerColors,
                                    modifier = Modifier.weight(0.95f),
                                )
                                PickerDropdownButton(
                                    label = if (animTall) "Tall" else "Square",
                                    enabled = true,
                                    options = listOf("Square", "Tall"),
                                    selectedIndex = if (animTall) 1 else 0,
                                    onPick = { onSelectAnimTall(it == 1) },
                                    colors = pickerColors,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            PickerDropdownButton(
                                label = staticQuality.label,
                                enabled = true,
                                options = StaticQuality.entries.map { it.label },
                                selectedIndex = StaticQuality.entries.indexOf(staticQuality),
                                onPick = { onSelectStaticQuality(StaticQuality.entries[it]) },
                                colors = pickerColors,
                                modifier = Modifier.weight(1f),
                            )
                            PickerDropdownButton(
                                label = staticFormat.label,
                                enabled = true,
                                options = StaticFormat.entries.map { it.label },
                                selectedIndex = StaticFormat.entries.indexOf(staticFormat),
                                onPick = { onSelectStaticFormat(StaticFormat.entries[it]) },
                                colors = pickerColors,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DockMainButton(
    running: Boolean,
    stopping: Boolean,
    enabled: Boolean,
    label: String,
    onClick: () -> Unit,
    /** True while the pick button sits on its right: the end corners tighten to join it. */
    partner: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val motion = MaterialTheme.motionScheme
    val view = LocalView.current
    val endRadius by animateDpAsState(
        if (partner) 8.dp else 28.dp,
        spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium),
        label = "dl btn end radius",
    )

    val mainBg by animateColorAsState(
        when {
            stopping -> surfaces.inset
            running -> colors.errorContainer
            else -> colors.primary
        },
        motion.defaultEffectsSpec(),
        label = "dl btn bg",
    )
    val mainFg by animateColorAsState(
        when {
            stopping -> colors.onSurfaceVariant
            running -> colors.error
            else -> colors.onPrimary
        },
        motion.defaultEffectsSpec(),
        label = "dl btn fg",
    )
    val icon = when {
        stopping -> R.drawable.ic_hourglass
        running -> R.drawable.ic_stop
        else -> R.drawable.ic_download
    }
    val text = when {
        stopping -> "Stopping…"
        running -> "Stop"
        else -> label
    }

    Button(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        },
        enabled = enabled,
        shapes = ButtonDefaults.shapes(
            shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp, topEnd = endRadius, bottomEnd = endRadius),
        ),
        colors = ButtonDefaults.buttonColors(containerColor = mainBg, contentColor = mainFg),
        contentPadding = PaddingValues(horizontal = 18.dp),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) {
        AnimatedContent(
            targetState = icon to text,
            transitionSpec = { (fadeIn(tween(110)) togetherWith fadeOut(tween(70))).using(null) },
            contentAlignment = Alignment.Center,
            label = "dl btn label",
        ) { (i, t) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(i), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(t, style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Reads a value from [prefs] and keeps it current while the composable is on screen. */
@Composable
private fun <T> rememberPref(prefs: SharedPreferences, read: SharedPreferences.() -> T): T {
    val state = remember(prefs) { mutableStateOf(prefs.read()) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { p, _ -> state.value = p.read() }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return state.value
}

/**
 * One album of a static batch with "Pick up on the go": every cover found for it, with its size.
 * Tapping one saves it and the dock shrinks back to the progress view until the next album.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BatchPickPanel(
    pick: BatchPick,
    index: Int,
    total: Int,
    quality: StaticQuality,
    format: StaticFormat,
    onPick: (StaticCoverCandidate) -> Unit,
    onSkip: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    /** True when [modifier] fixes the height: the grid takes all the room left. */
    stretched: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val n = pick.candidates.size
    Column(modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp, end = 6.dp)) {
        Text(
            "Pick a cover  ·  $index of $total",
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            listOf(pick.album.albumName, pick.album.artistName).filter { it.isNotBlank() }.joinToString("  ·  "),
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
            color = colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            (if (n == 1) "1 cover found" else "$n covers found") + "  ·  saves as cover.${format.ext}",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        // Keyed by album so the grid scrolls back to the top for each new album
        key(pick.album.key) {
            if (stretched) {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    StaticPickGridBody(pick.candidates, quality, onPick, maxHeightFraction = 2f)
                }
            } else {
                StaticPickGridBody(pick.candidates, quality, onPick, maxHeightFraction = 0.5f)
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onSkip()
                },
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Text("Skip album", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), maxLines = 1)
            }
            Button(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onStop()
                },
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                colors = ButtonDefaults.buttonColors(containerColor = colors.errorContainer, contentColor = colors.error),
                modifier = Modifier.weight(1f).height(48.dp),
            ) {
                Icon(painterResource(R.drawable.ic_stop), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Stop", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), maxLines = 1)
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}

/** Delete options for the selected albums, one per cover format found; each deletes right away. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DeleteByFormatPanel(
    files: List<CoverDeleter.CoverFile>?,
    busy: Boolean,
    progress: DeleteProgress?,
    albumCount: Int,
    onDelete: (CoverDeleter.FormatGroup) -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    BackHandler(onBack = onBack)
    val groups = files.orEmpty().groupBy { it.group }.filterKeys { it != null }
    Column(Modifier.fillMaxWidth().padding(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(40.dp)) {
                Icon(painterResource(R.drawable.ic_back), contentDescription = "Back", tint = colors.onSurfaceVariant)
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Delete covers",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
                    color = colors.onSurface,
                )
                Text(
                    when {
                        files == null -> "Looking for cover files…"
                        groups.isEmpty() -> "No cover files in the selected albums"
                        else -> "In $albumCount selected " + if (albumCount == 1) "album" else "albums"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (g in CoverDeleter.FormatGroup.entries) {
                val n = groups[g]?.size ?: 0
                if (n == 0) continue
                Surface(
                    onClick = { onDelete(g) },
                    enabled = !busy,
                    shape = RoundedCornerShape(16.dp),
                    color = surfaces.inset,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                "Delete ${g.label} covers",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = colors.onSurface,
                            )
                            Text(
                                if (n == 1) "1 file" else "$n files",
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = if (busy) colors.onSurfaceVariant else colors.error)
                    }
                }
            }
        }
        // While files are deleted: how many are left and the folder of the current one, above the bar
        val shownProgress = rememberLastWhile(progress != null, progress)
        AnimatedVisibility(
            visible = progress != null,
            enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) + fadeIn(tween(140)),
            exit = shrinkVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) + fadeOut(tween(90)),
        ) {
            val p = shownProgress ?: return@AnimatedVisibility
            val left = p.total - p.done
            val fraction by animateFloatAsState(
                if (p.total == 0) 0f else p.done.toFloat() / p.total,
                tween(200, easing = FastOutSlowInEasing),
                label = "delete progress",
            )
            Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp, end = 4.dp, bottom = 4.dp)) {
                Text(
                    (if (left == 1) "1 left" else "$left left") + (p.folder.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, fontFeatureSettings = "tnum"),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(8.dp))
                LinearWavyProgressIndicator(
                    progress = { fraction },
                    color = colors.error,
                    trackColor = colors.error.copy(alpha = 0.2f),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Batch delete progress: [done] of [total] files, and the folder of the file being deleted. */
private data class DeleteProgress(val done: Int, val total: Int, val folder: String)
