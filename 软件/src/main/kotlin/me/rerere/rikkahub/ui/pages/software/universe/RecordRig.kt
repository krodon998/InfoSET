package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.*

/** Set the mounting once on entry. Each subsequent frame uses the star camera, including
 * its target, so moving through a pole also moves the arm to the far side of the disc. */
internal class RecordRig {
    private var anchor: String? = null
    private var yaw = 0f
    private var pitch = 0f
    private val points = Array(387) { Offset.Zero }
    private val depths = FloatArray(387)
    private var radius = 0f
    private var light = 0f

    internal fun project(view: UniverseCamera, id: String, width: Float, height: Float, playing: Boolean) {
        if (id != anchor) {
            anchor = id
            yaw = view.yaw
            pitch = view.pitch
        }
        val a = cos(yaw)
        val b = sin(yaw)
        val c = cos(pitch)
        val d = sin(pitch)
        val cy = cos(view.yaw)
        val sy = sin(view.yaw)
        val cp = cos(view.pitch)
        val sp = sin(view.pitch)
        val focal = min(width, height) * .43f * view.zoom * 2.75f
        fun place(i: Int, u: Float, v: Float, w: Float) {
            val local = w*c - v*d
            val x = u*a - local*b - view.targetX
            val y = v*c + w*d - view.targetY
            val z = local*a + u*b - view.targetZ
            val z1 = z*cy - x*sy
            depths[i] = y*sp + z1*cp
            val scale = focal / (2.75f - depths[i]).coerceAtLeast(.15f)
            points[i] = Offset(width*.5f + (x*cy + z*sy)*scale, height*.5f + (y*cp - z1*sp)*scale)
        }
        val x = .773f
        val y = -.604f
        val z = .206f
        place(0, x, y, z)
        place(1, .403f, .142f, .185f)
        place(2, if (playing) .164f else .296f, .323f, if (playing) .062f else .24f)
        radius = .067f * focal / (2.75f - depths[0]).coerceAtLeast(.15f)
        light = .62f + .34f * cos(view.yaw - yaw + .54f) * cos(view.pitch - pitch)
        // The bearing is a luminous dust knot, not an independent painted object.
        // Each white stylus star uses exactly the same world-to-camera projection.
        for (i in 0 until 192) {
            val t = i * 2.39996323f
            val r = .145f * sqrt((i + .5f) / 192f)
            val zJitter = .064f * sin(i * 1.319f)
            place(3+i, x+r*cos(t), y+r*sin(t), z+zJitter)
        }
        val endX = if (playing) .164f else .296f
        val endZ = if (playing) .062f else .24f
        for (i in 0 until 192) {
            val section = i / 96
            val t = (i % 96 + .5f) / 96f
            val aX = if (section == 0) x else .403f
            val aY = if (section == 0) y else .142f
            val aZ = if (section == 0) z else .185f
            val bX = if (section == 0) .403f else endX
            val bY = if (section == 0) .142f else .323f
            val bZ = if (section == 0) .185f else endZ
            val spread = if (section == 1 && t > .78f) .025f else .014f
            place(195+i, aX+(bX-aX)*t+spread*sin(i*2.39996323f),
                aY+(bY-aY)*t+spread*cos(i*1.71f), aZ+(bZ-aZ)*t+spread*sin(i*1.319f))
        }
    }

    internal fun hubDepth() = depths[0]

    fun draw(scope: DrawScope, view: UniverseCamera, id: String, front: Boolean, opacity: Float,
             playing: Boolean, economy: Boolean, tint: Color) = with(scope) {
        if (!front) project(view, id, size.width, size.height, playing)
        if (radius <= 0f) return@with
        val unit = density * (radius / (13f*density)).coerceIn(.55f, 1.55f)
        val stride = if (economy) 3 else 1
        for (i in 3 until points.size step stride) {
            if ((depths[i] >= 0f) != front) continue
            val knot = i < 195
            val hue = if (knot && i % 3 != 0) tint else Color.White
            val depthAlpha = (.66f + .22f * depths[i]).coerceIn(.24f, .96f)
            val alpha = opacity * depthAlpha * (.57f + .37f*abs(sin(i*1.71f)))
            val dot = unit * (if (i % 11 == 0) 1.35f else .65f)
            if (!economy && i % 11 == 0) drawCircle(Brush.radialGradient(
                listOf(hue.copy(alpha = alpha*.45f), Color.Transparent), points[i], dot*5f), dot*5f, points[i])
            drawCircle(hue, dot, points[i], alpha = alpha)
        }
    }
}
