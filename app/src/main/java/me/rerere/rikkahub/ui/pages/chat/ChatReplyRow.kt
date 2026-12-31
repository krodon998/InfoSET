package me.rerere.rikkahub.ui.pages.chat

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.model.MessageNode

internal enum class ChatReplyRow { MESSAGE, VERSIONS, OMIT }

// Decide before adding the avatar, separator or speaker gap. Keep the underlying
// node and list index intact for paging, branch anchors and request history.
internal fun MessageNode.chatReplyRow(
    hideThinking: Boolean,
    streaming: Boolean,
    canSelectVersion: Boolean = true,
): ChatReplyRow {
    val reply = currentMessage
    if (reply.role != MessageRole.ASSISTANT || streaming || reply.isContextCheckpoint ||
        reply.hiddenSegments.isNotEmpty() || reply.annotations.any {
            it is UIMessageAnnotation.ReplyReference || it is UIMessageAnnotation.UrlCitation
        }) return ChatReplyRow.MESSAGE

    // Match groupMessageParts. A hidden reasoning part or a signature-only
    // text delta does not create a bubble. Tool, approval and notice cards do.
    val visible = reply.parts.any { part ->
        when (part) {
            is UIMessagePart.Text -> part.text.isNotBlank()
            is UIMessagePart.Reasoning -> !hideThinking && part.reasoning.isNotBlank()
            else -> true
        }
    }
    if (visible) return ChatReplyRow.MESSAGE
    if (canSelectVersion && messages.any {
            it.id != reply.id && !it.isPermanentlyDeleted && !it.isHiddenFromTimeline
        }) return ChatReplyRow.VERSIONS
    return ChatReplyRow.OMIT
}
