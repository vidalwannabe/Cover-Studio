package com.vidal.coverstudio.ui.main

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import com.vidal.coverstudio.cover.AnimatedAvailability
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.model.AlbumItem
import com.vidal.coverstudio.model.AlbumLibrary
import com.vidal.coverstudio.model.Sort
import com.vidal.coverstudio.model.Track
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.LocalAppTones
import com.vidal.coverstudio.ui.theme.groupItemColors
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.Job as CoroutineJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CURTAIN_MAX_CHILDREN = 24

private val PLACE_SPEC = spring<IntOffset>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
private val GROUP_GAP_SPEC = spring<Dp>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
private val CORNER_SPEC = spring<Dp>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
private val CHEVRON_SPEC = spring<Float>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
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
    allTracks: List<Track>,
    tree: List<AlbumLibrary.GroupNode>,
    library: AlbumLibrary,
    activeCardAlbumKey: String?,
    selectedAlbumKeys: Set<String>,
    canSelect: Boolean,
    groupByArtist: Boolean,
    autoScroll: Boolean,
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
    onBindScrollUp: ((() -> Unit) -> Unit) = {},
    /** Optional card above the first row (first-run availability check). Shifts list indices by one. */
    intro: (@Composable () -> Unit)? = null,
) {
    val density = LocalDensity.current
    val lead = if (intro != null) 1 else 0
    val motion = MaterialTheme.motionScheme
    val topDp = with(density) { topPaddingPx.toDp() }
    val bottomDp = with(density) { bottomPaddingPx.toDp() }
    val coverVersion by CoverLoader.version.collectAsState()
    val selecting = selectedAlbumKeys.isNotEmpty()
    val artistNodes = remember(tree) { tree.associateBy { it.row.key } }

    var curtain by remember { mutableStateOf<ActiveCurtain?>(null) }
    var curtainSeq by remember { mutableLongStateOf(0L) }
    var autoScrolling by remember { mutableStateOf(false) }
    var scrollToGroupKey by remember { mutableStateOf<String?>(null) }
    var scrollToGroupToken by remember { mutableLongStateOf(0L) }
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
        if (listState.isScrollInProgress && !autoScrolling && curtain != null) curtain = null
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
                val flatIdx = flatItems.indexOfFirst { it.stableKey == "g:$key" }
                val alreadyAtTop = if (flatIdx >= 0) {
                    val vis = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == flatIdx + lead }
                    val curGapPx = (flatItems[flatIdx] as? FlatItem.Group)?.topGap?.let { with(density) { it.toPx() } } ?: 0f
                    val full10Px = with(density) { 10.dp.toPx() }
                    val cardTopPx = vis?.let { it.offset + curGapPx }
                    cardTopPx != null && cardTopPx >= -4f && cardTopPx <= full10Px + 4f
                } else false
                scrollToGroupKey = if (autoScroll && !alreadyAtTop) key else null
                scrollToGroupToken++
                if (hasClosedPrevSibling(tree, key)) {
                    gapAnchorKey = key
                    gapAnchorOpening = true
                    gapAnchorPx = 0f
                    gapAnchorToken++
                } else {
                    gapAnchorKey = null
                }
            } else {
                scrollToGroupKey = null
                scrollToGroupToken++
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

    LaunchedEffect(scrollToGroupToken) {
        if (scrollToGroupToken == 0L) return@LaunchedEffect
        val key = scrollToGroupKey ?: return@LaunchedEffect
        var lastNanos = withFrameNanos { it }
        val flatIdx = flatItems.indexOfFirst { it.stableKey == "g:$key" }
        if (flatIdx < 0) return@LaunchedEffect
        val targetIndex = flatIdx + lead
        val base3Px = with(density) { 3.dp.toPx() }
        val full10Px = with(density) { 10.dp.roundToPx() }
        fun currentTopGapPx(): Int = when {
            flatIdx == 0 -> 0
            gapAnchorKey == key -> (base3Px + gapAnchorPx).roundToInt()
            else -> full10Px
        }
        autoScrolling = true
        try {
            val initialVisible = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex }
            if (initialVisible != null) {
                val omega = sqrt(Spring.StiffnessMediumLow)
                val startNanos = lastNanos
                var vel = 0f
                var stalledFrames = 0
                while (true) {
                    val nowNanos = withFrameNanos { it }
                    if (listState.isScrollInProgress) throw kotlinx.coroutines.CancellationException()
                    val visible = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == targetIndex } ?: break
                    val remaining = (visible.offset + currentTopGapPx()).toFloat()
                    val curtainOpening = curtain?.let { it.key == key && it.opening } == true
                    val gapAnimating = gapAnchorKey == key
                    if (abs(remaining) <= 1f && !gapAnimating) break
                    if (nowNanos - startNanos > 1_500_000_000L) break

                    val dt = ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(1f / 240f, 1f / 20f)
                    lastNanos = nowNanos

                    val yPrime0 = -vel
                    val c2 = yPrime0 + omega * remaining
                    val decay = exp(-omega * dt)
                    val nextRemaining = decay * (remaining + c2 * dt)
                    val nextYPrime = decay * (yPrime0 - omega * c2 * dt)
                    val step = remaining - nextRemaining

                    val consumed = if (abs(step) > 0.01f) listState.dispatchRawDelta(step) else 0f
                    val blocked = (remaining > 0f && !listState.canScrollForward) ||
                        (remaining < 0f && !listState.canScrollBackward)
                    val hitLimit = blocked || (abs(step) >= 0.5f && abs(consumed) < 0.1f)
                    if (hitLimit && abs(remaining) > 1f) {
                        vel = 0f
                        if (!curtainOpening && !gapAnimating) {
                            stalledFrames++
                            if (stalledFrames >= 3) break
                        } else {
                            stalledFrames = 0
                        }
                    } else {
                        stalledFrames = 0
                        val nextVel = if (abs(step - consumed) <= 0.5f) -nextYPrime else consumed / dt
                        val postRem = remaining - consumed
                        vel = when {
                            postRem > 0f -> nextVel.coerceIn(0f, omega * postRem)
                            postRem < 0f -> nextVel.coerceIn(omega * postRem, 0f)
                            else -> 0f
                        }
                    }
                }
            } else {
                listState.animateScrollToItem(targetIndex, full10Px)
            }
        } finally {
            autoScrolling = false
        }
    }

    val scope = rememberCoroutineScope()
    var scrollUpJob by remember { mutableStateOf<CoroutineJob?>(null) }

    fun stepScrollUp() {
        curtain = null
        scrollToGroupKey = null
        scrollToGroupToken++
        scrollUpJob?.cancel()
        scrollUpJob = scope.launch {
            if (listState.firstVisibleItemIndex > 20) listState.scrollToItem(14)
            listState.animateScrollToItem(0)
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
                bottom = maxOf(bottomDp + 16.dp, 100.dp),
            ),
        ) {
            if (intro != null) {
                item(key = "intro") {
                    Box(
                        Modifier.animateItem(
                            fadeInSpec = motion.defaultEffectsSpec(),
                            placementSpec = PLACE_SPEC,
                            fadeOutSpec = tween(140),
                        ),
                    ) { intro() }
                }
            }
            itemsIndexed(flatItems, key = { _, it -> it.stableKey }, contentType = { _, it -> it.contentType }) { _, item ->
                val overrideTopGapPx = if (item is FlatItem.Group && item.row.key == gapAnchorKey) {
                    with(density) { 3.dp.toPx() } + gapAnchorPx
                } else null
                when (item) {
                    is FlatItem.Group -> {
                        val artistNode = if (item.row.artist) artistNodes[item.row.key] else null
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
                            placementSpec = PLACE_SPEC,
                            fadeOutSpec = tween(140),
                        ),
                    )
                }
            }
        }

        if (flatItems.isNotEmpty() && (listState.canScrollForward || listState.canScrollBackward)) {
            FastScrollbar(
                listState = listState,
                flatItems = flatItems,
                byTags = groupByArtist,
                effectiveSort = effectiveSort,
                topPad = topDp + 4.dp,
                bottomPad = maxOf(bottomDp + 8.dp, 20.dp),
                onJump = { idx ->
                    curtain = null
                    scope.launch { listState.scrollToItem(if (idx == 0) 0 else idx + lead) }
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
            selecting = selecting,
            canSelect = canSelect,
            groupByArtist = groupByArtist,
            renderTick = renderTick,
            coverVersion = coverVersion,
            covers = covers,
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

    val angle by animateFloatAsState(
        targetValue = if (row.open) 90f else 0f,
        animationSpec = CHEVRON_SPEC,
        label = "artist chevron",
    )
    val animGap by animateDpAsState(topGap, GROUP_GAP_SPEC, label = "artist top gap")
    val gap = if (overrideTopGapPx != null) with(LocalDensity.current) { overrideTopGapPx.toDp() } else animGap
    Box(Modifier.fillMaxWidth().padding(top = gap.coerceAtLeast(0.dp))) {
        SegmentedListItem(
            onClick = { if (selecting) onToggleSelection() else onToggleOpen() },
            onLongClick = if (canSelect) {
                {
                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onToggleSelection()
                }
            } else null,
            shapes = animatedGroupShapes(segIdx, segCount, big = 24.dp, small = 6.dp),
            colors = groupItemColors(cardBg),
            contentPadding = PaddingValues(start = 10.dp, top = 8.dp, end = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = { TrackCover(first, groupByArtist, covers, size = 52.dp, corner = 12.dp, coverVersion = coverVersion) },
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
                            modifier = Modifier.graphicsLayer { rotationZ = angle },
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
    selecting: Boolean,
    canSelect: Boolean,
    groupByArtist: Boolean,
    renderTick: Long,
    coverVersion: Long,
    covers: CoverLoader,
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

    val hasStatic = row.tracks.any { it.hasStaticCover }
    val hasAnim = row.tracks.any { it.hasAnimatedCover }
    val checkingSet by AnimatedAvailability.checking.collectAsState()
    val availVersion by AnimatedAvailability.version.collectAsState()
    val checking = row.key in checkingSet
    // true = animated artwork exists on artwork.m8tec.top, false = it doesn't, null = not checked
    val animStatus = remember(first.artistName, first.albumName, availVersion) {
        AnimatedAvailability.statusOf(first.artistName, first.albumName)
    }
    val animName = row.tracks.firstNotNullOfOrNull { it.animatedCoverName }
    val staticName = row.tracks.firstNotNullOfOrNull { it.staticCoverName }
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
    val coverSize = if (row.depth > 0) 46.dp else 50.dp
    val animGap by animateDpAsState(topGap, GROUP_GAP_SPEC, label = "album top gap")

    Box(Modifier.fillMaxWidth().padding(start = (10 * row.depth).dp, top = animGap.coerceAtLeast(0.dp))) {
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
            contentPadding = PaddingValues(start = 10.dp, top = 8.dp, end = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            leadingContent = { TrackCover(first, groupByArtist, covers, size = coverSize, corner = 11.dp, coverVersion = coverVersion) },
            supportingContent = {
                Column {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 16.sp),
                        color = subColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (hasAnim && animName != null) {
                            val ext = animName.substringAfterLast('.').uppercase()
                            CoverBadge("Animated · $ext", tones.successContainer, tones.success)
                        }
                        if (hasStatic && staticName != null) {
                            val ext = staticName.substringAfterLast('.').uppercase()
                            CoverBadge("Static · $ext", tones.infoContainer, tones.info)
                        }
                        if (!hasAnim && !hasStatic) {
                            CoverBadge("No cover", surfaces.inset, colors.onSurfaceVariant)
                        }
                        if (animStatus == true && !hasAnim) {
                            CoverBadge("Available", tones.yellowContainer, tones.yellow)
                        }
                        if (animStatus == false && !hasAnim) {
                            CoverBadge("Animated unavailable", tones.pinkContainer, tones.pink)
                        }
                    }
                }
            },
            trailingContent = {
                if (checking) {
                    // Same spinning icon as the rescan button, while the app checks for animated artwork
                    val spin = rememberInfiniteTransition(label = "check spin")
                    val deg by spin.animateFloat(
                        initialValue = 0f,
                        targetValue = 360f,
                        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
                        label = "check spin deg",
                    )
                    Icon(
                        painterResource(R.drawable.ic_refresh),
                        contentDescription = "Checking for animated artwork",
                        tint = colors.primary,
                        modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = deg },
                    )
                } else if (isMultiSelected) {
                    Icon(
                        painterResource(R.drawable.ic_check),
                        contentDescription = "Selected",
                        tint = surfaces.onSelection,
                        modifier = Modifier.size(22.dp),
                    )
                } else {
                    Icon(
                        painterResource(R.drawable.ic_chevron_right),
                        contentDescription = if (selecting) "Select album" else "Open cover options",
                        tint = subColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
            },
            modifier = Modifier.heightIn(min = 66.dp),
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
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium),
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun animatedGroupShapes(segIdx: Int, segCount: Int, big: Dp, small: Dp): ListItemShapes {
    val topTarget = if (segCount <= 1 || segIdx == 0) big else small
    val bottomTarget = if (segCount <= 1 || segIdx == segCount - 1) big else small
    val top by animateDpAsState(topTarget, CORNER_SPEC, label = "group top corner")
    val bottom by animateDpAsState(bottomTarget, CORNER_SPEC, label = "group bottom corner")
    val rest = RoundedCornerShape(
        topStart = top.coerceAtLeast(0.dp),
        topEnd = top.coerceAtLeast(0.dp),
        bottomStart = bottom.coerceAtLeast(0.dp),
        bottomEnd = bottom.coerceAtLeast(0.dp),
    )
    val m3 = ListItemDefaults.segmentedShapes(segIdx, segCount)
    return ListItemShapes(
        shape = rest,
        selectedShape = rest,
        pressedShape = m3.pressedShape,
        focusedShape = m3.focusedShape,
        hoveredShape = m3.hoveredShape,
        draggedShape = m3.draggedShape,
    )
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

    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(listState.isScrollInProgress, dragging) {
        if (listState.isScrollInProgress || dragging) {
            visible = true
        } else if (visible) {
            delay(1400L)
            visible = false
        }
    }
    val barAlpha by animateFloatAsState(if (visible || dragging) 1f else 0f, tween(220), label = "scrollbar alpha")
    val thumbW by animateDpAsState(if (dragging) 7.dp else 4.dp, tween(140), label = "scrollbar width")
    val thumbColor by animateColorAsState(if (dragging) colors.primary else colors.onSurfaceVariant.copy(alpha = 0.45f), tween(140), label = "scrollbar color")

    val layoutInfo = listState.layoutInfo
    val totalItems = layoutInfo.totalItemsCount
    val visibleItems = layoutInfo.visibleItemsInfo
    val scrollFraction = if (dragging) {
        dragFraction
    } else {
        val first = visibleItems.firstOrNull()
        if (first == null || totalItems <= 1) 0f else {
            val firstFrac = if (first.size > 0) (-first.offset.toFloat() / first.size.toFloat()).coerceIn(0f, 1f) else 0f
            val exactFirst = first.index + firstFrac
            val maxFirst = (totalItems - visibleItems.size).coerceAtLeast(1)
            (exactFirst / maxFirst.toFloat()).coerceIn(0f, 1f)
        }
    }

    val thumbHeightPx = with(density) { 48.dp.toPx() }
    val usablePx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)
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
            frac >= 0.999f -> (totalItems - 1).coerceAtLeast(0)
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
            if (barAlpha > 0.005f) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 3.dp)
                        .offset { IntOffset(0, thumbTopPx.roundToInt()) }
                        .width(thumbW)
                        .height(48.dp)
                        .graphicsLayer { alpha = barAlpha }
                        .background(thumbColor, CircleShape),
                )
            }
        }
    }
}

@Composable
internal fun TrackCover(t: Track, byTags: Boolean, covers: CoverLoader, size: Dp, corner: Dp, coverVersion: Long = 0L) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val key = t.albumKey
    val coverId = t.coverId
    val shape = remember(corner) { RoundedCornerShape(corner) }
    val cached = remember(key, coverId, coverVersion) { covers.cached(key, coverId) }
    if (cached != null) {
        val img = remember(cached) { cached.asImageBitmap() }
        Box(
            Modifier.size(size).clip(shape).background(surfaces.inset),
            contentAlignment = Alignment.Center,
        ) {
            Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        return
    }
    val bitmap by produceState<Bitmap?>(initialValue = null, key, coverId, t.docId, t.staticMediaId, byTags, coverVersion) {
        value = null
        var active = true
        covers.loadBitmap(
            key = key,
            tree = t.tree,
            coverId = coverId,
            firstTrackId = t.docId,
            mediaId = t.media?.id?.takeIf { byTags },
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
        val bmp = bitmap
        val alpha by animateFloatAsState(if (bmp != null) 1f else 0f, tween(180), label = "cover fade")
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(
                painterResource(R.drawable.ic_music),
                contentDescription = null,
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(if (size >= 48.dp) 24.dp else 20.dp),
            )
            if (bmp != null) {
                Image(
                    bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha },
                )
            }
        }
    }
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
    val (icon, title, text) = when {
        noFolders -> Triple(R.drawable.ic_folder, "No music folders yet", "Choose a root music folder (like Music) to see your albums here and allow saving covers.")
        missingPermission -> Triple(R.drawable.ic_folder, "Media permission needed", "Allow audio, image and video access so MediaStore can list your albums and existing covers instantly.")
        scanning -> Triple(R.drawable.ic_search, "Looking for albums…", "Querying MediaStore.")
        !hasAnyTracks -> Triple(R.drawable.ic_music, "No songs found", "No audio files indexed inside the chosen folders yet.")
        else -> Triple(R.drawable.ic_check, "Nothing here", "Pick another filter to see the other albums.")
    }
    Column(
        modifier.fillMaxWidth().padding(start = 24.dp, top = if (noFolders || missingPermission) 72.dp else 28.dp, end = 24.dp, bottom = 12.dp),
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
        if (noFolders || missingPermission) {
            Spacer(Modifier.height(18.dp))
            FilledTonalButton(
                onClick = if (noFolders) onPickFolders else onRequestPermission,
                shapes = ButtonDefaults.shapes(shape = CircleShape),
                contentPadding = PaddingValues(horizontal = 22.dp),
                modifier = Modifier.height(48.dp),
            ) {
                Icon(painterResource(if (noFolders) R.drawable.ic_add else R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(if (noFolders) "Add folder" else "Grant access", style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp))
            }
        }
    }
}
