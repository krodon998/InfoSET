package me.rerere.rikkahub.ui.pages.software.universe

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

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
    private val points = FloatArray(FocusedGalaxyLight.discBands.maxOf { FocusedGalaxyLight.discPopulation(it).size / 3 } * 2)
    private val obscuration = mist(palette.base)
    private val paletteNucleus = palette.ink.toArgb()
    private val core = mist(if (night) Color(0xFFFFE4B3) else Color(0xFF765282))
    private val bodies = Array(scene.galaxyIds.size) { i ->
        val identity = galaxyColor(scene.galaxyColorBuckets[i].toInt(), palette)
        // Brightness and occlusion may vary with depth; not the color family or
        // the geometry. Miniature and focused disc use this same light palette.
        val tint = catalogueBodyTint(identity, night)
        Body(GalaxyPlane(scene.galaxyIds[i]), mist(tint),
            FocusedGalaxyLight.lightBands(tint.toArgb()))
    }

    private class Body(val normal: GalaxyPlane, val haze: Paint, val bands: IntArray)

    fun draw(scope: DrawScope, view: UniverseCamera, p: ProjectionBuffer, order: IntArray, seconds: Float) {
        val cy = cos(view.yaw)
        val sy = sin(view.yaw)
        val cp = cos(view.pitch)
        val sp = sin(view.pitch)
        val cx = scope.size.width * .5f
        val cyScreen = scope.size.height * .5f
        val focal = scope.size.minDimension * .43f * view.zoom
        val stride = catalogueDiscStride(cheap, order.size)
        scope.drawIntoCanvas { canvas ->
            val target = canvas.nativeCanvas
            for (i in order) {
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
                // The disc plane determines the occlusion footprint; individual
                // populations rotate within this same plane just as in the focused disc.
                val ax = plane.x(1f, 0f, 0f)
                val ay = plane.y(0f, 0f)
                val az = plane.z(1f, 0f, 0f)
                val bx = plane.x(0f, 0f, 1f)
                val by = plane.y(0f, 1f)
                val bz = plane.z(0f, 0f, 1f)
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
                val dot = (radius / 96f).coerceIn(.58f, 1.85f * scope.density)
                if (populated) {
                    val clock = if (cheap || dormant) 0f else seconds
                    for (band in 0 until FocusedGalaxyLight.discBandCount) {
                        if (cheap && band == 6) continue
                        val stars = FocusedGalaxyLight.discPopulation(band)
                        val spin = FocusedGalaxyLight.dustDrift(clock, band)
                        val c = cos(spin)
                        val s = sin(spin)
                        var used = 0
                        var j = 0
                        while (j < stars.size) {
                            // Identical normalized local X/Y/Z to FocusedGalaxyLight.draw.
                            // The perspective includes this remote body's own centre/depth.
                            val f = c * stars[j] - s * stars[j + 2]
                            val g = stars[j + 1]
                            val k = s * stars[j] + c * stars[j + 2]
                            j += stride * 3
                            if (catalogueProjectPoint(
                                    localX = u * f + v * k + h * g,
                                    localY = uy * f + vy * k + hy * g,
                                    localZ = uz * f + vz * k + hz * g,
                                    centerX = cx, centerY = cyScreen, bodyX = x, bodyY = y,
                                    radius = radius, perspective = perspective, out = points, offset = used,
                                )) used += 2
                        }
                        paint.color = body.bands[band]
                        paint.alpha = ((body.bands[band] ushr 24) * light * (if (cheap) 1.48f else 1f)).toInt().coerceAtMost(255)
                        paint.strokeWidth = max(.73f, dot * FocusedGalaxyLight.discWidth(band))
                        target.drawPoints(points, 0, used, paint)
                    }
                }
                // A nucleus is still locatable for a genuinely empty folder.
                val eye = max(scope.density * .96f, radius * .018f)
                target.save()
                target.translate(x, y)
                target.bloom(core, eye * 7f, eye * 6f, light)
                target.restore()
                paint.color = paletteNucleus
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

}

/** Same world points with bounded distance sampling: ~3.4k per body, ~0.7k on low GPU. */
internal fun catalogueDiscStride(cheap: Boolean, galaxyCount: Int): Int =
    if (cheap) 30 else if (galaxyCount > 18) 18 else 6

/** The same perspective as UniverseProjection, relative to a previously projected body centre. */
internal fun catalogueProjectPoint(
    localX: Float, localY: Float, localZ: Float,
    centerX: Float, centerY: Float, bodyX: Float, bodyY: Float,
    radius: Float, perspective: Float, out: FloatArray, offset: Int,
): Boolean {
    val d = 1f - perspective * localZ
    if (d <= .08f) return false
    out[offset] = centerX + (bodyX - centerX + radius * localX) / d
    out[offset + 1] = centerY + (bodyY - centerY + radius * localY) / d
    return true
}
