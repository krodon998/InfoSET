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
    @Test fun selectedSuccessfulHistoricalUnknownIsNotZeroAndStartsOnlyNewBudgetRound() {
        val historical = row("old", "2026-12-27", null, "未定价").copy(input = 100, output = 20, price = null)
        val current = row("paid", today, 900_000, "手动核对")
        val prior = state().copy(charges = listOf(historical, current))
        assertFalse(fullReviewBudget(prior,today,prices.keys).canStart)
        assertThrows(MemoryBudgetStop::class.java) { prior.reserve(row("new",today,1,"请求中")) }
        val next = prior.startRoundAcknowledgingUnknown(setOf("old"), "new-round")
        assertEquals("new-round", next.limits.roundId)
        assertEquals(historical, next.charges.first().copy(acknowledgedBeforeRound = null))
        assertNull(next.charges.first().counted)
        assertTrue(next.charges.first().unresolved)
        assertTrue(fullReviewBudget(next,today,prices.keys).canStart)
        assertEquals(2, next.charges.size) // no automatic reservation/replay
        assertThrows(MemoryBudgetStop::class.java) { next.reserve(row("too-big",today,1_100_001,"请求中")) }
        val accepted = next.reserve(row("new",today,1_100_000,"请求中"))
        assertEquals(3, accepted.charges.size)
        assertEquals("new-round", accepted.charges.last().roundId)
        assertThrows(IllegalStateException::class.java) { accepted.startRoundAcknowledgingUnknown(setOf("old"),"reset") }
        assertTrue(accepted.retainSince("2027-03-01").charges.any { it.id == "old" })
    }

    @Test fun ambiguousFailedAndSameDayUnknownCannotBypassExistingGuards() {
        val fresh = row("live", today, null, "未定价").copy(input = 100, output = 20, responseCompleted = true)
        val legacyRate = fresh.copy(id = "legacyRate", day = "2026-12-27", status = "费率待核", responseCompleted = null)
        val failed = legacyRate.copy(id = "failed", responseCompleted = false)
        val interrupted = fresh.copy(id = "interrupted", status = "中断待核")
        val missing = fresh.copy(id = "missing", output = 0)
        val pending = fresh.copy(id = "pending", status = "请求中")
        val wrong = fresh.copy(id = "wrong", hits = 101)
        assertTrue(fresh.eligibleHistoricalUnknown)
        assertTrue(legacyRate.copy(responseCompleted = true).eligibleHistoricalUnknown)
        assertTrue(listOf(legacyRate,failed,interrupted,missing,pending,wrong).none { it.eligibleHistoricalUnknown })
        val initial = state().copy(charges = listOf(fresh, legacyRate, failed, interrupted, missing, pending, wrong))
        assertThrows(IllegalStateException::class.java) {
            initial.startRoundAcknowledgingUnknown(setOf("live","failed"),"new")
        }
        val next = initial.startRoundAcknowledgingUnknown(setOf("live"),"new")
        assertFalse(fullReviewBudget(next,today,prices.keys).canStart)
        assertEquals(7, next.dailyBudgetRows(today).size)
        assertEquals(6, next.roundBudgetRows("new").size)
        assertThrows(MemoryBudgetStop::class.java) { next.reserve(row("new",today,1,"请求中")) }
        val dailyOnly = state().copy(charges = listOf(fresh)).startRoundAcknowledgingUnknown(setOf("live"),"round")
        assertFalse(fullReviewBudget(dailyOnly,today,prices.keys).canStart)
        assertTrue(fullReviewBudget(dailyOnly,"2026-12-29",prices.keys).canStart)
    }
}
