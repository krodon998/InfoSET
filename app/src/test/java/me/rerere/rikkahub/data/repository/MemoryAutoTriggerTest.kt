package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAutoTrigger
import org.junit.Assert.*
import org.junit.Test

class MemoryAutoTriggerTest {
    private val minute = 60_000L
    @Test fun defaultAndZeroNeverPayWhenNothingChanged() {
        for (policy in listOf(MemoryAutoTrigger(), MemoryAutoTrigger(0, 0, 0))) {
            assertFalse(memoryTrigger(policy, AutoMemoryClock(0), 0, minute).ready)
            assertTrue(memoryTrigger(policy, AutoMemoryClock(), 1, minute).ready)
            assertNull(memoryTrigger(policy, AutoMemoryClock(0), 0, minute).clock.pendingSince)
        }
    }
    @Test fun independentOrConditionsKeepDurableFirstPendingClock() {
        val policy = MemoryAutoTrigger(10, 30, 15)
        val started = memoryTrigger(policy, AutoMemoryClock(lastSuccess = 0), 2, 5 * minute)
        assertFalse(started.ready)
        assertTrue(started.timePending)
        assertEquals(5 * minute, started.clock.pendingSince)
        assertTrue(memoryTrigger(policy, started.clock, 10, 6 * minute).ready)
        assertTrue(memoryTrigger(policy, started.clock, 2, 20 * minute).ready)
        val cooldownOnly = MemoryAutoTrigger(cooldownMinutes = 30)
        assertFalse(memoryTrigger(cooldownOnly, started.clock, 2, 29 * minute).ready)
        assertTrue(memoryTrigger(cooldownOnly, started.clock, 2, 30 * minute).ready)
        val committed = started.clock.success(30 * minute)
        assertFalse(memoryTrigger(cooldownOnly, committed, 1, 31 * minute).ready)
    }
    @Test fun decisionCountsRealVersionChangesAndRemovalsNotRepeatedReads() {
        val old = mapOf("a" to "v1", "b" to "v1")
        assertEquals(0, changedDecisionInputs(old, old))
        assertEquals(3, changedDecisionInputs(old, mapOf("a" to "v2", "c" to "v1")))
        assertEquals(0, changedDecisionInputs(null, emptyMap()))
    }
}
