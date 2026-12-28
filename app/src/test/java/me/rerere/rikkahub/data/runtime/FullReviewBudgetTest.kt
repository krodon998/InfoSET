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
    @Test fun explicitSingleRoundAcrossMidnightRestartAndDifferentTasksDoesNotResetAllowance() {
        val limits = MemoryLimits(roundId="chosen-round", roundCeiling=1_000, prices=prices)
        val day1 = "2026-01-01"; val day2 = "2026-02-12"
        val charged = MemorySpending(limits).reserve(row("first",day1,600,"请求中")).reconcile("first",600)
        val retained = charged.retainSince("2026-02-01")
        val persisted = kotlinx.serialization.json.Json.decodeFromString(MemorySpending.serializer(),
            kotlinx.serialization.json.Json.encodeToString(MemorySpending.serializer(),retained))
        assertEquals(600L, persisted.charges.single().counted)
        assertThrows(MemoryBudgetStop::class.java) { persisted.reserve(row("second",day2,401,"请求中").copy(task="second galaxy")) }
        val pending = persisted.reserve(row("second",day2,400,"请求中").copy(task="second galaxy"))
        assertFalse(fullReviewBudget(pending,day2,prices.keys).canStart)
        assertTrue(fullReviewBudget(pending,day2,prices.keys).label.contains("本轮跨日"))
        assertThrows(MemoryBudgetStop::class.java) { pending.reserve(row("third",day2,1,"请求中").copy(task="决策")) }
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
