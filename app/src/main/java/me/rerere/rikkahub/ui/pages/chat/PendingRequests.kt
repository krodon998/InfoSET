package me.rerere.rikkahub.ui.pages.chat

import kotlin.uuid.Uuid
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.activeApprovalTools
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.partIndexOf
import me.rerere.rikkahub.data.ai.tools.GrantTarget
import me.rerere.rikkahub.data.ai.tools.grantTarget
import me.rerere.rikkahub.data.ai.tools.local.ASK_USER_TOOL_NAME
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.ui.components.message.displayName
import me.rerere.rikkahub.ui.components.message.forToolDisplay

internal data class RequestTarget(
    val conversation: Uuid,
    val node: Uuid,
    val message: Uuid,
    val part: Uuid,
) {
    fun resolve(chat: Conversation): MessageNode? {
        if (chat.id != conversation) return null
        val owner = chat.messageNodes.firstOrNull { it.id == node } ?: return null
        val reply = owner.currentMessage
        if (reply.id != message || reply.isPermanentlyDeleted) return null
        val tool = reply.parts[reply.partIndexOf(part) ?: return null] as? UIMessagePart.Tool
        return owner.takeIf { tool?.isPending == true }
    }
}

internal class PendingReply(
    val id: Uuid,
    val current: Boolean,
    val calls: List<PendingCall>,
    val latest: Boolean,
)

internal class PendingCall(
    val target: RequestTarget,
    val id: String,
    val name: String,
    val question: UIMessagePart.Tool? = null,
    val scope: GrantTarget? = null,
    val grantable: UIMessagePart.Tool? = null,
)

/** Keep original ids even when ordinary chat renders only a sealed receipt. */
internal fun pendingReplies(chat: Conversation, activeOnly: Boolean = false): List<PendingReply> =
    buildList {
        val nodes = chat.messageNodes
        for (index in nodes.indices.reversed()) {
            if (activeOnly && index != nodes.lastIndex) break
            val message = nodes[index].currentMessage
            if (
                message.isPermanentlyDeleted ||
                    message.parts.none { it is UIMessagePart.Tool && it.isPending }
            )
                continue
            val latest = index == nodes.lastIndex
            val active = if (latest) message.activeApprovalTools(chat.id) else emptyList()
            val safe =
                runCatching { message.forOrdinaryChat(keepPendingApproval = true) }.getOrNull()
            val calls =
                message.parts.mapIndexedNotNull { i, part ->
                    if (part !is UIMessagePart.Tool || !part.isPending)
                        return@mapIndexedNotNull null
                    val targetId =
                        RequestTarget(
                            chat.id,
                            nodes[index].id,
                            message.id,
                            message.partIdAt(i) ?: return@mapIndexedNotNull null,
                        )
                    val tool = safe?.parts?.getOrNull(i) as? UIMessagePart.Tool
                    val current = part in active
                    if (part.isProtectedVaultInvocation() || safe == null) {
                        PendingCall(targetId, part.toolCallId, "私密操作")
                    } else if (tool == null || tool.toolName == "mailbox_write_letter") {
                        val label =
                            when (part.forToolDisplay().toolName) {
                                "mailbox_write_letter" -> "信箱 · 封存信件"
                                "mailbox_draft" -> "信箱 · 信件草稿"
                                "discover_history_sources" -> "信箱 · 查找来源"
                                "workspace_historical_import",
                                "archive_import_attachment",
                                "webdav_historical_import" -> "信箱 · 导入信件"
                                else -> "信箱 · 私密信件"
                            }
                        PendingCall(targetId, part.toolCallId, label)
                    } else {
                        val display = tool.forToolDisplay()
                        val question = display.takeIf { it.toolName == ASK_USER_TOOL_NAME }
                        val target =
                            if (question == null) grantTarget(tool.toolName, tool.inputAsJson())
                            else null
                        PendingCall(
                            target = targetId,
                            id = part.toolCallId,
                            name = if (question == null) tool.displayName() else "回答问题",
                            question = question?.takeIf { current },
                            scope = target,
                            grantable = part.takeIf { current && target != null },
                        )
                    }
                }
            val (ready, obsolete) =
                calls.partition { call -> active.any { it.toolCallId == call.id } }
            if (ready.isNotEmpty()) add(PendingReply(message.id, true, ready, latest))
            if (!activeOnly && obsolete.isNotEmpty() && ready.isEmpty())
                add(PendingReply(message.id, false, obsolete, latest))
        }
    }

/** LazyColumn uses loaded history first, then only the non-overlapping live tail. */
internal fun pendingIndex(
    chat: Conversation,
    target: RequestTarget,
    history: List<MessageNode>?,
): Int? {
    val node = target.resolve(chat) ?: return null
    val live = chat.messageNodes
    if (history == null) return live.indexOf(node)
    val archived = history.indexOfFirst { it.id == node.id && it.sourceConversationId == chat.id }
    if (archived >= 0) return archived
    val tail = unifiedTail(history, live).indexOfFirst { it.id == node.id }
    return if (tail >= 0) history.size + tail else null
}
