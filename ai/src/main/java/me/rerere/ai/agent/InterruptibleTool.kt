package me.rerere.ai.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

// A synchronous SDK may ignore cancellation. The turn owns the await, never the blocking thread.
// Cancel the worker on every exit. Only the awaiting turn is allowed to publish the result.
internal suspend fun <T> awaitTurnOperation(
    approval: CoroutineContext.Element? = null,
    block: suspend () -> T,
): T {
    val turn = currentCoroutineContext()
    turn.ensureActive()
    val operation = CoroutineScope(turn.minusKey(Job) + Dispatchers.IO + (approval ?: EmptyCoroutineContext)).async {
        turn.ensureActive()
        block()
    }
    return try {
        operation.await().also { turn.ensureActive() }
    } finally {
        operation.cancel()
    }
}
