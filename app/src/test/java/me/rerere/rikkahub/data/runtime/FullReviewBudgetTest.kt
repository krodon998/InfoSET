package me.rerere.rikkahub.data.runtime

import org.junit.Assert.*
import org.junit.Test

class FullReviewBudgetTest {
    private val prices = mapOf("ds/route" to MemoryPrice("1", "2", "0.1"))
    private val today = "2026-12-28"
    private fun state() = MemorySpending(MemoryLimits(enabled = true, daily = 2_000_000, prices = prices))
    private fun row(id: String, day: String, reserved: Long?, state: String) =
        MemoryCharge(id, day, "run", "星系复核", "ds/route", reserved, prices["ds/route"], 1L,
            status = state, estimate = if (state == "手动核对") reserved else null)
    @Test fun inheritedDisabledBudgetIsNeverPresentedAsAHardCap() {
        val existing = MemorySpending()
        val result = fullReviewBudget(existing, today, emptySet())
        assertTrue(result.canStart)
        assertTrue(result.label.contains("不会按金额自动停发"))
        assertFalse(existing.limits.enabled)
        assertFalse(fullReviewBudget(null, today, prices.keys).canStart)
        assertFalse(fullReviewBudget(state().copy(limits = state().limits.copy(paused = true)), today, prices.keys).canStart)
    }
    @Test fun enabledBudgetIncludesCarriedHoldsAndStopsForUnknownRateOrExhaustion() {
        val old = state().copy(charges = listOf(row("this", today, 400_000, "手动核对"),
            row("previous", "2026-12-27", 500_000, "中断待核"), row("settled", "2026-12-27", 800_000, "手动核对")))
        val enough = fullReviewBudget(old, today, prices.keys)
        assertTrue(enough.label.contains("¥1.1 / ¥2"))
        assertTrue(enough.canStart)
        assertFalse(fullReviewBudget(old, today, prices.keys + "unpriced").canStart)
        assertFalse(fullReviewBudget(old.copy(charges = old.charges + row("unsettled", "2026-12-26", null, "费率待核")), today, prices.keys).canStart)
        val zero = old.copy(charges = old.charges + row("more", today, 1_100_000, "手动核对"))
        assertFalse(fullReviewBudget(zero, today, prices.keys).canStart)
    }
}
