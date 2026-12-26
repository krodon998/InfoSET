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
internal fun pageTravel(back: Boolean, rtl: Boolean, still: Boolean, dockSwitch: Boolean = false): ContentTransform {
    if (still) return EnterTransition.None togetherWith ExitTransition.None
    // Both sheets travel and recede around the same centre. A reverse gesture
    // seeks the same curves backwards, leaving the host's persistent dock alone.
    val direction = if (back == rtl) 1 else -1
    val move = androidx.compose.animation.core.CubicBezierEasing(.24f, .68f, .28f, 1f)
    val settle = androidx.compose.animation.core.CubicBezierEasing(.22f, .8f, .22f, 1f)
    val incoming = slideInHorizontally(tween(330, easing = move)) { direction * it * 4 / 5 } +
        scaleIn(tween(345, easing = settle), initialScale = .76f) +
        fadeIn(tween(245, easing = move), initialAlpha = .08f)
    val outgoing = slideOutHorizontally(tween(315, easing = move)) { -direction * it * 4 / 5 } +
        scaleOut(tween(290, easing = move), targetScale = .76f) +
        fadeOut(tween(260, easing = move))
    return (incoming togetherWith outgoing).apply { targetContentZIndex = if (back && !dockSwitch) -1f else 1f }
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
