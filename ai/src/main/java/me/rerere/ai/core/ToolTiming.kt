package me.rerere.ai.core

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import me.rerere.ai.ui.TurnTiming

/** Local to one reply. Never retain a tool name, arguments, paths, credentials or output. */
class ToolTiming(
    previous: TurnTiming? = null,
    resumedAtMs: Long = System.currentTimeMillis(),
    private val nanos: () -> Long = System::nanoTime,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ToolTiming>

    enum class Stage {
        MODEL_WAIT,
        DISCOVERY,
        NETWORK,
        COMPILE,
        EXECUTE,
    }

    // A pending batch waits once, even if several of its cards are approved separately.
    private var totals =
        (previous ?: TurnTiming()).let { old ->
            val start = old.awaitingSinceMs
            if (start == null) old
            else
                old.copy(
                    awaitingSinceMs = null,
                    approvalMs =
                        old.approvalMs + if (start in 1..resumedAtMs) resumedAtMs - start else 0L,
                    approvalBatches = old.approvalBatches + 1,
                )
        }

    class Span internal constructor(private val finish: () -> Unit) {
        private var ended = false

        @Synchronized
        fun end() {
            if (ended) return
            ended = true
            finish()
        }
    }

    fun start(stage: Stage): Span {
        val from = nanos()
        return Span { add(stage, (nanos() - from).coerceAtLeast(0L) / 1_000) }
    }

    @Synchronized
    private fun add(stage: Stage, us: Long) {
        totals =
            with(totals) {
                when (stage) {
                    Stage.MODEL_WAIT ->
                        copy(modelWaitUs = modelWaitUs + us, modelAttempts = modelAttempts + 1)
                    Stage.DISCOVERY ->
                        copy(discoveryUs = discoveryUs + us, discoveries = discoveries + 1)
                    Stage.NETWORK ->
                        copy(networkUs = networkUs + us, networkRequests = networkRequests + 1)
                    Stage.COMPILE ->
                        copy(compileUs = compileUs + us, compilations = compilations + 1)
                    Stage.EXECUTE -> copy(executeUs = executeUs + us, executions = executions + 1)
                }
            }
    }

    @Synchronized
    fun reusedProjection() {
        totals = totals.copy(projectionReuses = totals.projectionReuses + 1)
    }

    @Synchronized
    fun snapshot(awaiting: Boolean = false): TurnTiming {
        if (awaiting && totals.awaitingSinceMs == null) {
            totals = totals.copy(awaitingSinceMs = System.currentTimeMillis())
        }
        return totals
    }
}

/** Inclusive durations. GitHub/MCP I/O can overlap and is part of tool execution. */
suspend inline fun <T> timedToolStage(stage: ToolTiming.Stage, block: () -> T): T {
    val span = currentCoroutineContext()[ToolTiming]?.start(stage)
    return try {
        block()
    } finally {
        span?.end()
    }
}
