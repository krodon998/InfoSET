package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class ReviewPagePlanningTest {
    @Test fun longStatementCannotMasqueradeAsReviewedByTruncatingItsTail() {
        val long = atom("long", statement = "事实材料。".repeat(2_000) + "但是明确否认。")
        val budget = ReviewPageBudget.fromModels(listOf(8_192 to 2_048), 1_000)
        assertTrue(budget.fits(reviewPageDemand(long.copy(statement = long.statement.take(800)))))
        assertFalse(budget.fits(reviewPageDemand(long)))
        assertTrue(runCatching { reviewCandidatePages(listOf(long), budget = budget) }.exceptionOrNull() is ReviewPagePlanningException)
        assertTrue(runCatching { planConsecutiveReviewPages(listOf(long), budget) }.exceptionOrNull() is ReviewPagePlanningException)
        assertTrue(runCatching { budget.requireOutboundFits(1_000, reviewPageDemand(long)) }.exceptionOrNull() is ReviewPagePlanningException)
    }
    private fun atom(id: String, statement: String = id, excerpt: String? = null,
        relations: List<String> = emptyList(), library: String = "fixture") = MemoryAtom(
        id = id, memoryId = library, statement = statement, sourceExcerpt = excerpt,
        relations = relations, createdAt = 0, updatedAt = 1)

    @Test fun candidateAndConsecutivePlannersShareInputOutputAndScopeLimits() {
        val rows = (0 until 70).map { atom("id$it", excerpt = "原话证据".repeat(it % 12)) } +
            (0 until 35).map { atom("other$it", library = "other") }
        val budget = ReviewPageBudget.fromModels(listOf(32_768 to 4_096, 128_000 to 32_768), 2_000)
        assertEquals(32_768, budget.contextTokens)
        assertEquals(4_096, budget.outputTokens)
        val byId = rows.associateBy { it.id }
        val candidate = reviewCandidatePages(rows, budget = budget).map { it.map(byId::getValue) }
        val consecutive = planConsecutiveReviewPages(rows, budget) { _, _ -> true }
        for (pages in listOf(candidate, consecutive)) {
            assertEquals(rows.size, pages.flatten().size)
            assertEquals(rows.map { it.id }.toSet(), pages.flatten().map { it.id }.toSet())
            assertTrue(pages.all { page -> page.map { it.memoryId }.distinct().size == 1 && budget.fits(reviewPageDemand(page)) })
        }
        assertEquals(rows.map { it.id }, consecutive.flatten().map { it.id })
        // Per-atom kept/action allowance, not merely statement length, bounds the page.
        assertTrue(candidate.all { it.size <= 13 })
    }

    @Test fun oversizedSingletonNeverReturnsAnIncompletePlanAndActualOutboundMustFit() {
        val small = ReviewPageBudget.fromModels(listOf(8_192 to 2_048), 1_000)
        val oversized = atom("private-fixture", statement = "记忆".repeat(400), excerpt = "原话".repeat(2400))
        assertFalse(small.fits(reviewPageDemand(oversized)))
        for (failure in listOf(
            runCatching { reviewCandidatePages(listOf(atom("ok"), oversized), budget = small) }.exceptionOrNull(),
            runCatching { planConsecutiveReviewPages(listOf(atom("ok"), oversized), small) }.exceptionOrNull(),
        )) {
            assertTrue(failure is ReviewPagePlanningException)
            assertFalse(failure!!.message.orEmpty().contains("private-fixture"))
        }
        val one = reviewPageDemand(atom("ok"))
        small.requireOutboundFits(2_000, one)
        assertTrue(runCatching { small.requireOutboundFits(6_000, one) }.exceptionOrNull() is ReviewPagePlanningException)
        val unknown = ReviewPageBudget.fromModels(listOf(128_000 to null), 1_000)
        assertTrue(unknown.maxAtoms <= 16)
    }

    @Test fun fiveThousandFrozenRowsCompareLegacyAndRouteAwarePlans() {
        val n = 1000
        val old = (0 until n).map { atom("old$it") }
        val transition = (0 until n).map { atom("transition$it", relations = listOf(old[it].id)) }
        val recent = (0 until n).map { atom("recent$it", relations = listOf(transition[it].id)) }
        val noise = (0 until 2*n).map { atom("noise$it") }
        val rows = old + transition + recent + noise
        val legacyStart = System.nanoTime()
        val legacy = reviewCandidatePages(rows)
        val legacyMs = (System.nanoTime() - legacyStart) / 1_000_000
        val route = ReviewPageBudget.fromModels(listOf(128_000 to 16_384), fixedInputTokens = 12_000)
        val routeStart = System.nanoTime()
        val adaptive = reviewCandidatePages(rows, budget = route)
        val routeMs = (System.nanoTime() - routeStart) / 1_000_000
        val byId = rows.associateBy { it.id }
        val consecutive = planConsecutiveReviewPages(adaptive.flatten().map(byId::getValue), route)
        fun intact(pages: List<List<String>>): Int {
            val location = pages.flatMapIndexed { page, ids -> ids.map { it to page } }.toMap()
            return (0 until n).count { location[old[it].id] == location[transition[it].id] &&
                location[old[it].id] == location[recent[it].id] }
        }
        println("5k route planning only: legacy=${legacy.size} pages/${legacyMs}ms, adaptive=${adaptive.size} pages/${routeMs}ms; " +
            "intact chains=${intact(legacy)}/${intact(adaptive)}")
        assertEquals(325, legacy.size)
        assertTrue(adaptive.size < legacy.size)
        assertEquals(n, intact(legacy))
        assertEquals(n, intact(adaptive))
        for (pages in listOf(legacy, adaptive, consecutive.map { page -> page.map { it.id } })) {
            assertEquals(5_000, pages.flatten().size)
            assertEquals(rows.map { it.id }.toSet(), pages.flatten().toSet())
        }
        assertTrue(adaptive.all { route.fits(reviewPageDemand(it.map(byId::getValue))) })
        assertTrue(consecutive.all { route.fits(reviewPageDemand(it)) })
    }
}
