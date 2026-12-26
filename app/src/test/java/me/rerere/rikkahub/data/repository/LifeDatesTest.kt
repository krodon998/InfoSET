package me.rerere.rikkahub.data.repository

import java.time.*
import org.junit.Assert.*
import org.junit.Test
import me.rerere.rikkahub.data.db.entity.CalendarEvent
import me.rerere.rikkahub.data.db.entity.TaskEntity

class LifeDatesTest {
    @Test fun diaryRequiresBody() {
        assertTrue(runCatching { diaryText("\n  ") }.isFailure)
        assertEquals("a\nb", diaryText(" a\nb "))
    }

    @Test fun deadlinesStayVisibleBetweenCreationOrPlanAndDue() {
        val day = LocalDate.parse("2026-12-21")
        val start = day.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant()
        val t = TaskEntity("one", "yin", "read", start.toEpochMilli(), creationZone = "Asia/Shanghai",
            dueAt = start.plusSeconds(2 * 86400L).toEpochMilli())
        val grid = CalendarProjection(emptyList(), listOf(t))
        for (i in -1L..3L) assertEquals(if (i in 0L..2L) 1 else 0, grid.plan(day.plusDays(i)).size)
        assertEquals(1, grid.upcoming(day.plusDays(1)).size)
        assertTrue(TaskList.TODAY.includes(t, start.plusSeconds(86400)))
        assertFalse(t.copy(scheduledFor = day.plusDays(1).toString()).onCalendar(day))
        assertFalse(t.copy(completedAt = start.toEpochMilli()).onCalendar(day.plusDays(1)))
        assertFalse(t.copy(archivedAt = 1).onCalendar(day))
        assertEquals(1, scheduleCards(emptyList(), listOf(t), day, day.plusDays(1).toString(),
            TaskList.ALL, start, true).size)
    }

    @Test fun calendarDays() {
        val date = LocalDate.of(2028, 2, 29)
        assertTrue(appears(date, date, 0))
        assertFalse(appears(date, date.minusDays(7), 7))
        assertTrue(appears(date, date.plusDays(14), 7))
        assertFalse(appears(date, date.plusDays(1), 7))
    }

    @Test fun offsetChangePreservesLocalTime() {
        val zone = ZoneId.of("America/New_York")
        val start = LocalDateTime.parse("2026-03-07T09:00").atZone(zone).toInstant().toEpochMilli()
        val next = nextDue(start, zone.id, 1, start)
        assertEquals(23L * 3600000, next - start)
        assertEquals(9, Instant.ofEpochMilli(nextDue(start, zone.id, 7, next + 30L * 86400000)).atZone(zone).hour)
    }

    @Test fun coupledPlansKeepAuthorsAndDeduplicateDates() {
        val day = LocalDate.parse("2026-12-21")
        val t = day.atTime(9, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        val event = me.rerere.rikkahub.data.db.entity.CalendarEvent(
            "e", "actor", "meet", "", t,
            "Asia/Shanghai", false, 7, null, null
        )
        val task = me.rerere.rikkahub.data.db.entity.TaskEntity(
            "t",
            "user",
            "meet",
            t,
            dueAt = t,
            scheduledFor = day.toString(),
            creationZone = "Asia/Shanghai"
        )
        val plan = CalendarProjection(listOf(event), listOf(task))
        assertEquals(2, plan.plan(day).size)
        assertEquals(1, plan.plan(day.plusDays(7)).size)
        assertEquals(day.plusDays(7), plan.upcoming(day.plusDays(1)).single().first)
        assertEquals("actor", plan.search("MEET").single().second.events.single().owner)
        assertEquals("user", plan.search(day.toString()).single().second.tasks.single().ownerId)
        assertEquals(0, plan.plan(day.minusDays(7)).size)
    }

    @Test fun singleListKeepsUndatedAndSeparateSourceKeys() {
        val day = LocalDate.parse("2026-12-21")
        val now = Instant.parse("2026-12-21T04:00:00Z")
        val created = now.toEpochMilli()
        val event = CalendarEvent("one", "aire", "weekly", "", created, "Asia/Shanghai", false, 7, null, null)
        val task = TaskEntity("one", "yin", "today", created, dueAt = created,
            scheduledFor = day.toString(), creationZone = "Asia/Shanghai")
        val inbox = TaskEntity("two", "yin", "inbox", created)
        fun rows(query: String, filter: TaskList = TaskList.ALL) =
            scheduleCards(listOf(event), listOf(task, inbox, inbox.copy(id = "gone", deletedAt = created)),
                day.plusDays(7), query, filter, now, true)
        assertEquals(3, rows("").size)
        assertEquals(setOf("task/one", "event/one"), rows(day.toString()).map { it.key }.toSet())
        assertNull(rows("BOX").single().day)
        assertEquals(2, rows("", TaskList.TODAY).size)
        assertEquals(1, rows(day.plusDays(14).toString()).size)
        assertTrue(rows(day.minusDays(7).toString()).isEmpty())
    }

    @Test fun checkedOccurrencesCanReopenAndKeepEarlierWeeks() {
        val day = LocalDate.parse("2026-12-21")
        val now = Instant.parse("2026-12-20T16:05:00Z")
        val event = CalendarEvent("event", "owner", "weekly", "", now.toEpochMilli(),
            "Asia/Shanghai", false, 7, 15, "old")
        val checked = event.completeOccurrence(day, true).completeOccurrence(day.plusDays(7), true)
        assertEquals(event.startAt, checked.startAt)
        assertEquals(2, checked.finishedDays().size)
        assertTrue(day.minusDays(1) in checked.silencedOn())
        assertTrue(CalendarProjection(listOf(checked), emptyList()).plan(day).cards(day).single().done)
        val next = scheduleCards(listOf(checked), emptyList(), day, "", TaskList.PLANNED, now, true).single()
        assertEquals(day.plusDays(14), next.day)
        assertFalse(next.done)
        assertTrue(runCatching { checked.completeOccurrence(day.plusDays(2), true) }.isFailure)
        assertEquals(event, checked.completeOccurrence(day, false).completeOccurrence(day.plusDays(7), false))
    }

    @Test fun absoluteNoticeAndOldMinuteOffsetStayIndependent() {
        val zone = ZoneId.of("America/New_York")
        val stamp = localNotice(LocalDateTime.parse("2026-03-07T09:00"), zone, 1, true)
        assertTrue(runCatching { localNotice(LocalDateTime.parse("2026-03-08T02:30"), zone, 1, false) }.isFailure)
        assertTrue(runCatching { stamp.copy(days = -1) }.isFailure)
        val due = stamp.at + 3600000
        val task = TaskEntity("a", "owner", "title", stamp.at, dueAt = due, remindMinutes = 10)
        assertEquals(AgendaNotice(due - 600000L, 0, false), task.notice())
        val independent = task.copy(dueAt = null, remindMinutes = null, noticeAt = stamp.at, noticeDays = 1, alarmTone = true)
        assertEquals(stamp, independent.notice())
        assertNull(independent.copy(noticeAt = null).notice())
    }
}
