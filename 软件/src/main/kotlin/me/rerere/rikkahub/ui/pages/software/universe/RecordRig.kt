package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.*

/** Set the mounting once on entry. Each subsequent frame uses the star camera, including
 * its target, so moving through a pole also moves the arm to the far side of the disc. */
internal class RecordRig {
    private var anchor: String? = null
    private var yaw = 0f
    private var pitch = 0f
    private val points = Array(200) { Offset.Zero }
    private val depths = FloatArray(200)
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
        for (j in 0..1) for (i in 0..96) {
            val t = i * .06544985f
            val r = .139f - .026f*j
            place(3+j*97+i, x+r*(.82f*cos(t) + .19f*sin(t)),
                y+r*(-.57f*cos(t) + (.29f - j*.24f)*sin(t)), z+r*.94f*sin(t))
        }
    }

    internal fun hubDepth() = depths[0]

    fun draw(scope: DrawScope, view: UniverseCamera, id: String, front: Boolean, opacity: Float,
             playing: Boolean, economy: Boolean) = with(scope) {
        if (!front) project(view, id, size.width, size.height, playing)
        if (radius <= 0f) return@with
        val hub = points[0]
        val ice = Color(0xff94d6ff)
        val gold = Color(0xffffd799)
        val unit = density * (radius / (13f*density)).coerceIn(.55f, 1.55f)
        val belongs = (depths[0] >= 0f) == front
        fun ring(near: Boolean) {
            val step = if (economy) 3 else 1
            for (j in 0..1) for (i in step..96 step step) {
                val k = 3 + j*97 + i
                val z = (depths[k] + depths[k-step])*.5f
                if ((z >= 0f) != front || (z >= depths[0]) != near) continue
                val tint = if (j == 0) ice else gold
                val alpha = opacity * (.53f + .34f*cos(i*.131f) + .12f*light)
                if (!economy) drawLine(tint, points[k-step], points[k], 6f*unit, StrokeCap.Round, alpha = alpha*.14f)
                drawLine(tint, points[k-step], points[k], 1.65f*unit, StrokeCap.Round, alpha = alpha)
                drawLine(Color.White, points[k-step], points[k], .55f*unit, StrokeCap.Round, alpha = alpha*light)
            }
        }
        ring(false)
        for (j in 0..1) {
            val axis = points[j+1] - points[j]
            for (k in 0 until 16) {
                val t = (k+.5f)/16
                if (((1f-t)*depths[j] + t*depths[j+1] >= 0f) != front) continue
                val start = points[j] + axis * (k/16f)
                val end = points[j] + axis * ((k+1)/16f)
                val width = if (j == 1 && k > 11) 4f else 1.9f
                drawLine(ice, start, end, width*unit, StrokeCap.Round, alpha = opacity*(.42f+.5f*light))
                drawLine(Color.White, start, end, .62f*unit, StrokeCap.Round, alpha = opacity*light)
            }
        }
        if (belongs) {
            drawCircle(Brush.radialGradient(listOf(ice.copy(.42f), Color.Transparent), hub, radius*3.4f),
                radius*3.4f, hub, alpha = opacity)
            val glint = hub + Offset(-.36f,-.41f)*radius
            drawCircle(Brush.radialGradient(listOf(Color.White, ice, Color(0xff365081), Color(0xff071021), gold),
                glint, radius*1.55f), radius, hub, alpha = opacity)
        }
        ring(true)
    }
}
