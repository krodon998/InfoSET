package me.rerere.rikkahub.ui.components.message

import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.serialization.encodeToString
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.ContextBlockSnapshot
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.utils.JsonInstant
import java.time.Duration

/** Stable, presentation-ready request facts for the message detail sheet. */
internal data class ChatMessageDetailSnapshot(
    val messageId: String,
    val role: String,
    val createdAt: String,
    val finishedAt: String?,
    val provider: String?,
    val model: String?,
    val reasoningLevel: String?,
    val contextSegmentId: String?,
    val stepCount: Int,
    val durationMillis: Long?,
    val estimatedCostMicros: Long?,
    val totalUsage: TokenUsage?,
    val lastUsage: TokenUsage?,
    val contextBlocks: List<ContextBlockSnapshot>,
    val rawJson: String,
)

internal fun UIMessage.toChatMessageDetailSnapshot(modelName: String?): ChatMessageDetailSnapshot {
    val duration = finishedAt?.let { end ->
        generationTimeMs ?: Duration.between(createdAt.toJavaLocalDateTime(), end.toJavaLocalDateTime()).toMillis()
    }?.takeIf { it >= 0 }
    return ChatMessageDetailSnapshot(
        messageId = id.toString(),
        role = role.name,
        createdAt = createdAt.toString(),
        finishedAt = finishedAt?.toString(),
        provider = providerSnapshot ?: providerId?.toString(),
        model = modelName ?: modelSnapshot?.displayName ?: modelSnapshot?.modelId ?: modelId?.toString(),
        reasoningLevel = reasoningLevel?.name,
        contextSegmentId = contextSegmentId,
        stepCount = stepCount ?: 1,
        durationMillis = duration,
        estimatedCostMicros = estimatedCostMicros,
        totalUsage = usage,
        lastUsage = lastRequestUsage(),
        contextBlocks = contextBlocks,
        rawJson = JsonInstant.encodeToString(this),
    )
}
