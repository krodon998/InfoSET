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
    private var plane = GalaxyPlane("")
    private val mounting = DiscFrame()
    private var yaw = 0f
    private var pitch = 0f
    private val points = Array(387) { Offset.Zero }
    private val depths = FloatArray(387)
    private var radius = 0f
    private var light = 0f

    internal fun project(view: UniverseCamera, id: String, width: Float, height: Float, playing: Boolean) {
        if (id != anchor) {
            anchor = id
            plane = GalaxyPlane(id)
            val face = view.pose().frontDisc(plane)
            yaw = face.yaw
            pitch = face.pitch
            mounting.update(plane, yaw, pitch, 0f, 0f, 0f)
        }
        val cy = cos(view.yaw)
        val sy = sin(view.yaw)
        val cp = cos(view.pitch)
        val sp = sin(view.pitch)
        val focal = min(width, height) * .43f * view.zoom * 2.75f
        fun place(i: Int, u: Float, v: Float, w: Float) {
            // Screen-composed right/lower arrangement is mounted once in *the
            // actual galaxy plane*, not in the screen-facing plane at entry.
            // u/v are the two dimensions of that plane; w is thickness.
            val localU = u * mounting.u[0] + v * mounting.u[1]
            val localV = u * mounting.v[0] + v * mounting.v[1]
            val localN = w * if (mounting.n[2] >= 0f) 1f else -1f
            val x = plane.x(localU, localN, localV) - view.targetX
            val y = plane.y(localN, localV) - view.targetY
            val z = plane.z(localU, localN, localV) - view.targetZ
            val z1 = z*cy - x*sy
            depths[i] = y*sp + z1*cp
            val scale = focal / (2.75f - depths[i]).coerceAtLeast(.15f)
            points[i] = Offset(width*.5f + (x*cy + z*sy)*scale, height*.5f + (y*cp - z1*sp)*scale)
        }
        // The pivot occupies the upper-right margin; the long leg follows the
        // right rim, then bends inwards to the groove in the lower-right.
        val x = .57f
        val y = -.78f
        val z = .036f
        val bendX = .81f
        val bendY = .19f
        val bendZ = .036f
        val endX = if (playing) .66f else .76f
        val endY = .50f
        val endZ = if (playing) .016f else .072f
        place(0, x, y, z)
        place(1, bendX, bendY, bendZ)
        place(2, endX, endY, endZ)
        radius = .067f * focal / (2.75f - depths[0]).coerceAtLeast(.15f)
        light = .62f + .34f * cos(view.yaw - yaw + .54f) * cos(view.pitch - pitch)
        // The bearing is a luminous knot in this same disc. A tiny finite
        // thickness retains its nature as clustered stars at grazing angles.
        for (i in 0 until 192) {
            val t = i * 2.39996323f
            val r = .105f * sqrt((i + .5f) / 192f)
            val zJitter = .012f * sin(i * 1.319f)
            place(3+i, x+r*cos(t), y+r*sin(t), z+zJitter)
        }
        for (i in 0 until 192) {
            val section = i / 96
            val t = (i % 96 + .5f) / 96f
            val aX = if (section == 0) x else bendX
            val aY = if (section == 0) y else bendY
            val aZ = if (section == 0) z else bendZ
            val bX = if (section == 0) bendX else endX
            val bY = if (section == 0) bendY else endY
            val bZ = if (section == 0) bendZ else endZ
            val spread = if (section == 1 && t > .78f) .022f else .012f
            place(195+i, aX+(bX-aX)*t+spread*sin(i*2.39996323f),
                aY+(bY-aY)*t+spread*cos(i*1.71f), aZ+(bZ-aZ)*t+.006f*sin(i*1.319f))
        }
    }

    internal fun hubDepth() = depths[0]
    internal fun armLandmarks() = points.take(3)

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
