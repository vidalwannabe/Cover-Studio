package com.vidal.coverstudio.ui.main

import android.content.Context
import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.AnimatedAvailability
import com.vidal.coverstudio.cover.AvailabilityChecker
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.AlbumLibrary
import com.vidal.coverstudio.model.Sort
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.scan.CoverMetadata
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.LocalAppTones
import com.vidal.coverstudio.ui.theme.animatedGroupShapes
import com.vidal.coverstudio.ui.theme.groupItemColors
import com.vidal.coverstudio.ui.theme.groupItemShapes
import com.vidal.coverstudio.ui.theme.plural
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import com.vidal.coverstudio.util.AppPrefs
import com.vidal.coverstudio.util.rememberPref
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

private const val CURTAIN_MAX_CHILDREN = 24

private val CURTAIN_OPEN_SPEC = spring<Float>(Spring.DampingRatioNoBouncy, stiffness = 1000f, visibilityThreshold = 0.002f)
private val CURTAIN_CLOSE_SPEC = spring<Float>(Spring.DampingRatioNoBouncy, stiffness = 1250f, visibilityThreshold = 0.002f)

private sealed class FlatItem {
    abstract val stableKey: String
    abstract val contentType: String

    class Group(
        val row: AlbumLibrary.Row.Group,
        val segIdx: Int,
        val segCount: Int,
        val topGap: Dp,
    ) : FlatItem() {
        override val stableKey get() = row.stableKey
        override val contentType get() = if (row.artist) "artist" else "album"
    }

    class Curtain(
        val groupKey: String,
        val opening: Boolean,
        val children: List<FlatItem>,
        val token: Long,
        val sessionId: Long,
    ) : FlatItem() {
        override val stableKey get() = "curtain:$groupKey"
        override val contentType get() = "curtain"
    }
}

private class ActiveCurtain(
    val key: String,
    val opening: Boolean,
    val closingChildren: List<FlatItem>,
    val token: Long,
    val sessionId: Long,
)

private fun findNode(tree: List<AlbumLibrary.GroupNode>, key: String): AlbumLibrary.GroupNode? =
    tree.firstOrNull { it.row.key == key }

private fun hasClosedPrevSibling(tree: List<AlbumLibrary.GroupNode>, key: String): Boolean {
    for ((i, n) in tree.withIndex()) {
        if (n.row.key == key) return i > 0 && !tree[i - 1].row.open
    }
    return false
}

private fun buildAlbumChildren(node: AlbumLibrary.GroupNode, maxItems: Int): List<FlatItem> {
    val albums = node.children
    val out = ArrayList<FlatItem>(minOf(maxItems, albums.size))
    for ((ai, album) in albums.withIndex()) {
        if (out.size >= maxItems) break
        val prevA = albums.getOrNull(ai - 1)
        val nextA = albums.getOrNull(ai + 1)
        val cPrev = prevA != null
        val cNext = nextA != null
        val (aSegIdx, aSegCount) = segmentPair(cPrev, cNext)
        val aGap = if (ai == 0) 10.dp else 3.dp
        out += FlatItem.Group(album.row, aSegIdx, aSegCount, aGap)
    }
    return out
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AlbumList(
    listState: LazyListState,
    topPaddingPx: Int,
    bottomPaddingPx: Int,
    hasFolders: Boolean,
    missingPermission: Boolean,
    scanning: Boolean,
    showCheckPromptCard: Boolean,
    checkingAvailability: Boolean,
    totalAlbumCount: Int,
    nf: NumberFormat,
    allTracks: List<Track>,
    tree: List<AlbumLibrary.GroupNode>,
    library: AlbumLibrary,
    activeCardAlbumKey: String?,
    selectedAlbumKeys: Set<String>,
    canSelect: Boolean,
    groupByArtist: Boolean,
    effectiveSort: Sort,
    renderTick: Long,
    listResetTick: Long,
    covers: CoverLoader,
    onToggleOpen: (String) -> Unit,
    onSelectAlbum: (AlbumItem) -> Unit,
    onToggleAlbumSelection: (String) -> Unit,
    onToggleArtistSelection: (AlbumLibrary.GroupNode) -> Unit,
    onPickFolders: () -> Unit,
    onRequestPermission: () -> Unit,
    onStartAvailabilityCheck: () -> Unit,
    onDismissCheckPrompt: () -> Unit,
    onBindScrollUp: ((() -> Unit) -> Unit) = {},
) {
    val density = LocalDensity.current
    val motion = MaterialTheme.motionScheme
    val topDp = with(density) { topPaddingPx.toDp() }
    val bottomDp = with(density) { bottomPaddingPx.toDp() }
    val coverVersion by CoverLoader.version.collectAsState()
    val checkingSet by AnimatedAvailability.checking.collectAsState()
    val availVersion by AnimatedAvailability.version.collectAsState()
    val selecting = selectedAlbumKeys.isNotEmpty()
    val artistNodes = remember(tree) { tree.associateBy { it.row.key } }

    var curtain by remember { mutableStateOf<ActiveCurtain?>(null) }
    var curtainSeq by remember { mutableLongStateOf(0L) }
    var gapAnchorKey by remember { mutableStateOf<String?>(null) }
    var gapAnchorOpening by remember { mutableStateOf(false) }
    var gapAnchorToken by remember { mutableLongStateOf(0L) }
    var gapAnchorPx by remember { mutableFloatStateOf(0f) }
    val gapExtraMaxPx = with(density) { 7.dp.toPx() }

    LaunchedEffect(listResetTick) {
        curtain = null
        gapAnchorKey = null
        gapAnchorPx = 0f
    }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && curtain != null) curtain = null
    }

    val flatItems = remember(tree, curtain) {
        val out = ArrayList<FlatItem>(tree.size)
        val c = curtain
        for ((index, node) in tree.withIndex()) {
            val prev = tree.getOrNull(index - 1)
            val next = tree.getOrNull(index + 1)
            val connectPrev = prev != null && !prev.row.open && !node.row.open
            val connectNext = next != null && !node.row.open && !next.row.open
            val (segIdx, segCount) = segmentPair(connectPrev, connectNext)
            val topGap = when {
                index == 0 -> 0.dp
                segIdx == 0 -> 10.dp
                else -> 3.dp
            }
            out += FlatItem.Group(node.row, segIdx, segCount, topGap)
            if (node.row.artist) {
                if (c != null && c.key == node.row.key) {
                    if (c.opening && node.row.open) {
                        val children = buildAlbumChildren(node, CURTAIN_MAX_CHILDREN)
                        if (children.isNotEmpty()) out += FlatItem.Curtain(node.row.key, true, children, c.token, c.sessionId)
                    } else if (!c.opening && !node.row.open && c.closingChildren.isNotEmpty()) {
                        out += FlatItem.Curtain(node.row.key, false, c.closingChildren, c.token, c.sessionId)
                    }
                } else if (node.row.open) {
                    val albums = node.children
                    for ((ai, album) in albums.withIndex()) {
                        val (aSegIdx, aSegCount) = segmentPair(ai > 0, ai < albums.lastIndex)
                        val aGap = if (ai == 0) 10.dp else 3.dp
                        out += FlatItem.Group(album.row, aSegIdx, aSegCount, aGap)
                    }
                }
            }
        }
        out
    }

    fun handleToggleOpen(key: String) {
        val node = findNode(tree, key)
        if (node != null && node.row.artist) {
            val opening = !node.row.open
            val closingChildren = if (opening) emptyList() else buildAlbumChildren(node, CURTAIN_MAX_CHILDREN)
            curtain = if (opening || closingChildren.isNotEmpty()) {
                val nextToken = ++curtainSeq
                val sessionId = if (curtain?.key == key) curtain!!.sessionId else nextToken
                ActiveCurtain(key, opening, closingChildren, nextToken, sessionId)
            } else null
            if (opening) {
                if (hasClosedPrevSibling(tree, key)) {
                    gapAnchorKey = key
                    gapAnchorOpening = true
                    gapAnchorPx = 0f
                    gapAnchorToken++
                } else {
                    gapAnchorKey = null
                }
            } else {
                if (hasClosedPrevSibling(tree, key)) {
                    gapAnchorKey = key
                    gapAnchorOpening = false
                    gapAnchorPx = gapExtraMaxPx
                    gapAnchorToken++
                } else {
                    gapAnchorKey = null
                }
            }
        }
        onToggleOpen(key)
    }

    LaunchedEffect(gapAnchorToken) {
        if (gapAnchorToken == 0L || gapAnchorKey == null) return@LaunchedEffect
        val start = if (gapAnchorOpening) 0f else gapExtraMaxPx
        val target = if (gapAnchorOpening) gapExtraMaxPx else 0f
        val anim = Animatable(start)
        var prev = start
        gapAnchorPx = start
        try {
            anim.animateTo(
                target,
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium, visibilityThreshold = 0.25f),
            ) {
                if (listState.isScrollInProgress) throw kotlinx.coroutines.CancellationException()
                gapAnchorPx = value
                val step = value - prev
                prev = value
                if (step != 0f) listState.dispatchRawDelta(step)
            }
        } finally {
            gapAnchorKey = null
            gapAnchorPx = 0f
        }
    }

    val scope = rememberCoroutineScope()
    var scrollUpJob by remember { mutableStateOf<CoroutineJob?>(null) }
    // The check prompt shrinks away in place before its list item goes, so the rows below
    // follow it up instead of sliding over a fading card
    val checkCardState = remember { MutableTransitionState(showCheckPromptCard) }
    checkCardState.targetState = showCheckPromptCard
    val checkCardInList = checkCardState.currentState || checkCardState.targetState
    val headerOffset = if (checkCardInList) 1 else 0

    fun stepScrollUp() {
        curtain = null
        fun gapOf(idx: Int): Int = (flatItems.getOrNull(idx) as? FlatItem.Group)?.topGap?.let { with(density) { it.roundToPx() } } ?: 0
        fun findParentGroupIdx(fromIdx: Int): Int? {
            for (i in fromIdx downTo 0) {
                val it = flatItems[i]
                if (it is FlatItem.Group && it.row.depth == 0) return i
            }
            return null
        }
        val topItem = listState.layoutInfo.visibleItemsInfo.firstOrNull {
            (it.index - headerOffset) in flatItems.indices && it.offset + it.size > 4
        }
        var targetFlatIdx: Int? = if (topItem == null || flatItems.isEmpty()) {
            null
        } else {
            val topFlatIdx = topItem.index - headerOffset
            when (val topFlat = flatItems[topFlatIdx]) {
                is FlatItem.Group -> if (topFlat.row.depth > 0) findParentGroupIdx(topFlatIdx - 1) else null
                is FlatItem.Curtain -> flatItems.indexOfFirst { it.stableKey == "g:${topFlat.groupKey}" }.takeIf { it >= 0 }
            }
        }
        targetFlatIdx?.let { resolved ->
            val vis = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == resolved + headerOffset }
            val tGap = gapOf(resolved)
            if (vis != null && vis.offset + tGap >= -6) targetFlatIdx = null
        }
        val targetIndex = targetFlatIdx?.let { it + headerOffset } ?: 0
        val targetOffsetPx = targetFlatIdx?.let { gapOf(it) } ?: 0
        scrollUpJob?.cancel()
        scrollUpJob = scope.launch {
            if (listState.firstVisibleItemIndex - targetIndex > 20) {
                listState.scrollToItem(targetIndex + 14)
            }
            listState.scroll {
                var lastNanos = 0L
                while (true) {
                    val info = listState.layoutInfo
                    val visible = info.visibleItemsInfo
                    val targetVis = visible.firstOrNull { it.index == targetIndex }
                    val remaining = if (targetVis != null) {
                        targetVis.offset.toFloat() + targetOffsetPx
                    } else {
                        val avg = if (visible.isNotEmpty()) visible.sumOf { it.size }.toFloat() / visible.size else 180f
                        val distItems = (listState.firstVisibleItemIndex - targetIndex).coerceAtLeast(0)
                        -(distItems * avg + listState.firstVisibleItemScrollOffset)
                    }
                    if (targetVis != null && remaining >= -1f) {
                        if (remaining < 0f) scrollBy(remaining)
                        break
                    }
                    val step = withFrameNanos { now ->
                        val dt = if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) / 1_000_000_000f).coerceIn(1f / 240f, 0.05f)
                        lastNanos = now
                        val decay = (1f - exp(-10.5 * dt)).toFloat()
                        val raw = remaining * decay
                        if (targetVis != null) raw.coerceAtMost(-1.5f).coerceAtLeast(remaining) else raw.coerceAtMost(-4f)
                    }
                    val consumed = scrollBy(step)
                    if (abs(consumed) < 0.1f) break
                }
            }
        }
    }
    SideEffect { onBindScrollUp(::stepScrollUp) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                top = topDp,
                end = 16.dp,
                bottom = maxOf(bottomDp + 4.dp, 100.dp),
            ),
        ) {
            if (checkCardInList) {
                item(key = "check_prompt", contentType = "check_prompt") {
                    AnimatedVisibility(
                        visibleState = checkCardState,
                        enter = AppMotion.expandVertical(Alignment.Top),
                        exit = AppMotion.shrinkVertical(Alignment.Top),
                        modifier = Modifier.animateItem(
                            fadeInSpec = motion.defaultEffectsSpec(),
                            placementSpec = AppMotion.SpatialIntOffset,
                            fadeOutSpec = null,
                        ),
                    ) {
                        AvailabilityCheckCard(
                            totalAlbumCount = totalAlbumCount,
                            nf = nf,
                            checking = checkingAvailability,
                            onStartCheck = onStartAvailabilityCheck,
                            onDismiss = onDismissCheckPrompt,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }
                }
            }
            itemsIndexed(flatItems, key = { _, it -> it.stableKey }, contentType = { _, it -> it.contentType }) { _, item ->
                val overrideTopGapPx = if (item is FlatItem.Group && item.row.key == gapAnchorKey) {
                    with(density) { 3.dp.toPx() } + gapAnchorPx
                } else null
                when (item) {
                    is FlatItem.Group -> {
                        val artistNode = if (item.row.artist) artistNodes[item.row.key] else null
                        val firstTrack = item.row.tracks.first()
                        val animStatus = if (item.row.artist) null else remember(firstTrack.artistName, firstTrack.albumName, availVersion) {
                            AnimatedAvailability.statusOf(firstTrack.artistName, firstTrack.albumName)
                        }
                        RowOrAlbum(
                            row = item.row,
                            artistNode = artistNode,
                            segIdx = item.segIdx,
                            segCount = item.segCount,
                            topGap = item.topGap,
                            overrideTopGapPx = overrideTopGapPx,
                            library = library,
                            activeCardAlbumKey = activeCardAlbumKey,
                            selectedAlbumKeys = selectedAlbumKeys,
                            selecting = selecting,
                            canSelect = canSelect,
                            groupByArtist = groupByArtist,
                            renderTick = renderTick,
                            coverVersion = coverVersion,
                            covers = covers,
                            isChecking = !item.row.artist && item.row.key in checkingSet,
                            animStatus = animStatus,
                            onToggleOpen = { handleToggleOpen(item.row.key) },
                            onSelectAlbum = { onSelectAlbum(AlbumLibrary.toAlbumItem(item.row)) },
                            onToggleAlbumSelection = { onToggleAlbumSelection(item.row.key) },
                            onToggleArtistSelection = { artistNode?.let(onToggleArtistSelection) },
                        )
                    }
                    is FlatItem.Curtain -> {
                        CurtainSlot(
                            item = item,
                            onDone = { tok -> if (curtain?.token == tok) curtain = null },
                        ) { child ->
                            if (child is FlatItem.Group) {
                                val firstTrack = child.row.tracks.first()
                                val animStatus = remember(firstTrack.artistName, firstTrack.albumName, availVersion) {
                                    AnimatedAvailability.statusOf(firstTrack.artistName, firstTrack.albumName)
                                }
                                RowOrAlbum(
                                    row = child.row,
                                    artistNode = null,
                                    segIdx = child.segIdx,
                                    segCount = child.segCount,
                                    topGap = child.topGap,
                                    overrideTopGapPx = null,
                                    library = library,
                                    activeCardAlbumKey = activeCardAlbumKey,
                                    selectedAlbumKeys = selectedAlbumKeys,
                                    selecting = selecting,
                                    canSelect = canSelect,
                                    groupByArtist = groupByArtist,
                                    renderTick = renderTick,
                                    coverVersion = coverVersion,
                                    covers = covers,
                                    isChecking = child.row.key in checkingSet,
                                    animStatus = animStatus,
                                    onToggleOpen = { handleToggleOpen(child.row.key) },
                                    onSelectAlbum = { onSelectAlbum(AlbumLibrary.toAlbumItem(child.row)) },
                                    onToggleAlbumSelection = { onToggleAlbumSelection(child.row.key) },
                                    onToggleArtistSelection = {},
                                )
                            }
                        }
                    }
                }
            }

            if (!hasFolders || missingPermission || flatItems.isEmpty()) {
                item(key = "empty") {
                    EmptyLibraryFooter(
                        noFolders = !hasFolders,
                        missingPermission = hasFolders && missingPermission,
                        scanning = scanning,
                        hasAnyTracks = allTracks.isNotEmpty(),
                        onPickFolders = onPickFolders,
                        onRequestPermission = onRequestPermission,
                        modifier = Modifier.animateItem(
                            fadeInSpec = motion.defaultEffectsSpec(),
                            placementSpec = AppMotion.SpatialIntOffset,
                            fadeOutSpec = tween(140),
                        ),
                    )
                }
            }
        }

        val canScroll by remember { derivedStateOf { listState.canScrollForward || listState.canScrollBackward } }
        if (flatItems.isNotEmpty() && canScroll) {
            FastScrollbar(
                listState = listState,
                flatItems = flatItems,
                byTags = groupByArtist,
                effectiveSort = effectiveSort,
                topPad = topDp + 4.dp,
                bottomPad = maxOf(bottomDp + 8.dp, 20.dp),
                onJump = { idx ->
                    curtain = null
                    val dest = if (idx == 0) 0 else idx + headerOffset
                    scope.launch { listState.scrollToItem(dest) }
                },
                modifier = Modifier.align(Alignment.TopEnd),
            )
        }
    }
}

@Composable
private fun RowOrAlbum(
    row: AlbumLibrary.Row.Group,
    artistNode: AlbumLibrary.GroupNode?,
    segIdx: Int,
    segCount: Int,
    topGap: Dp,
    overrideTopGapPx: Float?,
    library: AlbumLibrary,
    activeCardAlbumKey: String?,
    selectedAlbumKeys: Set<String>,
    selecting: Boolean,
    canSelect: Boolean,
    groupByArtist: Boolean,
    renderTick: Long,
    coverVersion: Long,
    covers: CoverLoader,
    isChecking: Boolean,
    animStatus: Boolean?,
    modifier: Modifier = Modifier,
    onToggleOpen: () -> Unit,
    onSelectAlbum: () -> Unit,
    onToggleAlbumSelection: () -> Unit,
    onToggleArtistSelection: () -> Unit,
) {
    if (row.artist) {
        val childKeys = remember(artistNode) { artistNode?.children?.map { it.row.key }.orEmpty() }
        val selCount = remember(childKeys, selectedAlbumKeys) { childKeys.count { it in selectedAlbumKeys } }
        val allSel = childKeys.isNotEmpty() && selCount == childKeys.size
        ArtistRow(
            row = row,
            segIdx = segIdx,
            segCount = segCount,
            topGap = topGap,
            overrideTopGapPx = overrideTopGapPx,
            library = library,
            selCount = selCount,
            allSelected = allSel,
            selecting = selecting,
            canSelect = canSelect,
            groupByArtist = groupByArtist,
            renderTick = renderTick,
            coverVersion = coverVersion,
            covers = covers,
            modifier = modifier,
            onToggleOpen = onToggleOpen,
            onToggleSelection = onToggleArtistSelection,
        )
    } else {
        val isMultiSelected = row.key in selectedAlbumKeys
        val isCardOpen = row.key == activeCardAlbumKey
        AlbumRow(
            row = row,
            segIdx = segIdx,
            segCount = segCount,
            topGap = topGap,
            isSelected = isMultiSelected || isCardOpen,
            isMultiSelected = isMultiSelected,
            canSelect = canSelect,
            renderTick = renderTick,
            coverVersion = coverVersion,
            covers = covers,
            isChecking = isChecking,
            animStatus = animStatus,
            modifier = modifier,
            onClick = { if (selecting) onToggleAlbumSelection() else onSelectAlbum() },
            onLongClick = if (canSelect) onToggleAlbumSelection else null,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ArtistRow(
    row: AlbumLibrary.Row.Group,
    segIdx: Int,
    segCount: Int,
    topGap: Dp,
    overrideTopGapPx: Float?,
    library: AlbumLibrary,
    selCount: Int,
    allSelected: Boolean,
    selecting: Boolean,
    canSelect: Boolean,
    groupByArtist: Boolean,
    renderTick: Long,
    coverVersion: Long,
    covers: CoverLoader,
    modifier: Modifier = Modifier,
    onToggleOpen: () -> Unit,
    onToggleSelection: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val motion = MaterialTheme.motionScheme
    val view = LocalView.current
    val first = row.tracks.first()
    val (title, sub) = remember(row.key, row.tracks.size, groupByArtist, renderTick) {
        val t = library.artistOf(first)
        val albums = row.tracks.groupBy { it.albumKey }.values
        val withAnim = albums.count { grp -> grp.any { it.hasAnimatedCover } }
        val withStatic = albums.count { grp -> grp.any { it.hasStaticCover } }
        val s = buildString {
            append(if (albums.size == 1) "1 album" else "${albums.size} albums")
            append("  ·  ")
            append("$withStatic static, $withAnim animated")
        }
        t to s
    }
    val selT by animateFloatAsState(if (allSelected) 1f else 0f, motion.fastEffectsSpec(), label = "artist sel")
    val cardBg = androidx.compose.ui.graphics.lerp(surfaces.card, surfaces.selection, selT)
    val titleColor = androidx.compose.ui.graphics.lerp(colors.onSurface, surfaces.onSelection, selT)
    val subColor = androidx.compose.ui.graphics.lerp(colors.onSurfaceVariant, surfaces.onSelection.copy(alpha = 0.78f), selT)
    val matchColor = androidx.compose.ui.graphics.lerp(colors.primary, surfaces.onSelection, selT)
    val filtered = library.narrowed
    val matchCount = remember(row.shown) { row.shown.distinctBy { it.albumKey }.size }
    val chevronBg = androidx.compose.ui.graphics.lerp(surfaces.screen, surfaces.onSelection.copy(alpha = 0.14f), selT)
    val chevronFg = androidx.compose.ui.graphics.lerp(colors.onSurfaceVariant, surfaces.onSelection, selT)

    val scope = rememberCoroutineScope()
    val interactionSource = remember(scope) { DelayedPressInteractionSource(scope, delayMs = 120L) }
    SideEffect { interactionSource.delayMs = if (selecting) 0L else 120L }

    val angleState = animateFloatAsState(
        targetValue = if (row.open) 90f else 0f,
        animationSpec = AppMotion.SpatialFloat,
        label = "artist chevron",
    )
    val animGap by animateDpAsState(topGap, AppMotion.SpatialDp, label = "artist top gap")
    val gap = if (overrideTopGapPx != null) with(LocalDensity.current) { overrideTopGapPx.toDp() } else animGap
    Box(modifier.fillMaxWidth().padding(top = gap.coerceAtLeast(0.dp))) {
        SegmentedListItem(
            onClick = { if (selecting) onToggleSelection() else onToggleOpen() },
            onLongClick = if (canSelect) {
                {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onToggleSelection()
                }
            } else null,
            interactionSource = interactionSource,
            shapes = animatedGroupShapes(segIdx, segCount, big = 24.dp, small = 6.dp),
            colors = groupItemColors(cardBg),
            contentPadding = PaddingValues(start = 10.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = { TrackCover(first, covers, size = 52.dp, corner = 12.dp, coverVersion = coverVersion) },
            supportingContent = {
                Column {
                    Text(
                        sub,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 16.sp),
                        color = subColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    AnimatedVisibility(
                        visible = filtered,
                        enter = expandVertically(tween(180), expandFrom = Alignment.Top) + fadeIn(tween(150)),
                        exit = shrinkVertically(tween(150), shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
                    ) {
                        Text(
                            if (matchCount == 1) "1 album matches filter" else "$matchCount albums match filter",
                            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium),
                            color = matchColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            trailingContent = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (allSelected) {
                        Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = surfaces.onSelection, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(6.dp))
                    } else if (selCount > 0) {
                        CoverBadge("$selCount selected", surfaces.selection, surfaces.onSelection)
                        Spacer(Modifier.width(6.dp))
                    }
                    FilledTonalIconButton(
                        onClick = onToggleOpen,
                        shapes = IconButtonDefaults.shapes(shape = CircleShape, pressedShape = RoundedCornerShape(12.dp)),
                        colors = IconButtonDefaults.filledTonalIconButtonColors(
                            containerColor = chevronBg,
                            contentColor = chevronFg,
                        ),
                        modifier = Modifier.size(40.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_chevron_right),
                            contentDescription = "Open or close",
                            modifier = Modifier.graphicsLayer { rotationZ = angleState.value },
                        )
                    }
                }
            },
            modifier = Modifier.heightIn(min = 72.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
@Composable
private fun AlbumRow(
    row: AlbumLibrary.Row.Group,
    segIdx: Int,
    segCount: Int,
    topGap: Dp,
    isSelected: Boolean,
    isMultiSelected: Boolean,
    canSelect: Boolean,
    renderTick: Long,
    coverVersion: Long,
    covers: CoverLoader,
    isChecking: Boolean,
    animStatus: Boolean?,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val tones = LocalAppTones.current
    val motion = MaterialTheme.motionScheme
    val view = LocalView.current
    val first = row.tracks.first()

    @Suppress("UNUSED_EXPRESSION")
    renderTick

    val animTrack = row.tracks.firstOrNull { it.animatedCoverName != null }
    val staticTrack = row.tracks.firstOrNull { it.staticCoverName != null }
    val hasStatic = staticTrack != null
    val hasAnim = animTrack != null
    val animName = animTrack?.animatedCoverName
    val staticName = staticTrack?.staticCoverName
    val baseBg = if (row.depth > 0) surfaces.cardChild else surfaces.card
    val selT by animateFloatAsState(if (isSelected) 1f else 0f, motion.fastEffectsSpec(), label = "album sel")
    val cardBg = androidx.compose.ui.graphics.lerp(baseBg, surfaces.selection, selT)
    val titleColor = androidx.compose.ui.graphics.lerp(colors.onSurface, surfaces.onSelection, selT)
    val subColor = androidx.compose.ui.graphics.lerp(colors.onSurfaceVariant, surfaces.onSelection.copy(alpha = 0.78f), selT)

    val trackTotal = remember(row.key, row.tracks) { row.tracks.sumOf { it.trackCount } }
    val subtitle = buildString {
        if (first.artistName.isNotEmpty() && row.depth == 0) {
            append(first.artistName)
            append("  ·  ")
        }
        append(if (trackTotal == 1) "1 track" else "$trackTotal tracks")
    }
    val animGap by animateDpAsState(topGap, AppMotion.SpatialDp, label = "album top gap")

    Box(modifier.fillMaxWidth().padding(start = (10 * row.depth).dp, top = animGap.coerceAtLeast(0.dp))) {
        SegmentedListItem(
            onClick = onClick,
            onLongClick = onLongClick?.let { cb ->
                {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    cb()
                }
            },
            shapes = animatedGroupShapes(segIdx, segCount, big = 24.dp, small = 6.dp),
            colors = groupItemColors(cardBg),
            contentPadding = PaddingValues(start = 10.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = { TrackCover(first, covers, size = 52.dp, corner = 12.dp, coverVersion = coverVersion) },
            supportingContent = {
                Column {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 16.sp),
                        color = subColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // Tight gap and pill so an album row is as tall as its artist row (72 dp)
                    FlowRow(
                        modifier = Modifier.padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (animName != null && animTrack != null) {
                            val label = CoverMetadata.formatAnimatedPill(
                                fileName = animName,
                                width = animTrack.animatedCoverWidth,
                                height = animTrack.animatedCoverHeight,
                                codec = animTrack.animatedCoverCodec,
                            )
                            // HEVC a touch stronger, H.264 a touch softer, so codecs tell apart at a glance
                            val bg = when (animTrack.animatedCoverCodec) {
                                "HEVC" -> tones.successContainerStrong
                                "H.264" -> tones.successContainerSoft
                                else -> tones.successContainer
                            }
                            CoverBadge(label, bg, tones.success)
                        }
                        if (staticName != null && staticTrack != null) {
                            val label = CoverMetadata.formatStaticPill(
                                fileName = staticName,
                                width = staticTrack.staticCoverWidth,
                                height = staticTrack.staticCoverHeight,
                            )
                            // PNG a touch stronger, JPG a touch softer
                            val bg = when (staticTrack.staticCoverFormat) {
                                "png" -> tones.infoContainerStrong
                                "jpg" -> tones.infoContainerSoft
                                else -> tones.infoContainer
                            }
                            CoverBadge(label, bg, tones.info)
                        }
                        if (!hasAnim && !hasStatic) {
                            CoverBadge("No cover", surfaces.inset, colors.onSurfaceVariant)
                        }
                        if (animStatus == true && !hasAnim) {
                            CoverBadge("Animation available", tones.yellowContainer, tones.yellow)
                        }
                        if (animStatus == false && !hasAnim) {
                            CoverBadge("Animation not found", tones.pinkContainer, tones.pink)
                        }
                    }
                }
            },
            trailingContent = {
                if (isChecking) {
                    // Same spinning icon as the rescan button, while the app checks for animated artwork
                    val spin = rememberInfiniteTransition(label = "check spin")
                    val degState = spin.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
                        label = "check spin deg",
                    )
                    Icon(
                        painterResource(R.drawable.ic_refresh),
                        contentDescription = "Checking for animated artwork",
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = degState.value },
                    )
                } else if (isMultiSelected) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = "Selected",
                        tint = surfaces.onSelection,
                        modifier = Modifier.size(20.dp),
                    )
                }
                // No arrow otherwise: tapping an album opens its card, it doesn't expand anything
            },
            modifier = Modifier.heightIn(min = 72.dp),
        ) {
            Text(
                first.albumName,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CoverBadge(label: String, bg: Color, fg: Color) {
    Surface(shape = CircleShape, color = bg) {
        Text(
            label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium),
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun CurtainSlot(
    item: FlatItem.Curtain,
    onDone: (Long) -> Unit,
    renderChild: @Composable (FlatItem) -> Unit,
) {
    val progress = remember(item.groupKey, item.sessionId) { Animatable(if (item.opening) 0f else 1f) }
    LaunchedEffect(item.groupKey, item.token) {
        val target = if (item.opening) 1f else 0f
        val spec = if (item.opening) CURTAIN_OPEN_SPEC else CURTAIN_CLOSE_SPEC
        progress.animateTo(target, spec)
        onDone(item.token)
    }
    Box(
        Modifier
            .fillMaxWidth()
            .clipToBounds()
            .layout { measurable, constraints ->
                val p = measurable.measure(constraints)
                val h = (p.height * progress.value).roundToInt().coerceAtLeast(0)
                layout(p.width, h) { p.placeRelative(0, 0) }
            }
            .graphicsLayer { alpha = (progress.value * 1.35f).coerceIn(0f, 1f) },
    ) {
        Column(Modifier.fillMaxWidth()) {
            for (child in item.children) {
                key(child.stableKey) {
                    renderChild(child)
                }
            }
        }
    }
}

private fun segmentPair(connectPrev: Boolean, connectNext: Boolean): Pair<Int, Int> = when {
    !connectPrev && !connectNext -> 0 to 1
    !connectPrev -> 0 to 3
    connectNext -> 1 to 3
    else -> 2 to 3
}

/** Delays row press feedback outside multi-selection so tapping an artist to expand doesn't flash. */
private class DelayedPressInteractionSource(
    private val scope: CoroutineScope,
    var delayMs: Long,
) : MutableInteractionSource {
    private val _interactions = MutableSharedFlow<Interaction>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    override val interactions: Flow<Interaction> = _interactions
    private var pendingPress: PressInteraction.Press? = null
    private var pressJob: CoroutineJob? = null
    private val forwarded = HashSet<PressInteraction.Press>()

    override suspend fun emit(interaction: Interaction) {
        when (interaction) {
            is PressInteraction.Press -> {
                pressJob?.cancel()
                pendingPress = interaction
                if (delayMs <= 0L) {
                    pendingPress = null
                    forwarded += interaction
                    _interactions.emit(interaction)
                } else {
                    pressJob = scope.launch {
                        delay(delayMs)
                        if (pendingPress === interaction) {
                            pendingPress = null
                            forwarded += interaction
                            _interactions.emit(interaction)
                        }
                    }
                }
            }
            is PressInteraction.Release -> cancelOrForward(interaction.press, interaction)
            is PressInteraction.Cancel -> cancelOrForward(interaction.press, interaction)
            else -> _interactions.emit(interaction)
        }
    }

    private suspend fun cancelOrForward(press: PressInteraction.Press, event: Interaction) {
        if (pendingPress === press) {
            pressJob?.cancel()
            pendingPress = null
        } else if (forwarded.remove(press)) {
            _interactions.emit(event)
        }
    }

    override fun tryEmit(interaction: Interaction): Boolean {
        scope.launch { emit(interaction) }
        return true
    }
}

private fun letterForFlatItem(item: FlatItem, byTags: Boolean, sort: Sort): String {
    val t = when (item) {
        is FlatItem.Group -> item.row.tracks.firstOrNull()
        is FlatItem.Curtain -> return "#"
    } ?: return "#"
    val s = if (byTags || sort == Sort.ARTIST) t.artistSort else t.albumSort
    val ch = s.firstOrNull { it.isLetterOrDigit() } ?: s.firstOrNull()
    return if (ch != null && ch in 'a'..'z') ch.uppercaseChar().toString() else "#"
}

@Composable
private fun FastScrollbar(
    listState: LazyListState,
    flatItems: List<FlatItem>,
    byTags: Boolean,
    effectiveSort: Sort,
    topPad: Dp,
    bottomPad: Dp,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val view = LocalView.current

    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var trackHeightPx by remember { mutableFloatStateOf(0f) }
    var lastLetter by remember { mutableStateOf<String?>(null) }

    // Always on screen while the list can scroll; dragging only widens it and turns it primary
    val thumbW by animateDpAsState(if (dragging) 7.dp else 4.dp, tween(140), label = "scrollbar width")
    val thumbColor by animateColorAsState(if (dragging) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.45f), tween(140), label = "scrollbar color")

    val thumbHeightPx = with(density) { 48.dp.toPx() }
    val usablePx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
    val totalItems by remember { derivedStateOf { listState.layoutInfo.totalItemsCount } }
    val scrollFraction by remember(usablePx) {
        derivedStateOf {
            if (dragging) {
                dragFraction
            } else {
                val info = listState.layoutInfo
                val vis = info.visibleItemsInfo
                val first = vis.firstOrNull()
                if (first == null || info.totalItemsCount <= 1) 0f else {
                    val firstFrac = if (first.size > 0) (-first.offset.toFloat() / first.size.toFloat()).coerceIn(0f, 1f) else 0f
                    val exactFirst = first.index + firstFrac
                    val maxFirst = (info.totalItemsCount - vis.size).coerceAtLeast(1)
                    (exactFirst / maxFirst.toFloat()).coerceIn(0f, 1f)
                }
            }
        }
    }
    val thumbTopPx = (scrollFraction * usablePx).coerceIn(0f, usablePx)

    val isAlpha = effectiveSort == Sort.ALBUM || effectiveSort == Sort.ARTIST
    val activeFlatIdx = (dragFraction * flatItems.lastIndex.coerceAtLeast(0)).roundToInt().coerceIn(0, flatItems.lastIndex.coerceAtLeast(0))
    val currentLetter = if (dragging && isAlpha && flatItems.isNotEmpty()) letterForFlatItem(flatItems[activeFlatIdx], byTags, effectiveSort) else null

    LaunchedEffect(currentLetter, dragging) {
        if (dragging && currentLetter != null && currentLetter != lastLetter) {
            lastLetter = currentLetter
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } else if (!dragging) {
            lastLetter = null
        }
    }

    fun jumpAt(yPx: Float) {
        val frac = ((yPx - thumbHeightPx / 2f) / usablePx).coerceIn(0f, 1f)
        dragFraction = frac
        val target = when {
            frac <= 0.001f -> 0
            frac >= 0.999f -> flatItems.lastIndex.coerceAtLeast(0)
            else -> (frac * flatItems.lastIndex.coerceAtLeast(0)).roundToInt().coerceIn(0, flatItems.lastIndex.coerceAtLeast(0))
        }
        onJump(target)
    }

    Box(modifier.fillMaxHeight().padding(top = topPad, bottom = bottomPad)) {
        if (dragging && isAlpha && currentLetter != null) {
            val bubbleSizePx = with(density) { 52.dp.roundToPx() }
            val bubbleY = ((thumbTopPx + thumbHeightPx / 2f) - bubbleSizePx / 2f)
                .roundToInt()
                .coerceIn(0, (trackHeightPx.roundToInt() - bubbleSizePx).coerceAtLeast(0))
            Surface(
                shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 26.dp, bottomEnd = 6.dp),
                color = colors.primary,
                contentColor = colors.onPrimary,
                shadowElevation = 6.dp,
                modifier = Modifier.align(Alignment.TopEnd).padding(end = 26.dp).offset { IntOffset(0, bubbleY) }.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        currentLetter,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = LocalAppFonts.current.display,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }

        Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .width(28.dp)
                .onSizeChanged { trackHeightPx = it.height.toFloat() }
                .pointerInput(flatItems.size, totalItems) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        dragging = true
                        jumpAt(down.position.y)
                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                change.consume()
                                jumpAt(change.position.y)
                            }
                        } finally {
                            dragging = false
                        }
                    }
                },
        ) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = 3.dp)
                    .offset { IntOffset(0, thumbTopPx.roundToInt()) }
                    .width(thumbW)
                    .height(48.dp)
                    .background(thumbColor, CircleShape),
            )
        }
    }
}

@Composable
internal fun TrackCover(t: Track, covers: CoverLoader, size: Dp, corner: Dp, coverVersion: Long = 0L) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val key = t.albumKey
    val coverId = t.coverId
    val shape = remember(corner) { RoundedCornerShape(corner) }
    val cached = remember(key, coverId, coverVersion) { covers.cached(key, coverId) }
    val bitmap by produceState<Bitmap?>(initialValue = cached, key, coverId, t.docId, t.staticMediaId, coverVersion) {
        if (cached != null) {
            value = cached
            return@produceState
        }
        value = null
        var active = true
        covers.loadBitmap(
            key = key,
            tree = t.tree,
            coverId = coverId,
            firstTrackId = t.docId,
            mediaId = t.media?.id,
            staticMediaId = t.staticMediaId,
        ) {
            if (active) value = it
        }
        awaitDispose { active = false }
    }
    Box(
        Modifier.size(size).clip(shape).background(surfaces.inset),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = cached ?: bitmap
        val alphaState = animateFloatAsState(if (bmp != null) 1f else 0f, tween(180), label = "cover fade")
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_music),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(if (size >= 48.dp) 24.dp else 20.dp),
            )
            if (bmp != null) {
                val img = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    img,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alphaState.value },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AvailabilityCheckCard(
    totalAlbumCount: Int,
    nf: NumberFormat,
    checking: Boolean,
    onStartCheck: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var cardWidthPx by remember { mutableFloatStateOf(0f) }
    var dismissed by remember { mutableStateOf(false) }
    // Same setting as Settings > Downloads > Deep search
    val ctx = LocalContext.current
    val prefs = remember(ctx) { ctx.getSharedPreferences(AppPrefs.PREFS_NAME, Context.MODE_PRIVATE) }
    val deepSearch = rememberPref(prefs) { AppPrefs.animDeepSearch(this) }

    // Two cards in one group (album count on top, Deep search and the check below); they swipe away together
    Column(
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { cardWidthPx = it.width.toFloat() }
            .graphicsLayer {
                translationX = offsetX.value
                val denom = (cardWidthPx * 0.7f).coerceAtLeast(180f)
                alpha = (1f - abs(offsetX.value) / denom).coerceIn(0.15f, 1f)
            }
            .draggable(
                orientation = Orientation.Horizontal,
                enabled = !dismissed,
                state = rememberDraggableState { delta ->
                    scope.launch { offsetX.snapTo(offsetX.value + delta) }
                },
                onDragStopped = { velocity ->
                    if (dismissed) return@draggable
                    val threshold = (cardWidthPx * 0.35f).coerceAtLeast(120f)
                    if (abs(offsetX.value) >= threshold || abs(velocity) >= 900f) {
                        dismissed = true
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        val dir = if (offsetX.value != 0f) {
                            if (offsetX.value > 0f) 1f else -1f
                        } else {
                            if (velocity >= 0f) 1f else -1f
                        }
                        val target = dir * (cardWidthPx.coerceAtLeast(360f) + 80f)
                        scope.launch {
                            offsetX.animateTo(target, tween(180))
                            onDismiss()
                        }
                    } else {
                        scope.launch { offsetX.animateTo(0f, AppMotion.SpatialFloat) }
                    }
                },
            ),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Surface(
            shape = groupItemShapes(0, 2).shape,
            color = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                nf.plural(totalAlbumCount, "album", "albums") + " found",
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold),
                color = colors.onPrimaryContainer,
                modifier = Modifier.padding(16.dp),
            )
        }
        Surface(
            shape = groupItemShapes(1, 2).shape,
            color = colors.primaryContainer,
            contentColor = colors.onPrimaryContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 10.dp, end = 16.dp, bottom = 16.dp)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .toggleable(value = deepSearch, enabled = !checking && !dismissed, role = Role.Switch) { on ->
                            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                            prefs.edit().putBoolean(AppPrefs.ANIM_DEEP_SEARCH, on).apply()
                        }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Deep search",
                            style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                            color = colors.onPrimaryContainer,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            AvailabilityChecker.DEEP_SEARCH_SUBTITLE,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.sp),
                            color = colors.onPrimaryContainer.copy(alpha = 0.82f),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Switch(
                        checked = deepSearch,
                        onCheckedChange = null,
                        enabled = !checking && !dismissed,
                        thumbContent = if (deepSearch) {
                            { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(SwitchDefaults.IconSize)) }
                        } else null,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onStartCheck()
                    },
                    enabled = !checking && !dismissed,
                    shapes = ButtonDefaults.shapes(shape = CircleShape),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_search), contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (checking) "Checking availability…" else "Check animated artwork availability",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private enum class EmptyState {
    NO_FOLDERS,
    MISSING_PERMISSION,
    NO_SONGS,
    NOTHING_HERE,
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmptyLibraryFooter(
    noFolders: Boolean,
    missingPermission: Boolean,
    scanning: Boolean,
    hasAnyTracks: Boolean,
    onPickFolders: () -> Unit,
    onRequestPermission: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val rawState: EmptyState? = when {
        noFolders -> EmptyState.NO_FOLDERS
        missingPermission -> EmptyState.MISSING_PERMISSION
        scanning -> null
        !hasAnyTracks -> EmptyState.NO_SONGS
        else -> EmptyState.NOTHING_HERE
    }
    val shownState = rememberLastWhile(rawState != null, rawState) ?: return

    AnimatedContent(
        targetState = shownState,
        transitionSpec = {
            (fadeIn(tween(220, delayMillis = 50)) + slideInVertically(AppMotion.SpatialIntOffset) { it / 12 }) togetherWith
                fadeOut(tween(120))
        },
        contentAlignment = Alignment.TopCenter,
        label = "empty library state",
        modifier = modifier.fillMaxWidth(),
    ) { state ->
        val (icon, title, text) = when (state) {
            EmptyState.NO_FOLDERS -> Triple(
                R.drawable.ic_folder,
                "No music folders yet",
                "Choose a root music folder (like Music) to see your albums here and allow saving covers.",
            )
            EmptyState.MISSING_PERMISSION -> Triple(
                R.drawable.ic_folder,
                "Media permission needed",
                "Allow audio, image and video access so MediaStore can list your albums and existing covers instantly.",
            )
            EmptyState.NO_SONGS -> Triple(
                R.drawable.ic_music,
                "No songs found",
                "No audio files indexed inside the chosen folders yet.",
            )
            EmptyState.NOTHING_HERE -> Triple(
                R.drawable.ic_check,
                "Nothing here",
                "Pick another filter to see the other albums.",
            )
        }
        val centered = state == EmptyState.NO_FOLDERS || state == EmptyState.MISSING_PERMISSION
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, top = if (centered) 72.dp else 28.dp, end = 24.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(72.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), contentDescription = null, tint = colors.onPrimaryContainer, modifier = Modifier.size(34.dp))
            }
            Spacer(Modifier.height(16.dp))
            Text(
                title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium),
                color = colors.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (centered) {
                Spacer(Modifier.height(18.dp))
                FilledTonalButton(
                    onClick = if (state == EmptyState.NO_FOLDERS) onPickFolders else onRequestPermission,
                    shapes = ButtonDefaults.shapes(shape = CircleShape),
                    contentPadding = PaddingValues(horizontal = 22.dp),
                    modifier = Modifier.height(48.dp),
                ) {
                    Icon(
                        painterResource(if (state == EmptyState.NO_FOLDERS) R.drawable.ic_add else R.drawable.ic_check),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        if (state == EmptyState.NO_FOLDERS) "Add folder" else "Grant access",
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                    )
                }
            }
        }
    }
}
