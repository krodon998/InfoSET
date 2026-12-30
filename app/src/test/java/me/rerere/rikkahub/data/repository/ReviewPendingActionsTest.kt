package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class ReviewPendingActionsTest {
    @Test fun onlyCompletedSeparateModelPageMayBeHandledWithoutReplay() {
        val p = ReviewProgress("test","galaxy",1,listOf("a","b","c","d"),0,4,
            completed=1,processedCursor=2,paused=true,pendingDecision=true,
            uncertainWork=ReviewUncertainWork.MODEL_DISPATCH)
        assertTrue(p.allowsLocalPendingAction(setOf("a","b")))
        assertFalse(p.allowsLocalPendingAction(setOf("b","c")))
        assertFalse(p.allowsLocalPendingAction(setOf("x")))
        assertFalse(p.copy(carryIds=listOf("a")).allowsLocalPendingAction(setOf("a")))
        assertFalse(p.copy(uncertainRoomIds=setOf("a")).allowsLocalPendingAction(setOf("a")))
        assertFalse(p.copy(outputDeferredIds=setOf("a")).allowsLocalPendingAction(setOf("a")))
        assertFalse(p.copy(prepared=listOf(ReviewNote("c",1))).allowsLocalPendingAction(setOf("a")))
        assertFalse(p.copy(uncertainWork=ReviewUncertainWork.ROOM_APPLY).allowsLocalPendingAction(setOf("a")))
        assertFalse(p.copy(paused=false).allowsLocalPendingAction(setOf("a")))
        assertFalse(p.copy(pauseRequested=true).allowsLocalPendingAction(setOf("a")))
    }
}
