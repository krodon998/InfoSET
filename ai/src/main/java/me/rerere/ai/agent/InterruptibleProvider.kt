package me.rerere.ai.agent

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow

/**
 * A provider can block while opening a stream, reading a body, or closing the transport.
 * The turn can stop waiting immediately. Only its original collector can publish events,
 * run tools, or commit a step. Acknowledgement keeps emit/preview order and backpressure.
 */
internal suspend fun <T> collectProviderStream(
    open: suspend () -> Flow<T>,
    consume: suspend (T) -> Unit,
) {
    val turn = currentCoroutineContext()
    turn.ensureActive()
    val parts = Channel<Pair<T, CompletableDeferred<Unit>>>(Channel.RENDEZVOUS)
    val reader = CoroutineScope(turn.minusKey(Job) + Dispatchers.IO).async {
        turn.ensureActive()
        open().collect { value ->
            turn.ensureActive()
            val consumed = CompletableDeferred<Unit>()
            parts.send(value to consumed)
            consumed.await()
        }
    }
    reader.invokeOnCompletion { cause -> parts.close(cause) }
    try {
        while (true) {
            // A throwing channel iterator can copy the provider exception during
            // coroutine stack recovery. Hand the original close cause to retry logic.
            val part = parts.receiveCatching()
            turn.ensureActive()
            if (part.isClosed) {
                part.exceptionOrNull()?.let { throw it }
                return
            }
            val (value, consumed) = part.getOrThrow()
            consume(value)
            consumed.complete(Unit)
        }
    } finally {
        reader.cancel()
        parts.cancel()
    }
}
