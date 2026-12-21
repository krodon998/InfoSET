package me.rerere.rikkahub.data.repository

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class LifeDatesTest {
    @Test fun diaryRequiresBody() {
        assertTrue(runCatching { diaryText("\n  ") }.isFailure)
        assertEquals("a\nb",diaryText(" a\nb "))
    }
    @Test fun calendarDays() {
        val date=LocalDate.of(2028,2,29)
        assertTrue(appears(date,date,0))
        assertFalse(appears(date,date.minusDays(7),7))
        assertTrue(appears(date,date.plusDays(14),7))
        assertFalse(appears(date,date.plusDays(1),7))
    }
    @Test fun offsetChangePreservesLocalTime() {
        val zone=ZoneId.of("America/New_York")
        val start=LocalDateTime.parse("2026-03-07T09:00").atZone(zone).toInstant().toEpochMilli()
        val next=nextDue(start,zone.id,1,start)
        assertEquals(23L*3600000,next-start)
        assertEquals(9,Instant.ofEpochMilli(nextDue(start,zone.id,7,next+30L*86400000)).atZone(zone).hour)
    }
}
