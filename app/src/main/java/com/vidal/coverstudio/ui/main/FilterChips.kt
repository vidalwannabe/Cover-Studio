package com.vidal.coverstudio.ui.main

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.model.Filter
import com.vidal.coverstudio.model.FormatChip
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import java.text.NumberFormat

/**
 * Home page filter chips. Parent chips (All, Available, Animated, Static, and Animated unavailable
 * at the end of the row) apply one at a time. Format chips sit beside them and, when tapped, move
 * down to the row below, where they narrow together: the list shows albums with every chosen
 * format. Format chips stack on Animated, Static and Animated unavailable, which stay picked.
 * Same motion as TTML Studio: the chip shrinks out of the top row while the bottom row expands,
 * and tapping it again sends it back up.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FilterChipRows(
    parents: List<Filter>,
    parentCounts: IntArray,
    selectedParent: Filter?,
    formatChips: List<FormatChip>,
    selectedFormats: List<String>,
    missing: Boolean,
    missingCount: Int,
    searching: Boolean,
    fadeCountsTrigger: Int,
    nf: NumberFormat,
    onToggleParent: (Filter) -> Unit,
    onToggleFormat: (String) -> Unit,
    onToggleMissing: () -> Unit,
) {
    val countFade = remember { Animatable(1f) }
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(fadeCountsTrigger) {
        if (fadeCountsTrigger == 0) return@LaunchedEffect
        countFade.snapTo(0.25f)
        countFade.animateTo(1f, effects)
    }

    var prevSearching by remember { mutableStateOf(searching) }
    SideEffect { prevSearching = searching }
    val instantHideShow = searching || prevSearching

    val chosen = remember(selectedFormats) { selectedFormats.toSet() }
    val showBottom = chosen.isNotEmpty()
    // Missing: second-row child of the picked parent that has one (Animated, Static, Both)
    val showMissing = selectedParent?.missingTest != null && (missingCount > 0 || missing)
    val shownMissing = rememberLastWhile(showMissing, missing)
    val shownMissingCount = rememberLastWhile(showMissing, missingCount)
    val bottomVisible = showBottom || showMissing
    // Keeps the last pill in the bottom row only while the row itself shrinks away; while Missing
    // keeps the row open, a deselected pill leaves on its own and goes back to the top row
    val shownChosen = rememberLastWhile(bottomVisible, chosen)

    fun parentVisible(i: Int, f: Filter) =
        parentCounts.getOrElse(i) { 0 } > 0 || selectedParent?.key == f.key
    fun formatInTop(fmt: FormatChip) = fmt.key !in chosen && fmt.count > 0
    val hasAnyTopChip = parents.withIndex().any { (i, f) -> parentVisible(i, f) } || formatChips.any(::formatInTop)

    val topScroll = rememberScrollState()
    val bottomScroll = rememberScrollState()

    val topBottomPad by animateDpAsState(
        if (bottomVisible) 8.dp else 11.dp,
        AppMotion.SpatialDp,
        label = "chip top bottom pad",
    )

    val chipEnter = expandHorizontally(AppMotion.ChipRowSpec, expandFrom = Alignment.Start) + fadeIn(tween(120))
    val chipExit = shrinkHorizontally(AppMotion.ChipRowSpec, shrinkTowards = Alignment.Start) + fadeOut(tween(90))
    val parentEnter = if (instantHideShow) EnterTransition.None else chipEnter
    val parentExit = if (instantHideShow) ExitTransition.None else chipExit
    // With format chips in use, only a parent they stack on shows as picked
    fun parentSelected(f: Filter) = (!showBottom || f.stackable) && selectedParent?.key == f.key

    // Parent chips of one end of the top row: leading ones, or the trailing ones that close it
    val parentChips: @Composable RowScope.(trailing: Boolean) -> Unit = { trailing ->
        for ((i, f) in parents.withIndex()) {
            if (f.trailing != trailing) continue
            key(if (trailing) "end:${f.key}" else f.key) {
                ParentChip(
                    filter = f,
                    count = parentCounts.getOrElse(i) { 0 },
                    visible = parentVisible(i, f),
                    selected = parentSelected(f),
                    enter = parentEnter,
                    exit = parentExit,
                    countAlpha = { countFade.value },
                    nf = nf,
                    onClick = { onToggleParent(f) },
                )
            }
        }
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Column(Modifier.fillMaxWidth()) {
            AnimatedVisibility(
                visible = hasAnyTopChip,
                enter = expandVertically(AppMotion.ChipRowSpec, expandFrom = Alignment.Top) + fadeIn(tween(120)),
                exit = shrinkVertically(AppMotion.ChipRowSpec, shrinkTowards = Alignment.Top) + fadeOut(tween(90)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(topScroll)
                        .padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = topBottomPad),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    parentChips(false)
                    for (fmt in formatChips) {
                        key("top:${fmt.key}") {
                            AnimatedVisibility(
                                visible = formatInTop(fmt),
                                enter = if (instantHideShow) EnterTransition.None else chipEnter,
                                exit = if (instantHideShow) ExitTransition.None else chipExit,
                            ) {
                                ChipItem(
                                    label = fmt.label,
                                    count = fmt.count,
                                    selected = false,
                                    countAlpha = { countFade.value },
                                    nf = nf,
                                    onClick = { onToggleFormat(fmt.key) },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                        }
                    }
                    // Trailing parents (Animated unavailable) close the row, after every format chip
                    parentChips(true)
                }
            }
            AnimatedVisibility(
                visible = bottomVisible,
                enter = expandVertically(AppMotion.ChipRowSpec, expandFrom = Alignment.Top) + fadeIn(tween(120)),
                exit = shrinkVertically(AppMotion.ChipRowSpec, shrinkTowards = Alignment.Top) + fadeOut(tween(90)),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fadeStartEdge { bottomScroll.value }
                        .horizontalScroll(bottomScroll)
                        .padding(start = 16.dp, end = 8.dp, bottom = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedVisibility(visible = showMissing, enter = chipEnter, exit = chipExit) {
                        ChipItem(
                            label = "Missing",
                            count = shownMissingCount,
                            selected = shownMissing,
                            countAlpha = { countFade.value },
                            nf = nf,
                            onClick = onToggleMissing,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                    }
                    // Same order as the top row, so a chip lands where the eye expects it
                    for (fmt in formatChips) {
                        key("bottom:${fmt.key}") {
                            AnimatedVisibility(
                                visible = fmt.key in shownChosen,
                                enter = chipEnter,
                                exit = chipExit,
                            ) {
                                ChipItem(
                                    label = fmt.label,
                                    count = fmt.count,
                                    selected = true,
                                    countAlpha = { countFade.value },
                                    nf = nf,
                                    onClick = { onToggleFormat(fmt.key) },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.ParentChip(
    filter: Filter,
    count: Int,
    visible: Boolean,
    selected: Boolean,
    enter: EnterTransition,
    exit: ExitTransition,
    countAlpha: () -> Float,
    nf: NumberFormat,
    onClick: () -> Unit,
) {
    AnimatedVisibility(visible = visible, enter = enter, exit = exit) {
        ChipItem(
            label = filter.label,
            count = count,
            selected = selected,
            countAlpha = countAlpha,
            nf = nf,
            onClick = onClick,
            modifier = Modifier.padding(end = 8.dp),
        )
    }
}

/** Smoothly fades the first 16 dp as scroll advances, avoiding both binary pops and recompositions per pixel. */
private fun Modifier.fadeStartEdge(scrollPx: () -> Int): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = 16.dp.toPx()
        val frac = (scrollPx().toFloat() / w).coerceIn(0f, 1f)
        if (frac > 0.001f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 1f - frac),
                    1f to Color.Black,
                    startX = 0f,
                    endX = w,
                ),
                size = Size(w, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
    }

@Composable
private fun ChipItem(
    label: String,
    count: Int,
    selected: Boolean,
    countAlpha: () -> Float,
    nf: NumberFormat,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    val bg by animateColorAsState(if (selected) surfaces.selection else surfaces.selection.copy(alpha = 0f), tween(120), label = "chip bg")
    val fg by animateColorAsState(if (selected) surfaces.onSelection else colors.onSurfaceVariant, tween(120), label = "chip fg")
    val border by animateColorAsState(if (selected) Color.Transparent else colors.outline, tween(120), label = "chip border")
    val desc = "$label, ${nf.format(count)}" + if (selected) ", selected" else ""
    FilterChip(
        selected = selected,
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        },
        shape = RoundedCornerShape(12.dp),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = bg,
            labelColor = fg,
            iconColor = fg,
            selectedContainerColor = bg,
            selectedLabelColor = fg,
            selectedTrailingIconColor = fg,
        ),
        border = FilterChipDefaults.filterChipBorder(
            enabled = true,
            selected = selected,
            borderColor = border,
            selectedBorderColor = border,
            borderWidth = 1.dp,
            selectedBorderWidth = 1.dp,
        ),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    nf.format(count),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        fontFeatureSettings = "tnum",
                    ),
                    modifier = Modifier.graphicsLayer { alpha = countAlpha() },
                )
            }
        },
        modifier = modifier.semantics { contentDescription = desc },
    )
}
