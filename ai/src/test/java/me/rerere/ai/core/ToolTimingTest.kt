package me.rerere.ai.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.rerere.ai.ui.TurnTiming
import org.junit.Assert.*
import org.junit.Test

class ToolTimingTest {
    @Test
    fun nestedNetworkIsInclusiveAndFailuresEndTheirOwnSpans() = runBlocking {
        var clock = 0L
        val timing = ToolTiming(nanos = { clock })
        withContext(timing) {
            timedToolStage(ToolTiming.Stage.COMPILE) { clock += 6_000 }
            timedToolStage(ToolTiming.Stage.EXECUTE) {
                clock += 5_000
                val failure = runCatching {
                    timedToolStage(ToolTiming.Stage.NETWORK) {
                        clock += 17_000
                        throw CancellationException("private")
                    }
                }
                assertTrue(failure.exceptionOrNull() is CancellationException)
            }
        }
        val snap = timing.snapshot()
        assertEquals(6L, snap.compileUs)
        assertEquals(22L, snap.executeUs)
        assertEquals(17L, snap.networkUs)
        assertEquals(1, snap.networkRequests)
        assertFalse(snap.toString().contains("private"))
    }

    @Test
    fun oneBatchSurvivesRestartWithoutDoubleCountingOrRecompiling() {
        val before = TurnTiming(compilations = 1, awaitingSinceMs = 1_000)
        val timing = ToolTiming(before, 1_240)
        timing.reusedProjection()
        val resumed = ToolTiming(timing.snapshot(), 2_000).snapshot()
        assertEquals(240L, resumed.approvalMs)
        assertEquals(1, resumed.approvalBatches)
        assertEquals(1, resumed.compilations)
        assertEquals(1, resumed.projectionReuses)
        assertNull(resumed.awaitingSinceMs)
        assertEquals(0L, ToolTiming(before, 500).snapshot().approvalMs)
    }

    @Test
    fun aFailedOrCompletedStreamCountsOnlyOneFirstResponse() {
        var clock = 0L
        val timing = ToolTiming(nanos = { clock })
        val first = timing.start(ToolTiming.Stage.MODEL_WAIT)
        clock += 88_000
        first.end()
        clock += 150_000
        first.end()
        assertEquals(1, timing.snapshot().modelAttempts)
        assertEquals(88L, timing.snapshot().modelWaitUs)
    }
}
