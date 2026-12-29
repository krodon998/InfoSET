package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ReviewOutputRecoveryTest {
    private val ids = listOf("a", "b", "c", "d", "e", "f", "g", "h")
    private val progress = ReviewProgress(
        "run", "g", 1, ids, 0, Int.MAX_VALUE, completed = 1,
        processedCursor = 2, fullReview = true, pageEnds = listOf(2, 6, 8),
        frozenMembers = ids.associateWith { setOf("g") },
        versions = ids.associateWith { 1L }, stamps = ids.associateWith { "stamp-$it" },
        originalStamps = ids.associateWith { "source-$it" },
        verified = setOf("a", "b"), ledgerIds = listOf("a", "b"),
        pendingDecision = true, changes = listOf(ReviewChange("a", "已合并", "r1")),
        receipts = listOf("r1"), batchTiming = ReviewBatchTiming(1, 1_000L, 1_000L),
    )

    @Test fun splitOnlyCurrentFrozenPageAndInvalidateOldWorkerWithoutLosingHistory() {
        val split = requireNotNull(progress.recoverOutputPage())
        assertEquals(progress.copy(pageEnds = listOf(2, 4, 6, 8), generation = 1,
            outputRecoveryAttempts = 1), split)
        assertEquals(listOf("c", "d"), split.batch)
        assertFalse(split.accepts("run", 1, 0, 0, 0))
        assertTrue(split.accepts("run", 1, 0, 0, 1))
        val restored = Json.decodeFromString(ReviewProgress.serializer(), Json.encodeToString(ReviewProgress.serializer(), split))
        assertEquals(split, restored)
        val completedHalf = restored.advance(1, emptyList(), 0)
        assertEquals(listOf("e", "f"), completedHalf.batch)
        assertEquals(progress.changes, completedHalf.changes)
        assertEquals(progress.batchTiming, completedHalf.batchTiming)
    }

    @Test fun exhaustedSingletonIsDeferredNeverVerifiedOrPublishedAndOtherPagesContinue() {
        val first = requireNotNull(progress.recoverOutputPage())
        val singleton = requireNotNull(first.recoverOutputPage()).copy(
            // Earlier successful pass may have kept this same member. A new
            // failed disposition cannot reuse its old approval as today's proof.
            verified = progress.verified + "c", retainedReasons = mapOf("c" to "independent"),
            ledgerIds = listOf("a", "b", "c"),
        )
        assertEquals(listOf("c"), singleton.batch)
        val isolated = requireNotNull(singleton.recoverOutputPage())
        assertEquals(setOf("c"), isolated.outputDeferredIds)
        assertEquals(setOf("a", "b"), isolated.verified)
        assertEquals(listOf("a", "b"), isolated.ledgerIds)
        assertTrue(isolated.retainedReasons.isEmpty())
        assertEquals(listOf("d"), isolated.batch)
        assertEquals(singleton.changes, isolated.changes)
        assertEquals(singleton.receipts, isolated.receipts)
        assertEquals(singleton.batchTiming, isolated.batchTiming)
        assertEquals(singleton.completed + 1, isolated.completed)
        assertEquals(singleton.skipped + 1, isolated.skipped)
        assertTrue(isolated.globalDecisionDeferred)
        assertTrue(isolated.summary.contains("1 项待再次复核"))
        val done = isolated.copy(completed = isolated.total, processedCursor = ids.size,
            ledgerCursor = 2, pendingDecision = false)
        assertTrue(done.label.contains("部分复核完成"))
        assertTrue(done.label.contains("账本/总决策保留"))
    }

    @Test fun refusesPreparedIncrementalUnfrozenAndNonAtomStagesAndCapsRetries() {
        assertNull(progress.copy(prepared = emptyList()).recoverOutputPage())
        assertNull(progress.copy(pendingPreparationMillis = 1L).recoverOutputPage())
        assertNull(progress.copy(fullReview = false).recoverOutputPage())
        assertNull(progress.copy(frozenMembers = progress.frozenMembers - "d").recoverOutputPage())
        assertNull(progress.copy(paused = true).recoverOutputPage())
        assertNull(progress.copy(completed = progress.total, processedCursor = ids.size).recoverOutputPage())
        val capped = progress.copy(outputRecoveryAttempts = MAX_REVIEW_OUTPUT_RECOVERIES)
        val paused = requireNotNull(capped.recoverOutputPage())
        assertTrue(paused.paused)
        assertTrue(paused.failure.contains("上限"))
        assertEquals(capped.pageEnds, paused.pageEnds)
        assertEquals(capped.completed, paused.completed)
        assertEquals(capped.outputRecoveryAttempts, paused.outputRecoveryAttempts)
        assertEquals(capped.changes, paused.changes)
    }
}
