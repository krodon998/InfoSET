package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.abs

/** Sideways reading faces share the same scene. A drag can reverse without committing the next face. */
internal object RecordTurnPolicy {
    fun claim(lyrics: Boolean, dx: Float, dy: Float): Boolean =
        abs(dx) > abs(dy) && (dx > 0f) == lyrics

    fun progress(lyrics: Boolean, dx: Float, widthPx: Float): Float =
        ((if (lyrics) 1f else 0f) - dx / (widthPx.coerceAtLeast(1f) * .65f)).coerceIn(0f, 1f)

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
