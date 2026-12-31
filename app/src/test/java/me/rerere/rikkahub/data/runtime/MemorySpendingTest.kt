package me.rerere.rikkahub.data.runtime

import org.junit.Assert.*
import org.junit.Test

class MemorySpendingTest {
    private val price = MemoryPrice("1", "4", "0.02")
    private fun row(id: String, amount: Long?) = MemoryCharge(id, "2026-12-26", id, "复核", "m", amount, price, 0L)
    private val ledger = MemorySpending(MemoryLimits(enabled = true, task = 2_000_000))

    @Test fun longContextTariffAndReasoningWorstCaseAreReserved() {
        val p = MemoryCostPolicy(official = true, explicitWrite = true, flexEligible = true,
            textRequest = true, longThreshold = 50, longInputMultiplier = 2.0, longOutputMultiplier = 1.5)
        assertEquals(560L, p.reserve(price, 100, 10))
        val held = ledger.reserve(row("long", 560).copy(pricing = p))
        val settled = held.finish("long", 100, 10, 20, 0, false, writeTotal = 60,
            writes30m = 40, writes12h = 20, serviceTier = "flex", readReported = true, writeReported = true)
        assertEquals(151L, settled.charges.single().counted)
        assertNull(MemoryCostPolicy(textRequest = true).reserve(price, 200_001, 10))
        assertEquals(120L, MemoryCostPolicy(reasoningMultiplier = 2.0).reserve(price, 40, 10))
        val unknown = ledger.reserve(row("unknown", 200).copy(pricing = MemoryCostPolicy(textRequest = true)))
            .finish("unknown", 200_001, 2, 0, 0, false)
        assertNull(unknown.charges.single().counted)
        assertEquals("费率待核", unknown.charges.single().status)
    }

    @Test fun explicitCacheReservesWorstPriceAndUsesOnlyVerifiedTierAndTtl() {
        val policy = MemoryCostPolicy(official = true, explicitWrite = true, flexEligible = true)
        assertEquals(290L, policy.reserve(price, 100, 10))
        val held = ledger.reserve(row("ttl", 290).copy(pricing = policy))
        val settled = held.finish("ttl", 100, 10, 20, 0, false,
            writeTotal = 60, writes30m = 40, writes12h = 20, serviceTier = "flex",
            readReported = true, writeReported = true)
        assertEquals(81L, settled.charges.single().counted)
        val unknown = held.finish("ttl", 100, 10, 0, 0, false, writeTotal = 0,
            serviceTier = "default", readReported = false, writeReported = false)
        assertEquals(290L, unknown.charges.single().counted)
        assertEquals("保守估算", unknown.charges.single().status)
        assertNull(held.finish("ttl", 100, 10, 0, 0, false, writeTotal = 0,
            serviceTier = null, readReported = false, writeReported = false).charges.single().counted)
        val duplicate = settled.finish("ttl", 1000, 1000, 0, 0, false)
        assertEquals(settled, duplicate)
    }

    @Test fun reportedDifferentModelKeepsReceiptButRequiresPriceVerification() {
        val held = ledger.reserve(row("rerouted", 200))
        val settled = held.finish("rerouted", 100, 10, 0, 0, false, actualModelMismatch = true)
        val receipt = settled.charges.single()
        assertEquals(100, receipt.input)
        assertEquals(10, receipt.output)
        assertEquals(200L, receipt.reserved)
        assertEquals("费率待核", receipt.status)
        assertNull(receipt.counted)
        assertThrows(MemoryBudgetStop::class.java) { settled.reserve(row("next", 1)) }
    }

    @Test fun unknownServiceRateFailsClosedAndOverrunBlocksNextReservation() {
        val policy = MemoryCostPolicy(official = true, explicitWrite = true, flexEligible = true)
        val held = ledger.reserve(row("a", 100).copy(pricing = policy))
        val priority = held.finish("a", 100, 10, 0, 0, false, serviceTier = "priority")
        assertNull(priority.charges.single().counted)
        assertThrows(MemoryBudgetStop::class.java) { priority.reserve(row("b", 1)) }
        val over = held.finish("a", 1_000_000, 100, 0, 0, false, serviceTier = "default")
        assertTrue(over.charges.single().counted!! > 2_000_000L)
        assertThrows(MemoryBudgetStop::class.java) { over.reserve(row("b", 1)) }
    }

    @Test fun secondConcurrentHoldIsRejectedAndFailuresStayReserved() {
        val start = ledger.reserve(row("prior", 1_900_000))
        val a = start.reserve(row("a", 80_000))
        assertThrows(MemoryBudgetStop::class.java) { a.reserve(row("b", 80_000)) }
        val failed = a.finish("a", null, null, null, null, true)
        assertThrows(MemoryBudgetStop::class.java) { failed.reserve(row("b", 80_000)) }
        assertEquals(3, failed.reconcile("a", 0).reserve(row("b", 80_000)).charges.size)
    }

    @Test fun unknownAndPauseNeverPassAsFree() {
        assertThrows(MemoryBudgetStop::class.java) { ledger.reserve(row("?", null)) }
        assertThrows(MemoryBudgetStop::class.java) {
            MemorySpending(MemoryLimits(paused = true)).reserve(row("a", 0))
        }
        assertNull(ledger.reserve(row("a", 1234)).finish("a", 0, 0, 0, 0, false).charges.single().estimate)
    }

    @Test fun unresolvedPriorDaysCannotEscapeThroughRolloverOrRetention() {
        val held = ledger.reserve(row("a", 1_950_000).copy(day = "2026-10-01"))
        val recovered = held.recoverInterrupted(emptySet()).retainSince("2026-12-01")
        assertEquals("中断待核", recovered.charges.single().status)
        assertEquals(1_950_000L, recovered.charges.single().counted)
        assertThrows(MemoryBudgetStop::class.java) { recovered.reserve(row("b", 100_000)) }
        assertEquals(1, recovered.reconcile("a", 0).retainSince("2026-12-01").reserve(row("b", 100_000)).charges.size)
        assertEquals("请求中", held.recoverInterrupted(setOf("a")).charges.single().status)
        val unknown = MemorySpending(ledger.limits, listOf(row("?", null).copy(day = "2026-10-01")))
        assertThrows(MemoryBudgetStop::class.java) { unknown.retainSince("2026-12-01").reserve(row("b", 1)) }
    }

    @Test fun softGoalDoesNotBlockUntilHardStop() {
        val limits = MemoryLimits(enabled = true, daily = 4_000_000, task = 3_500_000)
        limits.validate()
        assertEquals(3_500_000L, limits.dailyGoal)
        val spent = MemorySpending(limits).reserve(row("goal", 3_600_000))
        assertThrows(MemoryBudgetStop::class.java) { spent.reserve(row("stop", 500_000)) }
        assertThrows(IllegalArgumentException::class.java) { limits.copy(task = 4_100_000).validate() }
    }

    @Test fun contradictoryUsageNeverReceivesACacheDiscount() {
        val invalid = ledger.reserve(row("a", 1234)).finish("a", 100, 2, 101, 0, false)
        assertEquals("用量待核", invalid.charges.single().status)
        assertEquals(1234L, invalid.charges.single().counted)
    }

    @Test fun cacheSettlementTaskScopeAndRounding() {
        assertEquals(1L, price.quote(1, 0, 1))
        val paid = ledger.reserve(row("a", 500_000)).finish("a", 100000, 2000, 90000, 200, false)
        assertEquals(19800L, paid.charges.single().counted)
        assertEquals(2, paid.reserve(row("b", 1990000).copy(task = "a", day = "2026-12-27")).charges.size)
        assertFalse(MemoryPrice("-1", "0").valid())
        assertFalse(MemoryPrice("1", "3", "9").valid())
    }
}
