package me.rerere.rikkahub.data.archive

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatMessageTimeTest {
    @Test
    fun messageDayRespectsSourcePrecisionAtMidnight() {
        val beijing = ZoneId.of("Asia/Shanghai")
        val instant = Instant.parse("2026-10-05T16:30:00Z").toEpochMilli()
        assertEquals(LocalDate.parse("2026-10-06"), ChatMessageTime("exact", null, instant).day(beijing))
        assertEquals(LocalDate.parse("2026-10-05"), ChatMessageTime("date", "2026-10-05", instant).day(beijing))
        for (precision in listOf("range", "window_anchor", "unknown")) {
            assertNull(ChatMessageTime(precision, "2026-10-05", instant).day(beijing))
        }
    }
}
