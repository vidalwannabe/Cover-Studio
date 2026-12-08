package com.vidal.coverstudio.ui.main

import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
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
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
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
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalLayoutApi::class)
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
    onQueryChange: (String) -> Unit,
    onSearchBoundsChanged: (Rect) -> Unit,
    onSearchFocusChanged: (Boolean) -> Unit,
    /** False while the album card or a selection takes the back gesture first. */
    canCloseSearchOnBack: Boolean,
    onPickSort: (Sort, Boolean) -> Unit,
    onToggleParent: (Filter) -> Unit,
    onToggleFormat: (String) -> Unit,
    onToggleMissing: () -> Unit,
    onMeasuredHeight: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    val motion = MaterialTheme.motionScheme
    val scope = rememberCoroutineScope()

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

    // The search field stays hidden until Search is picked in the menu. It hides again once it
    // loses focus while empty; with text in it, it stays until cleared.
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchFocusedNow by remember { mutableStateOf(false) }
    var focusSearchTick by remember { mutableIntStateOf(0) }
    val hasQuery by remember { derivedStateOf { query().isNotEmpty() } }
    val searchFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(hasQuery) { if (!hasQuery && !searchFocusedNow) searchOpen = false }
    LaunchedEffect(focusSearchTick) {
        if (focusSearchTick > 0) {
            withFrameNanos { }
            runCatching { searchFocus.requestFocus() }
            keyboard?.show()
        }
    }
    // Back with the keyboard open only closes the keyboard (the keyboard takes the gesture);
    // the next back hides the search and clears its text, so the whole list comes back
    val focusManager = LocalFocusManager.current
    val imeVisible = WindowInsets.isImeVisible
    BackHandler(enabled = canCloseSearchOnBack && (searchOpen || hasQuery) && !imeVisible) {
        focusManager.clearFocus(force = true)
        searchOpen = false
        if (query().isNotEmpty()) onQueryChange("")
    }

    Column(
        modifier
            .fillMaxWidth()
            .onSizeChanged { onMeasuredHeight(it.height) }
            .background(surfaces.screen)
            .pointerInput(Unit) {}
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, top = 12.dp, end = 16.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val tightLineHeight = LineHeightStyle(
                alignment = LineHeightStyle.Alignment.Proportional,
                trim = LineHeightStyle.Trim.Both,
            )
            // Name only, no logo; upright and as large as the row allows up to 26 sp
            BasicText(
                "Artwork Fetcher",
                style = MaterialTheme.typography.displaySmallEmphasized.copy(
                    fontFamily = LocalAppFonts.current.display,
                    color = colors.onSurface,
                    letterSpacing = (-0.01).em,
                    lineHeight = 1.0.em,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeightStyle = tightLineHeight,
                ),
                maxLines = 1,
                autoSize = TextAutoSize.StepBased(minFontSize = 18.sp, maxFontSize = 26.sp, stepSize = 0.5.sp),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(10.dp))
            HeaderMenuButton(
                hasFolders = hasFolders,
                scanning = scanning,
                spinDegrees = { spinAngle.value },
                sort = sort,
                ascending = ascending,
                byTags = byTags,
                onSearch = {
                    searchOpen = true
                    focusSearchTick++
                },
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

        AnimatedVisibility(
            visible = showLibraryControls,
            enter = expandVertically(AppMotion.ChipRowSpec, expandFrom = Alignment.Top) + fadeIn(tween(180)),
            exit = shrinkVertically(AppMotion.ChipRowSpec, shrinkTowards = Alignment.Top) + fadeOut(tween(120)),
        ) {
            Column(Modifier.fillMaxWidth()) {
                AnimatedVisibility(
                    visible = searchOpen || hasQuery,
                    enter = expandVertically(AppMotion.ChipRowSpec, expandFrom = Alignment.Top) + fadeIn(tween(120)),
                    exit = shrinkVertically(AppMotion.ChipRowSpec, shrinkTowards = Alignment.Top) + fadeOut(tween(90)),
                ) {
                    SearchBarField(
                        query = query,
                        onQueryChange = onQueryChange,
                        onSearchBoundsChanged = onSearchBoundsChanged,
                        onSearchFocusChanged = { focused ->
                            val lost = searchFocusedNow && !focused
                            searchFocusedNow = focused
                            if (lost && query().isEmpty()) searchOpen = false
                            onSearchFocusChanged(focused)
                        },
                        focusRequester = searchFocus,
                        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp),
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
}

private enum class HeaderMenuPage { MAIN, SORT }

/**
 * Round menu button of the header (three bars) with Search, Sort by, Scan and Settings. While the
 * library scans, the button shows only the spinning rescan icon instead.
 * Without music folders there is nothing to search, sort or scan, so it opens Settings directly.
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
    onSearch: () -> Unit,
    onPickSort: (Sort, Boolean) -> Unit,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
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
    Box {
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
                .size(48.dp)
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
                            HeaderMenuItem("Search", R.drawable.ic_search) {
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                open = false
                                onSearch()
                            }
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
    focusRequester: FocusRequester,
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
                        .focusRequester(focusRequester)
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
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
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
        pillColor = surfaces.inset,
        toggleColors = ToggleButtonDefaults.colors(
            containerColor = Color.Transparent,
            contentColor = colors.onSurfaceVariant,
            checkedContainerColor = surfaces.selection,
            checkedContentColor = surfaces.onSelection,
        ),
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
