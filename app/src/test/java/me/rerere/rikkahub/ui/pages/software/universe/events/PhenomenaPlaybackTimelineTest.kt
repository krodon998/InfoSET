package me.rerere.rikkahub.ui.pages.software.universe.events

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhenomenaPlaybackTimelineTest {
    private val duration = 2_200L
    private val event = "burst"

    private data class Outcome(val completed: Boolean, val time: Long, val progress: Float)

    /** The actual failing route uses a 16ms clock and paints once per 48ms. */
    private fun simulate(drawEveryTicks: Int, stopDrawingAfterMs: Long? = null): Outcome {
        val timeline = PhenomenaPlaybackTimeline(duration, 0L)
        val receipt = PhenomenaPlaybackReceipt().apply { begin(event) }
        var progress = 0f
        for (tick in 1..600) {
            val now = tick * 16L
            val nanos = now * 1_000_000L
            if (tick % drawEveryTicks == 0 && (stopDrawingAfterMs == null || now <= stopDrawingAfterMs)) {
                receipt.painted(event, progress)
            }
            if (timeline.deadlineExceeded(nanos)) return Outcome(false, now, progress)
            if (receipt.acknowledged(event, progress)) {
                if (progress >= 1f) return Outcome(receipt.completed(event), now, progress)
                progress = timeline.nextAfterPaint(progress, nanos)
            } else if (timeline.stalledWaitingForPaint(nanos)) {
                return Outcome(false, now, progress)
            }
        }
        error("Playback escaped its deadline")
    }

    @Test
    fun normalCadenceAndOneDrawPerThreeClockFramesBothFinishWithActualReceipts() {
        val normal = simulate(1)
        val slow = simulate(3)
        assertTrue(normal.completed)
        assertTrue(slow.completed)
        assertEquals(1f, normal.progress)
        assertEquals(1f, slow.progress)
        assertTrue("Lost draw intervals prolonged the effect: " + slow.time, slow.time in 2_200L..2_400L)
    }

    @Test
    fun economicalSlowPainterStillFinishesInsideBoundWithoutSkippingTheMiddle() {
        val verySlow = simulate(12)
        assertTrue(verySlow.completed)
        assertEquals(1f, verySlow.progress)
        assertTrue(verySlow.time in 2_200L..4_800L)
    }

    @Test
    fun trueDrawStallDoesNotInventProgressOrCompletion() {
        val stalled = simulate(3, stopDrawingAfterMs = 480L)
        assertFalse(stalled.completed)
        assertTrue(stalled.progress in .1f..0.3f)
        assertTrue(stalled.time in 880L..1_000L)
    }

    @Test
    fun sporadicRenderingReleasesInputAtDeadlineAndDoesNotSpendReceipt() {
        val sporadic = simulate(24) // 384ms between paints, not a healthy animation
        assertFalse(sporadic.completed)
        assertTrue(sporadic.progress < 1f)
        assertTrue(sporadic.time in 4_800L..4_900L)
    }
}
