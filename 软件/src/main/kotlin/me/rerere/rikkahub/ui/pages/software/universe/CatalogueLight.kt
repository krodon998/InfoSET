package me.rerere.rikkahub.ui.pages.software.universe

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Optical populations have no atom ids. Each galaxy is composited in depth order, including
 * its own stellar knots, so distant lights cannot be painted over a foreground dust lane.
 * The material is cached in local XYZ, never as a screen sprite.
 */
internal class CatalogueLight(
    private val scene: Scene,
    palette: UniverseRenderPalette,
    private val night: Boolean,
    private val cheap: Boolean,
) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val points = FloatArray(2 * SAMPLES)
    private val emulsion = if (cheap) null else spectralEmulsion(night)
    private val emptyRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val aperture = android.graphics.RectF()
    private val obscuration = mist(palette.base)
    private val core = mist(if (night) Color(0xFFFFE4B3) else Color(0xFF765282))
    private val bodies = Array(scene.galaxyIds.size) { i ->
        val id = scene.galaxyIds[i]
        val rng = Random(id.hashCode() xor 0x3C77A1)
        val source = galaxyColor(scene.galaxyColorBuckets[i].toInt(), palette)
        val temperature = when (scene.galaxyMorphology[i]) {
            GalaxyMorphologyCode.RING -> Color(0xFF58D2D1)
            GalaxyMorphologyCode.ELLIPTICAL -> Color(0xFFE6AB85)
            GalaxyMorphologyCode.DWARF -> Color(0xFFA29BC9)
            else -> spectrum[rng.nextInt(spectrum.size)]
        }
        val hue = lerp(source, temperature, if (scene.galaxyColorBuckets[i].toInt() == 0) .61f else .26f)
        val tint = if (night) hue else lerp(hue, palette.ink, .44f)
        val amber = if (night) Color(0xFFFFD79E) else Color(0xFF9B5937)
        Body(
            GalaxyPlane(id), population(scene.galaxyMorphology[i], rng.nextInt(3)),
            6.283185f * rng.nextFloat(), mist(tint),
            intArrayOf(tint.toArgb(), palette.base.toArgb(), tint.toArgb(),
                lerp(tint, palette.ink, .47f).toArgb(), amber.toArgb(), palette.ink.toArgb()),
        )
    }

    private class Body(
        val normal: GalaxyPlane, val samples: FloatArray, val phase: Float,
        val haze: Paint, val bands: IntArray,
    )

    fun draw(scope: DrawScope, view: UniverseCamera, p: ProjectionBuffer, order: IntArray, seconds: Float) {
        val cy = cos(view.yaw)
        val sy = sin(view.yaw)
        val cp = cos(view.pitch)
        val sp = sin(view.pitch)
        val cx = scope.size.width * .5f
        val cyScreen = scope.size.height * .5f
        val focal = scope.size.minDimension * .43f * view.zoom
        val stride = if (cheap) 5 else if (order.size > 18) 3 else 1
        scope.drawIntoCanvas { canvas ->
            val target = canvas.nativeCanvas
            for (sorted in order.indices) {
                val i = order[sorted]
                if (p.galaxyVisible[i].toInt() == 0) continue
                val body = bodies[i]
                val plane = body.normal
                val x = p.galaxyX[i]
                val y = p.galaxyY[i]
                val depth = p.galaxyDepth[i]
                val scale = p.galaxyDepthScale[i]
                val extent = scene.galaxyExtent[i]
                val radius = extent * scale * focal
                if (radius < .5f || !radius.isFinite()) continue
                val populated = scene.galaxyMemberCounts[i] > 0
                val dormant = scene.galaxyFlags[i] and GalaxySceneFlags.DORMANT != 0
                val light = (.74f + depth * .42f).coerceIn(.38f, 1f) *
                    (if (dormant) .72f else 1f) * (if (populated) 1f else .47f)
                val spin = body.phase + (if (cheap || dormant) 0f else seconds * .016f)
                val c = cos(spin)
                val s = sin(spin)
                // Project all three axes. Include variation in apparent scale across the
                // plane itself, especially for inclined galaxies away from screen centre.
                val ax = plane.x(c, 0f, s)
                val ay = plane.y(0f, s)
                val az = plane.z(c, 0f, s)
                val bx = plane.x(-s, 0f, c)
                val by = plane.y(0f, c)
                val bz = plane.z(-s, 0f, c)
                val nx = plane.x(0f, 1f, 0f)
                val ny = plane.y(1f, 0f)
                val nz = plane.z(0f, 1f, 0f)
                val u = ax * cy + az * sy
                val v = bx * cy + bz * sy
                val h = nx * cy + nz * sy
                val a = az * cy - ax * sy
                val b = bz * cy - bx * sy
                val n = nz * cy - nx * sy
                val uy = ay * cp - a * sp
                val vy = by * cp - b * sp
                val hy = ny * cp - n * sp
                val uz = ay * sp + a * cp
                val vz = by * sp + b * cp
                val hz = ny * sp + n * cp
                val perspective = extent * scale / 2.75f
                val ma = radius * u + (x - cx) * perspective * uz
                val mb = radius * v + (x - cx) * perspective * vz
                val na = radius * uy + (y - cyScreen) * perspective * uz
                val nb = radius * vy + (y - cyScreen) * perspective * vz
                val mx = ma * ma + mb * mb
                val my = na * na + nb * nb
                val shear = ma * na + mb * nb
                val split = sqrt((mx - my) * (mx - my) + 4f * shear * shear)
                val angle = atan2(2f * shear, mx - my) * (90f / PI.toFloat())
                val major = sqrt(.5f * (mx + my + split)).coerceAtLeast(.5f)
                val minor = sqrt(max(0f, .5f * (mx + my - split))).coerceAtLeast(major * .16f)
                target.save()
                target.translate(x, y)
                target.rotate(angle)
                target.bloom(obscuration, major * 1.19f, minor * 1.32f, .97f)
                target.bloom(body.haze, major * 1.35f, minor * 1.46f, light * .67f)
                target.bloom(core, major * .47f, min(major, minor * 1.7f) * .44f, light * .88f)
                target.restore()
                if (populated && sorted >= order.size-9 && radius >= 16f*scope.density) {
                    emulsion?.expose(target,cx,cyScreen,focal,x,y,scale,extent,
                        u,uy,uz,v,vy,vz,h,hy,hz,body.bands[0],scene.galaxyMorphology[i],body.phase,light)
                } else if (!populated) {
                    // Two fine registration arcs: unexposed regions of the atlas are
                    // located, not populated with invented stars or imitation folders.
                    target.save()
                    target.translate(x,y)
                    target.rotate(angle)
                    val a = major*.78f
                    val b = minor*.78f
                    aperture.set(-a,-b,a,b)
                    emptyRim.color = body.bands[0]
                    emptyRim.alpha = (light*178f).toInt()
                    emptyRim.strokeWidth = scope.density*.67f
                    target.drawArc(aperture,197f,128f,false,emptyRim)
                    emptyRim.alpha = (light*93f).toInt()
                    target.drawArc(aperture,19f,112f,false,emptyRim)
                    target.restore()
                }
                val dot = (radius / 96f).coerceIn(.58f, 1.85f * scope.density)
                val stars = body.samples
                if (populated) {
                    for (band in widths.indices) {
                        var used = 0
                        var j = 3 * starts[band]
                        val last = 3 * starts[band + 1]
                        while (j < last) {
                            val f = stars[j]
                            val g = stars[j + 1]
                            val k = stars[j + 2]
                            j += stride * 3
                            val d = 1f - perspective * (uz * f + vz * g + hz * k)
                            if (d <= .08f) continue
                            points[used++] = cx + (x - cx + radius * (u * f + v * g + h * k)) / d
                            points[used++] = cyScreen + (y - cyScreen + radius * (uy * f + vy * g + hy * k)) / d
                        }
                        paint.color = body.bands[band]
                        paint.alpha = (opacity[band] * light * (if (cheap) 1.48f else 1f)).toInt().coerceAtMost(255)
                        paint.strokeWidth = max(.73f, dot * widths[band])
                        target.drawPoints(points, 0, used, paint)
                    }
                }
                // A nucleus is still locatable for a genuinely empty folder.
                val eye = max(scope.density * .96f, radius * .018f)
                target.save()
                target.translate(x, y)
                target.bloom(core, eye * 7f, eye * 6f, light)
                target.restore()
                paint.color = body.bands.last()
                paint.alpha = (235 * light).toInt()
                if (!populated) {
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = scope.density
                }
                target.drawCircle(x, y, if (populated) eye else eye * 2.4f, paint)
                paint.style = Paint.Style.FILL
            }
        }
    }

    private fun Canvas.bloom(brush: Paint, w: Float, h: Float, power: Float) {
        save()
        scale(w, h)
        brush.alpha = (255 * power).toInt()
        drawCircle(0f, 0f, 1f, brush)
        restore()
    }

    private fun mist(color: Color) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f,
            intArrayOf(color.toArgb(), color.copy(alpha = .63f).toArgb(),
                color.copy(alpha = .18f).toArgb(), color.copy(alpha = 0f).toArgb()),
            floatArrayOf(0f, .19f, .53f, 1f), Shader.TileMode.CLAMP)
    }

    companion object {
        private val spectrum = arrayOf(Color(0xFFFFB696), Color(0xFFA5D2FF), Color(0xFFA39CEC),
            Color(0xFF82C9DA), Color(0xFFD498BC), Color(0xFFDBCAAB))
        private const val SAMPLES = 3550
        private val widths = floatArrayOf(3.8f, 2.2f, 1.22f, 1.04f, 1.42f, 1.78f)
        private val opacity = intArrayOf(29, 65, 124, 169, 203, 228)
        private val starts = intArrayOf(0, 1024, 1550, 2940, 3410, 3510, SAMPLES)
        private val shapes = Array(15) { slot ->
            lazy { bake((slot / 3).toByte(), slot % 3) }
        }
        private fun population(form: Byte, seed: Int) = shapes[form.toInt() * 3 + seed].value

        private fun bake(form: Byte, seed: Int): FloatArray {
            val rng = Random(0x5AA13 + seed * 73 + form)
            fun spread() = rng.nextFloat() + rng.nextFloat() + rng.nextFloat() - 1.5f
            val data = FloatArray(SAMPLES * 3)
            val arms = if (seed == 1) 3 else 2
            for (i in 0 until SAMPLES) {
                val diffuse = i < starts[1]
                val dust = i in starts[1] until starts[2]
                val r = rng.nextFloat()
                val t = if (i >= starts[4]) (rng.nextInt(15) + spread() * .34f) / 15f else r
                val arm = 6.283185f * rng.nextInt(arms) / arms
                val jitter = spread()
                val lane = if (dust) -.31f else .04f
                val angle = arm + t * (7.1f + seed * 1.36f) + lane + jitter * (if (diffuse) .92f else .19f)
                val length = exp(2.14f * (t - 1f)) * (1f + spread() * .12f)
                val h = spread()
                val at = i * 3
                when (form) {
                    GalaxyMorphologyCode.RING -> {
                        val a = rng.nextFloat() * 6.283185f
                        val rad = if (r < .22f) .35f * r else .73f + .067f * sin(a * 3f) +
                            jitter * (if (diffuse) .36f else .114f) + lane * .28f
                        data[at] = cos(a) * rad
                        data[at + 1] = sin(a) * rad
                        data[at + 2] = h * .054f
                    }
                    GalaxyMorphologyCode.ELLIPTICAL, GalaxyMorphologyCode.DWARF -> {
                        val a = rng.nextFloat() * 6.283185f
                        val rad = r * r * (if (diffuse) 1.10f else .86f)
                        data[at] = cos(a) * rad
                        data[at + 1] = sin(a) * rad * .76f
                        data[at + 2] = h * rad * .67f
                    }
                    GalaxyMorphologyCode.IRREGULAR -> {
                        val a = arm + .65f * jitter
                        data[at] = cos(a) * length + h * .35f
                        data[at + 1] = sin(a) * length + sin(r * 4f) * .37f
                        data[at + 2] = spread() * .22f
                    }
                    else -> {
                        data[at] = cos(angle) * length
                        data[at + 1] = sin(angle) * length
                        data[at + 2] = h * (if (diffuse) .125f else .04f) + .041f * length * sin(angle * 2f)
                    }
                }
            }
            return data
        }
    }
}
