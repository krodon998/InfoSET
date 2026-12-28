package me.rerere.rikkahub.data.runtime

import java.math.BigDecimal
import me.rerere.rikkahub.data.ai.memoryStamp
import org.junit.Assert.*
import org.junit.Test

class ReviewUsageReceiptTest {
    private val run = "276994ca-6da9-419c-a874-44bb39d573b5"
    private val task = memoryStamp("review/$run").take(32)
    private val price = MemoryPrice("1", "2")
    private fun charge(id: String, stage: String = "星系复核") =
        MemoryCharge(id, "2026-12-28", task, stage, "model", null, price, 1L)

    @Test fun exactRunHashOnlyAndStageSeparation() {
        val review = charge("a").copy(input = 100, hits = 0, cacheReadReported = true, status = "用量估算", estimate = 120)
        val ledger = charge("b", "星系账本").copy(input = 128, hits = 64, cacheReadReported = true)
        val decision = charge("c", "总决策").copy(input = 300, hits = 8, cacheReadReported = true)
        val other = charge("d").copy(input = 4000, hits = 3000, cacheReadReported = true,
            task = memoryStamp("review/276994ca-6da9-419c-a874-44bb39d573b6").take(32))
        val legacyUnattributed = charge("e").copy(task = memoryStamp("galaxy-review/source").take(32))
        val state = MemorySpending(charges = listOf(review, ledger, decision, other, legacyUnattributed))
        assertEquals(task, reviewChargeKey(run))
        val result = scopedReviewUsage(state, run)
        assertEquals(setOf("星系复核", "星系账本", "总决策"), result.keys)
        assertEquals(100L, result.getValue("星系复核").input)
        assertEquals(0L, result.getValue("星系复核").hits)
        assertEquals(0.0, result.getValue("星系复核").hitRate!!, 0.0)
        assertEquals(0.5, result.getValue("星系账本").hitRate!!, 0.0)
        assertEquals(BigDecimal(120), result.getValue("星系复核").settledMicros)
        assertTrue(scopedReviewUsage(state, "source").isEmpty())
        assertTrue(scopedReviewUsage(state, "276994ca-6da9-419c-a874-44bb39d573b9").isEmpty())
    }

    @Test fun missingProviderReceiptDoesNotBecomeZeroOrWholeRunRate() {
        val rows = listOf(
            charge("known-zero").copy(input = 50, hits = 0, cacheReadReported = true,
                status = "用量估算", estimate = 0),
            charge("omitted").copy(input = 100, hits = 0, cacheReadReported = false,
                status = "未定价", price = null),
            charge("legacy-known").copy(input = 150, hits = 60, cacheEvidenceComplete = true,
                status = "保守估算", estimate = 100),
            charge("legacy-unknown").copy(input = 200, hits = 0, cacheEvidenceComplete = false,
                status = "费率待核"),
            charge("pending").copy(reserved = 10_000),
        )
        val result = scopedReviewUsage(MemorySpending(charges = rows), run).getValue("星系复核")
        assertEquals(5, result.calls)
        assertEquals(500L, result.input)
        assertEquals(4, result.inputReports)
        assertEquals(60L, result.hits)
        assertEquals(2, result.hitReports)
        assertNull(result.hitRate)
        assertEquals(BigDecimal(100), result.settledMicros)
        assertEquals(2, result.settled)
        assertEquals(3, result.pending)
        assertEquals(2, result.unpriced)
        val unknown = scopedReviewUsage(MemorySpending(charges = rows.filter { it.id == "pending" }), run)
            .getValue("星系复核")
        assertNull(unknown.input)
        assertNull(unknown.hits)
        assertNull(unknown.settledMicros)
    }

    @Test fun meterStoresReadReceiptEvenWhenWriteLifetimeIsUnreported() {
        val row = charge("id").copy(pricing = MemoryCostPolicy(explicitWrite = true))
        val state = MemorySpending(charges = listOf(row)).finish(
            row.id, prompt = 100, output = 20, hits = 5, reasoning = 0, failed = false,
            readReported = true, writeReported = false,
        )
        assertEquals(true, state.charges.single().cacheReadReported)
        assertEquals(false, state.charges.single().cacheEvidenceComplete)
        val receipt = scopedReviewUsage(state, run).getValue("星系复核")
        assertEquals(5L, receipt.hits)
        assertEquals(0.05, receipt.hitRate!!, 0.0)
    }
}
