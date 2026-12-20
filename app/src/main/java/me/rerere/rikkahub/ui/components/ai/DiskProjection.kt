package me.rerere.rikkahub.ui.components.ai

import kotlin.math.sqrt

/** Right half, in ring coordinates. Reflect about x = 0 before rotating the entire disk. */
internal data class DiskProjection(
    val x: Float, val y: Float,
    val shoulderX: Float, val shoulderY: Float,
    val crestX: Float, val crestY: Float,
)

internal fun diskProjection(radius: Float, tilt: Float): DiskProjection {
    val height = radius * tilt
    val s = .46f
    val c = sqrt(1f - s * s)
    // The shoulder follows the ellipse derivative (-a sin θ, b cos θ) into the lens.
    return DiskProjection(
        radius * c, height * s,
        radius * (c - .18f * s), height * (s + .18f * c),
        radius * .46f, -height * .29f,
    )
}
