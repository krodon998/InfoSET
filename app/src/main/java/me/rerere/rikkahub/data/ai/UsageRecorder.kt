package me.rerere.rikkahub.data.ai

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.merge
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.effectivePricing
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.estimatedCostMicros
import me.rerere.rikkahub.data.db.dao.UsageRecordDAO
import me.rerere.rikkahub.data.db.entity.UsageRecordEntity
import me.rerere.rikkahub.data.runtime.RuntimeBillingSource
import me.rerere.rikkahub.data.runtime.RuntimeUsageLink
import java.net.URI
import kotlin.uuid.Uuid
import kotlin.time.TimeSource

private const val TAG = "UsageRecorder"

/** 用量从哪类请求来，按名称存进 usage_record.source */
enum class UsageSource {
    CHAT,
    COMPRESSION,
    TITLE,
    SUGGESTION,
    TRANSLATION,
    MEMORY,
    OCR,
    BACKGROUND,
    SECRETARY,
}

/** 记录用量时附带的归属信息 */
data class UsageTag(
    val source: UsageSource,
    val assistantId: Uuid? = null,
    val conversationId: Uuid? = null,
    val runtimeAttemptId: String? = null,
    val memoryStage: String? = null,
    val memoryTask: String? = null,
)

/**
 * 把每次模型请求的 usage 写进 usage_record。
 *
 * 发起请求的地方用 [wrap] 包一层 provider，每次 generateText / streamText 结束时记一行；
 * 重试的每次尝试都是独立的请求，各记各的。写库在 [scope] 里异步进行，失败只打日志，不影响请求本身。
 */
class UsageRecorder(
    private val dao: UsageRecordDAO,
    private val scope: CoroutineScope,
    private val runtimeFacts: RuntimeUsageLink,
) {
    fun <T : ProviderSetting> wrap(provider: Provider<T>, tag: UsageTag): Provider<T> =
        UsageRecordingProvider(provider, tag)

    private fun record(
        tag: UsageTag,
        providerSetting: ProviderSetting,
        params: TextGenerationParams,
        usage: TokenUsage,
        durationMs: Long,
    ) {
        if (usage.promptTokens <= 0 && usage.completionTokens <= 0) return
        val estimatedCost = usage.estimatedCostMicros(params.model.effectivePricing())
        val record = UsageRecordEntity(
            createdAt = System.currentTimeMillis(),
            source = tag.source.name,
            providerId = providerSetting.id.toString(),
            modelId = params.model.id.toString(),
            modelName = params.model.modelId,
            assistantId = tag.assistantId?.toString(),
            conversationId = tag.conversationId?.toString(),
            promptTokens = usage.promptTokens,
            completionTokens = usage.completionTokens,
            cachedTokens = usage.cachedTokens,
            cacheWriteTokens = usage.cacheWriteTokens,
            reasoningTokens = usage.reasoningTokens,
            durationMs = durationMs,
            estimatedCostMicros = estimatedCost ?: 0,
            reasoningLevel = params.reasoningLevel.name,
        )
        scope.launch {
            runCatching {
                val recordId = dao.insert(record)
                tag.runtimeAttemptId?.let { attemptId ->
                    runtimeFacts.linkUsage(
                        attemptId = attemptId,
                        usageRecordId = recordId,
                        estimatedCostMicros = estimatedCost,
                        billingSource = providerSetting.runtimeBillingSource(estimatedCost),
                    )
                }
            }.onFailure { Log.w(TAG, "Failed to record usage", it) }
        }
    }

    private fun ProviderSetting.runtimeBillingSource(
        estimatedCostMicros: Long?,
    ): RuntimeBillingSource = when {
        this is ProviderSetting.Account -> RuntimeBillingSource.SUBSCRIPTION
        this is ProviderSetting.ApiKey && isLoopbackEndpoint(baseUrl) -> RuntimeBillingSource.LOCAL
        estimatedCostMicros != null -> RuntimeBillingSource.API_ESTIMATE
        else -> RuntimeBillingSource.UNKNOWN
    }

    private fun isLoopbackEndpoint(baseUrl: String): Boolean = runCatching {
        when (URI(baseUrl.trim()).host?.lowercase()) {
            "localhost", "127.0.0.1", "::1", "[::1]", "0.0.0.0" -> true
            else -> false
        }
    }.getOrDefault(false)

    private inner class UsageRecordingProvider<T : ProviderSetting>(
        private val delegate: Provider<T>,
        private val tag: UsageTag,
    ) : Provider<T> by delegate {
        override suspend fun generateText(
            providerSetting: T,
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): TextGenerationResult {
            val started = TimeSource.Monotonic.markNow()
            return delegate.generateText(providerSetting, messages, params).also { result ->
                result.usage?.let {
                    record(tag, providerSetting, params, it, started.elapsedNow().inWholeMilliseconds)
                }
            }
        }

        override suspend fun streamText(
            providerSetting: T,
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): Flow<StreamChunk> {
            val upstream = delegate.streamText(providerSetting, messages, params)
            return flow {
                // 同一次请求里的 usage 是逐步更新的快照，按 merge 合并；中途取消或出错时已经产生的用量也要记下
                var usage: TokenUsage? = null
                val started = TimeSource.Monotonic.markNow()
                try {
                    upstream.collect { chunk ->
                        if (chunk is StreamChunk.Usage) usage = usage.merge(chunk.usage)
                        emit(chunk)
                    }
                } finally {
                    usage?.let { record(tag, providerSetting, params, it, started.elapsedNow().inWholeMilliseconds) }
                }
            }
        }
    }
}
