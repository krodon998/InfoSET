package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.entity.ReadingItemEntity

data class ReadingSection(val id: String, val title: String?, val text: String, val index: Int)

data class ReadingSearchHit(
    val item: ReadingItemEntity,
    val sectionId: String?,
    val excerpt: String?,
    val seriesTitle: String? = null,
    val anchorOffset: Int? = null,
)

internal fun ReadingItemEntity.matchReadingMetadata(needle: String, seriesTitle: String?): ReadingSearchHit? {
    if (needle.isBlank()) return null
    val bookTitle = seriesTitle.takeUnless { seriesId.isNullOrBlank() }
    if (title.contains(needle, true) || bookTitle?.contains(needle, true) == true ||
        author?.contains(needle, true) == true || sourcePath.contains(needle, true)
    ) return ReadingSearchHit(this, null, null, bookTitle)
    return null
}

/** Offsets refer to the original UTF-16 string, including when a case conversion changes length. */
internal fun ReadingSection.matchReadingText(
    item: ReadingItemEntity,
    needle: String,
    seriesTitle: String?,
): ReadingSearchHit? {
    if (needle.isBlank()) return null
    val at = text.indexOf(needle, ignoreCase = true)
    if (at < 0) {
        if (title?.contains(needle, true) != true) return null
        return ReadingSearchHit(item, id, title, seriesTitle, 0)
    }
    var start = (at - 48).coerceAtLeast(0)
    var end = (at + needle.length + 80).coerceAtMost(text.length)
    if (start > 0 && text[start].isLowSurrogate()) start--
    if (end < text.length && text[end].isLowSurrogate()) end++
    return ReadingSearchHit(item, id, text.substring(start, end), seriesTitle, at)
}
