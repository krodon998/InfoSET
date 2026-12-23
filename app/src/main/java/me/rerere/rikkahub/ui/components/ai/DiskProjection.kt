package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import kotlin.math.sin

/** The foreground crosses below centre. Its two ends fade into dust instead of meeting over the pole. */
internal data class DiskProjection(val span: Float, val bend: Float, val heading: Float)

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
