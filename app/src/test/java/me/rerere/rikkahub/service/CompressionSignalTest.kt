package me.rerere.rikkahub.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompressionSignalTest {
    @Test
    fun durableBackgroundDeliveryIsLiveOnlyAndNeverOwnsForeground() = runBlocking {
        val signal = CompressionSignal()
        signal.checkpointCommitted("before-visit", background = true)
        assertNull(withTimeoutOrNull(60L) { signal.backgroundLandings.first() })
        val socket = async(start = CoroutineStart.UNDISPATCHED) { signal.backgroundLandings.first() }
        val waiter = CompletableDeferred<String?>()
        val foreground = launch(start = CoroutineStart.UNDISPATCHED) {
            signal.track(setOf("new-messages")) { waiter.await() }
        }
        val front = signal.state.value
        signal.checkpointCommitted("persisted-old-boundary", background = true)
        assertEquals("persisted-old-boundary", socket.await())
        assertEquals(front, signal.state.value)
        signal.checkpointCommitted("superseded-manual", false, (front?.token ?: 0L) - 1)
        assertEquals(front, signal.state.value)
        waiter.complete(null)
        foreground.join()
        assertNull(withTimeoutOrNull(60L) { signal.backgroundLandings.first() })
    }

    @Test
    fun durableManualSuccessKeepsItsRealIdDespiteLaterBookkeepingFailure() = runBlocking {
        val signal = CompressionSignal()
        runCatching {
            signal.track(setOf("old")) {
                signal.checkpointCommitted("verified-row-id", false, signal.state.value?.token)
                error("subsequent runtime bookkeeping, not checkpoint storage")
            }
        }
        assertEquals("verified-row-id", signal.state.value?.checkpointId)
        assertEquals(true, signal.state.value?.success)
    }

    @Test
    fun reservationIsExactAndNotASuccessUntilDurableCommit() = runBlocking {
        val signal = CompressionSignal()
        signal.checkpointStaged("failed")
        assertEquals("failed", signal.stagedCheckpoint.value)
        assertEquals("failed", signal.preparedCheckpoint.value)
        assertNull(withTimeoutOrNull(50L) { signal.backgroundLandings.first() })
        signal.checkpointAborted("different-id")
        assertEquals("failed", signal.stagedCheckpoint.value)
        signal.checkpointAborted("failed")
        assertNull(signal.stagedCheckpoint.value)
        assertNull(signal.preparedCheckpoint.value)
        signal.checkpointStaged("actual")
        val receipt = async(start = CoroutineStart.UNDISPATCHED) { signal.backgroundLandings.first() }
        signal.checkpointCommitted("actual", background = true)
        assertEquals("actual", receipt.await())
        assertNull(signal.stagedCheckpoint.value)
        assertEquals("actual", signal.preparedCheckpoint.value)
    }

    @Test
    fun successfulReturnClearsSourceIds() = runBlocking {
        val signal = CompressionSignal()
        assertNull(signal.state.value)
        val ids = setOf("bubble-1", "bubble-2")
        signal.track(ids) {
            assertEquals(CompressionEvent(1L, ids), signal.state.value)
            "summary"
        }
        assertEquals(
            CompressionEvent(1L, emptySet(), true, checkpointId = "summary"),
            signal.state.value,
        )
    }

    @Test
    fun skippedWriteAndFailedRuntimeNeverRelease() = runBlocking {
        val signal = CompressionSignal()
        signal.track(setOf("bubble-1")) { null }
        assertEquals(CompressionEvent(1L, emptySet(), false), signal.state.value)
        val error = IllegalStateException("runtime commit failed")
        val failed = runCatching { signal.track(setOf("bubble-2")) { throw error } }
        assertEquals(error, failed.exceptionOrNull())
        assertEquals(CompressionEvent(2L, emptySet(), false), signal.state.value)
    }

    @Test
    fun cancellationWithoutAnotherSuspensionStillPreventsSuccess() = runBlocking {
        val signal = CompressionSignal()
        val job =
            launch(start = CoroutineStart.UNDISPATCHED) {
                signal.track(setOf("bubble-1")) {
                    cancel()
                    "stale"
                }
            }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(CompressionEvent(1L, emptySet(), false), signal.state.value)
    }

    @Test
    fun cancelingOlderJobLeavesNewAttemptRunning() = runBlocking {
        val signal = CompressionSignal()
        val old =
            launch(start = CoroutineStart.UNDISPATCHED) {
                signal.track(setOf("old")) { awaitCancellation() }
            }
        val next = CompletableDeferred<String?>()
        val active =
            launch(start = CoroutineStart.UNDISPATCHED) {
                signal.track(setOf("new")) { next.await() }
            }
        old.cancelAndJoin()
        assertEquals(CompressionEvent(2L, setOf("new")), signal.state.value)
        next.complete("next")
        active.join()
        assertEquals(
            CompressionEvent(2L, emptySet(), true, checkpointId = "next"),
            signal.state.value,
        )
    }

    @Test
    fun staleSuccessCannotReplaceNewFailure() = runBlocking {
        val signal = CompressionSignal()
        val old = CompletableDeferred<String?>()
        val active =
            launch(start = CoroutineStart.UNDISPATCHED) {
                signal.track(setOf("same")) { old.await() }
            }
        signal.track(setOf("same")) { null }
        old.complete("old")
        active.join()
        assertEquals(CompressionEvent(2L, emptySet(), false), signal.state.value)
    }

    @Test
    fun automaticCompressionPinsOnlyTheCommittedSummaryAndDropsSourceIds() = runBlocking {
        val signal = CompressionSignal()
        val ids = setOf("first", "second")
        signal.track(ids, automatic = true) {
            assertEquals(CompressionEvent(1L, ids, automatic = true), signal.state.value)
            "checkpoint-message"
        }
        assertEquals(
            CompressionEvent(
                1L,
                emptySet(),
                true,
                automatic = true,
                checkpointId = "checkpoint-message",
            ),
            signal.state.value,
        )
        signal.track(ids, automatic = true) { "" }
        assertEquals(CompressionEvent(2L, emptySet(), false, automatic = true), signal.state.value)
    }

    @Test
    fun staleAutomaticCompletionCannotMoveANewerManualCheckpoint() = runBlocking {
        val signal = CompressionSignal()
        val old = CompletableDeferred<String?>()
        val first =
            launch(start = CoroutineStart.UNDISPATCHED) {
                signal.track(setOf("first"), automatic = true) { old.await() }
            }
        signal.track(setOf("second")) { "manual" }
        old.complete("late")
        first.join()
        assertEquals(
            CompressionEvent(2L, emptySet(), true, checkpointId = "manual"),
            signal.state.value,
        )
    }
}
