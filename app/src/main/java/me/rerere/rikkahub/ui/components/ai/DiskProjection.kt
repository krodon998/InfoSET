package me.rerere.rikkahub.ui.components.ai

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val TURN_ANGLE = 21f
private val turnSin = sin(TURN_ANGLE * PI.toFloat() / 180f)
private val turnCos = cos(TURN_ANGLE * PI.toFloat() / 180f)

/** Right half, in ring coordinates. Reflect about x = 0 before rotating the entire disk. */
internal data class DiskProjection(
    val x: Float,
    val y: Float,
    val shoulderX: Float,
    val shoulderY: Float,
    val crestX: Float,
    val crestY: Float,
)

internal fun diskProjection(radius: Float, tilt: Float): DiskProjection {
    val height = radius * tilt
    val s = turnSin
    val c = turnCos
    // The shoulder follows the ellipse derivative (-a sin θ, b cos θ) into the lens.
    return DiskProjection(
        radius * c, height * s,
        radius * (c - .46f * s), height * (s + .46f * c),
        radius * .46f, -height * .29f,
    )
}

/** The same ellipse turns both ends of the near strand into the far image above the horizon. */
internal fun diskRibbon(at: Offset, horizon: Float, radius: Float, tilt: Float): Path {
    val p = diskProjection(radius, tilt)
    val axes = Offset(radius, radius * tilt)
    val ellipse = Rect(at - axes, at + axes)
    val x = at.x
    val y = at.y
    val top = y - 1.065f * horizon
    val rim = .90f * horizon
    return Path().apply {
        moveTo(x, top)
        cubicTo(x + rim, top, x + p.shoulderX, y - p.shoulderY, x + p.x, y - p.y)
        arcTo(ellipse, -TURN_ANGLE, 2 * TURN_ANGLE, false)
        cubicTo(x + p.shoulderX, y + p.shoulderY, x + p.crestX, y + p.crestY, x, y + p.crestY)
        cubicTo(x - p.crestX, y + p.crestY, x - p.shoulderX, y + p.shoulderY, x - p.x, y + p.y)
        arcTo(ellipse, 180f - TURN_ANGLE, 2 * TURN_ANGLE, false)
        cubicTo(x - p.shoulderX, y - p.shoulderY, x - rim, top, x, top)
        close()
    }
}
