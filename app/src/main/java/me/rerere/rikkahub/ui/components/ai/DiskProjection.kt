package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import kotlin.math.cos
import kotlin.math.sin

/** The foreground crosses below centre. Its two ends fade into dust instead of meeting over the pole. */
internal data class DiskProjection(val span: Float, val bend: Float, val heading: Float)

internal const val FAR_BEND = -1.82f

// Follow the two quadratic ribbons all the way to their shared tips.
// Depth selects both the strand and the draw pass, including the halo.
internal fun DiskProjection.traveller(phase: Float): Offset {
    val depth = cos(phase)
    return Offset(span * sin(phase), bend * depth * depth * if (depth < 0f) FAR_BEND else 1f)
}

internal fun diskProjection(
    r: Float, mass: Float, phase: Float, longitude: Float, pitch: Float, reserve: Float, newborn: Float,
): DiskProjection {
    val lean = pitch.coerceIn(-1f, 1f)
    return DiskProjection(
        span = r * (2.18f - .18f * reserve.coerceIn(0f, 1f)),
        bend = r * (.18f + .074f * mass.coerceIn(0f, 1f) + .096f * lean + .024f * sin(phase * .56f)),
        heading = -19f + sin(phase * .39f) * 3f + sin(longitude) * 8f + lean * 12f + 18f * newborn,
    )
}

internal fun diskStrand(at: Offset, span: Float, bend: Float) = Path().apply {
    moveTo(at.x - span, at.y)
    // A quadratic has half its control-point displacement at the midpoint.
    quadraticTo(at.x, at.y + 2f * bend, at.x + span, at.y)
}

// Solve x² + y² = r² on the bright quadratic. Its slope is small over all supported tilts.
internal fun DiskProjection.limbCrossing(r: Float): Offset {
    var x = r
    repeat(4) {
        val u = x / span
        val y = bend * (1f - u * u)
        x = kotlin.math.sqrt((r * r - y * y).coerceAtLeast(0f))
    }
    val u = x / span
    return Offset(x, bend * (1f - u * u))
}
