package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class CrossGalaxyDecisionPlannerTest {
    private val completed = ReviewProgress("completed", "g", 1, listOf("a"), 0, Int.MAX_VALUE,
        completed = 1, processedCursor = 1, fullReview = true, pageEnds = listOf(1),
        frozenMembers = mapOf("a" to setOf("g")), verified = setOf("a"),
        retainedReasons = mapOf("a" to "independent"), originalStamps = mapOf("a" to "proof"),
        globalDecisionDeferred = true)

    @Test fun onlyCompletedScopedFullReviewCanContributeNotAnUncertainOrWholeLibraryRun() {
        // A scoped review legitimately leaves the global decision deferred;
        // that is exactly why its independent local completion is reusable.
        assertTrue(completed.isCompletedScopedDecisionInput())
        assertFalse(completed.copy(fullReview = false).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(wholeLibrary = true).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(paused = true).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(pendingDecision = true).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(uncertainWork = ReviewUncertainWork.MODEL_DISPATCH).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(outputDeferredIds = setOf("a")).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(historyInvalidatedIds = setOf("a")).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(uncertainRoomIds = setOf("a")).isCompletedScopedDecisionInput())
        assertFalse(completed.copy(frozenMembers = emptyMap()).isCompletedScopedDecisionInput())
    }
}
