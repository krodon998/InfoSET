package me.rerere.rikkahub.service

import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.isAwaitingToolApproval

/**
 * Before the first token there is no assistant node in the database. Bind that checkpoint to the
 * exact user message as well. Never attach an old retry to today's last message.
 */
internal fun chatCheckpoint(conversationId: Uuid, nodeId: Uuid, source: Uuid?): String {
    val node = "chat:$conversationId:$nodeId"
    return if (source == null) node else "$node:from:$source"
}

internal enum class ChatRecovery {
    STALE,
    AWAIT_DECISION,
    RESUME,
}

internal fun Conversation.recoveryFor(taskId: String, checkpoint: String?): ChatRecovery {
    val node = messageNodes.lastOrNull() ?: return ChatRecovery.STALE
    val tail = node.currentMessage
    if (tail.isHiddenFromTimeline || tail.isPermanentlyDeleted) return ChatRecovery.STALE
    if (tail.role == MessageRole.USER) {
        val replyNode =
            checkpoint?.removePrefix("chat:$id:")?.substringBefore(':')?.let {
                runCatching { Uuid.parse(it) }.getOrNull()
            } ?: return ChatRecovery.STALE
        return if (
            checkpoint == chatCheckpoint(id, replyNode, tail.id) &&
                messageNodes.none { it.id == replyNode }
        )
            ChatRecovery.RESUME
        else ChatRecovery.STALE
    }
    if (tail.role != MessageRole.ASSISTANT || tail.runtimeTaskId != taskId)
        return ChatRecovery.STALE
    val state = tail.toolLifecycle
    if (
        state != null &&
            (state.turnId != taskId ||
                state.conversationId != id.toString() ||
                state.phase in
                    setOf(TurnPhase.CANCELLED, TurnPhase.INTERRUPTED, TurnPhase.COMPLETED))
    ) {
        return ChatRecovery.STALE
    }
    // A runtime wake-up never constitutes an approval. Leave the existing card in place.
    if (isAwaitingToolApproval) return ChatRecovery.AWAIT_DECISION
    if (
        tail.interruption != null ||
            tail.getTools().any { it.isPending || (!it.isExecuted && it.startedAt != null) }
    ) {
        return ChatRecovery.STALE
    }
    return ChatRecovery.RESUME
}

/** Losing a standing-grant write must not consume or replay the explicit one-time decision. */
internal suspend fun saveApprovalGrant(reportFailure: () -> Unit, persist: suspend () -> Unit) {
    try {
        persist()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        reportFailure()
    }
}

/**
 * An approval may race the first database write, which assigns a previously missing part ID. Names,
 * call IDs, arguments and all other fields still have to match exactly.
 */
internal fun UIMessagePart.Tool.sameRequestAs(previous: UIMessagePart.Tool): Boolean =
    this == previous || (previous.partId == null && copy(partId = null) == previous)
