package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class NightOutcomeTest {
    @Test fun emptyOrPreviousEveningCannotClaimCompletion() {
        for (result in NightOutcome.values()) {
            assertFalse(shouldNotifyNight(null, "2026-12-26", null, result))
            assertFalse(shouldNotifyNight("2026-12-25", "2026-12-26", null, result))
        }
    }

    @Test fun actionAndReceiptStayOnSameLogicalEveningAndRepeatIsQuiet() {
        val day = "2026-12-26"
        assertTrue(shouldNotifyNight(day, day, null, NightOutcome.FAILED))
        assertFalse(shouldNotifyNight(day, day, "$day/FAILED", NightOutcome.FAILED))
        assertTrue(shouldNotifyNight(day, day, "$day/FAILED", NightOutcome.COMPLETED))
        assertFalse(shouldNotifyNight(day, day, "$day/COMPLETED", NightOutcome.COMPLETED))
    }
}
