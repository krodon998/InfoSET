package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.cos
import kotlin.math.sin

/** Project both orbits once per frame. Touch coordinates and the depth passes use the same geometry. */
internal class DecisionOptics {
    private val x = FloatArray(194)
    private val y = FloatArray(x.size)
    private val z = FloatArray(x.size)
    private var hub = Offset.Zero
    private var bend = Offset.Zero
    private var tip = Offset.Zero
    private var radius = 0f
    private var unit = 0f

    fun project(pivot: Offset, elbow: Offset, stylus: Offset, r: Float, yaw: Float, pitch: Float, density: Float) {
        hub = pivot
        bend = elbow
        tip = stylus
        radius = r
        unit = density
        val roll = -.44f + .4f * sin(yaw)
        val cr = cos(roll)
        val sr = sin(roll)
        val cy = cos(yaw)
        val sy = sin(yaw)
        for (ring in 0..1) {
            val tilt = .99f + ring * .4f + .49f * sin(pitch)
            val ct = cos(tilt)
            val st = sin(tilt)
            for (i in 0..96) {
                val k = ring * 97 + i
                val angle = i * (6.2831853f / 96)
                val a = cos(angle) * (1f - ring * .16f)
                val b = sin(angle) * (.92f - ring * .14f)
                val dx = cy * a + sy * st * b
                val dy = ct * b
                z[k] = cy * st * b - sy * a
                val scale = r / (1f - z[k] * .22f)
                x[k] = pivot.x + scale * (cr * dx - sr * dy)
                y[k] = pivot.y + scale * (sr * dx + cr * dy)
            }
        }
    }

    fun hit(point: Offset): Boolean {
        if (radius <= 0f) return false
        fun close(a: Offset, b: Offset): Boolean {
            val d = b - a
            val w = point - a
            val t = ((d.x * w.x + d.y * w.y) / d.getDistanceSquared().coerceAtLeast(1f)).coerceIn(0f, 1f)
            return (w - d * t).getDistance() <= 13f * unit
        }
        return (point - hub).getDistance() <= 24f * unit || close(hub, bend) || close(bend, tip) ||
            x.indices.any { (point - Offset(x[it], y[it])).getDistance() <= 9f * unit }
    }

    fun paint(scope: DrawScope, front: Boolean, opacity: Float) = with(scope) {
        val blue = Color(0xFF67C7FF)
        val gold = Color(0xFFFFD187)
        if (!front) {
            drawCircle(Brush.radialGradient(listOf(blue.copy(.39f), Color(0x30244191), Color.Transparent),
                hub, radius * 1.55f), radius * 1.55f, hub, alpha = opacity)
            drawCircle(Color(0xFF081126), .43f * radius, hub, alpha = opacity)
        }
        for (k in 1 until x.size) {
            if (k == 97 || (z[k] > 0f) != front) continue
            val start = Offset(x[k - 1], y[k - 1])
            val end = Offset(x[k], y[k])
            val intensity = (.54f + .26f * z[k] + .18f * cos(.131f * k)).coerceIn(.1f, 1f) * opacity
            val tint = if (k < 97) blue else gold
            drawLine(tint, start, end, 5.6f * unit, StrokeCap.Round, alpha = intensity * .13f)
            drawLine(tint, start, end, 1.64f * unit, StrokeCap.Round, alpha = intensity)
            drawLine(Color.White, start, end, .64f * unit, StrokeCap.Round, alpha = intensity * intensity)
        }
    }
}
