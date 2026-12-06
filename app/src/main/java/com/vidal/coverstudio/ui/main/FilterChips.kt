package com.vidal.coverstudio.ui.main

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.model.Filter
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.rememberLastWhile
import java.text.NumberFormat

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FilterChipRows(
    filters: List<Filter>,
    counts: IntArray,
    selectedFilter: Filter,
    multi: List<Filter>,
    noneOf: Boolean,
    onToggleNoneOf: () -> Unit,
    searching: Boolean,
    fadeCountsTrigger: Int,
    nf: NumberFormat,
    onToggle: (Filter) -> Unit,
) {
    val chosenKeys = remember(multi) { multi.map { it.key }.toSet() }
    fun isSelected(f: Filter) = if (f.exclusive) multi.isEmpty() && selectedFilter.key == f.key else f.key in chosenKeys

    val countFade = remember { Animatable(1f) }
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(fadeCountsTrigger) {
        if (fadeCountsTrigger == 0) return@LaunchedEffect
        countFade.snapTo(0.25f)
        countFade.animateTo(1f, effects)
    }

    val indexByKey = remember(filters) { filters.withIndex().associate { it.value.key to it.index } }
    val bottom = multi
    val shownBottom = rememberLastWhile(bottom.isNotEmpty(), bottom)

    val rowSpec = spring<androidx.compose.ui.unit.IntSize>(Spring.DampingRatioNoBouncy, stiffness = 700f)
    var prevSearching by remember { mutableStateOf(searching) }
    SideEffect { prevSearching = searching }
    val instantHideShow = searching || prevSearching
    val topScroll = rememberScrollState()
    val bottomScroll = rememberScrollState()
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(topScroll)
                    .padding(start = 16.dp, top = 12.dp, end = 8.dp, bottom = if (bottom.isNotEmpty()) 8.dp else 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for ((i, f) in filters.withIndex()) {
                    key(f.key) {
                        val count = counts.getOrElse(i) { 0 }
                        val visibleInTop = f.key !in chosenKeys && !(f.hideEmpty && count == 0 && !isSelected(f))
                        AnimatedVisibility(
                            visible = visibleInTop,
                            enter = if (instantHideShow) EnterTransition.None else expandHorizontally(rowSpec, expandFrom = Alignment.Start) + fadeIn(tween(120)),
                            exit = if (instantHideShow) ExitTransition.None else shrinkHorizontally(rowSpec, shrinkTowards = Alignment.Start) + fadeOut(tween(90)),
                        ) {
                            ChipItem(
                                filter = f,
                                count = count,
                                selected = isSelected(f),
                                countAlpha = { countFade.value },
                                nf = nf,
                                onClick = { onToggle(f) },
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = bottom.isNotEmpty(),
                enter = expandVertically(rowSpec, expandFrom = Alignment.Top) + fadeIn(tween(120)),
                exit = shrinkVertically(rowSpec, shrinkTowards = Alignment.Top) + fadeOut(tween(90)),
            ) {
                // The All of / None of switch stays put on the left; only the chips beside it scroll
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, bottom = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                MatchModeButton(noneOf = noneOf, onClick = onToggleNoneOf)
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fadeStartEdge(enabled = bottomScroll.value > 0)
                        .horizontalScroll(bottomScroll)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (f in shownBottom) {
                        key("b:${f.key}") {
                            val idx = indexByKey[f.key] ?: 0
                            val count = counts.getOrElse(idx) { 0 }
                            ChipItem(
                                filter = f,
                                count = count,
                                selected = true,
                                countAlpha = { countFade.value },
                                nf = nf,
                                onClick = { onToggle(f) },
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

/** Switches the selected chips between "All of" (albums with every one) and "None of" (albums with none). */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MatchModeButton(noneOf: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val view = LocalView.current
    val bg by animateColorAsState(if (noneOf) colors.errorContainer else colors.secondaryContainer, tween(140), label = "mode bg")
    val fg by animateColorAsState(if (noneOf) colors.onErrorContainer else colors.onSecondaryContainer, tween(140), label = "mode fg")
    val label = if (noneOf) "None of" else "All of"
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
            .semantics { contentDescription = "$label the selected filters, tap to switch" },
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = label,
                transitionSpec = { (fadeIn(tween(120)) togetherWith fadeOut(tween(80))).using(SizeTransform(clip = false)) },
                label = "mode label",
            ) { t ->
                Text(t, style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold))
            }
        }
    }
}

/** Fades the first 16 dp of the content, so chips scrolling under the fixed button don't end in a hard cut. */
private fun Modifier.fadeStartEdge(enabled: Boolean): Modifier = if (!enabled) this else this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = 16.dp.toPx()
        drawRect(
            brush = Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = 0f, endX = w),
            size = Size(w, size.height),
            blendMode = BlendMode.DstIn,
        )
    }

@Composable
private fun ChipItem(
    filter: Filter,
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
    val desc = "${filter.label}, ${nf.format(count)}" + if (selected) ", selected" else ""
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
                    filter.label,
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
