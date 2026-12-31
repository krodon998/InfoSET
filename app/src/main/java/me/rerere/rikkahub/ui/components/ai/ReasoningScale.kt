package me.rerere.rikkahub.ui.components.ai

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sqrt

/** Radii, drawing and pointer hit tests share the stationary 48 dp model button's centre. */
internal class ReasoningOrbit(val count: Int, val step: Float, val unit: Float) {
    val core = 35f * unit
    val extent = core + count * step

    fun radius(index: Int) = core + (index + .5f) * step

    fun hit(dx: Float, dy: Float): Int? {
        if (count < 2 || step <= 0f) return null
        val distance = hypot(dx, dy)
        if (!distance.isFinite() || distance < core || distance >= extent) return null
        return ((distance - core) / step).toInt().coerceAtMost(count - 1)
    }

    /** Put every caption on the upper intersection of its ring with the same vertical line. */
    fun column(anchorX: Float, windowWidth: Float, textWidth: Float): OrbitColumn {
        val margin = minOf(10f * unit, windowWidth * .1f)
        val reach = radius(0) * .48f
        val width = maxOf(46f * unit, textWidth + 14f * unit).coerceAtMost(
            minOf(windowWidth * .48f, 2f * (minOf(anchorX, windowWidth - anchorX) + reach - margin))
                .coerceAtLeast(0f)
        )
        val inset = margin + width * .5f
        val x = (anchorX - minOf(24f * unit, reach)).coerceIn(inset, windowWidth - inset)
        return OrbitColumn(x, width, x - anchorX)
    }
}

internal data class OrbitColumn(val centerX: Float, val width: Float, val dx: Float) {
    fun rise(radius: Float): Float = sqrt((radius * radius - dx * dx).coerceAtLeast(0f))
}

// Preserve the original 48 divisions per quadrant. Do not duplicate the closing tick.
internal const val ORBIT_TICKS = 4 * 48

internal fun orbitTickAngle(tick: Int): Float = (2.0 * PI * tick / ORBIT_TICKS - PI * .5).toFloat()
