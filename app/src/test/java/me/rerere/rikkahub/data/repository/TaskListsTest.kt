package me.rerere.rikkahub.data.repository

import java.time.Instant
import me.rerere.rikkahub.data.db.entity.TaskEntity
import org.junit.Assert.*
import org.junit.Test

class TaskListsTest {
    @Test fun explicitLaterPlanDoesNotFillTheGapOrDuplicateUpcomingWork() {
        val day = java.time.LocalDate.parse("2026-12-22")
        val due = Instant.parse("2026-12-21T16:00:00Z").toEpochMilli()
        val task = TaskEntity("late", "fixture", "late work", due, creationZone = "Asia/Shanghai",
            scheduledFor = day.plusDays(4).toString(), dueAt = due)
        val calendar = CalendarProjection(emptyList(), listOf(task))
        assertEquals(task, calendar.plan(day).tasks.single())
        assertTrue(calendar.plan(day.plusDays(1)).tasks.isEmpty())
        assertEquals(task, calendar.plan(day.plusDays(4)).tasks.single())
        assertEquals(day, calendar.upcoming(day).single().first)
        assertEquals(day.plusDays(4), calendar.upcoming(day.plusDays(1)).single().first)
        assertFalse(task.copy(completedAt = due).onCalendar(day.plusDays(4)))
        assertFalse(task.copy(archivedAt = due).onCalendar(day.plusDays(4)))
    }

    @Test fun datesUseOriginalZoneAndCompletionKeepsIdentity() {
        val now = Instant.parse("2026-12-01T16:10:00Z") // Dec 2 in Shanghai
        val due = Instant.parse("2026-12-01T16:00:00Z")
        val task = TaskEntity("stable", "fixture", "Synthetic", 1, creationZone = "Asia/Shanghai",
            scheduledFor = "2026-12-02", dueAt = due.toEpochMilli())
        assertEquals(listOf("stable"), listOf(task).filter { TaskList.TODAY.includes(it, now) }.map { it.id })
        assertTrue(TaskList.TODAY.includes(task.copy(scheduledFor = null), now))
        assertTrue(TaskList.TODAY.includes(task.copy(dueAt = null), now))
        assertFalse(task.isOverdue(due))
        assertTrue(task.isOverdue(now))
        val late = task.copy(scheduledFor = null, dueAt = due.minusSeconds(60).toEpochMilli())
        assertFalse(TaskList.TODAY.includes(late, now))
        assertTrue(TaskList.PLANNED.includes(late, now))
        assertTrue(TaskList.TODAY.includes(late.copy(scheduledFor = "2026-12-02"), now))
        val done = task.copy(completedAt = now.toEpochMilli(), completedBy = "fixture")
        assertEquals(listOf(TaskList.ALL, TaskList.COMPLETED), TaskList.entries.filter { it.includes(done, now) })
        assertFalse(done.isOverdue(now))
        val undated = task.copy(scheduledFor = null, dueAt = null, creationZone = null)
        assertEquals(listOf(TaskList.ALL), TaskList.entries.filter { it.includes(undated, now) })
    }
}
