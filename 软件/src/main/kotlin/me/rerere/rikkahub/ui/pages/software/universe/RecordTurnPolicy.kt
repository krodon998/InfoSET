package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.abs

/** Sideways reading faces share the same scene. A drag can reverse without committing the next face. */
internal object RecordTurnPolicy {
    fun claim(lyrics: Boolean, dx: Float, dy: Float): Boolean =
        abs(dx) > abs(dy) && (dx > 0f) == lyrics

    fun progress(lyrics: Boolean, dx: Float, widthPx: Float): Float =
        progressFrom(if (lyrics) 1f else 0f, dx, widthPx)

    fun progressFrom(origin: Float, dx: Float, widthPx: Float): Float =
        (origin - dx / (widthPx.coerceAtLeast(1f) * .65f)).coerceIn(0f, 1f)

    // Beyond slop a short flick projects 84 ms ahead. A twitch never flips a whole page.
    fun release(progress: Float, pagesPerSecond: Float): Boolean {
        val momentum = if (pagesPerSecond.isFinite()) pagesPerSecond.coerceIn(-3f, 3f) else 0f
        return finish(progress + momentum * .084f)
    }

    fun finish(progress: Float): Boolean = progress >= .5f
}

/** Screen-space translation, with the original lens scale and camera pose unchanged. */
internal object RecordViewportPolicy {
    fun verticalShift(heightPx: Int, topInsetPx: Int, detailFooterPx: Int): Float {
        if (heightPx <= 0 || detailFooterPx <= 0) return 0f
        val top = topInsetPx.coerceIn(0, heightPx)
        val bottom = detailFooterPx.coerceIn(0, heightPx)
        // Before the layout is usable (for example a momentary resize), retain the ordinary origin.
        if (top >= heightPx - bottom) return 0f
        return (top - bottom) * .5f
    }
}
