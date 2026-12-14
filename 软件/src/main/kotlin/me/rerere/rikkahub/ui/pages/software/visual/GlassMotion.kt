package me.rerere.rikkahub.ui.pages.software.visual

import kotlin.math.abs

/** Damped displacement, bounded even when a gesture wanders far beyond the control. */
internal fun glassPull(delta: Float, extent: Float): Float {
    if (!delta.isFinite() || !extent.isFinite() || extent <= 0f) return 0f
    return delta / (abs(delta) + 2f * extent) * extent
}

/** Lens coordinates are continuous. Navigation only uses the nearest stop on release. */
internal fun axisLensIndex(position: Float, width: Float, count: Int, rtl: Boolean): Float {
    if (!position.isFinite() || width <= 0f || count < 2) return 0f
    val fraction = (position / width).coerceIn(0f, 1f)
    return ((if (rtl) 1f - fraction else fraction) * count - .5f).coerceIn(0f, count - 1f)
}

/** Only live points inside the floating capsule's bounds can select a tab. */
internal fun dockPreview(x: Float, y: Float, width: Float, height: Float, count: Int, rtl: Boolean): Float {
    if (count <= 0 || !width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f ||
        !x.isFinite() || !y.isFinite() || x !in 0f..width || y !in 0f..height) {
        return Float.NaN
    }
    return axisLensIndex(x, width, count, rtl)
}

internal fun switchDestination(fraction: Float, velocityDp: Float, current: Boolean): Boolean = when {
    abs(velocityDp) > 220f -> velocityDp > 0f
    fraction > .5f -> true
    fraction < .5f -> false
    else -> current
}

/** Cross-track displacement is elastic, bounded and independent of which slot is hit. */
internal fun crossPull(delta: Float, breadth: Float): Float {
    if (!delta.isFinite() || !breadth.isFinite() || breadth <= 0f) return 0f
    return delta / (abs(delta) + breadth * .28f)
}
