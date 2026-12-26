package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp

/*
 * Shared-object continuity on top of Compose SharedTransitionScope.
 *
 * - The panel (container transform) uses sharedBounds with scale-to-bounds so the detail page is
 *   not remeasured each frame; the card content cross-fades into the detail content.
 * - The photo uses sharedElement: exactly one copy of its pixels is drawn while it flies, its
 *   corner radius and crop are continuous (cover crop at every intermediate size).
 * - Both use the R2 "share" spring (ζ = 1, k = 210): a retargeted spring keeps its velocity, so a
 *   back gesture or a second tap mid-flight reverses from where the object is.
 * - Reduced motion: bounds snap and the pages cross-fade (the caller's nav spec), state and focus
 *   are unchanged.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
class SharedObjectContinuity(
    private val shared: SharedTransitionScope,
    private val visibility: AnimatedVisibilityScope,
    private val reducedMotion: Boolean,
) : ObjectContinuity {

    private val transform = BoundsTransform { _: Rect, _: Rect ->
        if (reducedMotion) snap() else spring(dampingRatio = 1f, stiffness = 210f, visibilityThreshold = Rect.VisibilityThreshold)
    }

    @Composable
    override fun Modifier.continuous(key: String, bounds: Boolean, cornerDp: Float): Modifier = with(shared) {
        val state = rememberSharedContentState(key)
        val clip = OverlayClip(RoundedCornerShape(cornerDp.dp))
        if (bounds) {
            this@continuous.sharedBounds(
                state,
                visibility,
                enter = androidx.compose.animation.fadeIn(tween(if (reducedMotion) 0 else 220, delayMillis = if (reducedMotion) 0 else 120)),
                exit = androidx.compose.animation.fadeOut(tween(if (reducedMotion) 0 else 160)),
                boundsTransform = transform,
                resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
                clipInOverlayDuringTransition = clip,
            )
        } else {
            this@continuous.sharedElement(
                state,
                visibility,
                boundsTransform = transform,
                clipInOverlayDuringTransition = clip,
            )
        }
    }

    @Composable
    override fun Modifier.afterArrival(order: Int): Modifier = with(visibility) {
        if (reducedMotion) this@afterArrival
        else this@afterArrival.animateEnterExit(
            enter = androidx.compose.animation.fadeIn(tween(280, delayMillis = 210 + minOf(order, 6) * 55, easing = InfosetMotion.Std)) +
                androidx.compose.animation.slideInVertically(tween(420, delayMillis = 210 + minOf(order, 6) * 55, easing = InfosetMotion.Out)) { (it * 0 + 28) },
            exit = androidx.compose.animation.fadeOut(tween(120)),
        )
    }

    @Composable
    override fun enterProgress(): Float =
        if (visibility.transition.targetState == EnterExitState.Visible && !visibility.transition.isRunning) 1f
        else if (visibility.transition.currentState == EnterExitState.Visible) 1f else 0f
}

private val Rect.Companion.VisibilityThreshold get() = Rect(.5f, .5f, .5f, .5f)
