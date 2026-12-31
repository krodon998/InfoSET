package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.ui.pages.software.visual.InfosetMotion
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/** The user's drag is distance-controlled. Only the release can commit an orbit. */
internal object ArmillaryMotion {
    const val TILT = 1.2217305f
    private const val TURN = 6.2831855f

    fun threshold(height: Float, density: Float) = (.17f * height).coerceIn(80f * density, 116f * density)

    fun pull(start: Float, dy: Float, threshold: Float, slop: Float): Float {
        val distance = (abs(dy) - slop).coerceAtLeast(0f)
        val travel = distance / (threshold - slop).coerceAtLeast(1f)
        // Preserve a real landing phase even on a long flick. Resistance is continuous at
        // the commit threshold, and grabbing a half-open instrument never teleports it.
        val room = if (dy < 0f) 1f - start else start
        val direct = minOf(.56f, .56f * room)
        val distanceMoved = if (travel <= 1f) {
            direct * travel
        } else {
            direct + .22f * room * (1f - exp(-(travel - 1f) * (.56f / .22f)))
        }
        return (start - kotlin.math.sign(dy) * distanceMoved).coerceIn(0f, 1f)
    }

    // Convert measured geometry back into the spring's time domain. A short finger
    // movement must not be amplified by the steep start of the assemble easing.
    fun trackTime(progress: Float): Float {
        if (progress <= 0f || progress >= 1f) return progress.coerceIn(0f, 1f)
        var low = 0f
        var high = 1f
        repeat(12) {
            val mid = (low + high) * .5f
            if (InfosetMotion.Std.transform(mid) < progress) low = mid else high = mid
        }
        return (low + high) * .5f
    }

    fun commits(start: Boolean, dx: Float, dy: Float, threshold: Float) =
        abs(dy) >= threshold && abs(dy) > abs(dx) * 1.55f && (dy < 0f) != start

    // Stagger by optical time rather than launching four jobs. Reversing the drag
    // retraces exactly the same trajectory; no ring can finish after the others stop.
    fun ringProgress(time: Float, ring: Int): Float {
        val t = time.coerceIn(0f, 1f)
        val wave = (.5f - ring / 3f) * .46f * t * (1f - t)
        return InfosetMotion.Std.transform((t + wave).coerceIn(0f, 1f))
    }

    fun planRadius(i: Int) = (.4f + .3f * (1 shl i)) / 2.8f

    fun period(radiusDp: Float) = 70f * (radiusDp / 60f).coerceAtLeast(.55f).pow(1.5f)

    // Time never multiplies the morph fraction. Scrubbing after a minute must not spin a full turn.
    fun angle(bearing: Float, ring: Int, seconds: Float, period: Float) =
        bearing + (if (ring % 2 == 0) 1f else -1f) * seconds * TURN / period

    fun nearNames(p: Float) = (1f - p * 2.5f).coerceIn(0f, 1f)
    fun columnNames(p: Float) = ((p - .55f) / .45f).coerceIn(0f, 1f)
}
