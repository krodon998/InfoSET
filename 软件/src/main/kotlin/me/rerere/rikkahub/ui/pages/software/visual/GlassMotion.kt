package me.rerere.rikkahub.ui.pages.software.visual

import kotlin.math.abs

/** Damped displacement, bounded even when a gesture wanders far beyond the control. */
internal fun glassPull(delta: Float, extent: Float): Float {
    if (!delta.isFinite() || !extent.isFinite() || extent <= 0f) return 0f
    return delta / (abs(delta) + 2f * extent) * extent
}

/** Navigation should read as elastic deformation rather than the hit target following the finger. */
internal fun navigationGlassPull(delta: Float, extent: Float): Float =
    glassPull(delta, extent) * .48f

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

/**
 * A tap may be delivered entirely between two frames. Give the release spring a small impulse
 * instead of jumping the surface to an arbitrary depth. A cancelled scroll must never flash.
 */
internal fun glassReleaseVelocity(depth: Float, velocity: Float, cancelled: Boolean): Float {
    if (!depth.isFinite() || !velocity.isFinite()) return 0f
    val bounded = velocity.coerceIn(-18f, 18f)
    if (cancelled) return bounded.coerceAtMost(0f)
    if (depth >= .35f) return bounded
    return maxOf(bounded, 16f * (1f - depth / .35f).coerceIn(0f, 1f))
}

/** Opposed highlights follow displacement in physical space. Crossing a slot is continuous. */
internal fun glassDrift(leading: Float, trailing: Float, sign: Float = 1f): Float {
    if (!leading.isFinite() || !trailing.isFinite() || !sign.isFinite()) return 0f
    return ((leading - trailing) * sign).coerceIn(-1f, 1f)
}

/** Softly bind the lens to its track. This offset is visual only and never used to select. */
internal fun lensOverhang(center: Float, radius: Float, length: Float, stretch: Float): Float {
    if (!center.isFinite() || !radius.isFinite() || !length.isFinite() || !stretch.isFinite()) return 0f
    if (radius <= 0f || length <= 0f) return 0f
    val expansion = stretch.coerceAtLeast(0f)
    val half = (radius + expansion).coerceAtMost(length * .5f)
    return center.coerceIn(half, length - half) - center
}

/** A fling may reveal buttons, but never fires a command. Keep an intentional
 * travel threshold even for a fast brush across the edge of a scrolling list. */
internal fun exposeActions(distance: Float, width: Float, speed: Float): Boolean {
    if (!distance.isFinite() || !width.isFinite() || width <= 0f) return false
    val f = (distance / width).coerceIn(0f, 1f)
    val impulse = if (speed.isFinite()) (speed * .068f / width).coerceIn(-.26f, .2f) else 0f
    return f + impulse > .36f
}
