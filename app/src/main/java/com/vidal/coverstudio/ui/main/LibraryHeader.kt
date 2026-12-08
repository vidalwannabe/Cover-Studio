package com.vidal.coverstudio.ui.main

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconButtonShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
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
import com.vidal.coverstudio.ui.components.AppDropdownMenu
import com.vidal.coverstudio.ui.components.SegmentedTwoOptionBar
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.LocalAppFonts
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import java.text.NumberFormat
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
    fadeCountsTrigger: Int,
    nf: NumberFormat,
    hasFolders: Boolean,
    scanning: Boolean,
    scanFound: Int,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearchBoundsChanged: (Rect) -> Unit,
    onSearchFocusChanged: (Boolean) -> Unit,
    onPickSort: (Sort, Boolean) -> Unit,
    onToggleParent: (Filter) -> Unit,
    onToggleFormat: (String) -> Unit,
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

    var sortOpen by remember { mutableStateOf(false) }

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
            HeaderButtonGroup(
                hasFolders = hasFolders,
                scanning = scanning,
                scanFound = scanFound,
                nf = nf,
                spinDegrees = { spinAngle.value },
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
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, top = 8.dp, end = 16.dp, bottom = 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SearchBarField(
                        query = query,
                        onQueryChange = onQueryChange,
                        onSearchBoundsChanged = onSearchBoundsChanged,
                        onSearchFocusChanged = onSearchFocusChanged,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box {
                        val sortDesc = "Sort: ${sort.label}, " + if (ascending) "ascending" else "descending"
                        FilledTonalIconButton(
                            onClick = { sortOpen = true },
                            shapes = IconButtonDefaults.shapes(shape = RoundedCornerShape(16.dp)),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = colors.secondaryContainer,
                                contentColor = colors.onSecondaryContainer,
                            ),
                            modifier = Modifier.size(48.dp).semantics { contentDescription = sortDesc },
                        ) {
                            Icon(painterResource(R.drawable.ic_sort), contentDescription = null)
                        }
                        SortDropdownMenu(
                            expanded = sortOpen,
                            sort = sort,
                            ascending = ascending,
                            byTags = byTags,
                            onDismiss = { sortOpen = false },
                            onToggleDir = { asc ->
                                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onPickSort(sort, asc)
                            },
                            onSelectSort = { s ->
                                sortOpen = false
                                if (s != sort) onPickSort(s, s.natural)
                            },
                        )
                    }
                }

                FilterChipRows(
                    parents = parents,
                    parentCounts = parentCounts,
                    selectedParent = selectedParent,
                    formatChips = formatChips,
                    selectedFormats = selectedFormats,
                    searching = searching,
                    fadeCountsTrigger = fadeCountsTrigger,
                    nf = nf,
                    onToggleParent = onToggleParent,
                    onToggleFormat = onToggleFormat,
                )
            }
        }
    }
}

/**
 * Rescan and Settings side by side as one connected button group, as in TTML Studio. While the
 * library scans, the rescan icon spins and the songs found so far show beside it. Without music
 * folders only Settings shows.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun HeaderButtonGroup(
    hasFolders: Boolean,
    scanning: Boolean,
    scanFound: Int,
    nf: NumberFormat,
    spinDegrees: () -> Float,
    onRescan: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val rescanBg by animateColorAsState(
        if (scanning) colors.secondaryContainer.copy(alpha = 0.5f) else colors.secondaryContainer,
        MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "rescan bg",
    )
    val rescanFg by animateColorAsState(
        if (scanning) colors.onSecondaryContainer.copy(alpha = 0.7f) else colors.onSecondaryContainer,
        MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "rescan fg",
    )
    if (!hasFolders) {
        FilledTonalIconButton(
            onClick = onOpenSettings,
            shapes = IconButtonDefaults.shapes(shape = CircleShape),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.tertiaryContainer,
                contentColor = colors.onTertiaryContainer,
            ),
            modifier = Modifier.size(width = 52.dp, height = 48.dp),
        ) {
            Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
        }
        return
    }

    val leading = ButtonGroupDefaults.connectedLeadingButtonShapes().let { IconButtonShapes(it.shape, it.pressedShape) }
    val trailing = ButtonGroupDefaults.connectedTrailingButtonShapes().let { IconButtonShapes(it.shape, it.pressedShape) }
    val iRescan = remember { MutableInteractionSource() }
    val iSettings = remember { MutableInteractionSource() }

    ButtonGroup(
        overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        customItem(
            buttonGroupContent = {
                val pressed by iRescan.collectIsPressedAsState()
                val rescanShape = if (pressed) leading.pressedShape else leading.shape
                Surface(
                    onClick = onRescan,
                    enabled = !scanning,
                    shape = rescanShape,
                    color = rescanBg,
                    contentColor = rescanFg,
                    interactionSource = iRescan,
                    modifier = Modifier
                        .animateWidth(iRescan)
                        .height(48.dp)
                        .widthIn(min = 52.dp)
                        .semantics { contentDescription = if (scanning) "Scanning library" else "Rescan library" },
                ) {
                    Box(Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painterResource(R.drawable.ic_refresh),
                                contentDescription = null,
                                modifier = Modifier.graphicsLayer { rotationZ = spinDegrees() },
                            )
                            AnimatedVisibility(
                                visible = scanning && scanFound >= 0,
                                enter = expandHorizontally(AppMotion.SpatialIntSize, expandFrom = Alignment.Start) + fadeIn(tween(150)),
                                exit = shrinkHorizontally(AppMotion.SpatialIntSize, shrinkTowards = Alignment.Start) + fadeOut(tween(110)),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        nf.format(scanFound),
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = LocalAppFonts.current.numbers,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFeatureSettings = "tnum",
                                        ),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
            },
            menuContent = {},
        )
        customItem(
            buttonGroupContent = {
                FilledTonalIconButton(
                    onClick = onOpenSettings,
                    shapes = trailing,
                    interactionSource = iSettings,
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = colors.tertiaryContainer,
                        contentColor = colors.onTertiaryContainer,
                    ),
                    modifier = Modifier.animateWidth(iSettings).height(48.dp).widthIn(min = 52.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings")
                }
            },
            menuContent = {},
        )
    }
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SortDropdownMenu(
    expanded: Boolean,
    sort: Sort,
    ascending: Boolean,
    byTags: Boolean,
    onDismiss: () -> Unit,
    onToggleDir: (Boolean) -> Unit,
    onSelectSort: (Sort) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val visibleSorts = remember(byTags) { Sort.entries.filter { !(it == Sort.ARTIST && byTags) } }

    AppDropdownMenu(
        expanded = expanded,
        onDismiss = onDismiss,
        options = visibleSorts.map { it.label },
        selectedIndex = visibleSorts.indexOf(sort),
        onPick = { onSelectSort(visibleSorts[it]) },
        containerColor = surfaces.card,
        cornerRadius = 24.dp,
        itemCornerRadius = 16.dp,
        itemHorizontalPadding = 8.dp,
        fontSize = 15.sp,
        fontWeight = FontWeight.Medium,
        iconSize = 20.dp,
        modifier = Modifier.width(272.dp),
        header = {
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
        },
    )
}
