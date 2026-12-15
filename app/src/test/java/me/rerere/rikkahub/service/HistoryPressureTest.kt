package me.rerere.rikkahub.service

import org.junit.Assert.*
import org.junit.Test

class HistoryPressureTest {
    @Test fun queuedInputAndApprovalCannotTriggerCompression() {
        assertTrue(canAutoCompress(false, false, false))
        assertFalse(canAutoCompress(true, false, false))
        assertFalse(canAutoCompress(false, true, false))
        assertFalse(canAutoCompress(false, false, true))
        assertFalse(canAutoCompress(false, false, false, continuingTools = true))
        assertFalse(canAutoCompress(false, false, false, alreadyCompressed = true))
    }

    @Test fun largePrefixAndShortDirectoryTurnDoNotLoop() {
        assertFalse(shouldCompressHistory(800, 85000, 80000, 70000))
        assertFalse(shouldCompressHistory(0, 105000, 80000, 70000))
        assertTrue(shouldCompressHistory(30000, 82000, 80000, 70000))
        assertTrue(shouldCompressHistory(71000, 72000, 200000, 70000))
    }
}
