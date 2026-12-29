package com.vidal.coverstudio.ui.main

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.model.Filter
import com.vidal.coverstudio.model.FormatChip
import com.vidal.coverstudio.model.Sort
import com.vidal.coverstudio.ui.components.AppMenuOptions
import com.vidal.coverstudio.ui.components.SegmentedTwoOptionBar
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import java.text.NumberFormat
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PinnedLibraryHeader(
    showLibraryControls: Boolean,
    query: () -> String,
    searching: Boolean,
    sort: Sort,
    ascending: Boolean,
    byTags: Boolean,
    parents: List<Filter>,
    parentCounts: IntArray,
    selectedParent: Filter?,
    formatChips: List<FormatChip>,
    selectedFormats: List<String>,
    missing: Boolean,
    missingCount: Int,
    fadeCountsTrigger: Int,
    nf: NumberFormat,
    hasFolders: Boolean,
    scanning: Boolean,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
    /** Download queue progress for the download button: running, then 0..1 or null while it starts. */
    downloadsRunning: Boolean,
    downloadsProgress: () -> Float?,
    onOpenDownloads: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearchBoundsChanged: (Rect) -> Unit,
    onSearchFocusChanged: (Boolean) -> Unit,
    onPickSort: (Sort, Boolean) -> Unit,
    onToggleParent: (Filter) -> Unit,
    onToggleFormat: (String) -> Unit,
    onToggleMissing: () -> Unit,
    onMeasuredHeight: (Int) -> Unit,
    modifier: Modifier = Modifier,
    /** How far the list has scrolled from its top, in px; drives the header's collapse. */
    scrollPx: () -> Int,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()

    // Collapse on scroll, 1:1 with the list: the title row leaves upward and fades while the menu
    // button stays where it is; the search bar rises until it lines up with the button, narrowing
    // from the right on the way. Everything reads the collapse in the layout and draw phases, so
    // scrolling doesn't recompose the header.
    // titleRow, in px: [0] how far the header collapses, [1] how much of the title row is cut now,
    // [2] the title row's full height
    val titleRow = remember { intArrayOf(0, 0, 0) }
    var searchHeightPx by remember { mutableIntStateOf(0) }
    val collapse: () -> Float = {
        val range = titleRow[0]
        if (!showLibraryControls || range <= 0) 0f else (scrollPx().toFloat() / range).coerceIn(0f, 1f)
    }

    // Rescan icon spin, as in TTML Studio: one turn a second while scanning, finishes the turn
    // with a spring when it stops, and one turn on tap
    val spinAngle = remember { Animatable(0f) }
    LaunchedEffect(scanning) {
        if (scanning) {
            while (true) {
                spinAngle.animateTo(spinAngle.value + 360f, tween(1000, easing = LinearEasing))
            }
        } else {
            val rem = spinAngle.value % 360f
            if (rem > 0.5f) {
                spinAngle.animateTo(spinAngle.value + (360f - rem), motion.defaultSpatialSpec())
            } else if (rem != 0f) {
                spinAngle.snapTo(0f)
            }
        }
    }

    Box(
        modifier
            .fillMaxWidth()
            // The list keeps the expanded height as its top padding, so it doesn't jump while the
            // header collapses: its first row stays right below the header until the title is gone
            .onSizeChanged { onMeasuredHeight(it.height + titleRow[1]) }
            .background(surfaces.screen)
            .pointerInput(Unit) {}
            .statusBarsPadding(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val full = placeable.height
                        // Collapsed, what's left of the row puts the search bar (8 dp below it)
                        // centered on the menu button, which stays at 12 dp from the top
                        val searchH = if (searchHeightPx > 0) searchHeightPx.toFloat() else MENU_BUTTON_SIZE.toPx()
                        val minShown = (MENU_BUTTON_TOP.toPx() + (MENU_BUTTON_SIZE.toPx() - searchH) / 2f - SEARCH_TOP_GAP.toPx())
                            .coerceIn(0f, full.toFloat())
                        titleRow[0] = full - minShown.roundToInt()
                        titleRow[2] = full
                        val shown = full - (titleRow[0] * collapse()).roundToInt()
                        titleRow[1] = full - shown
                        layout(placeable.width, shown) { placeable.placeRelative(0, shown - full) }
                    }
                    .graphicsLayer { alpha = (1f - collapse() * 1.5f).coerceIn(0f, 1f) }
                    .padding(start = 16.dp, top = MENU_BUTTON_TOP, end = 16.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val tightLineHeight = LineHeightStyle(
                    alignment = LineHeightStyle.Alignment.Proportional,
                    trim = LineHeightStyle.Trim.Both,
                )
                // Name only, no logo; upright and 30 sp like the Settings titles, smaller only if the row is short
                BasicText(
                    stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmallEmphasized.copy(
                        fontFamily = LocalAppFonts.current.display,
                        color = colors.onSurface,
                        letterSpacing = (-0.01).em,
                        lineHeight = 1.0.em,
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        lineHeightStyle = tightLineHeight,
                    ),
                    maxLines = 1,
                    autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 30.sp, stepSize = 0.5.sp),
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(10.dp))
                // Room for the download and menu buttons, drawn above the header so the search bar can rise beside them
                Spacer(Modifier.size(BUTTONS_WIDTH, MENU_BUTTON_SIZE))
            }

            AnimatedVisibility(
                visible = showLibraryControls,
                enter = expandVertically(AppMotion.ChipRowSpec, expandFrom = Alignment.Top) + fadeIn(tween(180)),
                exit = shrinkVertically(AppMotion.ChipRowSpec, shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
            ) {
                Column(Modifier.fillMaxWidth()) {
                    // Always shown above the chips, together with them
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, top = SEARCH_TOP_GAP, end = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SearchBarField(
                            query = query,
                            onQueryChange = onQueryChange,
                            onSearchBoundsChanged = onSearchBoundsChanged,
                            onSearchFocusChanged = onSearchFocusChanged,
                            modifier = Modifier.weight(1f).onSizeChanged { searchHeightPx = it.height },
                        )
                        // The room the bar gives up for the menu button. It's all given up by the time
                        // the bar's top reaches the button's bottom, so the button never covers the bar
                        Spacer(
                            Modifier.layout { measurable, _ ->
                                val range = titleRow[0]
                                val meetAt = if (range > 0) {
                                    (titleRow[2] + SEARCH_TOP_GAP.toPx() - (MENU_BUTTON_TOP + MENU_BUTTON_SIZE).toPx()) / range
                                } else {
                                    0f
                                }
                                val c = collapse()
                                val t = if (meetAt > 0f) (c / meetAt).coerceIn(0f, 1f) else if (c > 0f) 1f else 0f
                                val w = ((BUTTONS_WIDTH + 8.dp).toPx() * t).roundToInt()
                                val placeable = measurable.measure(Constraints.fixed(w, 0))
                                layout(w, 0) { placeable.placeRelative(0, 0) }
                            },
                        )
                    }

                    FilterChipRows(
                        parents = parents,
                        parentCounts = parentCounts,
                        selectedParent = selectedParent,
                        formatChips = formatChips,
                        selectedFormats = selectedFormats,
                        missing = missing,
                        missingCount = missingCount,
                        searching = searching,
                        fadeCountsTrigger = fadeCountsTrigger,
                        nf = nf,
                        onToggleParent = onToggleParent,
                        onToggleFormat = onToggleFormat,
                        onToggleMissing = onToggleMissing,
                    )
                }
            }
        }
        // Fixed in place: in the title row when expanded, beside the search bar when collapsed
        Row(
            Modifier.align(Alignment.TopEnd).padding(top = MENU_BUTTON_TOP, end = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(BUTTON_GAP),
        ) {
            HeaderDownloadButton(
                running = downloadsRunning,
                progress = downloadsProgress,
                onClick = onOpenDownloads,
            )
            HeaderMenuButton(
                hasFolders = hasFolders,
                scanning = scanning,
                spinDegrees = { spinAngle.value },
                sort = sort,
                ascending = ascending,
                byTags = byTags,
                onPickSort = onPickSort,
                onRescan = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (!scanning) {
                        scope.launch { spinAngle.animateTo(spinAngle.value + 360f, motion.defaultSpatialSpec()) }
                        onRescan()
                    }
                },
                onOpenSettings = onOpenSettings,
            )
        }
    }
}

private val MENU_BUTTON_SIZE = 48.dp
/** Download button inside its progress ring: the ring's wave dips to about 22 dp from the center. */
private val RINGED_BUTTON_SIZE = 40.dp
private val BUTTON_GAP = 8.dp
private val BUTTONS_WIDTH = MENU_BUTTON_SIZE * 2 + BUTTON_GAP
private val MENU_BUTTON_TOP = 12.dp
private val SEARCH_TOP_GAP = 8.dp

/**
 * Round download button of the header: opens the Downloads screen. While the queue runs, its
 * icon blinks and it shrinks to fit inside a wavy ring that shows the queue's progress.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeaderDownloadButton(
    running: Boolean,
    progress: () -> Float?,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    // Drives the ring's fade and the button's size together, so they never overlap at full opacity
    val ringT by animateFloatAsState(if (running) 1f else 0f, tween(200), label = "download ring")
    val p = progress()
    val pct = p?.let { "${(it * 100f).roundToInt()}%" }
    val desc = if (running) "Downloads, ${pct ?: "starting"}" else "Downloads"
    Box(Modifier.size(MENU_BUTTON_SIZE), contentAlignment = Alignment.Center) {
        if (running || ringT > 0f) {
            val ringModifier = Modifier.requiredSize(MENU_BUTTON_SIZE + 10.dp).graphicsLayer { alpha = ringT }
            if (p == null) {
                CircularWavyProgressIndicator(
                    color = colors.primary,
                    trackColor = colors.primary.copy(alpha = 0.2f),
                    modifier = ringModifier,
                )
            } else {
                val shown by animateFloatAsState(p.coerceIn(0f, 1f), tween(220), label = "download ring progress")
                CircularWavyProgressIndicator(
                    progress = { shown },
                    color = colors.primary,
                    trackColor = colors.primary.copy(alpha = 0.2f),
                    modifier = ringModifier,
                )
            }
        }
        Surface(
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            },
            shape = CircleShape,
            color = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
            modifier = Modifier
                .size(lerp(MENU_BUTTON_SIZE, RINGED_BUTTON_SIZE, ringT))
                .semantics { contentDescription = desc },
        ) {
            Box(contentAlignment = Alignment.Center) {
                // The blink only exists while something downloads: an endless animation keeps the
                // screen redrawing even when nobody sees it change
                val alphaState = if (running) {
                    rememberInfiniteTransition(label = "download blink").animateFloat(
                        initialValue = 1f,
                        targetValue = 0.35f,
                        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
                        label = "download blink alpha",
                    )
                } else {
                    null
                }
                Icon(
                    painterResource(R.drawable.ic_download),
                    contentDescription = null,
                    modifier = Modifier.graphicsLayer { alpha = alphaState?.value ?: 1f },
                )
            }
        }
    }
}

private enum class HeaderMenuPage { MAIN, SORT }

/**
 * Round menu button of the header (three bars) with Sort by, Scan and Settings. While the
 * library scans, the button shows only the spinning rescan icon instead.
 * Without music folders there is nothing to sort or scan, so it opens Settings directly.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeaderMenuButton(
    hasFolders: Boolean,
    scanning: Boolean,
    spinDegrees: () -> Float,
    sort: Sort,
    ascending: Boolean,
    byTags: Boolean,
    onPickSort: (Sort, Boolean) -> Unit,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    var open by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf(HeaderMenuPage.MAIN) }
    val buttonDesc = when {
        !hasFolders -> "Settings"
        scanning -> "Scanning library, menu"
        else -> "Menu"
    }
    Box(modifier) {
        Surface(
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                if (hasFolders) {
                    page = HeaderMenuPage.MAIN
                    open = true
                } else {
                    onOpenSettings()
                }
            },
            shape = CircleShape,
            color = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
            modifier = Modifier
                .size(MENU_BUTTON_SIZE)
                .semantics { contentDescription = buttonDesc },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Crossfade(targetState = scanning, animationSpec = tween(150), label = "menu icon") { busy ->
                    if (busy) {
                        Icon(
                            painterResource(R.drawable.ic_refresh),
                            contentDescription = null,
                            modifier = Modifier.graphicsLayer { rotationZ = spinDegrees() },
                        )
                    } else {
                        Icon(painterResource(R.drawable.ic_menu), contentDescription = null)
                    }
                }
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            // Opens clear of the button instead of touching it
            offset = DpOffset(0.dp, 8.dp),
            shape = RoundedCornerShape(24.dp),
            containerColor = surfaces.card,
        ) {
            // Sort by swaps the list in place; picking a sort keeps the menu open
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    (fadeIn(tween(160, delayMillis = 40)) togetherWith fadeOut(tween(90)))
                        .using(AppMotion.panelSizeTransform())
                },
                label = "header menu page",
            ) { shownPage ->
                // The main page is as wide as its longest item, with the same margin on both sides;
                // the sort page keeps its fixed width for the Ascending/Descending bar
                val pageWidth = if (shownPage == HeaderMenuPage.MAIN) Modifier.width(IntrinsicSize.Max) else Modifier.width(272.dp)
                Column(pageWidth) {
                    when (shownPage) {
                        HeaderMenuPage.MAIN -> {
                            HeaderMenuItem("Sort by", R.drawable.ic_sort, trailingIconRes = R.drawable.ic_chevron_right) {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                page = HeaderMenuPage.SORT
                            }
                            HeaderMenuItem(if (scanning) "Scanning…" else "Scan", R.drawable.ic_refresh, enabled = !scanning) {
                                open = false
                                onRescan()
                            }
                            HeaderMenuItem("Settings", R.drawable.ic_settings) {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                open = false
                                onOpenSettings()
                            }
                        }
                        HeaderMenuPage.SORT -> SortMenuPage(
                            sort = sort,
                            ascending = ascending,
                            byTags = byTags,
                            onBack = {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                page = HeaderMenuPage.MAIN
                            },
                            onToggleDir = { asc ->
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onPickSort(sort, asc)
                            },
                            onSelectSort = { s -> if (s != sort) onPickSort(s, s.natural) },
                        )
                    }
                }
            }
        }
    }
}

/** One row of the header menu: icon, label and an optional trailing icon. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeaderMenuItem(
    label: String,
    iconRes: Int,
    trailingIconRes: Int? = null,
    enabled: Boolean = true,
    fontWeight: FontWeight = FontWeight.Medium,
    onClick: () -> Unit,
) {
    val itemShape = RoundedCornerShape(16.dp)
    SelectableDropdownMenuItem(
        selected = false,
        onClick = onClick,
        text = { Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, fontWeight = fontWeight)) },
        shapes = MenuDefaults.itemShapes(shape = itemShape, selectedShape = itemShape),
        leadingIcon = { Icon(painterResource(iconRes), contentDescription = null, modifier = Modifier.size(20.dp)) },
        trailingContent = if (trailingIconRes != null) {
            { Icon(painterResource(trailingIconRes), contentDescription = null, modifier = Modifier.size(20.dp)) }
        } else {
            null
        },
        enabled = enabled,
        colors = MenuDefaults.selectableItemColors(containerColor = Color.Transparent),
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SearchBarField(
    query: () -> String,
    onQueryChange: (String) -> Unit,
    onSearchBoundsChanged: (Rect) -> Unit,
    onSearchFocusChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val q = query()
    Surface(
        shape = CircleShape,
        color = surfaces.inset,
        modifier = modifier.onGloballyPositioned { onSearchBoundsChanged(it.boundsInWindow()) },
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_search), contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f).padding(vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
                if (q.isEmpty()) {
                    Text(
                        "Search artists or albums",
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp),
                        color = colors.onSurfaceVariant.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = q,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, color = colors.onSurface),
                    cursorBrush = SolidColor(colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onSearchFocusChanged(it.isFocused) },
                )
            }
            val clearEndPad by animateDpAsState(
                targetValue = if (q.isEmpty()) 10.dp else 0.dp,
                animationSpec = AppMotion.SpatialDp,
                label = "search clear end pad",
            )
            AnimatedVisibility(
                visible = q.isNotEmpty(),
                enter = fadeIn(tween(150)) + expandHorizontally(AppMotion.SpatialIntSize),
                exit = fadeOut(tween(130)) + shrinkHorizontally(AppMotion.SpatialIntSize),
            ) {
                IconButton(
                    onClick = { onQueryChange("") },
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Clear search", tint = colors.onSurfaceVariant)
                }
            }
            if (clearEndPad > 0.dp) Spacer(Modifier.width(clearEndPad))
        }
    }
}

/** Sort page of the header menu: back row, ascending/descending and the sort options. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SortMenuPage(
    sort: Sort,
    ascending: Boolean,
    byTags: Boolean,
    onBack: () -> Unit,
    onToggleDir: (Boolean) -> Unit,
    onSelectSort: (Sort) -> Unit,
) {
    val visibleSorts = remember(byTags) { Sort.entries.filter { !(it == Sort.ARTIST && byTags) } }

    HeaderMenuItem("Sort by", R.drawable.ic_back, fontWeight = FontWeight.SemiBold, onClick = onBack)
    SegmentedTwoOptionBar(
        firstSelected = ascending,
        onSelectFirst = { if (!ascending) onToggleDir(true) },
        onSelectSecond = { if (ascending) onToggleDir(false) },
        firstLabel = "Ascending",
        secondLabel = "Descending",
        firstIconRes = R.drawable.ic_arrow_up,
        secondIconRes = R.drawable.ic_arrow_down,
        pillColor = LocalAppSurfaces.current.inset,
        buttonHeight = 36.dp,
        iconSize = 18.dp,
        horizontalPadding = 8.dp,
        hapticOnSelect = false,
        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
    )
    Spacer(Modifier.height(4.dp))
    AppMenuOptions(
        options = visibleSorts.map { it.label },
        selectedIndex = visibleSorts.indexOf(sort),
        onPick = { onSelectSort(visibleSorts[it]) },
        itemCornerRadius = 16.dp,
        itemHorizontalPadding = 8.dp,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        iconSize = 20.dp,
    )
}
