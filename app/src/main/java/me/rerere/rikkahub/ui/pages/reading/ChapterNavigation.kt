package me.rerere.rikkahub.ui.pages.reading

import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import me.rerere.rikkahub.data.db.entity.ReadingSeriesEntity

/** The visible cover may now refer to the chapter just read, not the one originally opened. */
internal fun resolveShelfDetail(
    selectedId: String,
    seriesId: String?,
    cards: List<ReadingItemEntity>,
    rows: List<ReadingItemEntity>,
    removed: Set<String>,
    series: List<ReadingSeriesEntity>,
): ReadingItemEntity? {
    if (seriesId.isNullOrBlank()) {
        return rows.firstOrNull { it.readingItemId == selectedId && selectedId !in removed }
    }
    fun matches(row: ReadingItemEntity) = row.seriesId == seriesId && row.readingItemId !in removed
    val entry = cards.firstOrNull { matches(it) && it.readingItemId == selectedId }
        ?: cards.firstOrNull(::matches)
        ?: rows.firstOrNull { matches(it) && it.readingItemId == selectedId }
        ?: rows.firstOrNull(::matches)
        ?: return null
    val title = series.firstOrNull { it.seriesId == seriesId }?.title
    return if (title.isNullOrBlank() || entry.title == title) entry else entry.copy(title = title)
}

internal enum class ChapterLanding { Entry, Start, End }

internal fun List<ReadingItemEntity>.neighborOf(
    currentId: String,
    direction: Int,
): ReadingItemEntity? {
    val index = indexOfFirst { it.readingItemId == currentId }
    if (index < 0 || (direction != -1 && direction != 1)) return null
    val currentSeries = this[index].seriesId?.takeIf { it.isNotBlank() } ?: return null
    return getOrNull(index + direction)?.takeIf { it.seriesId == currentSeries }
}
