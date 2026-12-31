package me.rerere.ai.agent

import me.rerere.ai.core.INTERRUPTED_BEFORE_DISPATCH
import me.rerere.ai.core.discardUnfinishedTools
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

/** One attempt only. A finished JSON object is not itself a protocol boundary. */
internal class ToolAssembly(private val base: UIMessage) {
    private val previous = base.getTools().mapTo(hashSetOf()) { it.toolCallId }
    private val started = hashSetOf<String>()
    private val ended = hashSetOf<String>()
    private val broken = hashSetOf<String>()
    private var finished = false

    // Do not let late deltas or outputs change a receipt committed in a previous step.
    fun accept(chunk: StreamChunk): Boolean {
        val id = when (chunk) {
            is StreamChunk.ToolCallStart -> chunk.id
            is StreamChunk.ToolCallDelta -> chunk.id
            is StreamChunk.ToolCallEnd -> chunk.id
            is StreamChunk.ToolCallOutput -> chunk.id
            is StreamChunk.Finish -> {
                if (finished) return false
                finished = true
                return true
            }
            else -> return true
        }
        if (!finished && id !in previous && id !in broken && id.isNotBlank()) {
            val valid = when (chunk) {
                is StreamChunk.ToolCallStart -> started.add(id)
                is StreamChunk.ToolCallDelta -> id in started && id !in ended
                is StreamChunk.ToolCallEnd -> id in started && ended.add(id)
                is StreamChunk.ToolCallOutput -> id in ended
                else -> false
            }
            if (valid) return true
        }
        broken.add(id)
        return false
    }

    fun seal(message: UIMessage, finish: StreamChunk.Finish?): UIMessage {
        if (finish == null || finish.finishReason.interruptedToolStream()) {
            broken.addAll(started)
        } else {
            started.filterTo(broken) { it !in ended }
        }
        if (broken.isEmpty()) return message.discardUnfinishedTools(checkReceipts = true)
            .markToolDispatchBatch(previous)
        return message.copy(
            parts = message.parts.filterIndexed { index, part ->
                index < base.parts.size || part !is UIMessagePart.Tool || part.toolCallId !in broken
            },
            interruption = INTERRUPTED_BEFORE_DISPATCH,
            translation = null,
        ).discardUnfinishedTools(checkReceipts = true).markToolDispatchBatch(previous)
    }
}

// A single provider response may dispatch several parallel tools. Adjacent tools
// from a later model response must not be merged with that earlier response.
internal fun UIMessage.markToolDispatchBatch(previous: Set<String>): UIMessage {
    val batchId = getTools().firstOrNull { it.toolCallId !in previous }?.toolCallId ?: return this
    return copy(parts = parts.map { part ->
        if (part is UIMessagePart.Tool && part.toolCallId !in previous)
            part.copy(dispatchBatchId = batchId)
        else part
    })
}

// Some providers send an explicit [DONE] without a reason. An explicit tool end is
// still mandatory in that case. A length limit or failed response cannot authorize a call.
internal fun String?.interruptedToolStream(): Boolean = when (this?.substringBefore(':')?.lowercase()) {
    null, "", "stop", "tool_calls", "tool_call", "function_call", "tool_use", "completed",
    "requires_action", "end_turn", "stop_sequence", "success" -> false
    else -> true
}
