package me.rerere.rikkahub.ui.pages.reading

/**
 * One source section may span many screens. Offsets are UTF-16 indices into the unmodified section.
 */
internal data class ReaderLeaf(val section: Int, val start: Int, val end: Int)

internal data class ReaderRange(val section: Int, val start: Int, val end: Int) {
    fun covers(index: Int, char: Int) = index == section && char in start until end
}

internal fun List<ReaderLeaf>.locate(section: Int, offset: Int): Int {
    if (isEmpty()) return 0
    val first = indexOfFirst { it.section == section }
    if (first < 0) return 0
    val after = indexOfFirst {
        it.section > section || (it.section == section && it.start > offset)
    }
    return if (after < 0) lastIndex else (after - 1).coerceAtLeast(first)
}

internal fun ReaderLeaf.boundary(text: String, head: Int, tail: Int): ReaderRange? {
    if (end <= start || end > text.length) return null
    var left = minOf(head, tail).coerceIn(start, end - 1)
    var right = maxOf(head, tail).coerceIn(start, end - 1) + 1
    if (left > start && text[left].isLowSurrogate()) left--
    if (right < end && text[right - 1].isHighSurrogate()) right++
    return ReaderRange(section, left, right)
}

internal fun ReaderLeaf.sentence(text: String, offset: Int): ReaderRange? {
    if (end <= start || end > text.length) return null
    val endMarks = "。！？…!?\n\r"
    val at = offset.coerceIn(start, end - 1)
    var first = at
    var last = at + 1
    while (first > start && text[first - 1] !in endMarks) first--
    if (text[at] !in endMarks) {
        while (last < end && text[last] !in endMarks) last++
        if (last < end && text[last] !in "\r\n") last++
    }
    while (first < last && text[first].isWhitespace()) first++
    while (first < last && text[last - 1].isWhitespace()) last--
    return if (last > first) ReaderRange(section, first, last) else null
}

/** Exactly one leaf advances the progress cursor. Preloaded neighbours cannot publish a mark. */
internal fun ReaderLeaf.fraction(pageCount: Int, length: Int, finalLeaf: Boolean): Float =
    when {
        pageCount <= 0 -> 0f
        finalLeaf -> 1f
        else -> ((section + start.toFloat() / length.coerceAtLeast(1)) / pageCount).coerceIn(0f, 1f)
    }
