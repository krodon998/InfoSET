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
        assertTrue(done.label.contains("账本保留"))
        assertFalse(done.label.contains("总决策"))
        assertEquals("账本待核", done.stageLabels[1])
        assertEquals("整理待核", done.stageLabels[2])
    }

    @Test fun refusesPreparedIncrementalUnfrozenAndNonAtomStages() {
        assertNull(progress.copy(prepared = emptyList()).recoverOutputPage())
        assertNull(progress.copy(pendingPreparationMillis = 1L).recoverOutputPage())
        assertNull(progress.copy(fullReview = false).recoverOutputPage())
        assertNull(progress.copy(frozenMembers = progress.frozenMembers - "d").recoverOutputPage())
        assertNull(progress.copy(paused = true).recoverOutputPage())
        assertNull(progress.copy(completed = progress.total, processedCursor = ids.size).recoverOutputPage())
        val afterMany = progress.copy(outputRecoveryAttempts = 32)
        val smaller = requireNotNull(afterMany.recoverOutputPage())
        assertFalse(smaller.paused)
        assertTrue(smaller.batch.size < afterMany.batch.size)
        assertEquals(33, smaller.outputRecoveryAttempts)
        assertEquals(afterMany.changes, smaller.changes)
    }
    @Test fun strictLengthReceiptOrUnsentCapacityOnlyAndFiniteLargeLibraryRecovery() {
        assertTrue(reviewLengthMaySplit("length", 4096))
        assertTrue(reviewLengthMaySplit("incomplete:max_output_tokens", 4096))
        for (reason in listOf(null, "", "stop", "content_filter", "safety", "incomplete", "unknown")) {
            assertFalse(reviewLengthMaySplit(reason, 4096))
        }
        assertFalse(reviewLengthMaySplit("length", null))
        assertFalse(reviewLengthMaySplit("length", 0))
        assertTrue(ReviewPageOutputFailure("unsent", sent = false).maySplit)
        assertFalse(ReviewPageOutputFailure("malformed output").maySplit)
        val wide = (0 until 64).map { "row$it" }
        var p = ReviewProgress("wide", "g", 1, wide, 0, Int.MAX_VALUE, fullReview = true,
            pageEnds = listOf(16,32,48,64), frozenMembers = wide.associateWith { setOf("g") })
        var splits = 0
        while (p.processedStart < wide.size) {
            if (p.batch.size > 1) {
                val size = p.batch.size
                p = requireNotNull(p.recoverOutputPage())
                assertTrue(!p.paused && p.batch.size < size)
                splits++
            } else p = p.advance(p.completed, emptyList(), 0)
        }
        assertEquals(60, splits)
        assertEquals(60, p.outputRecoveryAttempts)
        assertEquals(wide.size, p.processedStart)
        assertTrue(p.outputDeferredIds.isEmpty())
    }
}
