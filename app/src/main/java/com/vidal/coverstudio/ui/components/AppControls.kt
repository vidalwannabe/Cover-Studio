package com.vidal.coverstudio.ui.components

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonColors
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.vidal.coverstudio.R
import com.vidal.coverstudio.cover.CoverLoader
import com.vidal.coverstudio.cover.ReportEntry
import com.vidal.coverstudio.ui.main.CoverReportContent
import com.vidal.coverstudio.ui.theme.AppMotion
import com.vidal.coverstudio.ui.theme.LocalAppSurfaces
import com.vidal.coverstudio.ui.theme.rememberLastWhile

/** Styled selection dropdown menu shared across Sort, Pickers, and Settings. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AppDropdownMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    options: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = LocalAppSurfaces.current.inset,
    cornerRadius: Dp = 20.dp,
    itemCornerRadius: Dp = 14.dp,
    itemHorizontalPadding: Dp = 6.dp,
    fontSize: TextUnit = 14.5.sp,
    fontWeight: FontWeight = FontWeight.Normal,
    iconSize: Dp = 18.dp,
    header: (@Composable ColumnScope.() -> Unit)? = null,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(cornerRadius),
        containerColor = containerColor,
        modifier = modifier,
    ) {
        header?.invoke(this)
        AppMenuOptions(
            options = options,
            selectedIndex = selectedIndex,
            onPick = onPick,
            itemCornerRadius = itemCornerRadius,
            itemHorizontalPadding = itemHorizontalPadding,
            fontSize = fontSize,
            fontWeight = fontWeight,
            iconSize = iconSize,
        )
    }
}

/**
 * The option rows of [AppDropdownMenu], for menus that build their own popup: the picked one is
 * highlighted with a check mark, the others keep the check's space so their text lines up.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AppMenuOptions(
    options: List<String>,
    selectedIndex: Int,
    onPick: (Int) -> Unit,
    itemCornerRadius: Dp = 14.dp,
    itemHorizontalPadding: Dp = 6.dp,
    fontSize: TextUnit = 14.5.sp,
    fontWeight: FontWeight = FontWeight.Normal,
    iconSize: Dp = 18.dp,
) {
    val surfaces = LocalAppSurfaces.current
    val safeSelected = selectedIndex.takeIf { it in options.indices } ?: -1
    val itemShape = RoundedCornerShape(itemCornerRadius)
    options.forEachIndexed { i, opt ->
        SelectableDropdownMenuItem(
            selected = i == safeSelected,
            onClick = { onPick(i) },
            text = { Text(opt, style = MaterialTheme.typography.bodyLarge.copy(fontSize = fontSize, fontWeight = fontWeight)) },
            shapes = MenuDefaults.itemShapes(shape = itemShape, selectedShape = itemShape),
            leadingIcon = { Spacer(Modifier.size(iconSize)) },
            selectedLeadingIcon = { Icon(painterResource(R.drawable.ic_check), contentDescription = null, modifier = Modifier.size(iconSize)) },
            colors = MenuDefaults.selectableItemColors(
                containerColor = Color.Transparent,
                selectedContainerColor = surfaces.selection,
                selectedTextColor = surfaces.onSelection,
                selectedLeadingIconColor = surfaces.onSelection,
            ),
            modifier = Modifier.padding(horizontal = itemHorizontalPadding, vertical = 1.dp),
        )
    }
}

/** Pill-backed connected 2-option toggle bar used across Sort, BatchDock, and AlbumCoverCard. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun SegmentedTwoOptionBar(
    firstSelected: Boolean,
    onSelectFirst: () -> Unit,
    onSelectSecond: () -> Unit,
    firstLabel: String,
    secondLabel: String,
    firstIconRes: Int,
    secondIconRes: Int,
    pillColor: Color,
    firstEnabled: Boolean = true,
    toggleColors: ToggleButtonColors = ToggleButtonDefaults.colors(
        containerColor = Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        checkedContainerColor = LocalAppSurfaces.current.selection,
        checkedContentColor = LocalAppSurfaces.current.onSelection,
        disabledContainerColor = Color.Transparent,
        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
    ),
    buttonHeight: Dp = 38.dp,
    iconSize: Dp = 17.dp,
    fontSize: TextUnit = 13.5.sp,
    horizontalPadding: Dp = 10.dp,
    hapticOnSelect: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Surface(shape = CircleShape, color = pillColor, modifier = modifier.fillMaxWidth()) {
            ButtonGroup(
                overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                expandedRatio = 0f,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth().padding(3.dp),
            ) {
                customItem(
                    buttonGroupContent = {
                        ToggleButton(
                            checked = firstSelected,
                            enabled = firstEnabled,
                            onCheckedChange = {
                                if (hapticOnSelect) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onSelectFirst()
                            },
                            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                            colors = toggleColors,
                            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(buttonHeight),
                        ) {
                            Icon(painterResource(firstIconRes), contentDescription = null, modifier = Modifier.size(iconSize))
                            Spacer(Modifier.width(6.dp))
                            Text(firstLabel, style = MaterialTheme.typography.labelLarge.copy(fontSize = fontSize), maxLines = 1)
                        }
                    },
                    menuContent = {},
                )
                customItem(
                    buttonGroupContent = {
                        ToggleButton(
                            checked = !firstSelected,
                            onCheckedChange = {
                                if (hapticOnSelect) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                onSelectSecond()
                            },
                            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                            colors = toggleColors,
                            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = 0.dp),
                            modifier = Modifier.weight(1f).height(buttonHeight),
                        ) {
                            Icon(painterResource(secondIconRes), contentDescription = null, modifier = Modifier.size(iconSize))
                            Spacer(Modifier.width(6.dp))
                            Text(secondLabel, style = MaterialTheme.typography.labelLarge.copy(fontSize = fontSize), maxLines = 1)
                        }
                    },
                    menuContent = {},
                )
            }
        }
    }
}

/**
 * Floating toggle pill above a card/dock, matching TTML Studio's Edit lyrics / Close editor pill.
 * With [popFromEnd] it also grows from its right edge and scales in, like TTML Studio's Follow pill.
 */
@Composable
internal fun FloatingTogglePill(
    visible: Boolean,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    collapsedLabel: String = "Preferences",
    expandedLabel: String = "Collapse",
    popFromEnd: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val surfaces = LocalAppSurfaces.current
    val view = LocalView.current
    val shownExpanded = rememberLastWhile(visible, expanded)
    val bg by animateColorAsState(if (shownExpanded) colors.primaryContainer else surfaces.card, tween(160), label = "pill bg")
    val fg by animateColorAsState(if (shownExpanded) colors.onPrimaryContainer else colors.onSurface, tween(160), label = "pill fg")
    val pillSpec = spring<androidx.compose.ui.unit.IntSize>(
        Spring.DampingRatioNoBouncy,
        if (popFromEnd) Spring.StiffnessMedium else Spring.StiffnessMediumLow,
    )

    val pill: @Composable () -> Unit = {
        Surface(
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            },
            shape = CircleShape,
            color = bg,
            shadowElevation = 4.dp,
            modifier = Modifier.height(32.dp),
        ) {
            Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = shownExpanded,
                    transitionSpec = {
                        (fadeIn(tween(130, delayMillis = 40)) togetherWith fadeOut(tween(70)))
                            .using(SizeTransform(clip = false) { _, _ -> spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium) })
                    },
                    contentAlignment = Alignment.Center,
                    label = "toggle pill label",
                ) { open ->
                    Text(
                        if (open) expandedLabel else collapsedLabel,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                        color = fg,
                        maxLines = 1,
                    )
                }
            }
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(pillSpec, expandFrom = Alignment.Bottom) + fadeIn(tween(150)),
        exit = shrinkVertically(pillSpec, shrinkTowards = Alignment.Bottom) + fadeOut(tween(100)),
        modifier = modifier,
    ) {
        Box(Modifier.padding(bottom = 8.dp)) {
            if (popFromEnd) {
                AnimatedVisibility(
                    visible = visible,
                    enter = expandHorizontally(pillSpec, expandFrom = Alignment.End, clip = false) + fadeIn(tween(140)) +
                        scaleIn(tween(140), initialScale = 0.88f, transformOrigin = TransformOrigin(1f, 0.5f)),
                    exit = shrinkHorizontally(pillSpec, shrinkTowards = Alignment.End, clip = false) + fadeOut(tween(90)) +
                        scaleOut(tween(90), targetScale = 0.88f, transformOrigin = TransformOrigin(1f, 0.5f)),
                ) { pill() }
            } else {
                pill()
            }
        }
    }
}

/** Floating report card stacked above either the batch dock or the single album card. */
@Composable
internal fun FloatingReportCard(
    visible: Boolean,
    title: String,
    subtitle: String,
    entries: List<ReportEntry>,
    covers: CoverLoader,
    onClose: () -> Unit,
    reportKey: Any? = entries.firstOrNull()?.album?.key,
    running: Boolean = false,
    bottomSpacer: Boolean = true,
    onExpandedChanged: (Boolean) -> Unit = {},
) {
    val surfaces = LocalAppSurfaces.current
    val shownTitle = rememberLastWhile(visible, title)
    val shownSubtitle = rememberLastWhile(visible, subtitle)
    val shownEntries = rememberLastWhile(visible, entries)
    val shownReportKey = rememberLastWhile(visible, reportKey)
    val shownRunning = rememberLastWhile(visible, running)
    val elev by animateDpAsState(if (visible) 12.dp else 0.dp, tween(160), label = "report shadow")
    val spacerH by animateDpAsState(if (bottomSpacer) 10.dp else 0.dp, AppMotion.SpatialDp, label = "report spacer")
    SideEffect { if (!visible) onExpandedChanged(false) }
    AnimatedVisibility(
        visible = visible,
        enter = AppMotion.expandVertical(Alignment.Bottom),
        exit = AppMotion.shrinkVertical(Alignment.Bottom),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Surface(
                shape = RoundedCornerShape(32.dp),
                color = surfaces.dock,
                shadowElevation = elev,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(Modifier.fillMaxWidth().padding(start = 12.dp, top = 12.dp, end = 12.dp)) {
                    CoverReportContent(
                        title = shownTitle,
                        subtitle = shownSubtitle,
                        entries = shownEntries,
                        covers = covers,
                        onClose = onClose,
                        reportKey = shownReportKey,
                        running = shownRunning,
                        onExpandedChanged = onExpandedChanged,
                    )
                }
            }
            if (spacerH > 0.dp) Spacer(Modifier.height(spacerH))
        }
    }
}
