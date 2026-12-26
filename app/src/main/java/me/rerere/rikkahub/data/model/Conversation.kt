package me.rerere.rikkahub.data.model

import android.net.Uri
import androidx.core.net.toUri
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.ModelSnapshot
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withStablePartIds
import me.rerere.ai.ui.activeApprovalTools
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.ui.argumentsComplete
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.util.InstantSerializer
import me.rerere.rikkahub.data.datastore.DEFAULT_ASSISTANT_ID
import me.rerere.rikkahub.data.datastore.Settings
import java.time.Instant
import kotlin.uuid.Uuid

// Keep reasoning, receipts, attachments and edited versions in the archive. Whitespace
// in an otherwise empty provider frame is not an assistant answer.
private fun UIMessage.isEmptyRuntimeSeed(): Boolean =
    role == MessageRole.ASSISTANT && runtimeTaskId != null && !isContextCheckpoint &&
        !isPermanentlyDeleted && annotations.isEmpty() && translation.isNullOrBlank() &&
        inlineUiState.isEmpty() && parts.all { part ->
            when (part) {
                is UIMessagePart.Text -> part.text.isBlank()
                is UIMessagePart.Reasoning -> part.reasoning.isBlank()
                else -> false
            }
        }

@Serializable
data class Conversation(
    val id: Uuid = Uuid.random(),
    val assistantId: Uuid,
    val title: String = "",
    val messageNodes: List<MessageNode>,
    val chatSuggestions: List<String> = emptyList(),
    val isPinned: Boolean = false,
    @Serializable(with = InstantSerializer::class)
    val createAt: Instant = Instant.now(),
    @Serializable(with = InstantSerializer::class)
    val updateAt: Instant = Instant.now(),
    val customSystemPrompt: String? = null,
    val modeInjectionIds: Set<Uuid> = emptySet(),
    val lorebookIds: Set<Uuid> = emptySet(),
    // 会话开始后固定的配置，null 表示尚未开始、跟随助手
    val config: ConversationConfig? = null,
    // Absolute path inside the workspace rootfs
    val workspaceCwd: String? = null,
    // 所属文件夹（助手内分组），null 表示未归入任何文件夹
    val folderId: Uuid? = null,
    @Transient
    val newConversation: Boolean = false
) {
    val files: List<Uri>
        get() = messageNodes
            .flatMap { node -> node.messages.flatMap { it.parts } }
            .localFileUrls()
            .map { it.toUri() }

    /**
     *  当前选中的 message
     */
    val currentMessages
        get(): List<UIMessage> {
            return messageNodes.map { node -> node.messages[node.selectIndex] }
        }

    fun getMessageNodeByMessageId(messageId: Uuid): MessageNode? {
        return messageNodes.firstOrNull { node -> node.messages.any { it.id == messageId } }
    }

    fun updateCurrentMessages(messages: List<UIMessage>): Conversation {
        val newNodes = this.messageNodes.toMutableList()

        messages.forEachIndexed { index, message ->
            val node = newNodes
                .getOrElse(index) { message.toMessageNode() }

            val newMessages = node.messages.toMutableList()
            var newMessageIndex = node.selectIndex
            if (newMessages.any { it.id == message.id }) {
                newMessages[newMessages.indexOfFirst { it.id == message.id }] = message
            } else {
                newMessages.add(message)
                newMessageIndex = newMessages.lastIndex
            }

            val newNode = node.copy(
                messages = newMessages,
                selectIndex = newMessageIndex
            )

            // 更新newNodes
            if (index > newNodes.lastIndex) {
                newNodes.add(newNode)
            } else {
                newNodes[index] = newNode
            }
        }

        return this.copy(
            messageNodes = newNodes
        )
    }

    /**
     * 写入一条消息：[nodeId] 节点里已有同 id 的消息就原地替换（不改变选中的分支），否则作为新分支加入并选中；
     * 节点不存在时追加到末尾。按节点 id 而不是下标定位，生成期间别的节点被增删、分支被切换，回复也不会写错位置。
     */
    fun upsertMessage(nodeId: Uuid, message: UIMessage): Conversation {
        // 生成中的回复几乎总在最后一个节点
        val index = messageNodes.indexOfLast { it.id == nodeId }
        if (index == -1) {
            return copy(messageNodes = messageNodes + MessageNode(id = nodeId, messages = listOf(message)))
        }
        val node = messageNodes[index]
        val existing = node.messages.indexOfFirst { it.id == message.id }
        val updated = if (existing == -1) {
            node.copy(messages = node.messages + message, selectIndex = node.messages.size)
        } else {
            node.copy(messages = node.messages.toMutableList().also { it[existing] = message })
        }
        return copy(messageNodes = messageNodes.toMutableList().also { it[index] = updated })
    }

    /**
     * Provider/runtime 在首 token 前失败时，AgentLoop 会把本步回滚到空 seed。
     * 这类空助手版本只用于生成中的状态回滚，不应作为一条真实聊天消息留在时间线。
     * 已有正文/工具/通知的部分回复一律保留；重新生成时也只移除本次空分支，不碰旧分支。
     */
    fun removeEmptyRuntimeReply(runtimeTaskId: String): Conversation = pruneRuntimeSeeds(runtimeTaskId)

    /** Opening a window can reveal several consecutive empty retries. Stop at the first real version. */
    fun removeStaleEmptyRuntimeReplies(): Conversation = pruneRuntimeSeeds(null)

    private fun pruneRuntimeSeeds(task: String?): Conversation {
        fun disposable(message: UIMessage) =
            (task == null || message.runtimeTaskId == task) && message.isEmptyRuntimeSeed()

        var changed = false
        val nodes = messageNodes.mapNotNull { node ->
            if (!disposable(node.currentMessage)) return@mapNotNull node
            changed = true
            var first = node.selectIndex
            var end = first + 1
            while (first > 0 && disposable(node.messages[first - 1])) first--
            if (first == 0) {
                while (end < node.messages.size && disposable(node.messages[end])) end++
            }
            val kept = node.messages.take(first) + node.messages.drop(end)
            if (kept.isEmpty()) null
            else node.copy(messages = kept, selectIndex = (first - 1).coerceAtLeast(0))
        }
        return if (changed) copy(messageNodes = nodes) else this
    }

    companion object {
        fun ofId(
            id: Uuid,
            assistantId: Uuid = DEFAULT_ASSISTANT_ID,
            messages: List<MessageNode> = emptyList(),
            newConversation: Boolean = false
        ) = Conversation(
            id = id,
            assistantId = assistantId,
            messageNodes = messages,
            newConversation = newConversation,
        )
    }
}

@Serializable
data class MessageNode(
    val id: Uuid = Uuid.random(),
    val messages: List<UIMessage>,
    val selectIndex: Int = 0,
    /**
     * Lightweight social reactions belong to the conversation archive itself. A reaction points at a concrete
     * message/version (and optionally one stable part) so switching branches never moves it to another response.
     * Keeping them in the serialized node also makes old JSON/backups forward-compatible without another Room table.
     */
    val reactions: List<MessageReaction> = emptyList(),
    @Transient
    val isFavorite: Boolean = false,
    /** UI-only owner for paged narration/history rows; never serialized into the window payload. */
    @Transient
    val sourceConversationId: Uuid? = null,
) {
    val currentMessage get() = if (messages.isEmpty() || selectIndex !in messages.indices) {
        throw IllegalStateException(
            "MessageNode has no valid current message: messages.size=${messages.size}, selectIndex=$selectIndex"
        )
    } else {
        messages[selectIndex]
    }

    val role get() = messages.firstOrNull()?.role ?: MessageRole.USER

    companion object {
        fun of(message: UIMessage) = MessageNode(
            messages = listOf(message),
            selectIndex = 0
        )
    }
}

@Serializable
data class MessageReaction(
    val messageId: Uuid,
    val partId: Uuid? = null,
    val actorId: String,
    val actorLabel: String,
    val emoji: String,
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant = Instant.now(),
    val segmentIndex: Int? = null,
)

/**
 * 最近一次回复结束时的上下文占用（token），取不到时返回 null。
 * 之后又插入了压缩检查点的话，记录的占用已经过时，同样返回 null。
 */
fun Conversation.lastContextTokens(): Int? {
    val messages = currentMessages
    val message = messages.lastOrNull { it.role == MessageRole.ASSISTANT } ?: return null
    val checkpoint = messages.lastOrNull { it.isContextCheckpoint }
    if (checkpoint != null && checkpoint.createdAt > message.createdAt) return null
    return message.contextTokens()
}

/** 在 [afterNodeId] 节点之后插入压缩检查点；该节点已不存在时返回 null。 */
internal fun Conversation.insertContextCheckpoint(afterNodeId: Uuid, summary: String): Conversation? {
    val index = messageNodes.indexOfFirst { it.id == afterNodeId }
    if (index == -1) return null
    val checkpoint = UIMessage.user(summary).copy(isContextCheckpoint = true).toMessageNode()
    return copy(
        messageNodes =
        messageNodes.subList(0, index + 1) + checkpoint + messageNodes.subList(index + 1, messageNodes.size),
    )
}

/** 有工具调用在等待用户审批：这一轮还没结束，排队的消息要等审批完成后再发 */
internal val Conversation.isAwaitingToolApproval: Boolean
    get() = pendingToolCalls.isNotEmpty()

/** 等待用户审批的工具调用，和 [isAwaitingToolApproval] 的判断一致 */
internal val Conversation.pendingToolCalls: List<UIMessagePart.Tool>
    get() = messageNodes.lastOrNull()?.currentMessage?.activeApprovalTools(id).orEmpty()

/** Protect only the live turn. A stale, unselected tool cannot freeze the whole archive. */
internal fun Conversation.blocksCompression(node: MessageNode): Boolean {
    if (node.id != messageNodes.lastOrNull()?.id) return false
    val message = node.currentMessage
    return pendingToolCalls.isNotEmpty() || message.forGeneration(
        isTail = true, approvedMessage = message.id, resumedTask = null, conversationId = id,
    )?.getTools()?.any { it.canResumeExecution } == true
}

/**
 * 只裁剪模型请求中的未完成调用。不要把结果写回存档，也不要改选其他分支。
 * 同一条回复前面可能已有正文、完成的操作和附件。
 */
internal fun UIMessage.forGeneration(
    isTail: Boolean,
    approvedMessage: Uuid?,
    resumedTask: String?,
    conversationId: Uuid? = null,
    retryableTool: String? = null,
): UIMessage? {
    // An interrupted reasoning preview can be inspected locally, but cannot be used
    // as an empty assistant answer (or continued as the next turn's seed).
    if (role == MessageRole.ASSISTANT && runtimeTaskId != null && !isContextCheckpoint &&
        (interruption != null || isEmptyRuntimeSeed()) &&
        parts.all { it is UIMessagePart.Reasoning || (it is UIMessagePart.Text && it.text.isBlank()) }
    ) return null
    val tools = getTools()
    val open = tools.filterNot { it.isExecuted }
    if (open.isEmpty()) return this
    val explicit = approvedMessage == id
    val recovering = resumedTask != null && resumedTask == runtimeTaskId
    val snapshot = toolLifecycle
    val owner = snapshot == null || (
        snapshot.conversationId == conversationId?.toString() &&
            snapshot.turnId == (runtimeTaskId ?: id.toString()) &&
            snapshot.phase !in setOf(TurnPhase.INTERRUPTED, TurnPhase.CANCELLED, TurnPhase.COMPLETED)
        )
    val eligible = if (isTail && role == MessageRole.ASSISTANT && !isPermanentlyDeleted &&
        !isHiddenFromTimeline && (interruption == null || interruption == "interrupted_before_dispatch") &&
        owner && (explicit || recovering)
    ) {
        val count = tools.groupingBy { it.toolCallId }.eachCount()
        open.filter { call ->
            call.startedAt == null && call.finishedAt == null && count[call.toolCallId] == 1 &&
                call.argumentsComplete() && (snapshot == null || snapshot.calls[call.toolCallId] in
                    setOf(TurnPhase.APPLYING_RESULT, TurnPhase.BUILDING_TOOL_CALL, TurnPhase.AWAITING_APPROVAL))
        }
    } else emptyList()
    // The runtime can wake one explicitly retryable read. Keep Auto so the agent still
    // checks the live permission and the target policy before actually dispatching it.
    val safeRead = recovering && open.size == 1 && eligible.singleOrNull()?.let {
        it.toolName == retryableTool && it.approvalState == me.rerere.ai.ui.ToolApprovalState.Auto
    } == true
    val resume = safeRead || (eligible.none { it.isPending } && eligible.any { it.canResumeExecution })
    val safe = parts.filterNot { part ->
        part is UIMessagePart.Tool && !part.isExecuted &&
            (!resume || part !in eligible || (!explicit && !safeRead && !part.canResumeExecution))
    }
    return when {
        safe.isEmpty() -> null
        safe.size == parts.size -> this
        else -> copy(parts = safe)
    }
}

fun UIMessage.toMessageNode(): MessageNode {
    return MessageNode(
        messages = listOf(this),
        selectIndex = 0
    )
}

/**
 * 给还没有模型快照的消息补上快照，没有可补的消息时原样返回。
 *
 * 在保存会话时调用：新生成的消息由此带上快照，引入快照之前的旧消息也在会话下次保存时补齐。
 * 模型已经被删除的旧消息无从补起，保持原样。
 */
fun Conversation.fillModelSnapshots(settings: Settings): Conversation {
    val models = settings.providers.flatMap { it.models }.associateBy { it.id }
    val nodes = messageNodes.map { node ->
        val messages = node.messages.map { it.fillModelSnapshot(models) }
        if (messages == node.messages) node else node.copy(messages = messages)
    }
    return if (nodes == messageNodes) this else copy(messageNodes = nodes)
}

/**
 * Give every message part a durable identity before the conversation is persisted.
 *
 * Existing IDs survive edits, tool updates and backups. Legacy messages receive deterministic IDs derived from
 * message ID and part path, so old references are stable before and after the first migrated save.
 */
fun Conversation.fillPartIds(): Conversation {
    val nodes = messageNodes.map { node ->
        val messages = node.messages.map(UIMessage::withStablePartIds)
        if (messages == node.messages) node else node.copy(messages = messages)
    }
    return if (nodes == messageNodes) this else copy(messageNodes = nodes)
}

private fun UIMessage.fillModelSnapshot(models: Map<Uuid, Model>): UIMessage {
    if (modelSnapshot != null) return this
    val model = modelId?.let(models::get) ?: return this
    return copy(modelSnapshot = ModelSnapshot(modelId = model.modelId, displayName = model.displayName))
}

/** 本地附件引用，包含工具结果中的嵌套附件。 */
internal fun List<UIMessagePart>.localFileUrls(): Set<String> = buildSet {
    this@localFileUrls.forEach { part ->
        val url = when (part) {
            is UIMessagePart.Image -> part.url
            is UIMessagePart.Document -> part.url
            is UIMessagePart.Video -> part.url
            is UIMessagePart.Audio -> part.url
            is UIMessagePart.Tool -> {
                addAll(part.output.localFileUrls())
                null
            }

            else -> null
        }
        if (url?.startsWith("file://") == true) add(url)
    }
}

/** 替换本地附件的地址，覆盖范围与 [localFileUrls] 一致，包含工具结果中的嵌套附件。 */
internal fun UIMessagePart.mapLocalFileUrls(transform: (String) -> String): UIMessagePart {
    fun String.mapped() = if (startsWith("file://")) transform(this) else this
    return when (this) {
        is UIMessagePart.Image -> copy(url = url.mapped())
        is UIMessagePart.Document -> copy(url = url.mapped())
        is UIMessagePart.Video -> copy(url = url.mapped())
        is UIMessagePart.Audio -> copy(url = url.mapped())
        is UIMessagePart.Tool -> copy(output = output.map { it.mapLocalFileUrls(transform) })
        else -> this
    }
}
