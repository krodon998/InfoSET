package me.rerere.ai.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

// A synchronous SDK may ignore cancellation. The turn owns the await, never the blocking thread.
// Cancel the worker on every exit. Only the awaiting turn is allowed to publish the result.
internal suspend fun <T> awaitToolResult(block: suspend () -> T): T {
    val turn = currentCoroutineContext()
    turn.ensureActive()
    val operation = CoroutineScope(turn.minusKey(Job) + Dispatchers.IO).async {
        turn.ensureActive()
        block()
    }
    return try {
        operation.await().also { turn.ensureActive() }
    } finally {
        operation.cancel()
    }
}
