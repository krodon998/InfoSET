package me.rerere.rikkahub.ui.pages.software

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SharedStateCalendarTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-15T16:00:00Z").toEpochMilli()

    @Test fun rollingDayIncludesTheBoundaryAndRejectsFutureRows() {
        assertTrue(stateInRange(now - 86_400_000L, now, null, zone))
        assertFalse(stateInRange(now - 86_400_001L, now, null, zone))
        assertFalse(stateInRange(now + 1L, now, null, zone))
    }

    @Test fun historyUsesTheLocalCalendarNotUtcOrTheLast24Hours() {
        val day = LocalDate.parse("2026-12-15")
        assertTrue(stateInRange(now - 1L, now, day, zone))
        assertFalse(stateInRange(now, now, day, zone))
        assertTrue(stateInRange(now - 90_000_000L, now, day.minusDays(1), zone))
    }

    @Test fun leapDayAndSixWeekMonthsAreReachableWithoutSelectableFillers() {
        val leap = stateWeeks(YearMonth.of(2024, 2))
        assertNull(leap.first()[2])
        assertEquals(29, leap.last()[3]?.dayOfMonth)
        val six = stateWeeks(YearMonth.of(2026, 8))
        assertEquals(6, six.size)
        assertEquals(31, six.flatten().filterNotNull().size)
        assertEquals(31, six.last().first()?.dayOfMonth)
        assertNull(six.last()[1])
    }
}
