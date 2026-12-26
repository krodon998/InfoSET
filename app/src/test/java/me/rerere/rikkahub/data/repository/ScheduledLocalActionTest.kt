package me.rerere.rikkahub.data.repository

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import me.rerere.rikkahub.data.db.entity.TaskEntity
import org.junit.Assert.*
import org.junit.Test

class ScheduledLocalActionTest {
    private val due = 1_798_200_000_000L
    private val task = TaskEntity(id = "task", ownerId = "owner", title = "晚安",
        createdAt = 20, dueAt = due, creationZone = "Asia/Shanghai", repeatDays = 1)
    private val plan = ScheduledLocalAction("owner", "task", task.fixedActionStamp(), "window",
        "晚安", "rev", due, 1, "Asia/Shanghai")

    @Test fun identityAndAuthorizationAreBoundToOwnerTaskVersionAndOccurrence() {
        assertTrue(task.matchesFixedAction(plan))
        assertFalse(task.copy(ownerId = "other").matchesFixedAction(plan))
        assertFalse(task.copy(title = "changed").matchesFixedAction(plan))
        assertFalse(task.copy(dueAt = due + 1).matchesFixedAction(plan))
        assertFalse(task.copy(completedAt = due).matchesFixedAction(plan))
        assertFalse(task.copy(archivedAt = due).matchesFixedAction(plan))
        assertFalse(task.copy(deletedAt = due).matchesFixedAction(plan))
        assertEquals(plan.messageId(), plan.messageId(due))
        assertNotEquals(plan.messageId(), plan.messageId(due + 86_400_000))
        assertNotEquals(plan.messageId(), plan.copy(revision = "new").messageId())
        assertNotEquals(plan.messageId(), plan.copy(owner = "other").messageId())
    }

    @Test fun recurrencePreservesLocalTimeAcrossDstAndSkipsPastOccurrences() {
        val zone = ZoneId.of("America/New_York")
        val anchor = LocalDateTime.of(2026, 3, 7, 9, 0).atZone(zone).toInstant().toEpochMilli()
        val next = requireNotNull(nextFixedOccurrence(anchor, 1, zone.id, anchor))
        assertEquals(9, Instant.ofEpochMilli(next).atZone(zone).hour)
        assertEquals(23 * 60 * 60 * 1000L, next - anchor)
        val later = requireNotNull(nextFixedOccurrence(anchor, 1, zone.id, next + 1))
        assertEquals(9, Instant.ofEpochMilli(later).atZone(zone).hour)
        assertTrue(later > next)
        assertNull(nextFixedOccurrence(anchor, 0, zone.id, anchor))
    }
}
