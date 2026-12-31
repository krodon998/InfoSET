package me.rerere.rikkahub.data.model

import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.ui.withToolLifecycle
import me.rerere.ai.core.VaultWriteError
import me.rerere.ai.core.discardUnfinishedTools
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.ui.MessageLifecycleState
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.asPermanentDeleteTombstone
import me.rerere.ai.ui.finishPendingTools
import me.rerere.ai.ui.finishReasoning
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIndexOf
import me.rerere.ai.ui.withDirectCorrection
import me.rerere.ai.ui.withLifecycleState
import me.rerere.ai.ui.withoutPartIds
import me.rerere.rikkahub.data.archive.archiveOrigin
import kotlin.time.Clock
import kotlin.uuid.Uuid

data class ReplyTargetLocation(
    val nodeIndex: Int,
    val nodeId: Uuid,
    val branchIndex: Int,
    val messageId: Uuid,
    val partIndex: Int?,
)

/** Resolve a reply target across every branch in the loaded conversation. */
fun Conversation.locateReplyTarget(
    reference: UIMessageAnnotation.ReplyReference,
): ReplyTargetLocation? {
    return locateMessage(reference.targetMessageId)?.let { location ->
        val message = messageNodes[location.nodeIndex].messages[location.branchIndex]
        location.copy(
            partIndex = reference.targetPartId?.let(message::partIndexOf)
                ?: reference.targetPartIndex?.takeIf { it in message.parts.indices }
        )
    }
}

internal fun Conversation.locateMomentOrigin(conversationId: Uuid, messageId: Uuid): ReplyTargetLocation? =
    if (id == conversationId) locateMessage(messageId) else null

private fun Conversation.locateMessage(messageId: Uuid): ReplyTargetLocation? {
    messageNodes.forEachIndexed { nodeIndex, node ->
        val branchIndex = node.messages.indexOfFirst { it.id == messageId }
        if (branchIndex == -1) return@forEachIndexed
        val message = node.messages[branchIndex]
        if (message.isPermanentlyDeleted) return null
        return ReplyTargetLocation(
            nodeIndex = nodeIndex,
            nodeId = node.id,
            branchIndex = branchIndex,
            messageId = message.id,
            partIndex = null,
        )
    }
    return null
}

/** Hide one concrete message version from the ordinary timeline without changing its content or model history. */
internal fun Conversation.hideMessage(messageId: Uuid): Conversation? {
    var found = false
    val nodes = messageNodes.map { node ->
        val messages = node.messages.map { message ->
            if (message.id != messageId) return@map message
            found = true
            if (message.isPermanentlyDeleted) message else message.withLifecycleState(MessageLifecycleState.HIDDEN)
        }
        if (messages == node.messages) node else node.copy(messages = messages)
    }
    return if (found) copy(messageNodes = nodes) else null
}

internal sealed interface ArchiveVisibilityScope {
    data object Batch : ArchiveVisibilityScope
    data object Window : ArchiveVisibilityScope
    data class Group(val name: String) : ArchiveVisibilityScope
    data class AssistantSource(val name: String) : ArchiveVisibilityScope
    data class Source(val name: String) : ArchiveVisibilityScope
    data class Message(val id: Uuid) : ArchiveVisibilityScope
}

/** Restore only messages hidden by the requested scope. */
internal fun Conversation.setArchiveBatchHidden(
    batchId: String,
    hidden: Boolean,
    scope: ArchiveVisibilityScope = ArchiveVisibilityScope.Batch,
): Conversation {
    require(batchId.isNotBlank())
    val marker = when (scope) {
        ArchiveVisibilityScope.Batch -> batchId
        ArchiveVisibilityScope.Window -> "window:$id"
        is ArchiveVisibilityScope.Group -> "group:${scope.name}"
        is ArchiveVisibilityScope.AssistantSource -> "assistant-source:$assistantId:${scope.name}"
        is ArchiveVisibilityScope.Source -> "source:$id:${scope.name}"
        is ArchiveVisibilityScope.Message -> "message:${scope.id}"
    }
    val nodes = messageNodes.map { node ->
        val messages = node.messages.map { message ->
            val origin = message.archiveOrigin
            val selected = when (scope) {
                ArchiveVisibilityScope.Batch -> (origin?.metadata?.get("batch") as? JsonPrimitive)?.content == batchId
                ArchiveVisibilityScope.Window -> origin != null
                is ArchiveVisibilityScope.Group -> (origin?.metadata?.get(
                    "maintenanceGroup"
                ) as? JsonPrimitive)?.content ==
                    scope.name
                is ArchiveVisibilityScope.AssistantSource -> origin?.source == scope.name
                is ArchiveVisibilityScope.Source -> origin?.source == scope.name
                is ArchiveVisibilityScope.Message -> message.id == scope.id
            }
            val lifecycle = message.annotations.filterIsInstance<UIMessageAnnotation.MessageLifecycle>().lastOrNull()
            when {
                origin == null -> message
                hidden && lifecycle == null && selected ->
                    message.withLifecycleState(MessageLifecycleState.HIDDEN, marker)
                !hidden && lifecycle?.state == MessageLifecycleState.HIDDEN &&
                    lifecycle.hiddenByArchiveBatch == marker -> message.withLifecycleState(null)
                else -> message
            }
        }
        if (messages == node.messages) node else node.copy(messages = messages)
    }
    return if (nodes == messageNodes) this else copy(messageNodes = nodes)
}

/** Restore a previously hidden message to the ordinary timeline. */
internal fun Conversation.restoreHiddenMessage(messageId: Uuid): Conversation? {
    var found = false
    val nodes = messageNodes.map { node ->
        val messages = node.messages.map { message ->
            if (message.id != messageId) return@map message
            found = true
            if (message.isPermanentlyDeleted) message else message.withLifecycleState(null)
        }
        if (messages == node.messages) node else node.copy(messages = messages)
    }
    return if (found) copy(messageNodes = nodes) else null
}

/**
 * Permanently clear one message's user content while preserving its stable messageId and branch position.
 * Reply snapshots in the same Conversation are invalidated immediately so cached excerpts cannot reveal deleted text.
 */
internal fun Conversation.deleteMessage(messageId: Uuid): Conversation? = deleteMessages(listOf(messageId))

internal fun Conversation.deleteMessages(messageIds: Iterable<Uuid>): Conversation? {
    val requested = messageIds.toHashSet()
    if (requested.isEmpty()) return null
    val targets = mutableSetOf<Uuid>()
    var first = Int.MAX_VALUE
    messageNodes.forEachIndexed { index, node ->
        node.messages.forEach { message ->
            if (message.id in requested) {
                targets.add(message.id)
                first = minOf(first, index)
            }
        }
    }
    if (targets.isEmpty()) return null
    val nodes = messageNodes.mapIndexed { index, node ->
        node.copy(messages = node.messages.map { message ->
            if (message.id in targets || (index > first && message.isContextCheckpoint)) {
                message.asPermanentDeleteTombstone().copy(isContextCheckpoint = false)
            } else {
                message.invalidateReplySnapshots(targets)
            }
        }, reactions = node.reactions.filterNot { it.messageId in targets })
    }
    return copy(messageNodes = nodes, chatSuggestions = emptyList())
}

/** Invalidate cached reply excerpts to [targetMessageId] while keeping the stable target identity. */
internal fun Conversation.invalidateReplySnapshots(targetMessageId: Uuid): Conversation {
    val targets = setOf(targetMessageId)
    var changed = false
    val nodes = messageNodes.map { node ->
        val messages = node.messages.map { message ->
            val updated = message.invalidateReplySnapshots(targets)
            if (updated !== message) changed = true
            updated
        }
        if (messages == node.messages) node else node.copy(messages = messages)
    }
    return if (changed) copy(messageNodes = nodes) else this
}

private fun UIMessage.invalidateReplySnapshots(targets: Set<Uuid>): UIMessage {
    var changed = false
    val next = annotations.map { annotation ->
        if (annotation is UIMessageAnnotation.ReplyReference && annotation.targetMessageId in targets) {
            if (annotation.previewSnapshot == DELETED_REPLY_PREVIEW) {
                annotation
            } else {
                changed = true
                annotation.copy(previewSnapshot = DELETED_REPLY_PREVIEW)
            }
        } else {
            annotation
        }
    }
    return if (changed) copy(annotations = next) else this
}

internal const val DELETED_REPLY_PREVIEW = "原文已删除"

/**
 * Add or remove one actor's emoji on a concrete message/part. Different emoji are independent, so one participant
 * can keep several reactions at once. Repeating the same tuple toggles only that tuple off.
 */
internal fun Conversation.toggleMessageReaction(
    nodeId: Uuid,
    messageId: Uuid,
    partId: Uuid?,
    actorId: String,
    actorLabel: String,
    emoji: String,
    segmentIndex: Int? = null,
): Conversation {
    val normalized = emoji.trim()
    if (normalized.isEmpty()) return this
    return copy(
        messageNodes = messageNodes.map { node ->
            if (node.id != nodeId || node.messages.none { it.id == messageId }) return@map node
            val existing = node.reactions.indexOfFirst {
                it.messageId == messageId &&
                    it.partId == partId && it.segmentIndex == segmentIndex &&
                    it.actorId == actorId &&
                    it.emoji == normalized
            }
            node.copy(
                reactions = if (existing >= 0) {
                    node.reactions.toMutableList().also { it.removeAt(existing) }
                } else {
                    node.reactions + MessageReaction(
                        messageId = messageId,
                        partId = partId,
                        actorId = actorId,
                        actorLabel = actorLabel,
                        emoji = normalized,
                        segmentIndex = segmentIndex,
                    )
                },
            )
        },
    )
}

/**
 * Direct correction: keep messageId, original createdAt and model metadata while changing only the visible projection.
 * The original provider-history parts are retained in MessageRevision and restored by ChatRequestFactory.
 */
internal fun Conversation.editMessage(messageId: Uuid, parts: List<UIMessagePart>): Conversation {
    val node = getMessageNodeByMessageId(messageId) ?: return this
    val original = node.messages.first { it.id == messageId }
    val edited = if (original.isContextCheckpoint) {
        original.copy(parts = parts)
    } else {
        original.withDirectCorrection(parts)
    }
    return upsertMessage(node.id, edited)
}

/**
 * Branch-style edit retained for “from here” workflows: creates a new response version and leaves the original version intact.
 */
internal fun Conversation.editMessageAsBranch(messageId: Uuid, parts: List<UIMessagePart>): Conversation {
    val node = getMessageNodeByMessageId(messageId) ?: return this
    val original = node.messages.first { it.id == messageId }
    if (original.isContextCheckpoint) return upsertMessage(node.id, original.copy(parts = parts).withToolLifecycle(id, TurnPhase.CANCELLED))
        .invalidateCheckpointsAfter(node.id)
    val edited = UIMessage(
        role = node.role,
        parts = parts.withoutPartIds(),
        annotations = original.annotations.filterNot { it is UIMessageAnnotation.MessageRevision },
        modelId = original.modelId,
        modelSnapshot = original.modelSnapshot,
    )
    return upsertMessage(node.id, edited).invalidateCheckpointsAfter(node.id)
}

/** 设置消息的翻译，[translation] 为 null 时清除；消息不存在时原样返回 */
internal fun Conversation.withTranslation(messageId: Uuid, translation: String?): Conversation {
    val node = getMessageNodeByMessageId(messageId) ?: return this
    return upsertMessage(node.id, node.messages.first { it.id == messageId }.copy(translation = translation))
}

/** 切换节点选中的分支，调用方负责校验节点和下标 */
internal fun Conversation.selectBranch(nodeId: Uuid, selectIndex: Int): Conversation {
    val target = messageNodes.firstOrNull { it.id == nodeId } ?: return this
    if (target.selectIndex == selectIndex) return this
    return copy(messageNodes = messageNodes.map { node ->
        if (node.id == nodeId) node.copy(selectIndex = selectIndex) else node
    }).invalidateCheckpointsAfter(nodeId)
}

/** A derived checkpoint cannot survive a change to the selected source branch before it.
 * Original raw nodes are preserved; only obsolete generated summaries are tombstoned. */
private fun Conversation.invalidateCheckpointsAfter(source: Uuid): Conversation {
    val index = messageNodes.indexOfFirst { it.id == source }
    if (index < 0) return this
    var changed = false
    val nodes = messageNodes.mapIndexed { position, node ->
        if (position <= index) node else {
            val variants = node.messages.map { message ->
                if (message.isContextCheckpoint) {
                    changed = true
                    message.asPermanentDeleteTombstone().copy(isContextCheckpoint = false)
                } else message
            }
            if (variants == node.messages) node else node.copy(messages = variants)
        }
    }
    return if (changed) copy(messageNodes = nodes, chatSuggestions = emptyList()) else this
}

internal fun Conversation.withNodeFavorite(nodeId: Uuid, favorite: Boolean): Conversation = copy(
    messageNodes = messageNodes.map { node ->
        if (node.id == nodeId) node.copy(isFavorite = favorite) else node
    }
)

/**
 * 记录用户对工具调用的审批结果。
 * 当前分支里没有这个还在等待审批的工具调用时返回 null，用来忽略重复点击和对已完成或非当前分支工具的过期审批。
 */
internal fun Conversation.withToolApproval(toolCallId: String, approvalState: ToolApprovalState): Conversation? {
    // Tool call IDs can recur in older messages or unselected alternatives.
    val node = messageNodes.lastOrNull() ?: return null
    if (pendingToolCalls.count { it.toolCallId == toolCallId } != 1) return null
    val message = node.currentMessage
    return upsertMessage(node.id, message.copy(parts = message.parts.map { part ->
        if (part is UIMessagePart.Tool && part.isPending && part.toolCallId == toolCallId) {
            part.copy(approvalState = approvalState)
        } else part
    }).withToolLifecycle(id, TurnPhase.APPLYING_RESULT))
}

/** A past request is read-only. Its only available decision is to retire it in place. */
internal fun Conversation.dismissPastApproval(messageId: Uuid): Conversation? {
    val node = messageNodes.lastOrNull { it.currentMessage.id == messageId } ?: return null
    if (node.id == messageNodes.lastOrNull()?.id && pendingToolCalls.isNotEmpty()) return null
    val original = node.currentMessage
    if (original.isPermanentlyDeleted || original.getTools().none { it.isPending }) return null
    val parts = original.parts.map { part ->
        if (part is UIMessagePart.Tool && part.isPending) cancelToolByUser(part) else part
    }
    return upsertMessage(node.id, original.copy(parts = parts).withToolLifecycle(id, TurnPhase.CANCELLED))
}

/** 再生成旧分支时，当前回复可能在历史中间。指定目标失效时绝不改写别的回复。 */
internal fun Conversation.cancelInterruptedTools(status: String? = null, messageId: Uuid? = null): Conversation? {
    val node = if (messageId == null) messageNodes.lastOrNull() else
        messageNodes.lastOrNull { it.currentMessage.id == messageId }
    val original = node?.currentMessage ?: return null
    if (original.isPermanentlyDeleted) return null
    val updated = original.discardUnfinishedTools().finishPendingTools(::cancelToolByUser)
    if (status != null && updated.role == me.rerere.ai.core.MessageRole.ASSISTANT) {
        return upsertMessage(node.id, updated.copy(
            interruption = status,
            // Keep operation receipts. A stopped text request with no output is
            // cleaned up by removeEmptyRuntimeReply, never sent back as an answer.
            parts = if (updated.runtimeTaskId != null) updated.parts
                else updated.parts.ifEmpty { listOf(UIMessagePart.Text("已中断")) },
        ).finishReasoning().withToolLifecycle(id, TurnPhase.CANCELLED))
    }
    return if (updated === original) null else upsertMessage(node.id, updated.withToolLifecycle(id, TurnPhase.INTERRUPTED))
}

private fun cancelToolByUser(tool: UIMessagePart.Tool): UIMessagePart.Tool = tool.copy(
    output = listOf(
        UIMessagePart.Text(
            when {
                tool.startedAt == null -> """{"status":"cancelled"}"""
                tool.isProtectedVaultInvocation() -> VaultWriteError.CANCEL_REQUESTED.json()
                else -> """{"status":"cancel_requested"}"""
            }
        )
    ),
    // 执行到一半被停止的工具，耗时算到取消为止
    finishedAt = tool.finishedAt ?: tool.startedAt?.let { Clock.System.now() },
)
