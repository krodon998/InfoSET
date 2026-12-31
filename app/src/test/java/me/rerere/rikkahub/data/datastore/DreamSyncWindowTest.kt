package me.rerere.rikkahub.data.datastore

import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class DreamSyncWindowTest {
    private val policy = MemorySyncPolicy(true, listOf(MemorySyncCategory.LEDGER), 22, 7)

    @Test fun noWorkAfterDisablingAndNoDelayDuringOvernightWindow() {
        val now = ZonedDateTime.parse("2026-12-22T02:15:00+08:00")
        assertEquals(0L, policy.nextWindowDelaySeconds(now))
        assertNull(policy.copy(enabled = false).nextWindowDelaySeconds(now))
        assertNull(policy.copy(categories = emptyList()).nextWindowDelaySeconds(now))
        assertEquals(0L, policy.copy(startHour = 9, endHour = 9).nextWindowDelaySeconds(now))
        assertEquals(15 * 3600L + 1, policy.nextWindowDelaySeconds(now.withHour(7).withMinute(0)))
    }

    @Test fun savedLegacyMirrorCannotAuthorizeNetworkSync() {
        assertFalse(policy.legacyMirrorEnabled)
        assertFalse(policy.copy(categories = MemorySyncCategory.entries, directory = "legacy",
            bindingId = "previous-binding", startHour = 0, endHour = 0).legacyMirrorEnabled)
    }

    @Test fun rescheduleAcrossMidnightAndDaylightSaving() {
        val daytime = policy.copy(startHour = 9, endHour = 17)
        assertEquals(10 * 3600L + 1, daytime.nextWindowDelaySeconds(ZonedDateTime.parse("2026-12-22T23:00:00+08:00")))
        val us = ZonedDateTime.parse("2026-03-08T00:00:00-05:00[America/New_York]")
        assertEquals(8 * 3600L + 1, daytime.nextWindowDelaySeconds(us))
    }
}
