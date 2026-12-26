package me.rerere.rikkahub.service

import org.junit.Assert.assertEquals
import org.junit.Test

class NightWakeClaimTest {
    @Test fun realNightSharesExistingWakeIncludingMidnight() {
        assertEquals(NightWakeClaim.SHARED, nightWakeDecision(false, 1, 0, 3))
        assertEquals(NightWakeClaim.SHARED, nightWakeDecision(false, 0, 1, 3))
        assertEquals(NightWakeClaim.ALREADY, nightWakeDecision(true, 0, 0, 3))
    }

    @Test fun freshOpportunityOnlyWhenAllowed() {
        assertEquals(NightWakeClaim.NEW, nightWakeDecision(false, 0, 0, 3))
        assertEquals(NightWakeClaim.LIMIT, nightWakeDecision(false, 0, 0, 0))
    }
}
