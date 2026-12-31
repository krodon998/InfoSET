package me.rerere.rikkahub.ui.pages.software

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MomentSchedulePickerTest {
    @Test
    fun futureLocalTimeCrossesMidnightWithoutChangingZone() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = Instant.parse("2026-12-26T15:59:00Z").toEpochMilli()
        assertEquals(
            Instant.parse("2026-12-26T16:01:00Z").toEpochMilli(),
            futureMomentSchedule(LocalDateTime.parse("2026-12-27T00:01"), zone, now, null)
        )
        assertNull(futureMomentSchedule(LocalDateTime.parse("2026-12-26T23:58"), zone, now, null))
    }

    @Test
    fun daylightSavingGapIsRejectedAndExistingOverlapOffsetRemainsValid() {
        val zone = ZoneId.of("America/New_York")
        val before = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        assertNull(futureMomentSchedule(LocalDateTime.parse("2026-03-08T02:30"), zone, before, null))
        val existing = Instant.parse("2026-11-01T06:30:00Z").toEpochMilli()
        assertEquals(existing, futureMomentSchedule(LocalDateTime.parse("2026-11-01T01:30"), zone, before, existing))
    }
}
