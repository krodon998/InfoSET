package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class IncrementalReviewTest {
    private val rows = (1..3000).map { ReviewIdentity("s$it", "v$it", listOf("k$it")) }
    private val index = ReviewIndex("p", rows.associate { it.id to it.stamp })

    @Test fun changedLedgerOnlyRevisitsDeltasAndBoundedReplacementCandidates() {
        val old = (1..80).map { "v$it" }.toSet()
        val current = old.filterNot { it == "v40" } + "new"
        val kept = setOf("v1", "v2")
        val delta = requireNotNull(changedLedgerInputs(old, current, kept, 0)).map { current[it] }.toSet()
        assertEquals(setOf("v1", "v2", "new"), delta)
        assertEquals(7, requireNotNull(changedLedgerInputs(old, current, kept, 1)).size)
    }

    @Test fun noChangesAndOnlyEightChanges() {
        assertTrue(incrementalReview(rows, index, "p").isEmpty())
        val added = (1..8).map { ReviewIdentity("new$it", "1", listOf("k$it")) }
        val selected = incrementalReview(rows + added, index, "p")
        assertEquals(16, selected.size)
        assertTrue(selected.containsAll(added.map { it.id }))
        assertFalse("s9" in selected)
        assertEquals(3000, incrementalReview(rows, index, "new policy").size)
    }

    @Test fun invalidationAndApprovalCannotBeReused() {
        val updated = index.committed("p", setOf("s1", "s2", "s3"), listOf("s1", "s2"),
            mapOf("s1" to "v1", "s2" to "v2"), setOf("s2"))
        assertEquals(setOf("s1", "s3"), updated.stamps.keys)
        assertEquals(setOf("s1", "s2"), incrementalReview(
            listOf(rows[0].copy(stamp = "edited"), rows[1], rows[2]), updated, "p"))
    }

    @Test fun ledgersCarryOnlyPriorWinnersAndNewEvidence() {
        val old = setOf("a", "b", "c")
        assertEquals(listOf(1, 3), addedLedgerInputs(old, listOf("a", "b", "c", "d"), setOf("b")))
        assertNull(addedLedgerInputs(old, listOf("a", "changed", "c", "d"), setOf("a")))
        assertNull(addedLedgerInputs(old, listOf("b", "c"), setOf("b")))
        assertNull(addedLedgerInputs(old, listOf("a", "b", "c", "d"), setOf("not-live")))
    }
}
