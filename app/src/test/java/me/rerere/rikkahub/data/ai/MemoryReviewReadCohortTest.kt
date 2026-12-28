package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

class MemoryReviewReadCohortTest {
    @Test fun simultaneousReadersQueuedBehindWriterJoinAfterOneOpenerAcquires() = runTest {
        val mutex = Mutex()
        val lane = MemoryReviewReadCohort(mutex, {})
        mutex.lock()
        val gate = CompletableDeferred<Unit>()
        val entered = mutableListOf<String>()
        val first = async { lane.read("owner", setOf("a")) { entered += "first"; gate.await() } }
        val second = async { lane.read("owner", setOf("b")) { entered += "second"; gate.await() } }
        runCurrent()
        assertTrue(entered.isEmpty())
        mutex.unlock(); runCurrent()
        assertEquals(setOf("first", "second"), entered.toSet())
        assertTrue(mutex.isLocked)
        gate.complete(Unit); first.await(); second.await()
        assertFalse(mutex.isLocked)
    }

    @Test fun cancelledPendingOpenerWakesOtherReadersWithoutUnlockingWriter() = runTest {
        val mutex = Mutex()
        val lane = MemoryReviewReadCohort(mutex, {})
        mutex.lock()
        val first = async { lane.read("owner", setOf("a")) { error("must not dispatch") } }
        runCurrent()
        val second = async { lane.read("owner", setOf("b")) { 42 } }
        runCurrent()
        first.cancelAndJoin(); runCurrent()
        assertTrue(mutex.isLocked)
        assertFalse(second.isCompleted)
        mutex.unlock()
        assertEquals(42, second.await())
        assertFalse(mutex.isLocked)
    }

    @Test fun disjointSameOwnerConcurrentReadHoldsTheGenericWriteLane() = runTest {
        val mutex = Mutex()
        val busy = mutableListOf<Boolean>()
        val lane = MemoryReviewReadCohort(mutex, { busy += it })
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        val entries = mutableListOf<String>()
        val first = async { lane.read("owner", setOf("a")) { entries += "first"; firstGate.await() } }
        runCurrent()
        val second = async { lane.read("owner", setOf("b")) { entries += "second"; secondGate.await() } }
        val writer = async { mutex.withLock { entries += "writer" } }
        runCurrent()
        assertEquals(listOf("first", "second"), entries)
        assertTrue(mutex.isLocked)
        assertEquals(listOf(true), busy)
        firstGate.complete(Unit); first.await(); runCurrent()
        assertFalse(writer.isCompleted)
        secondGate.complete(Unit); second.await(); writer.await()
        assertEquals(listOf("first", "second", "writer"), entries)
        assertEquals(listOf(true, false), busy)
        assertFalse(mutex.isLocked)
    }

    @Test fun overlappingOrOtherOwnerCannotJoinAndWriterGetsTurnAfterTwoReaders() = runTest {
        val mutex = Mutex()
        val lane = MemoryReviewReadCohort(mutex, {})
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        val entries = mutableListOf<String>()
        val first = async { lane.read("owner", setOf("a")) { entries += "first"; firstGate.await() } }
        runCurrent()
        val overlapping = async { lane.read("owner", setOf("a", "c")) { entries += "overlap" } }
        val different = async { lane.read("other", setOf("d")) { entries += "other" } }
        val writer = async { mutex.withLock { entries += "writer" } }
        val second = async { lane.read("owner", setOf("b")) { entries += "second"; secondGate.await() } }
        runCurrent()
        assertEquals(listOf("first", "second"), entries)
        secondGate.complete(Unit); second.await(); runCurrent()
        val third = async { lane.read("owner", setOf("e")) { entries += "third" } }
        runCurrent()
        assertEquals(listOf("first", "second"), entries) // lifetime cap, not just simultaneous cap
        firstGate.complete(Unit); first.await(); writer.await(); overlapping.await(); different.await(); third.await()
        assertEquals("writer", entries[2])
        assertEquals(setOf("overlap", "other", "third"), entries.drop(3).toSet())
    }

    @Test fun cancelOneReaderKeepsLaneAndLastCancellationReleasesIt() = runTest {
        val mutex = Mutex()
        val busy = mutableListOf<Boolean>()
        val lane = MemoryReviewReadCohort(mutex, { busy += it })
        val gate = CompletableDeferred<Unit>()
        val first = async { lane.read("owner", setOf("a")) { gate.await() } }
        runCurrent()
        val second = async { lane.read("owner", setOf("b")) { gate.await() } }
        runCurrent()
        first.cancelAndJoin()
        assertTrue(mutex.isLocked)
        assertEquals(listOf(true), busy)
        second.cancelAndJoin()
        assertFalse(mutex.isLocked)
        assertEquals(listOf(true, false), busy)
        assertEquals(42, lane.read("owner", setOf("a")) { 42 })
    }

    @Test fun onlyQueueTimeoutSignalsSafeRetryModelTimeoutIsPropagated() = runTest {
        val mutex = Mutex()
        val lane = MemoryReviewReadCohort(mutex, {}, admissionTimeout = 1.seconds)
        mutex.lock()
        var entered = false
        val queue = async { runCatching { lane.read("owner", setOf("a")) { entered = true } } }
        runCurrent(); advanceTimeBy(1_001); runCurrent()
        assertTrue(queue.await().exceptionOrNull() is MemoryConsolidationScheduler.ReviewQueueBusy)
        assertFalse(entered)
        mutex.unlock()
        val slow = async { runCatching {
            lane.read("owner", setOf("a")) { withTimeout(1.seconds) { CompletableDeferred<Unit>().await() } }
        } }
        runCurrent(); advanceTimeBy(1_001); runCurrent()
        assertTrue(slow.await().exceptionOrNull() is TimeoutCancellationException)
        assertFalse(mutex.isLocked)
        assertEquals(42, lane.read("owner", setOf("b")) { 42 })
    }

    @Test fun externalCancellationWhileQueuedDoesNotReleaseAnotherOwnersMutex() = runTest {
        val mutex = Mutex()
        val lane = MemoryReviewReadCohort(mutex, {})
        mutex.lock()
        val queued = async { lane.read("owner", setOf("a")) { error("must not dispatch") } }
        runCurrent()
        queued.cancelAndJoin()
        assertTrue(mutex.isLocked)
        mutex.unlock()
        assertEquals("next", lane.read("owner", setOf("a")) { "next" })
        assertFalse(mutex.isLocked)
    }
}
