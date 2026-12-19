package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.*
import org.junit.Test

class CompressionWindowTest {
    @Test fun fullRangeCompressesAllVisibleRowsWithoutPendingCalls() {
        val w = CompressionWindow(105, -1, intArrayOf())
        assertEquals(CompressionPlan(105, 0, true), w.plan(w.rawTail(0)))
    }

    @Test
    fun noNewMessagesAfterCheckpoint() {
        assertFalse(CompressionWindow(0, -1, intArrayOf()).plan(0).enabled)
        assertFalse(CompressionWindow(2, -1, intArrayOf(0, 1)).ready)
    }

    @Test
    fun keepOnlyTheRequestedTail() {
        val w = CompressionWindow(12, -1, intArrayOf())
        assertEquals(CompressionPlan(9, 3, true), w.plan(w.rawTail(3)))
        assertFalse(w.plan(12).enabled)
        assertFalse(w.plan(-1).enabled)
    }

    @Test
    fun doNotSendPendingToolsForCompression() {
        val w = CompressionWindow(12, 8, intArrayOf())
        assertFalse(w.plan(3).enabled)
        assertEquals(4, w.rawTail(0))
        assertEquals(CompressionPlan(8, 4, true), w.plan(4))
        assertFalse(CompressionWindow(12, 0, intArrayOf()).ready)
    }

    @Test
    fun countMessagesWithoutLeakingDeletedSlots() {
        val w = CompressionWindow(12, 9, intArrayOf(0, 3, 6, 8, 11))
        assertEquals(7, w.count)
        assertEquals(CompressionPlan(5, 2, true), w.plan(w.rawTail(2)))
        assertEquals(CompressionPlan(4, 3, true), w.plan(w.rawTail(3)))
        assertFalse(w.plan(11).enabled)
    }

    @Test
    fun visibleRangeRoundTripsThroughRepositoryOffsets() {
        for (pending in -1..12) {
            val w = CompressionWindow(13, pending, intArrayOf(0, 2, 4, 5, 9, 11))
            if (!w.ready) continue
            for (n in w.plan(w.requiredTail).kept until w.count) {
                val plan = w.plan(w.rawTail(n))
                assertTrue(plan.enabled)
                assertEquals(n, plan.kept)
                assertEquals(w.count - n, plan.summarized)
            }
        }
    }
}
