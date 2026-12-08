package com.vidal.coverstudio.ui.main

import android.content.SharedPreferences
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.AnimatedAvailability
import com.vidal.coverstudio.cover.AvailabilityChecker
import com.vidal.coverstudio.cover.BatchCoverMode
import com.vidal.coverstudio.cover.BatchPick
import com.vidal.coverstudio.cover.BatchTaskState
import com.vidal.coverstudio.cover.CoverDeleter
import com.vidal.coverstudio.cover.CoverDownloadManager
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.cover.DeleteTaskState
import com.vidal.coverstudio.cover.ReportKind
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.net.AnimatedFormat
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.StaticCoverCandidate
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.net.StaticSource
import com.vidal.coverstudio.ui.components.FloatingReportCard
import com.vidal.coverstudio.ui.components.FloatingTogglePill
import com.vidal.coverstudio.ui.components.SegmentedTwoOptionBar
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.rememberPref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
    onReportExpandedChanged: (Boolean) -> Unit = {},
    onDismissFirstCheckPrompt: () -> Unit = {},
    onDownloadAvailableNow: () -> Unit = {},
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
    val showFirstCheckPrompt = !cardOpen && !anyRunning && checkState.firstCheckPrompt && selectedAlbums.isEmpty()
    val mainVisible = !cardOpen && (anyRunning || showFirstCheckPrompt || selectedAlbums.isNotEmpty())
    val visible = reportVisible || mainVisible

    // Freezes the content while the dock slides out, so buttons don't flicker on close
    val dockMode = rememberLastWhile(mainVisible, rawDockMode)
    val shownCount = rememberLastWhile(mainVisible && selectedAlbums.isNotEmpty(), selectedAlbums.size.coerceAtLeast(1))
    val running = rememberLastWhile(mainVisible, anyRunning)
    val checkingRun = rememberLastWhile(mainVisible, checkState.running && !batchState.running)
    val shownAvailableCount = rememberLastWhile(showFirstCheckPrompt, checkState.available.coerceAtLeast(1))

    var stopRequested by remember { mutableStateOf(false) }
    LaunchedEffect(anyRunning) { if (!anyRunning) stopRequested = false }

    // Settings live in another activity: follow them so defaults reflect changes without a restart
    val defAnimQuality = rememberPref(prefs) { AppPrefs.animQuality(this) }
    val defAnimFormat = rememberPref(prefs) { AppPrefs.animFormat(this) }
    val defAnimTall = rememberPref(prefs) { AppPrefs.animTall(this) }
    val defStaticName = rememberPref(prefs) { AppPrefs.staticName(this) }
    val defStaticQuality = rememberPref(prefs) { AppPrefs.staticQuality(this) }
    val defStaticFormat = rememberPref(prefs) { AppPrefs.staticFormat(this) }
    val enabledStaticSources = remember { StaticSource.entries.toSet() }
    // Settings > Static cover: Cover Art Archive on or off for every static search (more results, slower)
    val caaOnPick = rememberPref(prefs) { AppPrefs.staticCaaPick(this) }

    val missingAnimated by AnimatedAvailability.missing.collectAsState()
    // Animated stays unavailable while every selected album is known to have no animated artwork
    val animatedAllowed = selectedAlbums.isEmpty() || selectedAlbums.any { AnimatedAvailability.keyOf(it) !in missingAnimated }
    var coverMode by remember { mutableStateOf(BatchCoverMode.ANIMATED) }
    LaunchedEffect(selectedAlbums.isEmpty()) { if (selectedAlbums.isEmpty()) coverMode = BatchCoverMode.ANIMATED }
    LaunchedEffect(animatedAllowed) {
        if (!animatedAllowed && coverMode == BatchCoverMode.ANIMATED) coverMode = BatchCoverMode.STATIC
    }

    // Picks made on the dock start from the Settings defaults and reset when those change
    var animQuality by remember(defAnimQuality) { mutableStateOf(defAnimQuality) }
    var animFormat by remember(defAnimFormat) { mutableStateOf(defAnimFormat) }
    var animTall by remember(defAnimTall) { mutableStateOf(defAnimTall) }
    var staticQuality by remember(defStaticQuality) { mutableStateOf(defStaticQuality) }
    var staticFormat by remember(defStaticFormat) { mutableStateOf(defStaticFormat) }

    val showPickButton = !running && coverMode == BatchCoverMode.STATIC
    // pick: choose-on-the-go button, the batch stops on each album so the user chooses its cover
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
                // Same sources as the album card: Cover Art Archive only when it's on in Settings
                enabledSources = if (caaOnPick) enabledStaticSources else enabledStaticSources - StaticSource.COVER_ART_ARCHIVE,
                quality = staticQuality,
                format = staticFormat,
                covers = covers,
                onAlbumUpdated = onAlbumUpdated,
                pickOnGo = pick,
                caaReleases = pick && caaOnPick,
            )
        }
    }

    // Static batch with pick-on-the-go: the dock waits here on each album for the user's pick
    val picking = mainVisible && batchState.running && batchState.pick != null
    val shownPick = rememberLastWhile(picking, batchState.pick)

    // Delete by format: lists the cover files of the selected albums grouped by JPEG, PNG, WebP, MP4
    val deleteState by CoverDeleter.deleteState.collectAsState()
    val deleteBusy = deleteState.busy
    var deletePanel by remember { mutableStateOf(false) }
    var deleteGen by remember { mutableIntStateOf(0) }
    val selectionKey = selectedAlbums.map { it.key }
    LaunchedEffect(selectionKey.isEmpty(), batchState.running) { if (selectionKey.isEmpty() || batchState.running) deletePanel = false }
    val canDelete = selectedAlbums.any { it.hasAnyCover }
    val deleteFiles by produceState<List<CoverDeleter.CoverFile>?>(null, deletePanel, selectionKey, deleteGen) {
        if (!deletePanel) return@produceState
        value = null
        val targets = selectedAlbums.toList()
        value = withContext(Dispatchers.IO) { CoverDeleter.list(ctx, targets) }
    }
    val deleteGroup: (CoverDeleter.FormatGroup) -> Unit = { group ->
        val files = deleteFiles.orEmpty().filter { it.group == group }
        val targets = selectedAlbums.toList()
        CoverDeleter.deleteBatch(ctx, targets, files, covers) {
            onAlbumUpdated()
            deleteGen++
        }
    }
    val showDelete = mainVisible && deletePanel && !anyRunning && dockMode == DockMode.SELECTION

    // Compact by default (selection header + main action row); tapping the Preferences pill expands options
    var prefsOpen by remember { mutableStateOf(false) }
    if (selectedAlbums.isEmpty() || anyRunning || showFirstCheckPrompt || cardOpen || showDelete || picking) prefsOpen = false
    val showPrefsPill = mainVisible && !showFirstCheckPrompt && dockMode == DockMode.SELECTION && !showDelete && !picking
    BackHandler(enabled = showPrefsPill && prefsOpen) { prefsOpen = false }

    // Drop reported dock height immediately on hide so the Scroll-to-top button descends in sync
    LaunchedEffect(visible) {
        if (!visible) onHeightChanged(0)
    }

    AnimatedVisibility(
        visible = visible,
        enter = AppMotion.sheetEnter(extraSlidePx),
        exit = AppMotion.sheetExit(extraSlidePx),
        modifier = modifier.fillMaxWidth().onSizeChanged { if (visible) onHeightChanged(it.height) },
    ) {
        val dockBg by animateColorAsState(
            targetValue = if (picking || showDelete) surfaces.dock else colors.primaryContainer,
            animationSpec = tween(180),
            label = "dock bg",
        )

        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp)) {
            val shownBatch = rememberLastWhile(reportVisible, batchState)
            FloatingReportCard(
                visible = reportVisible,
                title = when {
                    shownBatch.running -> "Downloading…"
                    shownBatch.cancelled -> "Stopped"
                    else -> "Download finished"
                },
                subtitle = "${shownBatch.done} of ${shownBatch.total} " + if (shownBatch.total == 1) "album" else "albums",
                entries = shownBatch.entries,
                byTags = byTags,
                covers = covers,
                onClose = { CoverDownloadManager.dismissBatchReport() },
                reportKey = shownBatch.runId,
                running = shownBatch.running,
                bottomSpacer = mainVisible,
                onExpandedChanged = { exp -> onReportExpandedChanged(reportVisible && exp) },
            )
            FloatingTogglePill(
                visible = showPrefsPill,
                expanded = prefsOpen,
                onClick = { prefsOpen = !prefsOpen },
                modifier = Modifier.align(Alignment.End),
            )
            AnimatedVisibility(
                visible = mainVisible,
                enter = AppMotion.expandVertical(Alignment.Top),
                exit = AppMotion.shrinkVertical(Alignment.Top),
            ) {
            Surface(
                shape = RoundedCornerShape(32.dp),
                color = dockBg,
                shadowElevation = 12.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(Modifier.fillMaxWidth().padding(12.dp)) {
                    AnimatedContent(
                        targetState = when {
                            picking -> 2
                            showDelete -> 3
                            showFirstCheckPrompt -> 1
                            else -> 0
                        },
                        // New content fades in while the old fades out; SizeTransform keeps outline and shadow in step
                        transitionSpec = {
                            (fadeIn(tween(160, delayMillis = 40)) togetherWith fadeOut(tween(90)))
                                .using(AppMotion.panelSizeTransform())
                        },
                        contentAlignment = Alignment.TopCenter,
                        label = "dock report switch",
                    ) { kind ->
                        if (kind == 1) {
                            FirstCheckPromptPanel(
                                availableCount = shownAvailableCount,
                                onLater = onDismissFirstCheckPrompt,
                                onDownloadNow = onDownloadAvailableNow,
                            )
                        } else if (kind == 3) {
                            DeleteByFormatPanel(
                                files = deleteFiles,
                                deleteState = deleteState,
                                albumCount = shownCount,
                                onDelete = deleteGroup,
                                onBack = { if (!deleteBusy) deletePanel = false },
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
                                    fileNameBase = defStaticName,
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
                                            AppMotion.panelSizeTransform(),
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
                                                stopRequested -> "Stopping…"
                                                batchState.mode == BatchCoverMode.ANIMATED -> "Downloading animated artwork…"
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
                                    visible = !running && prefsOpen,
                                    enter = AppMotion.expandVertical(Alignment.Bottom),
                                    exit = AppMotion.shrinkVertical(Alignment.Bottom),
                                ) {
                                    CoverOptions(
                                        coverMode = coverMode,
                                        animQuality = animQuality,
                                        animFormat = animFormat,
                                        animTall = animTall,
                                        staticQuality = staticQuality,
                                        staticFormat = staticFormat,
                                        onSelectAnimQuality = { animQuality = it },
                                        onSelectAnimFormat = { animFormat = it },
                                        onSelectAnimTall = { animTall = it },
                                        onSelectStaticQuality = { staticQuality = it },
                                        onSelectStaticFormat = { staticFormat = it },
                                    )
                                }

                                // Mode selector stays visible while compact and sits right above the actions when expanded
                                AnimatedVisibility(
                                    visible = !running,
                                    enter = AppMotion.expandVertical(Alignment.Bottom),
                                    exit = AppMotion.shrinkVertical(Alignment.Bottom),
                                ) {
                                    DockModeBar(
                                        coverMode = coverMode,
                                        animatedEnabled = animatedAllowed,
                                        onSelectMode = { coverMode = it },
                                        modifier = Modifier.padding(bottom = 10.dp),
                                    )
                                }

                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.weight(1f)) {
                                DockMainButton(
                                    running = running,
                                    stopping = running && stopRequested,
                                    enabled = true,
                                    label = when {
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
                                    enter = expandHorizontally(AppMotion.SpatialIntSize, expandFrom = Alignment.Start, clip = true) + fadeIn(tween(140)),
                                    exit = shrinkHorizontally(AppMotion.SpatialIntSize, shrinkTowards = Alignment.Start, clip = true) + fadeOut(tween(90)),
                                ) {
                                    Row {
                                        Spacer(Modifier.width(2.dp))
                                        PickCoverButton(
                                            onClick = { startDownload(true) },
                                            enabled = true,
                                            height = 56.dp,
                                            contentDescription = "Choose the cover of each of the $shownCount albums",
                                        )
                                    }
                                }
                                AnimatedVisibility(
                                    visible = !running && canDelete,
                                    enter = expandHorizontally(AppMotion.SpatialIntSize, expandFrom = Alignment.Start, clip = true) + fadeIn(tween(140)),
                                    exit = shrinkHorizontally(AppMotion.SpatialIntSize, shrinkTowards = Alignment.Start, clip = true) + fadeOut(tween(90)),
                                ) {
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
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FirstCheckPromptPanel(
    availableCount: Int,
    onLater: () -> Unit,
    onDownloadNow: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    Column(Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp, end = 6.dp)) {
        Text(
            "Download animated artwork?",
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
            color = colors.onPrimaryContainer,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "$availableCount ${if (availableCount == 1) "album has" else "albums have"} animated artwork available. Would you like to download ${if (availableCount == 1) "it" else "them"} now?",
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp),
            color = colors.onPrimaryContainer.copy(alpha = 0.8f),
        )
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onLater()
                },
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = colors.onPrimaryContainer.copy(alpha = 0.12f),
                    contentColor = colors.onPrimaryContainer,
                ),
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Text("Later", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), maxLines = 1)
            }
            Button(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onDownloadNow()
                },
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                ),
                modifier = Modifier.weight(1f).height(52.dp),
            ) {
                Text("Download now", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp), maxLines = 1)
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
private fun DockModeBar(
    coverMode: BatchCoverMode,
    animatedEnabled: Boolean,
    onSelectMode: (BatchCoverMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val fg = colors.onPrimaryContainer
    Box(modifier.fillMaxWidth()) {
        SegmentedTwoOptionBar(
            firstSelected = coverMode == BatchCoverMode.ANIMATED,
            onSelectFirst = { onSelectMode(BatchCoverMode.ANIMATED) },
            onSelectSecond = { onSelectMode(BatchCoverMode.STATIC) },
            firstLabel = "Animated",
            secondLabel = "Static",
            firstIconRes = R.drawable.ic_motion,
            secondIconRes = R.drawable.ic_image,
            pillColor = colors.onPrimaryContainer.copy(alpha = 0.08f),
            firstEnabled = animatedEnabled,
            toggleColors = ToggleButtonDefaults.colors(
                containerColor = Color.Transparent,
                contentColor = fg,
                checkedContainerColor = colors.onPrimaryContainer,
                checkedContentColor = colors.primaryContainer,
                disabledContainerColor = Color.Transparent,
                disabledContentColor = fg.copy(alpha = 0.38f),
            ),
            buttonHeight = 38.dp,
            iconSize = 17.dp,
            fontSize = 13.5.sp,
            horizontalPadding = 10.dp,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CoverOptions(
    coverMode: BatchCoverMode,
    animQuality: AnimatedQualityPref,
    animFormat: AnimatedFormat,
    animTall: Boolean,
    staticQuality: StaticQuality,
    staticFormat: StaticFormat,
    onSelectAnimQuality: (AnimatedQualityPref) -> Unit,
    onSelectAnimFormat: (AnimatedFormat) -> Unit,
    onSelectAnimTall: (Boolean) -> Unit,
    onSelectStaticQuality: (StaticQuality) -> Unit,
    onSelectStaticFormat: (StaticFormat) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val fg = colors.onPrimaryContainer
    val tint = colors.onPrimaryContainer.copy(alpha = 0.12f)
    val pickerColors = ButtonDefaults.filledTonalButtonColors(containerColor = tint, contentColor = fg)

    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        AnimatedContent(
            targetState = coverMode,
            transitionSpec = {
                (fadeIn(tween(140, delayMillis = 40)) togetherWith fadeOut(tween(80))).using(
                    AppMotion.panelSizeTransform(),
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
        AppMotion.SpatialDp,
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

/**
 * One album of a static batch with pick-on-the-go: every cover found for it, with its size.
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
    fileNameBase: String,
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
            (if (n == 1) "1 cover found" else "$n covers found") + "  ·  saves as $fileNameBase.${format.ext}",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        // Keyed by album so the grid scrolls back to the top for each new album
        key(pick.album.key) {
            val current = remember(pick.album) { pick.album.tracks.firstOrNull { it.staticCoverId != null } }
            if (stretched) {
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    StaticPickGridBody(pick.candidates, quality, onPick, maxHeightFraction = 2f, current = current)
                }
            } else {
                StaticPickGridBody(pick.candidates, quality, onPick, maxHeightFraction = 0.5f, current = current)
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
    deleteState: DeleteTaskState,
    albumCount: Int,
    onDelete: (CoverDeleter.FormatGroup) -> Unit,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val busy = deleteState.busy
    BackHandler(enabled = !busy, onBack = onBack)
    val groups = files.orEmpty().groupBy { it.group }.filterKeys { it != null }
    Column(Modifier.fillMaxWidth().padding(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, enabled = !busy, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(40.dp)) {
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
        val shownProgress = rememberLastWhile(busy, deleteState)
        AnimatedVisibility(
            visible = busy,
            enter = AppMotion.expandVertical(Alignment.Top),
            exit = AppMotion.shrinkVertical(Alignment.Top),
        ) {
            val left = (shownProgress.total - shownProgress.done).coerceAtLeast(0)
            val fraction by animateFloatAsState(
                if (shownProgress.total == 0) 0f else shownProgress.done.toFloat() / shownProgress.total,
                tween(200, easing = FastOutSlowInEasing),
                label = "delete progress",
            )
            Column(Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp, end = 4.dp, bottom = 4.dp)) {
                Text(
                    (if (left == 1) "1 left" else "$left left") + (shownProgress.folder.takeIf { it.isNotBlank() }?.let { "  ·  $it" } ?: ""),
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
