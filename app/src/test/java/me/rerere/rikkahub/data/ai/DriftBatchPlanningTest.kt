package me.rerere.rikkahub.data.ai

import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class DriftBatchPlanningTest {
    @Test fun explicitDriftSelectionDoesNotChangeMixedOrLedgerDeltaSemantics() {
        val selected = listOf("one", "two")
        assertTrue(useDynamicDriftBatching(true, false, selected, selected.toSet()))
        assertFalse(useDynamicDriftBatching(true, true, selected, selected.toSet()))
        assertFalse(useDynamicDriftBatching(true, false, selected, setOf("one")))
        assertFalse(useDynamicDriftBatching(false, false, selected, selected.toSet()))
        assertFalse(useDynamicDriftBatching(true, false, emptyList(), emptySet()))
    }
    private fun atom(n: Int, statement: String = "蓝色", excerpt: String? = "原话") =
        MemoryAtom("00000000-0000-0000-0000-${n.toString().padStart(12, '0')}", "synthetic", statement,
            sourceExcerpt = excerpt, createdAt = 1, updatedAt = 2)

    @Test fun outputAndContextCapsDecideCapacityNotFixedCount() {
        val model = Model(contextLength = 65_536, maxOutputTokens = 8_192)
        val tiny = List(120) { atom(it) }
        val dense = List(120) { atom(it, "星".repeat(900), "证据".repeat(2400)) }
        val smallPlan = tiny.driftBatchPlan(listOf(model))
        val densePlan = dense.driftBatchPlan(listOf(model))
        assertTrue(smallPlan.pages.first().rows.size > 16)
        assertTrue(densePlan.pages.first().rows.size < smallPlan.pages.first().rows.size)
        assertTrue(densePlan.pages.size > smallPlan.pages.size)
        assertEquals(tiny, smallPlan.pages.flatMap { it.rows })
        assertEquals(dense, densePlan.pages.flatMap { it.rows })
        assertEquals(0, smallPlan.blockedPages)
        assertEquals(0, densePlan.blockedPages)
        val hugeWindow = model.copy(contextLength = 1_000_000, maxOutputTokens = 65_536)
        assertEquals(65_536, tiny.driftBatchPlan(listOf(hugeWindow)).limits.outputTokens)
        assertEquals(120, tiny.driftBatchPlan(listOf(hugeWindow)).pages.single().rows.size)
        assertTrue(dense.driftBatchPlan(listOf(hugeWindow)).pages.first().rows.size > densePlan.pages.first().rows.size)
        for (page in (smallPlan.pages + densePlan.pages)) {
            assertTrue(page.outputTokens <= smallPlan.limits.outputTokens)
            assertTrue(page.inputTokens + page.outputTokens + page.receiptTokens + 256 <= model.contextLength)
        }
    }

    @Test fun unknownOutputIsOnlyPlanningAndRealFallbackRouteIsRespected() {
        val tiny = List(100) { atom(it) }
        assertTrue(tiny.driftBatchPlan(emptyList()).pages.first().rows.size > 16)
        val primary = Model(contextLength = 65_536, maxOutputTokens = 8_192)
        val fallback = Model(contextLength = 24_000, maxOutputTokens = 2_048)
        val plan = tiny.driftBatchPlan(listOf(primary, fallback))
        assertEquals(2_048, plan.limits.outputTokens)
        assertEquals(24_000, plan.limits.contextTokens)
        assertTrue(plan.pages.all { it.fits && it.rows.size <= 16 })
        assertEquals(tiny, plan.pages.flatMap { it.rows })
        val full = List(323) { atom(it) }
        val configured = Model(contextLength = 1_000_000, maxOutputTokens = 65_536)
        assertEquals(full, full.driftBatchPlan(listOf(configured)).pages.single().rows)
        val inputLimited = full.driftBatchPlan(listOf(configured), 3000, 6000)
        assertTrue(inputLimited.pages.all { it.inputTokens <= 6000 })
        assertEquals(full, inputLimited.pages.flatMap { it.rows })
    }

    @Test fun impossiblePageRemainsExplicitlyBlockedRatherThanTruncatingOrDroppingEvidence() {
        val dense = listOf(atom(0, "星".repeat(900), "证据".repeat(2400)))
        val plan = dense.driftBatchPlan(listOf(Model(contextLength = 4_096, maxOutputTokens = 1_024)), 2_048)
        assertEquals(1, plan.blockedPages)
        assertEquals(0, plan.estimatedRequests)
        assertEquals(dense, plan.pages.single().rows)
    }

    @Test fun fiveThousandTinyAtomsPlanInLinearTraversalAndFewerPages() {
        val rows = List(5_000) { atom(it) }
        val start = System.nanoTime()
        val plan = rows.driftBatchPlan(listOf(Model(contextLength = 65_536, maxOutputTokens = 8_192)))
        val elapsed = (System.nanoTime() - start) / 1_000_000L
        assertEquals(5_000, plan.atomCount)
        assertEquals(0, plan.blockedPages)
        assertEquals(rows, plan.pages.flatMap { it.rows })
        assertTrue("pages=${plan.estimatedRequests}", plan.estimatedRequests < 125)
        assertTrue("planner elapsed ${elapsed}ms", elapsed < 10_000)
    }
}
