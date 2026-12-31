package me.rerere.rikkahub.data.model

import kotlin.uuid.Uuid
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.partIndexOf

/** The system notification, floating panel and timeline share an address, never raw arguments. */
data class ApprovalAddress(
    val conversation: Uuid,
    val node: Uuid,
    val message: Uuid,
    val part: Uuid,
) {
    /** Historical requests may still be inspected in the archive, but never approved from it. */
    internal fun resolve(chat: Conversation): MessageNode? {
        if (chat.id != conversation) return null
        val owner = chat.messageNodes.lastOrNull()?.takeIf { it.id == node }
            ?: chat.messageNodes.firstOrNull { it.id == node } ?: return null
        val reply = owner.currentMessage
        if (reply.id != message || reply.isPermanentlyDeleted) return null
        val tool = reply.parts[reply.partIndexOf(part) ?: return null] as? UIMessagePart.Tool
        return owner.takeIf { tool?.isPending == true }
    }

    internal fun isActive(chat: Conversation): Boolean {
        if (chat.id != conversation) return false
        val owner = chat.messageNodes.lastOrNull()?.takeIf { it.id == node } ?: return false
        val reply = owner.currentMessage.takeIf { it.id == message } ?: return false
        val request = reply.parts[reply.partIndexOf(part) ?: return false]
        return chat.pendingToolCalls.any { it === request }
    }
}

/** If another card in the same reply is still actionable, move the alert to that exact card. */
internal fun Conversation.approvalAddress(messageId: Uuid, turnId: String): ApprovalAddress? {
    val owner = messageNodes.lastOrNull() ?: return null
    val reply = owner.currentMessage
    if (reply.id != messageId || reply.runtimeTaskId != turnId) return null
    val first = pendingToolCalls.firstOrNull() ?: return null
    val index = reply.parts.indexOfFirst { it === first }
    return ApprovalAddress(id, owner.id, reply.id, reply.partIdAt(index) ?: return null)
}
