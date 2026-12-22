package me.rerere.ai.agent

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class InterruptibleProviderTest {
    @Test fun streamCanReleaseTheTurnEvenWhenReadIgnoresCancellation() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val blocked = CountDownLatch(1)
        val returned = CompletableDeferred<Unit>()
        val delivered = mutableListOf<String>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            collectProviderStream({
                flow {
                    emit("已输出")
                    started.complete(Unit)
                    try {
                        blocked.await(10, TimeUnit.SECONDS)
                        emit("旧请求迟到")
                    } finally {
                        returned.complete(Unit)
                    }
                }
            }) { delivered += it }
        }
        try {
            withTimeout(3000) {
                started.await()
                first.cancelAndJoin()
                collectProviderStream({ flowOf("新消息") }) { delivered += it }
            }
            assertFalse(returned.isCompleted)
        } finally {
            blocked.countDown()
        }
        withTimeout(3000) { returned.await() }
        assertEquals(listOf("已输出", "新消息"), delivered)
    }

    @Test fun blockingOpenAndNonStreamingWaitCanBeInterruptedBeforeFirstByte() = runBlocking {
        for (stream in listOf(true, false)) {
            val started = CompletableDeferred<Unit>()
            val blocked = CountDownLatch(1)
            val finished = CompletableDeferred<Unit>()
            fun read(): String {
                started.complete(Unit)
                try {
                    blocked.await(10, TimeUnit.SECONDS)
                    return "late"
                } finally {
                    finished.complete(Unit)
                }
            }
            var delivered = false
            val job = launch {
                if (stream) collectProviderStream({ flowOf(read()) }) { delivered = true }
                else {
                    awaitTurnOperation { read() }
                    delivered = true
                }
            }
            try {
                withTimeout(3000) {
                    started.await()
                    job.cancelAndJoin()
                }
                assertFalse(finished.isCompleted)
            } finally {
                blocked.countDown()
            }
            withTimeout(3000) { finished.await() }
            assertFalse(delivered)
        }
    }

    @Test fun consumptionFinishesBeforeProducerResumes() = runBlocking {
        val order = java.util.Collections.synchronizedList(mutableListOf<String>())
        collectProviderStream({
            flow {
                repeat(10) {
                    emit(it)
                    order.add("after $it")
                }
            }
        }) { order.add("preview $it") }
        assertEquals((0..9).flatMap { listOf("preview $it", "after $it") }, order)
    }

    @Test fun failureWhileOpeningReachesRetryUnchangedBeforeAnyPreview() = runBlocking {
        val cause = IOException("open failed")
        val failure = runCatching {
            collectProviderStream<String>({ throw cause }) { fail("Unexpected partial output") }
        }.exceptionOrNull()
        assertSame(cause, failure)
    }

    @Test fun providerFailureKeepsItsOriginalRetryBoundary() = runBlocking {
        val cause = IOException("unavailable")
        val seen = mutableListOf<String>()
        val error = runCatching {
            collectProviderStream({ flow { emit("first"); throw cause } }) { seen += it }
        }.exceptionOrNull()
        assertSame(cause, error)
        assertEquals(listOf("first"), seen)
    }

    @Test fun downstreamFailureClosesReaderWithoutAcknowledgingOrRequestingNextPart() = runBlocking {
        val closed = CompletableDeferred<Unit>()
        val next = CompletableDeferred<Unit>()
        val cause = IllegalStateException("projection failed")
        val error = runCatching {
            collectProviderStream({
                flow {
                    try {
                        emit(1)
                        next.complete(Unit)
                    } finally {
                        closed.complete(Unit)
                    }
                }
            }) { throw cause }
        }.exceptionOrNull()
        withTimeout(3000) { closed.await() }
        assertSame(cause, error)
        assertFalse(next.isCompleted)
    }
}
