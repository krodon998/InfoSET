package me.rerere.rikkahub.data.repository

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class NightDreamScheduleTest {
    private fun at(day: Int, hour: Int) =
        ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, java.time.ZoneId.of("Asia/Shanghai"))

    @Test fun editableMinuteRangeUsesLocalClockAcrossMidnightAndDaytime() {
        val overnight = NightDreamSchedule.Window(java.time.LocalTime.of(21, 30), java.time.LocalTime.of(5, 15))
        assertNull(NightDreamSchedule.evening(at(26, 21), overnight))
        assertEquals(30 * 60_000L, NightDreamSchedule.delayMillis(at(26, 21), overnight, null, false))
        val first = NightDreamSchedule.evening(at(26, 22), overnight)
        assertEquals(first, NightDreamSchedule.evening(at(27, 5), overnight))
        assertNull(NightDreamSchedule.evening(at(27, 6), overnight))
        val daytime = NightDreamSchedule.Window(java.time.LocalTime.of(13, 15), java.time.LocalTime.of(17, 45))
        val today = NightDreamSchedule.evening(at(26, 14), daytime)
        assertEquals(at(26, 14).toLocalDate(), today)
        assertNull(NightDreamSchedule.evening(at(26, 18), daytime))
        assertEquals(23 * 60 * 60_000L + 15 * 60_000L,
            NightDreamSchedule.delayMillis(at(26, 14), daytime, today.toString(), false))
    }

    @Test fun oneEveningSpansMidnightAndCompletedNightCannotRestart() {
        val evening = NightDreamSchedule.evening(at(26, 22), 22)
        assertEquals(evening, NightDreamSchedule.evening(at(27, 3), 22))
        assertNull(NightDreamSchedule.evening(at(27, 6), 22))
        val finished = requireNotNull(evening).toString()
        assertEquals(19L * 60 * 60 * 1000, NightDreamSchedule.delayMillis(at(27, 3), 22, finished, false))
        assertEquals(23L * 60 * 60 * 1000, NightDreamSchedule.delayMillis(at(26, 23), 22, finished, false))
    }

    @Test fun idleDeferDoesNotMoveTheNightOrStartDuringTheDay() {
        assertEquals(2L * 60 * 60 * 1000, NightDreamSchedule.delayMillis(at(26, 20), 22, null, false))
        assertEquals(15L * 60 * 1000, NightDreamSchedule.delayMillis(at(26, 22), 22, null, true))
        assertEquals(0L, NightDreamSchedule.delayMillis(at(26, 22), 22, null, false))
    }
}
