package me.rerere.rikkahub.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyInputMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.localFileUrls
import kotlin.uuid.Uuid

/** 收件箱里等待发给模型的一项 */
sealed interface InboxItem {
    val id: Uuid
}

/** 用户输入：等当前这一轮结束后各自开一轮 */
data class QueuedMessage(
    override val id: Uuid = Uuid.random(),
    val parts: List<UIMessagePart>,
    val annotations: List<UIMessageAnnotation> = emptyList(),
    val answer: Boolean = true,
    val isEditing: Boolean = false,
    val immediate: Boolean = false,
    // Optional in-memory observer; null result means the queued message was withdrawn.
    val reply: CompletableDeferred<String?>? = null,
) : InboxItem

/**
 * 运行时事件，例如后台命令结束：正在生成时在下一步请求模型前插进这一轮，空闲时单独开一轮。
 * [key] 标识事件来源，来源可以据此撤回已经不需要发送的通知。
 */
data class QueuedNotice(
    override val id: Uuid = Uuid.random(),
    val key: String,
    val notice: UIMessagePart.Notice,
) : InboxItem

data class InboxState(
    val items: List<InboxItem> = emptyList(),
    val paused: Boolean = false,
) {
    val messages: List<QueuedMessage> get() = items.filterIsInstance<QueuedMessage>()
    val notices: List<QueuedNotice> get() = items.filterIsInstance<QueuedNotice>()
}

/** 收件箱决定的下一轮 */
sealed interface InboxTurn {
    /** 发送这条用户输入；要回复时等待中的通知存成它之前的节点 */
    data class Message(val message: QueuedMessage) : InboxTurn

    /** 只有通知在等，单独开一轮；通知在开始时用 [ConversationInbox.takeNotices] 取 */
    data object Notices : InboxTurn
}

internal fun unreferencedQueuedAttachmentUrls(
    previous: QueuedMessage,
    conversations: List<Conversation>,
    pendingMessages: List<QueuedMessage>,
): Set<String> {
    val retainedParts = conversations.flatMap { conversation ->
        conversation.messageNodes.flatMap { node -> node.messages.flatMap { it.parts } }
    } + pendingMessages.flatMap { it.parts }
    return previous.parts.localFileUrls() - retainedParts.localFileUrls()
}

/** Pending input is kept outside conversation history until dispatched. */
class MessageQueuePausedException : IllegalStateException()

/**
 * 会话收件箱：等待发给模型的用户输入和运行时事件，进入会话历史之前都放在这里。
 *
 * 暂停只挡住开始新的一轮；正在进行的一轮仍然会在步骤之间取走通知。
 */
class ConversationInbox {
    private val mutableState = MutableStateFlow(InboxState())
    val state = mutableState.asStateFlow()
    // A recovered item or an unselected item in a paused queue needs an explicit send.
    private val manual = mutableSetOf<Uuid>()

    /** 回收的消息只作草稿，不重放请求、打断或语音回调。 */
    @Synchronized
    internal fun restore(messages: List<QueuedMessage>, afterInterrupt: Boolean = false) {
        val current = state.value
        val seen = current.messages.mapTo(mutableSetOf()) { it.id }
        val added = messages.filter { seen.add(it.id) }.map {
            it.copy(immediate = false, isEditing = false, reply = null)
        }
        if (added.isEmpty()) return
        manual.addAll(added.map { it.id })
        // 插话可能赶在旧输入写入历史之前。回收旧输入时保留已经确认的插话顺序，
        // 最后一条插话出队后由 takeNext 停在草稿上。重启或主动暂停时仍需手动发送。
        val at = if (afterInterrupt && !current.paused) {
            current.items.takeWhile { it is QueuedMessage && it.immediate && it.id !in manual }.size
        } else 0
        mutableState.value = current.copy(
            items = current.items.take(at) + added + current.items.drop(at),
            paused = at == 0,
        )
    }

    @Synchronized
    fun enqueue(
        parts: List<UIMessagePart>,
        annotations: List<UIMessageAnnotation> = emptyList(),
        answer: Boolean = true,
        reply: CompletableDeferred<String?>? = null,
        first: Boolean = false,
    ) {
        if (parts.isEmptyInputMessage() && parts.none { it is UIMessagePart.Notice }) {
            reply?.complete(null)
            return
        }
        val item =
            QueuedMessage(immediate = first, parts = parts.toList(), annotations = annotations.toList(), answer = answer, reply = reply)
        enqueue(item)
    }

    @Synchronized
    internal fun enqueue(item: QueuedMessage) {
        val items = state.value.items
        if (items.any { it.id == item.id }) return
        mutableState.value = state.value.copy(items = if (item.immediate) {
            val at = items.indexOfLast { it is QueuedMessage && it.immediate } + 1
            items.take(at) + item + items.drop(at)
        } else items + item)
    }

    /** An explicit new send may pass drafts held by a failed turn or process recovery.
     * It never releases those drafts and never interrupts an active generation. */
    @Synchronized
    internal fun submit(item: QueuedMessage) {
        if (state.value.paused && state.value.messages.isEmpty()) resume()
        if (state.value.paused) {
            enqueue(item)
            promote(item.id)
            resume()
        } else {
            enqueue(if (manual.isNotEmpty()) item.copy(immediate = true) else item)
        }
    }

    @Synchronized
    fun promote(id: Uuid): Boolean {
        val current = state.value
        val item = current.messages.firstOrNull { it.id == id && !it.isEditing } ?: return false
        if (item.immediate && !current.paused) return false
        if (current.paused) {
            // A row arrow is consent for this one request, even if the earlier user turn
            // failed or an interrupt had already been waiting at the front.
            current.messages.mapTo(manual) { it.id }
        }
        manual.remove(id)
        val rest = current.items.filterNot { it.id == id }.map {
            if (current.paused && it is QueuedMessage && it.immediate) it.copy(immediate = false) else it
        }
        val at = rest.indexOfLast { it is QueuedMessage && it.immediate } + 1
        mutableState.value = current.copy(items = rest.take(at) + item.copy(immediate = true) + rest.drop(at))
        return true
    }

    /** 放入一条通知；同一来源已有没发出的通知时原地替换 */
    @Synchronized
    fun post(key: String, notice: UIMessagePart.Notice) {
        val items = state.value.items
        val index = items.indexOfFirst { it is QueuedNotice && it.key == key }
        mutableState.value = state.value.copy(
            items = if (index == -1) {
                items + QueuedNotice(key = key, notice = notice)
            } else {
                items.toMutableList().apply { set(index, (get(index) as QueuedNotice).copy(notice = notice)) }
            },
        )
    }

    /** 撤回还没发出的通知；已经发出的不受影响 */
    @Synchronized
    fun withdraw(key: String) {
        mutableState.value = state.value.copy(
            items = state.value.items.filterNot { it is QueuedNotice && it.key == key },
        )
    }

    /**
     * 取出下一轮：先发用户输入，只剩通知时单独开一轮。
     * 正在编辑的队首挡住后面的用户输入，但不挡通知。
     */
    @Synchronized
    fun takeNext(): InboxTurn? {
        val current = state.value
        if (current.paused) return null
        val head = current.messages.firstOrNull()
        if (head != null && !head.isEditing) {
            if (head.id in manual) return null
            val items = current.items.filterNot { it.id == head.id }
            mutableState.value = current.copy(
                items = items,
                paused = items.filterIsInstance<QueuedMessage>().firstOrNull()?.id in manual,
            )
            return InboxTurn.Message(head)
        }
        return InboxTurn.Notices.takeIf { current.notices.isNotEmpty() }
    }

    /** 取出全部通知，按放入顺序；不受暂停影响 */
    @Synchronized
    fun takeNotices(): List<UIMessagePart.Notice> {
        val current = state.value
        val notices = current.notices
        if (notices.isEmpty()) return emptyList()
        mutableState.value = current.copy(items = current.items.filterNot { it is QueuedNotice })
        return notices.map { it.notice }
    }

    @Synchronized
    fun remove(id: Uuid): InboxItem? {
        val removed = state.value.items.find { it.id == id } ?: return null
        mutableState.value = state.value.copy(items = state.value.items.filterNot { it.id == id })
        manual.remove(id)
        (removed as? QueuedMessage)?.reply?.complete(null)
        return removed
    }

    @Synchronized
    fun beginEdit(id: Uuid): QueuedMessage? {
        val message = state.value.messages.find { it.id == id && !it.isEditing } ?: return null
        mutableState.value = state.value.copy(
            items = state.value.items.map { if (it.id == id) message.copy(isEditing = true) else it },
        )
        return message
    }

    @Synchronized
    fun finishEdit(id: Uuid, parts: List<UIMessagePart>? = null): QueuedMessage? {
        if (parts != null && parts.isEmptyInputMessage()) return null
        val previous = state.value.messages.find { it.id == id } ?: return null
        mutableState.value = state.value.copy(
            items = state.value.items.map {
                if (it.id == id) {
                    previous.copy(parts = parts?.toList() ?: previous.parts, isEditing = false)
                } else {
                    it
                }
            },
        )
        // 取消编辑只释放占位，不能清理原附件。
        return previous.takeIf { parts != null }
    }

    @Synchronized
    fun pause() {
        mutableState.value = state.value.copy(paused = true)
        state.value.messages.forEach { it.reply?.completeExceptionally(MessageQueuePausedException()) }
    }

    fun failReplyWaiters(message: String) {
        state.value.messages.forEach {
            it.reply?.completeExceptionally(IllegalStateException(message))
        }
    }

    @Synchronized
    fun resume(confirmed: Boolean = false) {
        if (confirmed) manual.clear()
        mutableState.value = state.value.copy(paused = state.value.messages.firstOrNull()?.id in manual)
    }
}
