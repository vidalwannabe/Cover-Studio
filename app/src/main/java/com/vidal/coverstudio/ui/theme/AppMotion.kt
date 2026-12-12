package com.vidal.coverstudio.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/** Shared animation specs and transitions mirroring TTML Studio's spatial/effects timing. */
object AppMotion {
    val SpatialFloat = spring<Float>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
    val SpatialDp = spring<Dp>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
    val SpatialIntSize = spring<IntSize>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
    val SpatialIntOffset = spring<IntOffset>(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)
    val ChipRowSpec = spring<IntSize>(Spring.DampingRatioNoBouncy, stiffness = 700f)

    fun expandVertical(from: Alignment.Vertical = Alignment.Top): EnterTransition =
        expandVertically(SpatialIntSize, expandFrom = from) + fadeIn(tween(150))

    fun shrinkVertical(towards: Alignment.Vertical = Alignment.Top): ExitTransition =
        shrinkVertically(SpatialIntSize, shrinkTowards = towards) + fadeOut(tween(110))

    /** A side button (pick, delete) growing out of the button on its left, as TTML Studio's dock. */
    val sideButtonEnter: EnterTransition =
        expandHorizontally(SpatialIntSize, expandFrom = Alignment.Start, clip = true) + fadeIn(tween(140))

    val sideButtonExit: ExitTransition =
        shrinkHorizontally(SpatialIntSize, shrinkTowards = Alignment.Start, clip = true) + fadeOut(tween(90))

    /** A chip row dropping in under the one above it. */
    val chipRowEnter: EnterTransition =
        expandVertically(ChipRowSpec, expandFrom = Alignment.Top) + fadeIn(tween(120))

    val chipRowExit: ExitTransition =
        shrinkVertically(ChipRowSpec, shrinkTowards = Alignment.Top) + fadeOut(tween(90))

    fun panelSizeTransform(): SizeTransform =
        SizeTransform(clip = true) { _, _ -> SpatialIntSize }

    fun sheetEnter(extraSlidePx: Int): EnterTransition =
        slideInVertically(SpatialIntOffset) { it + extraSlidePx } + fadeIn(tween(180))

    fun sheetExit(extraSlidePx: Int): ExitTransition =
        slideOutVertically(spring(Spring.DampingRatioNoBouncy, stiffness = 600f)) { it + extraSlidePx } +
            fadeOut(tween(180, delayMillis = 40))
}
