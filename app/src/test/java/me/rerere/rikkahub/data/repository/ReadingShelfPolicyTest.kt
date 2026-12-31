package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.db.entity.ReadingGroupMembershipEntity
import org.junit.Assert.*
import org.junit.Test

class ReadingShelfPolicyTest {
    @Test
    fun removalIsScopedAndCannotBeReachedByOrdinaryGroupCommands() {
        val id = removedReadingGroupId("user:self")
        assertNotEquals(id, removedReadingGroupId("assistant:a"))
        assertTrue(runCatching { ordinaryReadingGroup(id) }.isFailure)
        assertEquals("g1", ordinaryReadingGroup("g1"))
        assertTrue(runCatching { removedReadingGroupId(" ") }.isFailure)
    }

    @Test
    fun rejectsCrossActorChangesAndMissingIdentity() {
        requireReadingGroupOwner("me", "me")
        assertTrue(runCatching { requireReadingGroupOwner("me", "other") }.isFailure)
        assertTrue(runCatching { requireReadingGroupOwner("", "") }.isFailure)
    }

    @Test
    fun repeatedClassificationPreservesOriginalOrderAndAppendsNewItemsOnce() {
        val members = listOf(
            ReadingGroupMembershipEntity("g", "b", 2),
            ReadingGroupMembershipEntity("g", "d", 7),
        )
        val selection = listOf("d", "c", "a", "c", "b")
        val added = addedReadingMemberships("g", members, selection)
        assertEquals(listOf("c", "a"), added.map { it.readingItemId })
        assertEquals(listOf(8, 9), added.map { it.sortIndex })
        assertTrue(addedReadingMemberships("g", members + added, selection).isEmpty())
        assertTrue(addedReadingMemberships("g", members, emptyList()).isEmpty())
    }
}
