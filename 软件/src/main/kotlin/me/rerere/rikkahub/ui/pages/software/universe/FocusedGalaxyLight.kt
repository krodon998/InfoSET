package me.rerere.rikkahub.ui.pages.software.universe

import android.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Non-interactive starlight. Cache world coordinates, never a raster of the spiral. */
internal class FocusedGalaxyLight(
    private val economical: Boolean = false,
    galaxyId: String = "",
    tint: Int,
) {
    private val plane = GalaxyPlane(galaxyId)
    private val hues = lightBands(tint)
    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    // Sky and disc draw in succession. Reserve one disjoint slice per disc depth band.
    private val points = FloatArray(maxOf(SKY_COUNT * 2, bandStride * DUST_DEPTH_BANDS))
    private val usedByDepth = IntArray(DUST_DEPTH_BANDS)
    private val diffraction = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    // A celestial sphere has no touch targets and no planar seams at either pole.
    fun drawSky(scope: DrawScope, orientation: SkyBearing, zoomLevel: Float, seconds: Float = 0f) {
        val m = orientation.matrix
        val halfWidth = scope.size.width * .5f
        val halfHeight = scope.size.height * .5f
        val zoom = scope.size.minDimension * (.74f + zoomLevel.coerceIn(.58f, 2.4f) * .012f)
        val field = directions
        scope.drawIntoCanvas { canvas ->
            // Split only the brighter stars into phase groups. Each direction is
            // projected once. The entire field must not blink in unison.
            for (band in 0..(if (economical) 2 else 3)) {
                val groups = if (economical || band == 0) 1 else 7
                val start = if (band == 0) {
                    0
                } else if (band == 1) {
                    4_800
                } else if (band == 2) {
                    6_100
                } else {
                    6_400
                }
                val end = if (band == 0) {
                    4_800
                } else if (band == 1) {
                    6_100
                } else if (band == 2) {
                    6_400
                } else {
                    SKY_COUNT
                }
                val color = when (band) {
                    0 -> 0x528CABEA
                    1 -> 0xABB7CEFF.toInt()
                    2 -> 0xBBFFE3C1.toInt()
                    else -> 0x709EAFFF
                }
                skyPaint.strokeWidth = (if (band == 3) .71f else .66f + .36f * band) * scope.density
                for (phase in 0 until groups) {
                    var used = 0
                    for (i in start + phase until end step if (economical) 3 else groups) {
                        val x = field[3 * i]
                        val y = field[3 * i + 1]
                        val z = field[3 * i + 2]
                        val distance = -(x * m[6] + y * m[7] + z * m[8])
                        if (distance <= .1f) continue
                        val px = halfWidth + (x * m[0] + y * m[1] + z * m[2]) * zoom / distance
                        val py = halfHeight + (x * m[3] + y * m[4] + z * m[5]) * zoom / distance
                        if (px < 0f || px > scope.size.width || py < 0f || py > scope.size.height) continue
                        if (!economical && band == 2 && i % 4 == 0) {
                            val flash = skyFlash(seconds, i * .573f)
                            if (flash > .02f) {
                                val reach = (1.6f + 4.8f * flash) * scope.density
                                diffraction.color = 0xFFF0F7FF.toInt()
                                diffraction.alpha = (flash * 184).toInt()
                                diffraction.strokeWidth = .54f * scope.density
                                canvas.nativeCanvas.drawLine(px - reach, py, px + reach, py, diffraction)
                                canvas.nativeCanvas.drawLine(px, py - reach, px, py + reach, diffraction)
                                diffraction.color = 0xFF9AB8FF.toInt()
                                diffraction.alpha = (flash * 38).toInt()
                                canvas.nativeCanvas.drawCircle(px, py, reach * .82f, diffraction)
                            }
                        }
                        points[used++] = px
                        points[used++] = py
                    }
                    if (used == 0) continue
                    skyPaint.color = color
                    if (groups > 1) {
                        val pulse = starPulse(seconds, phase * 2.4f + band)
                        skyPaint.alpha = ((color ushr 24) * pulse).toInt()
                    }
                    canvas.nativeCanvas.drawPoints(points, 0, used, skyPaint)
                }
            }
        }
    }

    fun draw(scope: DrawScope, camera: UniverseCamera, extent: Float, seconds: Float = 0f, opticalShift: Offset = Offset.Zero) {
        val cy = cos(camera.yaw)
        val sy = sin(camera.yaw)
        val cp = cos(camera.pitch)
        val sp = sin(camera.pitch)
        val width = scope.size.width
        val height = scope.size.height
        val scale = scope.size.minDimension * .43f * camera.zoom
        val ox = camera.targetX
        val oy = camera.targetY
        val oz = camera.targetZ
        val stride = if (economical) 5 else 1
        scope.drawIntoCanvas { canvas ->
            for (band in 0 until discBandCount) {
                if (economical && band == 6) continue
                val xyz = discPopulation(band)
                // Rotate the luminous populations within the inclined galaxy, not the
                // projected bitmap. The cooler gas spans a wider, slower arc than the knots.
                val turn = if (economical) 0f else dustDrift(seconds, band)
                val c = cos(turn) * extent
                val s = sin(turn) * extent
                // Combine plane and drift once per population instead of per dust mote.
                val xu = plane.x(c, 0f, s)
                val xv = plane.x(0f, extent, 0f)
                val xw = plane.x(-s, 0f, c)
                val yu = plane.y(0f, s)
                val yv = plane.y(extent, 0f)
                val yw = plane.y(0f, c)
                val zu = plane.z(c, 0f, s)
                val zv = plane.z(0f, extent, 0f)
                val zw = plane.z(-s, 0f, c)
                usedByDepth.fill(0)
                for (i in xyz.indices step 3 * stride) {
                    val u = xyz[i]
                    val v = xyz[i + 1]
                    val w = xyz[i + 2]
                    val x = xu * u + xv * v + xw * w - ox
                    val y = yu * u + yv * v + yw * w - oy
                    val z = zu * u + zv * v + zw * w - oz
                    val rotatedZ = z * cy - x * sy
                    val depth = y * sp + rotatedZ * cp
                    val distance = 2.75f - depth
                    if (distance < .15f) continue
                    val perspective = scale * 2.75f / distance
                    val px = width * .5f + (x * cy + z * sy) * perspective
                    val py = height * .5f + (y * cp - rotatedZ * sp) * perspective
                    if (px + opticalShift.x !in 0f..width || py + opticalShift.y !in 0f..height) continue
                    val layer = dustDepthBand(depth)
                    val offset = layer * bandStride + usedByDepth[layer]
                    points[offset] = px
                    points[offset + 1] = py
                    usedByDepth[layer] += 2
                }
                skyPaint.color = hues[band]
                if (!economical && (band == 0 || band >= 4)) {
                    val light = .88f + .12f * sin(seconds * (.71f + band * .17f) + band * 2.1f)
                    skyPaint.alpha = (skyPaint.alpha * light).toInt()
                }
                skyPaint.strokeWidth = discWidth(band) * scope.density * camera.zoom.coerceIn(.62f, 1.65f)
                val alpha = skyPaint.alpha
                for (layer in usedByDepth.indices) {
                    if (usedByDepth[layer] == 0) continue
                    skyPaint.alpha = (alpha * dustOpacity(layer)).toInt()
                    canvas.nativeCanvas.drawPoints(points, layer * bandStride, usedByDepth[layer], skyPaint)
                }
            }
        }
    }

    companion object {
        private const val SKY_COUNT = 9_200

        internal fun skyFlash(seconds: Float, phase: Float): Float {
            val wave = sin(seconds * (1.26f + .44f * sin(phase)) + phase)
            val crest = ((wave - .76f) / .24f).coerceIn(0f, 1f)
            return crest * crest
        }

        internal fun dustDrift(seconds: Float, band: Int): Float = when (band) {
            0 -> seconds * .046f
            1 -> .087f * sin(seconds * .19f)
            2 -> 0f // The reference arms and all memory positions remain fixed.
            3 -> .024f * sin(seconds * .57f)
            4 -> .051f * sin(seconds * .46f)
            5 -> .034f * sin(seconds * .32f)
            else -> -.065f * sin(seconds * .52f)
        }
        private val directions = FloatArray(SKY_COUNT * 3).also { field ->
            val random = Random(109)
            repeat(SKY_COUNT) { i ->
                val angle = random.nextFloat() * PI.toFloat() * 2f
                // Two braided stellar streams on the same sphere. Retain the previous sky seed.
                val y = if (i < 6_400) {
                    random.nextFloat() * 2f - 1f
                } else {
                    val lane = if (i % 2 == 0) .09f else -.09f
                    val scatter = random.nextFloat() + random.nextFloat() + random.nextFloat() - 1.5f
                    .34f * sin(angle + .4f) + lane + .077f * sin(angle * 5f) + .28f * scatter
                }
                val radius = sqrt((1f - y * y).coerceAtLeast(0f))
                field[3 * i] = radius * cos(angle)
                field[3 * i + 1] = y
                field[3 * i + 2] = radius * sin(angle)
            }
        }

        // A warm spheroid, diffuse gas, paired arms, sparse amber giants and light knots.
        private val counts = intArrayOf(3300, 4600, 6200, 2200, 520, 1600, 1800)
        private val bandStride = counts.max() * 2

        // Colour the gas and arms with the parent galaxy. Keep the hottest stars warm.
        internal fun lightBands(tint: Int): IntArray {
            fun band(alpha: Int, white: Int): Int {
                fun channel(shift: Int): Int {
                    val value = (tint ushr shift) and 255
                    return (value + (255 - value) * white / 100) shl shift
                }
                return (alpha shl 24) or channel(16) or channel(8) or channel(0)
            }
            return intArrayOf(
                0x43FFF0CD,
                band(0x1D, 0),
                band(0x85, 8),
                band(0xAD, 59),
                0xD5FFE1A4.toInt(),
                band(0x83, 21),
                band(0x96, 52),
            )
        }
        private val widths = floatArrayOf(.91f, 2.9f, .81f, .95f, 1.26f, 1.3f, .73f)
        private val populations by lazy {
            val rng = Random(97)
            fun scatter() = rng.nextFloat() + rng.nextFloat() + rng.nextFloat() - 1.5f
            Array(counts.size) { band ->
                val positions = FloatArray(counts[band] * 3)
                repeat(counts[band]) { index ->
                    val core = band == 0
                    val broad = band == 1 || index % 8 == 0
                    val u = rng.nextFloat()
                    val arm = if (index % 2 == 0) 0f else PI.toFloat()
                    val t = if (band == 5) (index % 15 + scatter() * .36f) / 15f else u
                    val radius = if (core) {
                        .23f * u * u
                    } else {
                        exp(2.211681f * (t - 1f)) * (1f + scatter() * (if (broad) .33f else .104f))
                    }
                    val phase = if (band == 6) {
                        arm + t * 10.053096f - .32f + scatter() * .13f
                    } else if (core) {
                        6.2831855f * rng.nextFloat()
                    } else {
                        arm + t * 10.053096f + scatter() * (if (broad) .94f else .19f) +
                            .09f * sin(t * 27f + arm) + (if (band == 5) .22f else 0f)
                    }
                    val thickness = if (core) {
                        1.08f * radius
                    } else if (broad) {
                        .145f + .06f * radius
                    } else {
                        .041f + .019f * sin(phase * 3f)

                    }
                    positions[3 * index] = radius * cos(phase)
                    positions[3 * index + 1] = thickness * scatter() + .085f * radius * sin(phase * 2f + t)
                    positions[3 * index + 2] = radius * sin(phase)
                }
                positions
            }
        }
        // The total sky and miniature record read these exact same normalized XYZ
        // populations. Distance may decimate samples; no second generator or shape.
        internal val discBandCount get() = counts.size
        internal val discBands get() = 0 until discBandCount
        internal fun discPopulation(band: Int): FloatArray = populations[band]
        internal fun discWidth(band: Int): Float = widths[band]

        fun prepare() {
            populations.size
        }
    }
}
