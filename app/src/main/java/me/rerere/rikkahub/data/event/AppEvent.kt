package me.rerere.rikkahub.data.event

import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.model.ApprovalAddress
import me.rerere.ai.ui.UIMessage
import kotlin.uuid.Uuid

sealed class AppEvent {
    data class Speak(val text: String, val audioId: String? = null) : AppEvent()
    data object OpenUsageAccessSettings : AppEvent()

    /** 聊天生成过程中的流式更新，由 ChatNotificationManager 消费用于 Live Update 通知。 */
    data class ChatGenerationUpdate(
        val conversationId: Uuid,
        val lastMessage: UIMessage,
        val senderName: String,
    ) : AppEvent()

    /**
     * 聊天生成结束（完成、失败或取消）。
     * [contentPreview] 仅用于已完成的回复。审批通知跟随 [approval]，目标失效即移除。
     */
    data class ChatGenerationEnded(
        val conversationId: Uuid,
        val senderName: String,
        val contentPreview: String?,
        val approval: Flow<ApprovalAddress?>? = null,
    ) : AppEvent()
}
