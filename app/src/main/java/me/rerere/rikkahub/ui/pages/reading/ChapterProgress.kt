package me.rerere.rikkahub.ui.pages.reading

/** Chapters have equal weight. A long chapter advances as its viewport moves. */
internal fun chapterProgress(index: Int, count: Int, offset: Int, range: Int): Float {
    if (count <= 0) return 0f
    val fraction = if (range <= 0) 1f else (offset.toFloat() / range).coerceIn(0f, 1f)
    return ((index + fraction) / count).coerceIn(0f, 1f)
}
