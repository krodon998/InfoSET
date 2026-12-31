package me.rerere.rikkahub.ui.pages.software

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.*

/** Offline density field, integrated accretion disk, and a shaded hemisphere. */
@Immutable
internal data class ObservatoryAtlas(
    val dust: ImageBitmap,
    val lens: ImageBitmap,
    val moon: ImageBitmap,
)

internal fun DrawScope.skyMap(
    image: ImageBitmap?,
    c: Offset,
    width: Float,
    height: Float = width,
    alpha: Float = 1f,
) {
    if (image == null || width < 1f || height < 1f || alpha <= .001f) return
    drawImage(
        image,
        dstOffset = IntOffset((c.x - width * .5f).roundToInt(), (c.y - height * .5f).roundToInt()),
        dstSize = IntSize(width.roundToInt(), height.roundToInt()),
        alpha = alpha.coerceIn(0f, 1f),
    )
}

/** World coordinates in units of the lens radius. Positive Z is toward the eye. */
internal data class OrreryPoint(val x: Float, val y: Float, val z: Float) {
    fun pitch(a: Float) = OrreryPoint(x, y * cos(a) - z * sin(a), y * sin(a) + z * cos(a))

    fun yaw(a: Float) = OrreryPoint(x * cos(a) + z * sin(a), y, z * cos(a) - x * sin(a))

    fun roll(a: Float) = OrreryPoint(x * cos(a) - y * sin(a), x * sin(a) + y * cos(a), z)

    operator fun plus(b: OrreryPoint) = OrreryPoint(x + b.x, y + b.y, z + b.z)

    operator fun minus(b: OrreryPoint) = OrreryPoint(x - b.x, y - b.y, z - b.z)

    fun cross(b: OrreryPoint) = OrreryPoint(y * b.z - z * b.y, z * b.x - x * b.z, x * b.y - y * b.x)

    fun dot(b: OrreryPoint) = x * b.x + y * b.y + z * b.z

    fun unit(): OrreryPoint {
        val l = sqrt(dot(this)).coerceAtLeast(.0001f)
        return OrreryPoint(x / l, y / l, z / l)
    }

    fun scale() = 4.6f / (4.6f - z).coerceAtLeast(.7f)

    fun project(c: Offset, r: Float) = c + Offset(x, y) * (r * scale())
}

/** One component of an antipodal orbit, in lens radii and display time. */
internal fun binaryPosition(seconds: Float, reveal: Float): OrreryPoint {
    val phase = seconds * .43f + .72f * reveal
    return OrreryPoint(.43f * cos(phase), .43f * sin(phase), 0f).pitch(1.28f).roll(-.54f)
}
