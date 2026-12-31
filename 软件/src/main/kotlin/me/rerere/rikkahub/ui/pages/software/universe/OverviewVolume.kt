package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal const val SKY_YAW = -.34f
internal const val SKY_PITCH = 0f
internal val OVERVIEW_HOME = CameraPose(SKY_YAW, SKY_PITCH, 1f, 0f, 0f, 0f)

/**
 * Compose the opening view once at scene construction. Preserve the bearings and depth
 * of the cached neighbourhood. Resolve collisions in the opening lens, then unproject
 * into world space so orbit, hit testing, labels and the return flight share one origin.
 * Never push objects apart in screen space while the observer moves.
 */
internal fun arrangeOverview(
    width: Float, height: Float,
    x: FloatArray, y: FloatArray, z: FloatArray,
    extent: FloatArray, bias: FloatArray,
) {
    val n = x.size
    if (n == 0 || width <= 0f || height <= 0f) return
    val cy = cos(SKY_YAW)
    val sy = sin(SKY_YAW)
    // Give the catalogue real height without tilting the viewer's horizontal orbit axis.
    // This inclination belongs to the *layout*, not to the camera.
    val cp = cos(.56f)
    val sp = sin(.56f)
    val short = min(width, height)
    val halfW = (width / short * 1.06f).coerceAtMost(1.62f)
    val halfH = (height / short * .83f).coerceAtMost(1.78f)
    val packing = sqrt(halfW * halfH / (.305f * n)).coerceIn(.30f, 1f)
    val r = FloatArray(n)
    val magnification = FloatArray(n)
    for (i in x.indices) {
        val u = x[i] * cy + z[i] * sy
        val v = z[i] * cy - x[i] * sy
        val depth = ((v * cp + y[i] * sp) * .73f).coerceIn(-1.1f, 1.1f)
        val scale = 2.75f / (2.75f - depth - bias[i])
        extent[i] = (extent[i] * .66f + .025f) * packing
        r[i] = extent[i] * scale
        magnification[i] = scale
        x[i] = u * halfW * .92f
        y[i] = (y[i] * cp - v * sp) * halfH * 1.78f
        z[i] = depth
    }
    // Centre the current catalogue, including highly asymmetric persisted layouts.
    // Space into the actual viewport, not the tiny original span of the cached 2D graph.
    if (n > 1) {
        val left = x.minOrNull()!!; val right = x.maxOrNull()!!
        val top = y.minOrNull()!!; val bottom = y.maxOrNull()!!
        val midX = (left + right) * .5f
        val midY = (top + bottom) * .5f
        val spreadX = (right - left) * .5f
        val spreadY = (bottom - top) * .5f
        for (i in x.indices) {
            x[i] = if (spreadX < .08f) halfW * .66f * sin((i + .5f) * 2.399963f)
                else (x[i] - midX) * (halfW * .78f / spreadX).coerceAtMost(2.5f)
            y[i] = if (spreadY < .12f) {
                // A line or coincident centres has no meaningful vertical order.
                // Use stable order and leave the original depth untouched.
                halfH * .61f * cos((i + .5f) * 2.399963f)
            } else (y[i] - midY) * (halfH * .77f / spreadY)
        }
    } else { x[0] = 0f; y[0] = 0f }
    // Bound large catalogues. Their names and the queue remain available during exploration.
    repeat(if (n <= 48) 18 else 2) {
        for (i in x.indices) {
            for (j in (i + 1) until min(n, i + 49)) {
                var dx = x[i] - x[j]
                var dy = y[i] - y[j]
                if (dx == 0f && dy == 0f) {
                    dx = .01f * cos(j * 2.4f)
                    dy = .01f * sin(j * 2.4f)
                }
                val d = hypot(dx, dy)
                val gap = r[i] + r[j] + .145f * packing - d
                if (gap <= 0f) continue
                val shift = .49f * gap / d
                x[i] += dx * shift
                y[i] += dy * shift
                x[j] -= dx * shift
                y[j] -= dy * shift
            }
        }
        for (i in x.indices) {
            val horizontal = halfW - r[i] * .93f
            val vertical = halfH - r[i] * .92f
            x[i] = x[i].coerceIn(-horizontal, horizontal)
            y[i] = y[i].coerceIn(-vertical, vertical)
        }
    }
    for (i in x.indices) {
        val u = x[i] / magnification[i]
        val v = y[i] / magnification[i]
        val depth = z[i]
        // The opening lens has zero pitch. Undo only its yaw; no baked-in camera roll.
        x[i] = u * cy - depth * sy
        y[i] = v
        z[i] = u * sy + depth * cy
    }
}
