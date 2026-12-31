package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class ReviewUncertaintyTest {
    private val page = ReviewProgress("run", "g", 1, listOf("old", "a", "b", "next"),
        0, Int.MAX_VALUE, fullReview = true, pageEnds = listOf(1, 3, 4),
        completed = 1, processedCursor = 1, pendingDecision = true,
        frozenMembers = listOf("old", "a", "b", "next").associateWith { setOf("g") },
        receipts = listOf("first"), changes = listOf(ReviewChange("old", "已改写", "first")),
        verified = setOf("old"), ledgerIds = listOf("old"), generation = 3)

    @Test fun encryptedSnapshotPayloadKeepsDispatchFenceAcrossRestartAndRequiresExplicitRetry() {
        val dispatched = page.markUncertain(ReviewUncertainWork.MODEL_DISPATCH)
        val restored = Json.decodeFromString(ReviewProgress.serializer(),
            Json.encodeToString(ReviewProgress.serializer(), dispatched))
        assertEquals(dispatched, restored)
        assertNull(restored.recoverOutputPage())
        val paused = restored.pauseForUncertain()
        assertTrue(paused.paused)
        assertTrue(paused.failure.contains("不会自动重发"))
        assertFalse(paused.accepts("run", 1, 0, 0, 3))
        val retried = paused.confirmUncertainModelRetry()
        assertNull(retried.uncertainWork)
        assertFalse(retried.paused)
        assertEquals(page.batch, retried.batch)
        assertEquals(page.receipts, retried.receipts)
        assertTrue(retried.generation > paused.generation)
    }

    @Test fun onlyCertainLocalRefusalsReleaseASingleFullPageDispatchFence() {
        val inFlight = page.markUncertain(ReviewUncertainWork.MODEL_DISPATCH)
        val denied = inFlight.pauseAfterDispatchFailure("本次预留将超过今日记忆预算", definitelyUnsent = true)
        assertTrue(denied.paused)
        assertNull(denied.uncertainWork)
        assertTrue(denied.failure.contains("预算"))
        assertEquals(ReviewUncertainWork.MODEL_DISPATCH, inFlight.pauseAfterDispatchFailure("timeout", false).uncertainWork)
        assertEquals(ReviewUncertainWork.MODEL_DISPATCH,
            inFlight.copy(fullReview = false).pauseAfterDispatchFailure("预算", true).uncertainWork)
        assertEquals(ReviewUncertainWork.ROOM_APPLY,
            page.markUncertain(ReviewUncertainWork.ROOM_APPLY).pauseAfterDispatchFailure("预算", true).uncertainWork)
    }

    @Test fun pairedTransfersOnlyAdvanceRevisionsFromOwnContiguousTransactions() {
        val chain = ReviewTransferRevisions()
        val frozen = ReviewNote("a", 10, destination = "C", destinationVersion = 8, moveFromId = "B", moveFromRevision = 3)
        chain.afterCommit("B", 3, 4); chain.afterCommit("C", 8, 9)
        assertEquals(4, chain.rebase(frozen).moveFromRevision)
        assertEquals(9, chain.rebase(frozen).destinationVersion)
        chain.afterCommit("C", 11, 12) // an external write between the two is not our grant
        assertEquals(9, chain.rebase(frozen).destinationVersion)
        assertEquals(7, chain.rebase(frozen.copy(destinationVersion = 7)).destinationVersion)
    }

    @Test fun roomAmbiguityCannotBeReDispatchedAndDeferredPageDoesNotInventReceipts() {
        val applying = page.copy(prepared = listOf(ReviewNote("a", 1, merge = "b")),
            pendingPreparationMillis = 5_000L, verified = setOf("old", "a", "b"),
            ledgerIds = listOf("old", "a", "b"))
            .markUncertain(ReviewUncertainWork.ROOM_APPLY).pauseForUncertain()
        assertTrue(applying.failure.contains("不会自动再次写入"))
        assertTrue(runCatching { applying.confirmUncertainModelRetry() }.isFailure)
        val skipped = applying.deferUncertainPage()
        assertNull(skipped.prepared)
        assertNull(skipped.uncertainWork)
        assertEquals(setOf("a", "b"), skipped.outputDeferredIds)
        assertEquals(setOf("a", "b"), skipped.uncertainRoomIds)
        assertEquals(setOf("old"), skipped.verified)
        assertEquals(listOf("old"), skipped.ledgerIds)
        assertEquals(page.receipts, skipped.receipts)
        assertEquals(page.changes, skipped.changes)
        assertEquals(page.batchTiming, skipped.batchTiming)
        assertEquals(listOf("next"), skipped.batch)
        assertTrue(skipped.globalDecisionDeferred)
        assertTrue(skipped.summary.contains("回执待核对"))
    }
}
