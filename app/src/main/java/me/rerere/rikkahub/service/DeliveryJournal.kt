package me.rerere.rikkahub.service

import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.serialization.Serializable
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyInputMessage
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import me.rerere.rikkahub.data.repository.sourceRefOrNull

/** 只接纳输入栏内容。不持久化运行通知、工具参数、后台回调或执行权限。 */
@Serializable
internal data class PendingInput(
    val requestId: String,
    val parts: List<UIMessagePart>,
    val annotations: List<UIMessageAnnotation>,
    val answer: Boolean,
    val immediate: Boolean,
) {
    init {
        require(
            annotations.all {
                it is UIMessageAnnotation.ReplyReference ||
                    it is UIMessageAnnotation.MomentReference ||
                    it is UIMessageAnnotation.LetterReference ||
                    (it is UIMessageAnnotation.ChatObjectReference && it.sourceRefOrNull() != null)
            } &&
                !parts.isEmptyInputMessage() &&
                parts.all {
                    it is UIMessagePart.Text ||
                        it is UIMessagePart.Image ||
                        it is UIMessagePart.Video ||
                        it is UIMessagePart.Audio ||
                        it is UIMessagePart.Document
                }
        )
    }

    fun recover() = QueuedMessage(Uuid.parse(requestId), parts, annotations, answer)

    companion object {
        fun from(item: QueuedMessage) =
            PendingInput(
                item.id.toString(),
                item.parts,
                item.annotations,
                item.answer,
                item.immediate,
            )
    }
}

@Serializable
internal data class SendReceipt(val requestId: String, val event: String, val at: Long)

@Serializable
internal data class DeliveryLedger(
    val window: String,
    val pending: List<PendingInput> = emptyList(),
    val receipts: List<SendReceipt> = emptyList(),
) {
    private fun change(id: String, event: String, next: List<PendingInput>) =
        copy(
            pending = next,
            receipts = (receipts + SendReceipt(id, event, System.currentTimeMillis())).takeLast(64),
        )

    fun add(item: QueuedMessage): DeliveryLedger {
        val entry = PendingInput.from(item)
        val id = entry.requestId
        check(pending.none { it.requestId == id } && receipts.none { it.requestId == id })
        val at = if (entry.immediate) pending.indexOfLast { it.immediate } + 1 else pending.size
        return change(id, "queued", pending.take(at) + entry + pending.drop(at))
    }

    fun edit(item: QueuedMessage): DeliveryLedger {
        val entry = PendingInput.from(item)
        check(pending.any { it.requestId == entry.requestId })
        return change(
            entry.requestId,
            "edited",
            pending.map { if (it.requestId == entry.requestId) entry else it },
        )
    }

    fun finish(id: String, event: String): DeliveryLedger {
        val next = pending.filterNot { it.requestId == id }
        return if (pending.size == next.size) this else change(id, event, next)
    }

    /** 进程可能恰好在会话事务提交后、回执写入前退出。按全部分支去重。 */
    fun reconcile(archived: Set<String>): DeliveryLedger =
        pending.fold(this) { book, entry ->
            if (entry.requestId in archived) book.finish(entry.requestId, "archived") else book
        }
}

/** 每个窗口独立使用设备密钥加密的原子文件，调用方持有该窗口的 deliveryMutex。 */
internal class DeliveryJournal(root: File) {
    private val store =
        EncryptedSnapshotStore(File(root, "chat-outbox-v1"), DeliveryLedger.serializer())

    fun update(id: Uuid, transform: (DeliveryLedger) -> DeliveryLedger): DeliveryLedger {
        val window = id.toString()
        val key = UUID.fromString(window)
        val old =
            try {
                store.read(key)
            } catch (_: FileNotFoundException) {
                DeliveryLedger(window)
            }
        check(old.window == window)
        val next = transform(old)
        if (next !== old) {
            store.write(key, next)
            // AtomicFile.finishWrite can log an unsuccessful rename without throwing.
            check(store.read(key) == next) { "待发消息未能保存" }
        }
        return next
    }

    fun discard(id: Uuid) = store.discard(UUID.fromString(id.toString()))
}
