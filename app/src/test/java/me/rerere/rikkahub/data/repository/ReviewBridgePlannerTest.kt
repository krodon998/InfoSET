package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class ReviewBridgePlannerTest {
    private fun atom(id: String, text: String, relation: List<String> = emptyList(), library: String = "library") =
        MemoryAtom(id, library, text, createdAt = 1L, updatedAt = 1L, relations = relation)

    @Test fun requiresStrongIndependentSignalsAndNeverRecomparesKnownPagePairs() {
        val a = atom("a", "Telescope lunar cartography")
        val b = atom("b", "Telescope lunar observation")
        val c = atom("c", "Sapphire cabinet")
        val d = atom("d", "Sapphire drawer")
        val e = atom("e", "Completely unrelated")
        val f = atom("f", "Other distinct text", listOf("e"))
        val unrelated = atom("x", "Telescope lunar observation", library = "foreign")
        val rows = listOf(a, b, c, d, e, f, unrelated)
        val pages = rows.map { listOf(it.id) }
        val plan = reviewBridgePlan(rows, pages, semantic = mapOf("c" to listOf("d"), "a" to listOf("e")))
        val selected = plan.pages.flatten()
        assertEquals(setOf("a", "b", "c", "d", "e", "f"), selected.toSet())
        assertEquals(selected.size, selected.distinct().size)
        assertFalse("x" in selected)
        assertEquals(3, plan.scheduledPairs)
        assertEquals(1, reviewBridgePlan(listOf(c, d), listOf(listOf("c"), listOf("d")),
            semantic = mapOf("c" to listOf("d"))).scheduledPairs)
        assertTrue(reviewBridgePlan(listOf(c, d), listOf(listOf("c"), listOf("d"))).pages.isEmpty())
        assertTrue(reviewBridgePlan(listOf(a, b), listOf(listOf("a", "b"))).pages.isEmpty())
        assertTrue(reviewBridgePlan(listOf(a, e), listOf(listOf("a"), listOf("e")),
            semantic = mapOf("a" to listOf("e"))).pages.isEmpty())
        assertTrue(reviewBridgePlan(listOf(a, b), listOf(listOf("a"))).pages.isEmpty())
    }

    @Test fun fiveThousandMembersStayBoundedAndPackDisjointNewPairs() {
        val count = 5000
        val pairs = (0 until 80).associate { it * 32 to 2500 + it * 16 }
        val rows = List(count) { i ->
            atom("atom-$i", "Daily uniquelexeme$i",
                pairs[i]?.let { listOf("atom-$it") }.orEmpty())
        }
        val prior = rows.map { it.id }.chunked(16)
        val priorPage = prior.flatMapIndexed { index, ids -> ids.map { it to index } }.toMap()
        val result = reviewBridgePlan(rows, prior)
        assertTrue(result.candidatePairs >= 70)
        assertTrue(result.scheduledPairs > 0 && result.scheduledPairs < result.candidatePairs)
        assertTrue(result.pages.size <= MAX_REVIEW_BRIDGE_PAGES)
        val used = result.pages.flatten()
        assertTrue(used.size <= MAX_REVIEW_BRIDGE_ATOMS)
        assertEquals(used.size, used.distinct().size)
        assertTrue(result.pages.all { page -> page.map(priorPage::getValue).distinct().size == page.size })
        assertTrue(result.pages.any { it.size > 2 })
        assertEquals(result, reviewBridgePlan(rows, prior))
    }

    @Test fun zeroSignalsOrInsufficientRouteBudgetCreatesNoAdditionalRequest() {
        val a = atom("a", "Telescope lunar cartography")
        val b = atom("b", "Telescope lunar observation")
        val prior = listOf(listOf("a"), listOf("b"))
        val budget = ReviewPageBudget.fromModels(listOf(32_768 to 1800), 0)
        val blocked = reviewBridgePlan(listOf(a, b), prior, budget = budget)
        assertEquals(1, blocked.candidatePairs)
        assertEquals(0, blocked.scheduledPairs)
        assertTrue(blocked.pages.isEmpty())
        val noSignal = reviewBridgePlan(listOf(a, b.copy(statement = "Unrelated divergent material")), prior)
        assertEquals(0, noSignal.candidatePairs)
        assertTrue(noSignal.pages.isEmpty())
    }
}
