package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.entity.ReadingGroupMembershipEntity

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
