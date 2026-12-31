package me.rerere.rikkahub.ui.components.message

import kotlinx.datetime.toJavaLocalDateTime
import kotlinx.serialization.encodeToString
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.ContextBlockSnapshot
import me.rerere.ai.ui.ModelCallEvidence
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.runtime.RuntimeModelAttemptDetail
import me.rerere.rikkahub.data.runtime.RuntimeTaskDetail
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
    val runtimeTaskId: String? = null,
    val attempts: List<RuntimeModelAttemptDetail> = emptyList(),
    val modelCalls: List<ModelCallEvidence> = emptyList(),
    val hasUnknownCost: Boolean = false,
)

internal fun UIMessage.toChatMessageDetailSnapshot(
    modelName: String?,
    runtime: RuntimeTaskDetail? = null,
): ChatMessageDetailSnapshot {
    val selectedAttempt = runtime?.attempts?.lastOrNull { it.status == "SUCCEEDED" }
        ?: runtime?.attempts?.lastOrNull()
    val selectedCall = modelCalls.lastOrNull()
    val duration = finishedAt?.let { end ->
        generationTimeMs ?: Duration.between(createdAt.toJavaLocalDateTime(), end.toJavaLocalDateTime()).toMillis()
    }?.takeIf { it >= 0 }
    return ChatMessageDetailSnapshot(
        messageId = id.toString(),
        role = role.name,
        createdAt = createdAt.toString(),
        finishedAt = finishedAt?.toString(),
        provider = selectedCall?.providerName ?: selectedAttempt?.providerName ?: providerSnapshot ?: providerId?.toString(),
        model = selectedCall?.requestedModel ?: selectedAttempt?.modelDisplayName ?: selectedAttempt?.modelName
            ?: modelName ?: modelSnapshot?.displayName ?: modelSnapshot?.modelId ?: modelId?.toString(),
        reasoningLevel = selectedAttempt?.reasoningLevel ?: reasoningLevel?.name,
        contextSegmentId = selectedAttempt?.contextSegmentId ?: contextSegmentId,
        stepCount = runtime?.attempts?.filter { it.status == "SUCCEEDED" }?.map { it.stepKey }?.distinct()?.size
            ?.takeIf { it > 0 } ?: stepCount ?: 1,
        durationMillis = runtime?.attempts?.sumOf { it.usage?.durationMs ?: 0L }?.takeIf { it > 0 } ?: duration,
        estimatedCostMicros = if (runtime != null) runtime.estimatedCostMicros else estimatedCostMicros,
        totalUsage = runtime?.totalUsage ?: usage,
        lastUsage = confirmedLastUsage(runtime),
        contextBlocks = if (runtime != null) selectedAttempt?.contextBlocks.orEmpty() else contextBlocks,
        rawJson = JsonInstant.encodeToString(this),
        runtimeTaskId = runtimeTaskId,
        attempts = runtime?.attempts.orEmpty(),
        modelCalls = modelCalls,
        hasUnknownCost = runtime?.hasUnknownCost == true,
    )
}

/** Legacy multi-step totals must never be shown as a confirmed individual request. */
internal fun UIMessage.confirmedLastUsage(runtime: RuntimeTaskDetail?): TokenUsage? =
    runtime?.attempts?.lastOrNull { it.usage?.usage != null }?.usage?.usage
        ?: lastUsage ?: usage?.takeIf { stepCount == 1 }
