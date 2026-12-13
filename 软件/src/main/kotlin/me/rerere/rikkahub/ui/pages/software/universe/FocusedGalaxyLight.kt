package me.rerere.rikkahub.ui.pages.software.universe

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Diffuse emissive layer for the disk. Only the light lying on the midplane
 * is cached. The surrounding dust and the selectable memories stay in 3D.
 */
internal class FocusedGalaxyLight {
    private val projection = ProjectionScratch()
    private val corners = FloatArray(8)
    private val matrix = Matrix()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val points = FloatArray(SKY_COUNT * 2)

    // A celestial sphere has no touch targets and no planar seams at either pole.
    fun drawSky(scope: DrawScope, camera: UniverseCamera) {
        val cy = cos(camera.yaw)
        val sy = sin(camera.yaw)
        val cp = cos(camera.pitch)
        val sp = sin(camera.pitch)
        val halfWidth = scope.size.width * .5f
        val halfHeight = scope.size.height * .5f
        val zoom = scope.size.minDimension * (.66f + camera.zoom * .10f)
        val field = directions
        scope.drawIntoCanvas { canvas ->
            for (band in 0..2) {
                var used = 0
                val start = when (band) {
                    0 -> 0
                    1 -> 4_800
                    else -> 6_100
                }
                val end = when (band) {
                    0 -> 4_800
                    1 -> 6_100
                    else -> SKY_COUNT
                }
                for (i in start until end) {
                    val x = field[3 * i]
                    val y = field[3 * i + 1]
                    val z = field[3 * i + 2]
                    val depth = z * cy - x * sy
                    val distance = -(y * sp + depth * cp)
                    if (distance <= .1f) continue
                    val px = halfWidth + (x * cy + z * sy) * zoom / distance
                    val py = halfHeight + (y * cp - depth * sp) * zoom / distance
                    if (px < 0f || px > scope.size.width || py < 0f || py > scope.size.height) continue
                    points[used++] = px
                    points[used++] = py
                }
                skyPaint.color = when (band) {
                    0 -> 0x4689A7E8
                    1 -> 0x70B7CEFF
                    else -> 0xA0FFE3C1.toInt()
                }
                skyPaint.strokeWidth = (.48f + .25f * band) * scope.density
                if (used > 0) canvas.nativeCanvas.drawPoints(points, 0, used, skyPaint)
            }
        }
    }

    fun draw(scope: DrawScope, camera: UniverseCamera, extent: Float) {
        val tilt = abs(sin(camera.pitch))
        if (tilt < .008f) return
        val half = extent * MARGIN
        for (i in 0..3) {
            UniverseProjection.projectPoint(
                (if (i == 0 || i == 3) -half else half) - camera.targetX,
                -camera.targetY,
                (if (i < 2) -half else half) - camera.targetZ,
                scope.size.width, scope.size.height,
                camera.yaw, camera.pitch, camera.zoom, projection,
            )
            if (projection.depthScale <= 0f) return
            corners[2 * i] = projection.x
            corners[2 * i + 1] = projection.y
        }
        if (!matrix.setPolyToPoly(SOURCE, 0, corners, 0, 4)) return
        paint.alpha = (255f * (tilt / .10f).coerceAtMost(1f)).toInt()
        scope.drawIntoCanvas { canvas -> canvas.nativeCanvas.drawBitmap(texture, matrix, paint) }
    }

    companion object {
        private const val SKY_COUNT = 6_400
        private const val SIDE = 768f
        private const val MARGIN = 1.22f
        private val SOURCE = floatArrayOf(0f, 0f, SIDE, 0f, SIDE, SIDE, 0f, SIDE)
        private val directions = FloatArray(SKY_COUNT * 3).also { field ->
            val random = Random(109)
            repeat(SKY_COUNT) { i ->
                val angle = random.nextFloat() * PI.toFloat() * 2f
                val y = random.nextFloat() * 2f - 1f
                val radius = sqrt(1f - y * y)
                field[3 * i] = radius * cos(angle)
                field[3 * i + 1] = y
                field[3 * i + 2] = radius * sin(angle)
            }
        }
        private val texture by lazy { buildTexture() }

        fun prepare() = texture.prepareToDraw()

        private fun buildTexture(): Bitmap {
            val bitmap = Bitmap.createBitmap(SIDE.toInt(), SIDE.toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val random = Random(97)
            val ink = Paint(Paint.ANTI_ALIAS_FLAG)
            val half = SIDE / 2f
            canvas.translate(half, half)

            fun glow(x: Float, y: Float, radius: Float, color: Int) {
                ink.shader = RadialGradient(x, y, radius, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
                canvas.drawCircle(x, y, radius, ink)
            }

            glow(0f, 0f, 212f, 0x235168DA)
            glow(0f, 0f, 95f, 0x455875FE)
            repeat(15_200) { i ->
                val u = random.nextFloat()
                val wide = i % 6 == 0
                val scatter = if (wide) .42f else .13f
                val angle = u * 10.053096f + (i and 1) * PI.toFloat() +
                    (random.nextFloat() + random.nextFloat() - 1f) * scatter * 2.5f
                val radial = exp(2.211681f * (u - 1f)) *
                    (1f + (random.nextFloat() + random.nextFloat() - 1f) * scatter)
                val x = half / MARGIN * radial * cos(angle)
                val y = half / MARGIN * radial * sin(angle)
                if (i < 1_200) {
                    glow(x, y, 6f + random.nextFloat() * 22f, if (wide) 0x0EAA73F3 else 0x0C72A6FA)
                } else {
                    ink.shader = null
                    ink.color = when {
                        i % 19 == 0 -> 0xBAFFDEAC.toInt()
                        i % 5 == 0 -> 0x9075BBFF.toInt()
                        i % 3 == 0 -> 0x85B09AFF.toInt()
                        else -> 0x6CD4EAFF
                    }
                    canvas.drawCircle(x, y, .20f + random.nextFloat() * .68f, ink)
                }
            }
            ink.color = -1
            glow(0f, 0f, 66f, 0x78C3BCFF)
            glow(0f, 0f, 29f, 0xEBFFEAD3.toInt())
            glow(0f, 0f, 11f, 0xFFFFFAF2.toInt())
            return bitmap
        }
    }
}
