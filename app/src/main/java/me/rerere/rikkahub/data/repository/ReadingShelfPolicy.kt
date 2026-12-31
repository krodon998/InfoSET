package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.dao.ReadingTrashEntry
import me.rerere.rikkahub.data.db.entity.ReadingGroupMembershipEntity
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity

// Reserved memberships are per-actor visibility metadata. They never own the document or its notes.
internal const val REMOVED_READING_PREFIX = "infoset:reading:removed:"

internal fun removedReadingGroupId(actorId: String): String {
    require(actorId.isNotBlank())
    return REMOVED_READING_PREFIX + actorId
}

internal fun ordinaryReadingGroup(groupId: String): String {
    require(groupId.isNotBlank() && !groupId.startsWith(REMOVED_READING_PREFIX))
    return groupId
}

internal fun requireReadingGroupOwner(actorId: String, owner: String) {
    check(actorId.isNotBlank() && actorId == owner) { "Actor cannot edit another actor's reading collection" }
}

/** Existing positions survive repeat requests. New members retain the order in which they were picked. */
internal fun addedReadingMemberships(
    groupId: String,
    existing: List<ReadingGroupMembershipEntity>,
    itemIds: Collection<String>,
): List<ReadingGroupMembershipEntity> {
    val present = existing.mapTo(mutableSetOf()) { it.readingItemId }
    var index = existing.maxOfOrNull { it.sortIndex } ?: -1
    return buildList {
        for (id in itemIds) {
            if (present.add(id)) {
                check(index < Int.MAX_VALUE) { "Reading group is full" }
                add(ReadingGroupMembershipEntity(groupId, id, ++index))
            }
        }
    }
}

/** UI identity only. Keep series and item namespaces separate even for colliding imported IDs. */
internal val ReadingItemEntity.shelfKey: String
    get() = if (seriesId.isNullOrBlank()) "item:$readingItemId" else "series:$seriesId"

/** Pick a real matching chapter for opening, leaving every stored chapter unchanged. */
internal fun readingShelfCards(
    rows: List<ReadingItemEntity>,
    titles: Map<String, String>,
    allActive: List<ReadingItemEntity> = rows,
): List<ReadingItemEntity> {
    val byBook = allActive.groupBy { it.shelfKey }
    return rows.groupBy { it.shelfKey }.values.map { chapters ->
        val series = chapters.first().seriesId
        if (series.isNullOrBlank()) return@map chapters.first()
        val allChapters = byBook[chapters.first().shelfKey] ?: chapters
        val target = chapters.minWith(
            compareByDescending<ReadingItemEntity> { it.lastOpenedAt }
                .thenBy { it.seriesOrder ?: Int.MAX_VALUE }
                .thenBy { it.sourcePath }
                .thenBy { it.readingItemId }
        )
        target.copy(
            title = titles[series]?.takeIf { it.isNotBlank() } ?: target.title,
            author = allChapters.minWith(compareBy<ReadingItemEntity> { it.createdAt }
                .thenBy { it.seriesOrder ?: Int.MAX_VALUE }.thenBy { it.readingItemId }).author,
            favorite = allChapters.any { it.favorite },
        )
    }
}

/** Membership is on chapter records, but a shelf filter decides whole-book visibility. */
internal fun shelfBookKeys(rows: List<ReadingItemEntity>, matchingIds: Set<String>): Set<String> =
    rows.filter { it.readingItemId in matchingIds }.mapTo(hashSetOf()) { it.shelfKey }

internal fun selectedReadingItems(
    selected: List<String>,
    cards: List<ReadingItemEntity>,
    all: List<ReadingItemEntity>,
    removed: Set<String>,
): List<String> {
    if (selected.isEmpty()) return emptyList()
    val ids = selected.toSet()
    val keys = cards.filter { it.readingItemId in ids }.mapTo(hashSetOf()) { it.shelfKey }
    return all.filter { it.readingItemId !in removed && it.shelfKey in keys }.map { it.readingItemId }
}

internal data class SharedRemovedPage(val items: List<ReadingTrashEntry>, val nextOffset: Int?)

internal suspend fun sharedRemovedPage(
    offset: Int,
    limit: Int,
    fetch: suspend (Int, Int) -> List<ReadingTrashEntry>,
): SharedRemovedPage {
    require(limit in 1..100) { "limit 应为 1 到 100 的整数" }
    require(offset in 0..(Int.MAX_VALUE - limit)) { "offset 超出可用范围" }
    val rows = fetch(limit + 1, offset)
    return SharedRemovedPage(rows.take(limit), if (rows.size > limit) offset + limit else null)
}

/** Offer whole-book restore only for a single unambiguous series, even in filtered search results. */
internal fun removedBookChapters(
    selected: List<String>,
    all: List<ReadingItemEntity>,
    removed: Set<String>,
): List<String> {
    if (selected.isEmpty()) return emptyList()
    val ids = selected.toSet()
    val picked = all.filter { it.readingItemId in ids && it.readingItemId in removed }
    if (picked.size != ids.size) return emptyList()
    val series = picked.map { it.seriesId }.distinct().singleOrNull()
    if (series.isNullOrBlank()) return emptyList()
    return all.filter { it.seriesId == series && it.readingItemId in removed }.map { it.readingItemId }
}
