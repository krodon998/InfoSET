package me.rerere.rikkahub.service

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.agent.TurnControl
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.approvalAddress

/** Called in finally, including failures. Never label a tool pause or a cancelled reply as done. */
internal fun chatNotificationEvent(
    finished: Conversation,
    senderName: String,
    reason: AgentFinishReason?,
    control: TurnControl,
    session: Flow<Conversation?>,
): AppEvent.ChatGenerationEnded {
    val end = AppEvent.ChatGenerationEnded(finished.id, senderName, null)
    val reply = finished.messageNodes.lastOrNull()?.currentMessage ?: return end
    if (reply.role != MessageRole.ASSISTANT || reply.runtimeTaskId != control.turnId ||
        reply.isHiddenFromTimeline || reply.isPermanentlyDeleted
    ) return end
    if (reason is AgentFinishReason.AwaitingApproval && control.phase == TurnPhase.AWAITING_APPROVAL) {
        val message = reply.id
        val turn = control.turnId
        val chat = finished.id
        if (finished.approvalAddress(message, turn) == null) return end
        // Observe the live owner until sign-off, cancellation, branch change or eviction.
        return end.copy(approval = session.map { state ->
            state?.takeIf { it.id == chat }?.approvalAddress(message, turn)
        }.distinctUntilChanged())
    }
    if (reason != AgentFinishReason.Completed || control.phase != TurnPhase.COMPLETED) return end
    val preview = reply.parts.asSequence().filterIsInstance<UIMessagePart.Text>()
        .map { it.text.trim() }.firstOrNull { it.isNotEmpty() }?.take(50)
    return end.copy(contentPreview = preview)
}
