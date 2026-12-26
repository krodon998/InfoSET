package me.rerere.rikkahub.data.repository

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class NightDreamScheduleTest {
    private fun at(day: Int, hour: Int) =
        ZonedDateTime.of(2026, 12, day, hour, 0, 0, 0, java.time.ZoneId.of("Asia/Shanghai"))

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
