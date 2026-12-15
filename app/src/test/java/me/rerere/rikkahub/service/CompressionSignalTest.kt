package me.rerere.rikkahub.service

import kotlinx.coroutines.CompletableDeferred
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
    fun successfulReturnClearsSourceIds() = runBlocking {
        val signal = CompressionSignal()
        assertNull(signal.state.value)
        val ids = setOf("bubble-1", "bubble-2")
        signal.track(ids) {
            assertEquals(CompressionEvent(1L, ids), signal.state.value)
            true
        }
        assertEquals(CompressionEvent(1L, emptySet(), true), signal.state.value)
    }

    @Test
    fun skippedWriteAndFailedRuntimeNeverRelease() = runBlocking {
        val signal = CompressionSignal()
        signal.track(setOf("bubble-1")) { false }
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
                    true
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
        val next = CompletableDeferred<Boolean>()
        val active =
            launch(start = CoroutineStart.UNDISPATCHED) {
                signal.track(setOf("new")) { next.await() }
            }
        old.cancelAndJoin()
        assertEquals(CompressionEvent(2L, setOf("new")), signal.state.value)
        next.complete(true)
        active.join()
        assertEquals(CompressionEvent(2L, emptySet(), true), signal.state.value)
    }

    @Test
    fun staleSuccessCannotReplaceNewFailure() = runBlocking {
        val signal = CompressionSignal()
        val old = CompletableDeferred<Boolean>()
        val active =
            launch(start = CoroutineStart.UNDISPATCHED) {
                signal.track(setOf("same")) { old.await() }
            }
        signal.track(setOf("same")) { false }
        old.complete(true)
        active.join()
        assertEquals(CompressionEvent(2L, emptySet(), false), signal.state.value)
    }
}
