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
