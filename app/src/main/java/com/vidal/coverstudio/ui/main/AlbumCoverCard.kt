package com.vidal.coverstudio.ui.main

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.expandVertically
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.vidal.coverstudio.cover.AnimatedAvailability
import com.vidal.coverstudio.cover.CoverDeleter
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyItems
import kotlinx.coroutines.launch
import com.vidal.coverstudio.cover.StaticPrefetch
import com.vidal.coverstudio.cover.ReportKind
import com.vidal.coverstudio.cover.BatchCoverMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.material3.LoadingIndicator
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.animation.animateColorAsState
import androidx.activity.compose.BackHandler
import android.view.HapticFeedbackConstants
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.CoverDownloadManager
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.cover.CoverTaskState
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.net.AnimatedArtworkResult
import com.vidal.coverstudio.net.AnimatedFormat
import com.vidal.coverstudio.net.AnimatedQualityPref
import com.vidal.coverstudio.net.BatchOptionsPref
import com.vidal.coverstudio.net.AnimatedVariant
import com.vidal.coverstudio.net.ArtworkM8tecApi
import com.vidal.coverstudio.net.Net
import com.vidal.coverstudio.net.StaticCoverApi
import com.vidal.coverstudio.net.StaticCoverCandidate
import com.vidal.coverstudio.net.StaticFormat
import com.vidal.coverstudio.net.StaticQuality
import com.vidal.coverstudio.net.StaticSource
import com.vidal.coverstudio.scan.CoverFiles
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.LocalAppTones
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import com.vidal.coverstudio.util.SafeWrite
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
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
 * - Mode switch: Animated cover (artwork.m8tec.top) | Static cover (iTunes / Deezer / Cover Art Archive)
 * - Animated section: 2 rows — top row [Quality dropdown, Format 'MP4'/'WebP' dropdown], bottom row [Download / Replace]
 * - Static section: 2 rows — top row [Quality dropdown, Format 'JPG'/'PNG'/'WebP' dropdown], bottom row [Download / Replace]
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
                    onClick = { if (!taskState.running) onDismiss() },
                ),
        )
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) { it + extraSlidePx } + fadeIn(tween(180)),
        exit = slideOutVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)) { it + extraSlidePx } + fadeOut(tween(140)),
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
                    onClose = { if (!taskState.running) onDismiss() },
                    onStartAnimated = { variant, format ->
                        CoverDownloadManager.downloadAnimated(ctx, shownAlbum, variant, format, covers, onDownloadCompleted)
                    },
                    onStartStatic = { cand, quality, format ->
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
    onStartStatic: (StaticCoverCandidate, StaticQuality, StaticFormat) -> Unit,
    onCancelDownload: () -> Unit,
    onCoverFilesSynced: () -> Unit,
) {
    val ctx = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val tones = LocalAppTones.current

    // Albums known to have no animated artwork open straight on Static, without the mode switch
    val missingAnimated by AnimatedAvailability.missing.collectAsState()
    val noAnimated = AnimatedAvailability.keyOf(album) in missingAnimated
    var mode by remember(album.key) { mutableStateOf(if (noAnimated) CoverMode.STATIC else CoverMode.ANIMATED) }
    LaunchedEffect(noAnimated) { if (noAnimated) mode = CoverMode.STATIC }
    var lookupGen by remember(album.key) { mutableIntStateOf(0) }

    LaunchedEffect(album.key) {
        val changed = withContext(Dispatchers.IO) {
            syncAlbumFolderCovers(ctx, album)
        }
        if (changed) onCoverFilesSynced()
    }

    val animEnabled = remember { prefs.getBoolean("anim_enabled", true) }
    // "User preferences" in Settings: no quality/size/format pickers, the Settings defaults are used
    val askEveryTime = remember { BatchOptionsPref.of(prefs.getString(BatchOptionsPref.KEY, null)) == BatchOptionsPref.ASK }
    val defaultAnimTall = remember { prefs.getBoolean("anim_tall", false) }
    val defaultAnimQual = remember { AnimatedQualityPref.of(prefs.getString("anim_quality", "1080h")) }
    val defaultAnimFmt = remember { AnimatedFormat.of(prefs.getString("anim_format", "mp4")) }

    val enabledStaticSources = remember {
        buildSet {
            if (prefs.getBoolean("src_itunes", true)) add(StaticSource.ITUNES)
            if (prefs.getBoolean("src_deezer", true)) add(StaticSource.DEEZER)
            if (prefs.getBoolean("src_caa", true)) add(StaticSource.COVER_ART_ARCHIVE)
        }
    }
    val defaultStaticQual = remember { StaticQuality.of(prefs.getString("static_quality", "original")) }
    val defaultStaticFmt = remember { StaticFormat.of(prefs.getString("static_format", "png")) }
    val pickOnGo = remember { prefs.getBoolean("static_pick_on_go", false) }
    var picking by remember(album.key) { mutableStateOf(false) }
    DisposableEffect(album.key) { onDispose { StaticPrefetch.clear() } }

    val cacheKey = remember(album.key) { SessionCoverLookupCache.animatedKey(album) }
    var animLoading by remember(album.key) { mutableStateOf(false) }
    var animResult by remember(album.key) { mutableStateOf<AnimatedArtworkResult?>(SessionCoverLookupCache.animated[cacheKey]) }
    var selectedAnimTall by remember(album.key) { mutableStateOf(defaultAnimTall) }
    var selectedAnimVariant by remember(album.key) { mutableStateOf<AnimatedVariant?>(null) }
    var selectedAnimFormat by remember(album.key) { mutableStateOf(defaultAnimFmt) }

    val staticCacheKey = remember(album.key, enabledStaticSources) {
        "${album.artistName}|${album.albumName}|${enabledStaticSources.joinToString(",") { it.id }}" + if (pickOnGo) "|all" else ""
    }
    var staticLoading by remember(album.key) { mutableStateOf(false) }
    var staticCandidates by remember(album.key) {
        mutableStateOf(SessionCoverLookupCache.staticResults[staticCacheKey].orEmpty())
    }
    var selectedStaticCandidate by remember(album.key) {
        mutableStateOf(SessionCoverLookupCache.staticResults[staticCacheKey]?.firstOrNull())
    }
    var selectedStaticQuality by remember(album.key) { mutableStateOf(defaultStaticQual) }
    var selectedStaticFormat by remember(album.key) { mutableStateOf(defaultStaticFmt) }

    LaunchedEffect(album.key, lookupGen) {
        CoverDownloadManager.clearOutcome()
        if (animEnabled && !noAnimated && (lookupGen > 0 || cacheKey !in SessionCoverLookupCache.animatedAttempted)) {
            animLoading = true
            val lookup = withContext(Dispatchers.IO) {
                ArtworkM8tecApi.lookup(album.artistName, album.albumName)
            }
            val res = (lookup as? ArtworkM8tecApi.Lookup.Found)?.result
            if (lookup == ArtworkM8tecApi.Lookup.NotFound) AnimatedAvailability.markMissing(album)
            if (res != null) AnimatedAvailability.markAvailable(album)
            SessionCoverLookupCache.animatedAttempted += cacheKey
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

    LaunchedEffect(album.key, lookupGen) {
        if (enabledStaticSources.isNotEmpty() && (lookupGen > 0 || staticCacheKey !in SessionCoverLookupCache.staticAttempted)) {
            staticLoading = true
            val list = withContext(Dispatchers.IO) {
                if (pickOnGo) {
                    StaticCoverApi.searchAllCandidates(album.artistName, album.albumName, enabledStaticSources)
                } else {
                    StaticCoverApi.searchAll(album.artistName, album.albumName, enabledStaticSources)
                }
            }
            SessionCoverLookupCache.staticAttempted += staticCacheKey
            SessionCoverLookupCache.staticResults[staticCacheKey] = list
            staticCandidates = list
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
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                }.getOrNull()
            }
        }
    }

    val isDownloadingThis = taskState.running && taskState.albumKey == album.key
    val reportHere = taskState.report?.takeIf { !taskState.running && taskState.albumKey == album.key }
    LaunchedEffect(isDownloadingThis) { if (isDownloadingThis) picking = false }

    // Cover files already in the album folders: they show the delete button and fill its list
    val scope = rememberCoroutineScope()
    var deleting by remember(album.key) { mutableStateOf(false) }
    var filesGen by remember(album.key) { mutableIntStateOf(0) }
    val coverFiles by produceState(emptyList<CoverDeleter.CoverFile>(), album.key, filesGen, taskState.running) {
        value = withContext(Dispatchers.IO) { CoverDeleter.list(ctx, album) }
    }
    val deleteCover: (CoverDeleter.CoverFile) -> Unit = { file ->
        scope.launch {
            val changed = withContext(Dispatchers.IO) {
                CoverDeleter.delete(ctx, file)
                syncAlbumFolderCovers(ctx, album)
            }
            covers.forgetAlbum(album.key)
            if (changed) onCoverFilesSynced()
            val left = withContext(Dispatchers.IO) { CoverDeleter.list(ctx, album) }
            filesGen++
            if (left.isEmpty()) deleting = false
        }
    }

    val phase = when {
        isDownloadingThis -> CardPhase.PROGRESS
        deleting -> CardPhase.DELETE
        picking && mode == CoverMode.STATIC -> CardPhase.PICK
        else -> CardPhase.OPTIONS
    }
    val shownReport = rememberLastWhile(reportHere != null, reportHere).orEmpty()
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
        AnimatedVisibility(
            visible = reportHere != null,
            enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), expandFrom = Alignment.Bottom) + fadeIn(tween(160)),
            exit = shrinkVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), shrinkTowards = Alignment.Bottom) + fadeOut(tween(110)),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Surface(
                    shape = RoundedCornerShape(32.dp),
                    color = surfaces.dock,
                    shadowElevation = 12.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    // No bottom padding: the report adds its own, and drops it while a list is open
                    Box(Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 12.dp)) {
                        val failed = shownReport.any { it.kind == ReportKind.ERROR }
                        CoverReportContent(
                            title = if (failed) "Download failed" else "Cover saved",
                            subtitle = album.albumName,
                            entries = shownReport,
                            byTags = byTags,
                            covers = covers,
                            onClose = { CoverDownloadManager.clearOutcome() },
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
        // Albums that already have covers get a card above with a button for each current one
        val staticTrack = album.tracks.firstOrNull { it.staticCoverId != null }
        val animatedTrack = album.tracks.firstOrNull { it.animatedCoverId != null }
        AnimatedVisibility(
            visible = phase == CardPhase.OPTIONS && reportHere == null && (staticTrack != null || animatedTrack != null),
            enter = expandVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), expandFrom = Alignment.Bottom) + fadeIn(tween(160)),
            exit = shrinkVertically(spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium), shrinkTowards = Alignment.Bottom) + fadeOut(tween(110)),
        ) {
            Column(Modifier.fillMaxWidth()) {
                CurrentCoversCard(staticTrack = staticTrack, animatedTrack = animatedTrack)
                Spacer(Modifier.height(10.dp))
            }
        }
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
                        .using(SizeTransform(clip = true) { _, _ -> spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium) })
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
                            title = if (taskState.mode == BatchCoverMode.ANIMATED) "Downloading animated cover…" else "Downloading static cover…",
                            detail = cleanStep(taskState.status),
                            indeterminate = taskState.indeterminate,
                        )
                        CancelDownloadButton(onCancelDownload)
                    }
                    CardPhase.DELETE -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        DeleteCoversList(
                            files = coverFiles,
                            onBack = { deleting = false },
                            onDelete = deleteCover,
                        )
                    }
                    CardPhase.PICK -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        StaticPickGrid(
                            candidates = staticCandidates,
                            quality = selectedStaticQuality,
                            format = selectedStaticFormat,
                            onBack = { picking = false },
                            onPick = { c -> onStartStatic(c, selectedStaticQuality, selectedStaticFormat) },
                        )
                    }
                    CardPhase.OPTIONS -> Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        // Header: thumbnail + album/artist + existing badges + close button
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(surfaces.inset)) {
                                val bmp = previewBmp
                                if (bmp != null) {
                                    Image(
                                        bmp.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    TrackCover(album.representative, byTags, covers, size = 56.dp, corner = 12.dp)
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

                        Spacer(Modifier.height(14.dp))

                        if (!noAnimated) {
                            // 2-option selector: Animated cover | Static cover
                            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                                Surface(shape = CircleShape, color = surfaces.inset, modifier = Modifier.fillMaxWidth()) {
                                    val modeColors = ToggleButtonDefaults.colors(
                                        containerColor = Color.Transparent,
                                        contentColor = colors.onSurfaceVariant,
                                        checkedContainerColor = surfaces.selection,
                                        checkedContentColor = surfaces.onSelection,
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
                                                    checked = mode == CoverMode.ANIMATED,
                                                    onCheckedChange = { if (!isDownloadingThis) mode = CoverMode.ANIMATED },
                                                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                                                    colors = modeColors,
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                    modifier = Modifier.weight(1f).height(42.dp),
                                                ) {
                                                    Icon(painterResource(R.drawable.ic_motion), contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Animated cover", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp), maxLines = 1)
                                                }
                                            },
                                            menuContent = {},
                                        )
                                        customItem(
                                            buttonGroupContent = {
                                                ToggleButton(
                                                    checked = mode == CoverMode.STATIC,
                                                    onCheckedChange = { if (!isDownloadingThis) mode = CoverMode.STATIC },
                                                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                                                    colors = modeColors,
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                    modifier = Modifier.weight(1f).height(42.dp),
                                                ) {
                                                    Icon(painterResource(R.drawable.ic_image), contentDescription = null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Static cover", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp), maxLines = 1)
                                                }
                                            },
                                            menuContent = {},
                                        )
                                    }
                                }
                            }

                        }
                        Spacer(Modifier.height(12.dp))

                        AnimatedContent(
                            targetState = mode,
                            transitionSpec = {
                                (fadeIn(tween(150)) togetherWith fadeOut(tween(110)))
                                    .using(SizeTransform(clip = true) { _, _ -> spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium) })
                            },
                            label = "cover mode panel",
                        ) { activeMode ->
                            when (activeMode) {
                                CoverMode.ANIMATED -> AnimatedCoverPanel(
                                    showPickers = askEveryTime,
                                    enabled = animEnabled,
                                    loading = animLoading,
                                    result = animResult,
                                    selectedTall = selectedAnimTall,
                                    selectedVariant = selectedAnimVariant,
                                    selectedFormat = selectedAnimFormat,
                                    existingFileNames = album.existingFileNames,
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
                                    canDelete = coverFiles.isNotEmpty(),
                                    onDeleteClick = { deleting = true },
                                    onDownload = { v -> onStartAnimated(v, selectedAnimFormat) },
                                )
                                CoverMode.STATIC -> StaticCoverPanel(
                                    showPickers = askEveryTime,
                                    enabled = enabledStaticSources.isNotEmpty(),
                                    loading = staticLoading,
                                    // With "Pick up on the go" the lookup lists every cover; the source chips
                                    // and Download use the best one of each source, the pick button all of them
                                    candidates = if (pickOnGo) staticCandidates.distinctBy { it.source } else staticCandidates,
                                    selectedCandidate = selectedStaticCandidate,
                                    selectedQuality = selectedStaticQuality,
                                    selectedFormat = selectedStaticFormat,
                                    existingFileNames = album.existingFileNames,
                                    busy = isDownloadingThis,
                                    onSelectCandidate = { selectedStaticCandidate = it },
                                    onSelectQuality = { selectedStaticQuality = it },
                                    onSelectFormat = { selectedStaticFormat = it },
                                    onRetry = { lookupGen++ },
                                    pickOnGo = pickOnGo,
                                    canDelete = coverFiles.isNotEmpty(),
                                    onDeleteClick = { deleting = true },
                                    onDownload = { c -> onStartStatic(c, selectedStaticQuality, selectedStaticFormat) },
                                    onPick = { picking = true },
                                )
                            }
                        }

                        // Cancelled downloads leave a short note; finished ones show the report instead
                        if (!isDownloadingThis && taskState.albumKey == album.key && taskState.error != null && taskState.report == null) {
                            Spacer(Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.errorContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    taskState.error,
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AnimatedCoverPanel(
    showPickers: Boolean,
    enabled: Boolean,
    loading: Boolean,
    result: AnimatedArtworkResult?,
    selectedTall: Boolean,
    selectedVariant: AnimatedVariant?,
    selectedFormat: AnimatedFormat,
    existingFileNames: Set<String>,
    busy: Boolean,
    onSelectVariant: (AnimatedVariant) -> Unit,
    onSelectFormat: (AnimatedFormat) -> Unit,
    onSelectTall: (Boolean) -> Unit,
    onRetry: () -> Unit,
    canDelete: Boolean,
    onDeleteClick: () -> Unit,
    onDownload: (AnimatedVariant) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val variants = result?.variantsFor(selectedTall).orEmpty()
    val effectiveVariant = selectedVariant ?: variants.firstOrNull()
    val fileName = "cover.${selectedFormat.ext}"
    val exists = fileName.lowercase() in existingFileNames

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

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val statusText = when {
                !enabled -> "Animated covers disabled in Settings"
                loading -> "Searching artwork.m8tec.top…"
                result == null || ( !result.hasSquare && !result.hasTall ) -> "No animated cover found on artwork.m8tec.top"
                !showPickers && effectiveVariant != null ->
                    "${effectiveVariant.dropdownLabel}  ·  ${if (selectedTall) "Tall" else "Square"}  ·  ${selectedFormat.label}"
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
            if (!loading && enabled && (result == null || (!result.hasSquare && !result.hasTall))) {
                FilledTonalButton(
                    onClick = onRetry,
                    shapes = ButtonDefaults.shapes(shape = CircleShape),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(30.dp),
                ) { Text("Retry", style = MaterialTheme.typography.labelSmall) }
            }
        }

        if (showPickers) {
            Spacer(Modifier.height(10.dp))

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

        // Row 3: Download / Replace button, with delete next to it when the album has covers
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { effectiveVariant?.let(onDownload) },
                enabled = !busy && enabled && effectiveVariant != null,
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                modifier = Modifier.weight(1f).height(50.dp),
            ) {
                Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (exists) "Replace $fileName" else "Download $fileName",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (canDelete) {
                Spacer(Modifier.width(8.dp))
                DeleteCoversButton(enabled = !busy, onClick = onDeleteClick)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StaticCoverPanel(
    showPickers: Boolean,
    enabled: Boolean,
    loading: Boolean,
    candidates: List<StaticCoverCandidate>,
    selectedCandidate: StaticCoverCandidate?,
    selectedQuality: StaticQuality,
    selectedFormat: StaticFormat,
    existingFileNames: Set<String>,
    busy: Boolean,
    onSelectCandidate: (StaticCoverCandidate) -> Unit,
    onSelectQuality: (StaticQuality) -> Unit,
    onSelectFormat: (StaticFormat) -> Unit,
    onRetry: () -> Unit,
    pickOnGo: Boolean,
    canDelete: Boolean,
    onDeleteClick: () -> Unit,
    onDownload: (StaticCoverCandidate) -> Unit,
    onPick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val effective = selectedCandidate ?: candidates.firstOrNull()
    val fileName = "cover.${selectedFormat.ext}"
    val exists = fileName.lowercase() in existingFileNames

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val statusText = when {
                !enabled -> "All static sources disabled in Settings"
                loading -> "Searching iTunes, Deezer & Cover Art Archive…"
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
            if (!loading && enabled && candidates.isEmpty()) {
                FilledTonalButton(
                    onClick = onRetry,
                    shapes = ButtonDefaults.shapes(shape = CircleShape),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier.height(30.dp),
                ) { Text("Retry", style = MaterialTheme.typography.labelSmall) }
            }
        }

        if (candidates.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (cand in candidates) {
                        val isSel = cand.source == effective?.source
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

        if (showPickers) {
            Spacer(Modifier.height(10.dp))

            // Row 1: Left = Quality dropdown, Right = Format dropdown
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PickerDropdownButton(
                    label = selectedQuality.label,
                    enabled = !busy && effective != null,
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
        }

        Spacer(Modifier.height(10.dp))

        // Row 3: Download / Replace button, with delete next to it when the album has covers
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            // With "Pick up on the go" the pick button joins Download on its right, as one connected pair
            val endRadius = if (pickOnGo) 8.dp else 25.dp
            Button(
                onClick = { effective?.let(onDownload) },
                enabled = !busy && enabled && effective != null,
                shapes = ButtonDefaults.shapes(
                    shape = RoundedCornerShape(topStart = 25.dp, bottomStart = 25.dp, topEnd = endRadius, bottomEnd = endRadius),
                ),
                modifier = Modifier.weight(1f).height(50.dp),
            ) {
                Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (exists) "Replace $fileName" else "Download $fileName",
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (pickOnGo) {
                Spacer(Modifier.width(2.dp))
                PickCoverButton(
                    onClick = onPick,
                    enabled = !busy && enabled && candidates.isNotEmpty(),
                    height = 50.dp,
                )
            }
            if (canDelete) {
                Spacer(Modifier.width(8.dp))
                DeleteCoversButton(enabled = !busy, onClick = onDeleteClick)
            }
        }
    }
}

/** Buttons that open the album's current static cover and animated artwork in the phone's viewer. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun CurrentCoversCard(staticTrack: Track?, animatedTrack: Track?) {
    val surfaces = LocalAppSurfaces.current
    val ctx = LocalContext.current
    val view = LocalView.current
    fun open(t: Track, id: String, name: String?) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val fileName = name ?: id.substringAfterLast('/')
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val mime = when (ext) {
            "mp4" -> "video/mp4"
            "webp" -> "image/webp"
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            else -> "*/*"
        }
        val uri = DocumentsContract.buildDocumentUriUsingTree(t.tree, id)
        openCoverUri(ctx, uri, mime, fileName)
    }
    Surface(
        shape = RoundedCornerShape(32.dp),
        color = surfaces.dock,
        shadowElevation = 12.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val staticId = staticTrack?.staticCoverId
            if (staticTrack != null && staticId != null) {
                FilledTonalButton(
                    onClick = { open(staticTrack, staticId, staticTrack.staticCoverName) },
                    shapes = ButtonDefaults.shapes(shape = CircleShape),
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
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
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    modifier = Modifier.weight(1f).height(48.dp),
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
        modifier = Modifier
            .width(height)
            .height(height)
            .semantics { this.contentDescription = contentDescription },
    ) {
        Icon(
            painterResource(R.drawable.ic_pick),
            contentDescription = null,
            modifier = Modifier.size(20.dp).offset(x = (-1.5).dp),
        )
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
    val surfaces = LocalAppSurfaces.current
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
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(20.dp),
            containerColor = surfaces.inset,
        ) {
            val itemShape = RoundedCornerShape(14.dp)
            options.forEachIndexed { i, opt ->
                SelectableDropdownMenuItem(
                    selected = i == selectedIndex,
                    onClick = { open = false; onPick(i) },
                    text = { Text(opt, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 14.5.sp)) },
                    shapes = MenuDefaults.itemShapes(shape = itemShape, selectedShape = itemShape),
                    leadingIcon = { Spacer(Modifier.size(18.dp)) },
                    selectedLeadingIcon = { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(18.dp)) },
                    colors = MenuDefaults.selectableItemColors(
                        containerColor = Color.Transparent,
                        selectedContainerColor = surfaces.selection,
                        selectedTextColor = surfaces.onSelection,
                        selectedLeadingIconColor = surfaces.onSelection,
                    ),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
    }
}

internal fun syncAlbumFolderCovers(ctx: Context, album: AlbumItem): Boolean {
    var changed = false
    for ((tree, dirId) in album.dirs) {
        val children = runCatching { SafeWrite.listChildren(ctx.contentResolver, tree, dirId) }.getOrNull() ?: continue
        val byName = children.filter { !it.isDir }.associateBy { it.name.lowercase() }
        val webpAnim = HashMap<String, Boolean>()
        fun isAnimWebp(name: String, id: String): Boolean = webpAnim.getOrPut(name) {
            runCatching {
                val uri: Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                ctx.contentResolver.openInputStream(uri)?.use { stream ->
                    val buf = ByteArray(32)
                    var total = 0
                    while (total < buf.size) {
                        val n = stream.read(buf, total, buf.size - total)
                        if (n <= 0) break
                        total += n
                    }
                    CoverFiles.isAnimatedWebpHeader(buf, total)
                } ?: false
            }.getOrDefault(false)
        }

        val staticEntry = CoverFiles.STATIC_COVER_NAMES.firstNotNullOfOrNull { n ->
            val e = byName[n] ?: return@firstNotNullOfOrNull null
            if (n.endsWith(".webp") && isAnimWebp(n, e.id)) null else e
        }
        val animEntry = CoverFiles.ANIMATED_COVER_NAMES.firstNotNullOfOrNull { n ->
            val e = byName[n] ?: return@firstNotNullOfOrNull null
            when {
                n.endsWith(".mp4") -> e
                n.endsWith(".webp") && isAnimWebp(n, e.id) -> e
                else -> null
            }
        }
        for (t in album.tracks) {
            if (t.tree == tree && t.dirId == dirId) {
                if (t.staticCoverId != staticEntry?.id || t.staticCoverName != staticEntry?.name) {
                    t.staticCoverId = staticEntry?.id
                    t.staticCoverName = staticEntry?.name
                    if (staticEntry == null) t.staticMediaId = null
                    changed = true
                }
                if (t.animatedCoverId != animEntry?.id || t.animatedCoverName != animEntry?.name) {
                    t.animatedCoverId = animEntry?.id
                    t.animatedCoverName = animEntry?.name
                    changed = true
                }
            }
        }
    }
    return changed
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
    quality: StaticQuality,
    format: StaticFormat,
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
                    (if (candidates.size == 1) "1 cover found" else "${candidates.size} covers found") + "  ·  saves as cover.${format.ext}",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        StaticPickGridBody(candidates, quality, onPick)
    }
}

/** Two-column, scrolling grid of static covers with their real size; shared with the batch dock. */
@Composable
internal fun StaticPickGridBody(
    candidates: List<StaticCoverCandidate>,
    quality: StaticQuality,
    onPick: (StaticCoverCandidate) -> Unit,
    maxHeightFraction: Float = 0.6f,
) {
    val maxH = LocalConfiguration.current.screenHeightDp.dp * maxHeightFraction
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().heightIn(max = maxH),
    ) {
        items(candidates, key = { it.urlFor(StaticQuality.ORIGINAL) }) { cand ->
            PickCell(cand, quality, onPick)
        }
    }
}

private class PickInfo(val thumb: ImageBitmap?, val width: Int, val height: Int)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PickCell(cand: StaticCoverCandidate, quality: StaticQuality, onPick: (StaticCoverCandidate) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    val url = cand.urlFor(quality)
    // Fetches the file that would be saved, to show its real size; the bytes are reused on pick
    val info by produceState<PickInfo?>(initialValue = null, url) {
        value = withContext(Dispatchers.IO) {
            val bytes = runCatching { StaticPrefetch.fetch(url, cand.source.label) }.getOrNull()
                ?: return@withContext PickInfo(null, 0, 0)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 360) sample *= 2
            val thumb = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            PickInfo(thumb?.asImageBitmap(), bounds.outWidth, bounds.outHeight)
        }
    }
    val loaded = info
    val failed = loaded != null && loaded.width <= 0
    val sizeLabel = when {
        loaded == null -> "Checking size…"
        failed -> "Not available"
        else -> {
            val max = quality.maxPx
            val big = maxOf(loaded.width, loaded.height)
            if (max != null && big > max) {
                val k = max.toFloat() / big
                "${(loaded.width * k).toInt()}×${(loaded.height * k).toInt()}"
            } else {
                "${loaded.width}×${loaded.height}"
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
            Box(
                Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(13.dp)).background(surfaces.card),
                contentAlignment = Alignment.Center,
            ) {
                val thumb = loaded?.thumb
                if (thumb != null) {
                    Image(thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                } else if (loaded == null) {
                    LoadingIndicator(modifier = Modifier.size(36.dp))
                } else {
                    Icon(painterResource(R.drawable.ic_image), contentDescription = null, tint = colors.onSurfaceVariant)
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
    onBack: () -> Unit,
    onDelete: (CoverDeleter.CoverFile) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, shapes = IconButtonDefaults.shapes(), modifier = Modifier.size(40.dp)) {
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
                        IconButton(onClick = { onDelete(file) }, shapes = IconButtonDefaults.shapes()) {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = "Delete ${file.name}", tint = colors.error)
                        }
                    }
                }
            }
        }
    }
}
