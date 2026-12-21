package me.rerere.rikkahub.data.repository

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class LifeDatesTest {
    @Test fun diaryRequiresBody() {
        assertTrue(runCatching { diaryText("\n  ") }.isFailure)
        assertEquals("a\nb", diaryText(" a\nb "))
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
}
