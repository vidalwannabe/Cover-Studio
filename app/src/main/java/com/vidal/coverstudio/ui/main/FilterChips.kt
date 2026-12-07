package com.vidal.coverstudio.ui.main

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FilterChipRows(
    parents: List<Filter>,
    parentCounts: IntArray,
    selectedParent: Filter?,
    formatChips: List<FormatChip>,
    selectedFormat: String?,
    inverted: Boolean,
    searching: Boolean,
    fadeCountsTrigger: Int,
    nf: NumberFormat,
    onToggleParent: (Filter) -> Unit,
    onToggleFormat: (String) -> Unit,
    onToggleInvert: () -> Unit,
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

    val hasAnyVisibleParent = parents.indices.any { i ->
        parentCounts.getOrElse(i) { 0 } > 0 || selectedParent?.key == parents[i].key
    }
    val showBottom = selectedParent != null
    val shownFormats = rememberLastWhile(showBottom, formatChips)

    val topScroll = rememberScrollState()
    val bottomScroll = rememberScrollState()
    LaunchedEffect(selectedParent?.key) {
        bottomScroll.scrollTo(0)
    }

    val topBottomPad by animateDpAsState(
        if (showBottom) 8.dp else 11.dp,
        AppMotion.SpatialDp,
        label = "chip top bottom pad",
    )

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Column(Modifier.fillMaxWidth()) {
            AnimatedVisibility(
                visible = hasAnyVisibleParent,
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
                    for ((i, f) in parents.withIndex()) {
                        key(f.key) {
                            val count = parentCounts.getOrElse(i) { 0 }
                            val selected = selectedParent?.key == f.key
                            val visible = count > 0 || selected
                            AnimatedVisibility(
                                visible = visible,
                                enter = if (instantHideShow) EnterTransition.None else expandHorizontally(AppMotion.ChipRowSpec, expandFrom = Alignment.Start) + fadeIn(tween(120)),
                                exit = if (instantHideShow) ExitTransition.None else shrinkHorizontally(AppMotion.ChipRowSpec, shrinkTowards = Alignment.Start) + fadeOut(tween(90)),
                            ) {
                                ChipItem(
                                    label = f.label,
                                    count = count,
                                    selected = selected,
                                    countAlpha = { countFade.value },
                                    nf = nf,
                                    onClick = { onToggleParent(f) },
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = showBottom,
                enter = expandVertically(AppMotion.ChipRowSpec, expandFrom = Alignment.Top) + fadeIn(tween(120)),
                exit = shrinkVertically(AppMotion.ChipRowSpec, shrinkTowards = Alignment.Top) + fadeOut(tween(90)),
            ) {
                // Invert stays pinned on the left; only the format chips beside it scroll
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    InvertFilterButton(inverted = inverted, onClick = onToggleInvert)
                    if (shownFormats.isNotEmpty()) {
                        Spacer(Modifier.width(8.dp))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fadeStartEdge { bottomScroll.value }
                                .horizontalScroll(bottomScroll)
                                .animateContentSize(AppMotion.ChipRowSpec)
                                .padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (fmt in shownFormats) {
                                key("fmt:${fmt.key}") {
                                    ChipItem(
                                        label = fmt.label,
                                        count = fmt.count,
                                        selected = selectedFormat == fmt.key,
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
}

/** Toggles whether the active chip filter keeps matching albums or excludes them. */
@Composable
private fun InvertFilterButton(inverted: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val bg by animateColorAsState(if (inverted) colors.errorContainer else colors.secondaryContainer, tween(140), label = "invert bg")
    val fg by animateColorAsState(if (inverted) colors.onErrorContainer else colors.onSecondaryContainer, tween(140), label = "invert fg")
    Surface(
        onClick = {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        },
        shape = RoundedCornerShape(12.dp),
        color = bg,
        contentColor = fg,
        modifier = Modifier
            .height(32.dp)
            .semantics {
                contentDescription = if (inverted) "Inverted filter active, tap to disable" else "Invert filter, tap to invert"
            },
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text("Invert", style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold))
        }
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
