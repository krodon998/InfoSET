package me.rerere.rikkahub.ui.pages.software.visual

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import kotlin.math.max
import kotlin.math.min

/*
 * Motion grammar (Atlas §16.5). Durations, easing, and physical responses. A page picks
 * intensity A (quiet), B (signature) or C (spectacle); C must always have a reachable end state.
 */
object InfosetMotion {
    const val MICRO = 160
    const val PAGE_OUT = 85
    const val PAGE_IN = 145
    const val SHORT = 280
    const val MID = 520
    const val LONG = 900
    const val EPIC = 1400
    const val STAGGER = 55

    val Std: Easing = CubicBezierEasing(.2f, 0f, 0f, 1f)
    val Out: Easing = CubicBezierEasing(.05f, .7f, .1f, 1f)
    val In: Easing = CubicBezierEasing(.3f, 0f, .8f, .15f)

    // Contact leads, release carries momentum, cancellation settles without a rebound.
    fun <T> press() = spring<T>(dampingRatio = .88f, stiffness = 870f)
    fun <T> release() = spring<T>(dampingRatio = .78f, stiffness = 480f)
    fun <T> cancel() = spring<T>(dampingRatio = 1f, stiffness = 620f)
    fun <T> settle() = spring<T>(dampingRatio = 1f, stiffness = 200f)
    fun <T> orbit() = spring<T>(dampingRatio = .75f, stiffness = 120f)
    fun <T> snap() = spring<T>(dampingRatio = .8f, stiffness = 400f)
    fun <T> assemble() = spring<T>(dampingRatio = .92f, stiffness = 38f)
    fun <T> share(threshold: T? = null) =
        spring<T>(dampingRatio = 1f, stiffness = 210f, visibilityThreshold = threshold)
}

fun clamp01(x: Float) = min(1f, max(0f, x))

/** Smoothstep of x clamped to [0, 1]. */
fun smooth(x: Float): Float {
    val t = clamp01(x)
    return t * t * (3f - 2f * t)
}

/** Progress of [p] inside the window [a, b], smoothed. */
fun window(p: Float, a: Float, b: Float) = smooth((p - a) / (b - a))

fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

/**
 * A frame clock in seconds that only ticks while ambient motion is allowed. When motion is
 * reduced or the surface is inactive it holds at [restPhase], a hand-picked pleasing phase.
 */
@Composable
fun rememberAmbientSeconds(restPhase: Float = 0f, paused: Boolean = false): State<Float> {
    val env = Infoset.env
    val clock = remember { mutableFloatStateOf(restPhase) }
    val running = env.active && !env.reducedMotion && !paused
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val origin = clock.floatValue
        var start = -1L
        while (true) {
            withInfiniteAnimationFrameNanos { now ->
                if (start < 0) start = now
                clock.floatValue = origin + (now - start) / 1_000_000_000f
            }
        }
    }
    return clock
}
