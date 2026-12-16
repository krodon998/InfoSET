package me.rerere.rikkahub.ui.pages.software

import androidx.compose.animation.*
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import me.rerere.rikkahub.ui.pages.software.visual.window

/** Spatial properties can carry velocity. Alpha and colour are bounded and never bounce. */
internal enum class SoftwareMotion(private val disabled: Boolean) : MotionScheme {
    Live(false),
    Still(true);

    override fun <T> fastSpatialSpec(): FiniteAnimationSpec<T> =
        if (disabled) snap() else InfosetMotion.press()

    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> =
        if (disabled) snap() else InfosetMotion.release()

    override fun <T> slowSpatialSpec(): FiniteAnimationSpec<T> =
        if (disabled) snap() else InfosetMotion.share()

    override fun <T> fastEffectsSpec(): FiniteAnimationSpec<T> =
        if (disabled) snap() else tween(InfosetMotion.PAGE_OUT, easing = InfosetMotion.Std)

    override fun <T> defaultEffectsSpec(): FiniteAnimationSpec<T> =
        if (disabled) snap() else tween(InfosetMotion.MICRO, easing = InfosetMotion.Std)

    override fun <T> slowEffectsSpec(): FiniteAnimationSpec<T> =
        if (disabled) snap() else tween(InfosetMotion.SHORT, easing = InfosetMotion.Std)
}

/**
 * One NavDisplay transition drives both pages. Keep the parent painted behind its child, including
 * during predictive back. A cancelled swipe can seek directly back to its origin.
 */
internal fun pageTravel(back: Boolean, rtl: Boolean, still: Boolean): ContentTransform {
    if (still) return EnterTransition.None togetherWith ExitTransition.None
    val direction = if (rtl) -1 else 1
    val elapsed = 355
    val curve = androidx.compose.animation.core.CubicBezierEasing(.18f, .82f, .24f, 1f)
    val rebound = androidx.compose.animation.core.spring<Float>(dampingRatio = .84f, stiffness = 420f)
    val childIn = slideInHorizontally(tween(elapsed, easing = curve)) { direction * it * 3 / 4 } +
        scaleIn(rebound, initialScale = .94f) + fadeIn(tween(140))
    val childOut = slideOutHorizontally(tween(elapsed, easing = curve)) { direction * it * 3 / 4 } +
        scaleOut(tween(elapsed, easing = curve), targetScale = .94f) + fadeOut(tween(235))
    val parentIn =
        slideInHorizontally(tween(elapsed, easing = curve)) { -direction * it / 5 } +
            scaleIn(tween(elapsed, easing = curve), initialScale = .975f) +
            fadeIn(tween(elapsed, easing = curve), initialAlpha = .74f)
    val parentOut =
        slideOutHorizontally(tween(elapsed, easing = curve)) { -direction * it / 5 } +
            scaleOut(tween(elapsed, easing = curve), targetScale = .975f) +
            fadeOut(tween(elapsed, easing = curve), targetAlpha = .74f)
    return if (back) (parentIn togetherWith childOut).apply { targetContentZIndex = -1f }
    else (childIn togetherWith parentOut).apply { targetContentZIndex = 1f }
}

/**
 * One playhead for the sheet and its contents. Only graphics change, never hit targets or
 * semantics.
 */
@Composable
internal fun Modifier.promptArrival(still: Boolean): Modifier {
    if (still) return this
    val phase = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(phase) { phase.animateTo(1f, InfosetMotion.release()) }
    return graphicsLayer {
        val progress = phase.value
        transformOrigin = TransformOrigin(.5f, .68f)
        alpha = window(progress, 0f, .65f)
        translationY = (1f - progress) * 14.dp.toPx()
        scaleX = .955f + .045f * progress
        scaleY = .925f + .075f * progress
    }
}

/** Only the shared object travels here. The parent stays painted in place until it lands. */
internal fun AnimatedContentTransitionScope<*>.sharedBackdrop(
    back: Boolean,
    still: Boolean,
): ContentTransform =
    if (still) {
        EnterTransition.None togetherWith ExitTransition.None
    } else if (back) {
        EnterTransition.None togetherWith
            fadeOut(tween(InfosetMotion.SHORT, easing = InfosetMotion.Std))
    } else {
        fadeIn(tween(InfosetMotion.MICRO, easing = InfosetMotion.Std)) togetherWith
            ExitTransition.KeepUntilTransitionsFinished
    }
