package me.rerere.rikkahub.data.ai

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.merge
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.WirePrefixTracker
import me.rerere.ai.provider.WirePrefixEvidence
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.officialApiPricing
import me.rerere.ai.provider.providers.openai.isOfficialOpenAI
import me.rerere.ai.provider.providers.openai.supportsOfficialFlex
import me.rerere.ai.provider.providers.openai.supportsExplicitResponseCache
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.estimatedCostMicros
import me.rerere.rikkahub.data.db.dao.UsageRecordDAO
import me.rerere.rikkahub.data.db.entity.UsageRecordEntity
import me.rerere.rikkahub.data.runtime.RuntimeBillingSource
import me.rerere.rikkahub.data.runtime.RuntimeUsageLink
import me.rerere.rikkahub.data.runtime.MemoryWireDiagnostic
import java.net.URI
import kotlin.uuid.Uuid
import kotlin.time.TimeSource

private const val TAG = "UsageRecorder"

// A diagnostic sink is never a prerequisite for storing a provider receipt.
// The local JVM has no Android Log implementation; a device diagnostic sink
// can also fail. In either case do not lose the model response or usage row.
private inline fun usageDiagnostic(log: () -> Unit) {
    try {
        log()
    } catch (_: RuntimeException) {
        // Diagnostic-only failure. Never alter the receipt.
    }
}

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
    CACHE_KEEPALIVE,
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

/** The reusable MEMORY scope follows the actual cache key; unrelated actors/providers/stages
 * never share a comparison. A missing key is one isolated request, not a guessed prefix.
 * This is a local tracking key only and is never copied, logged or sent.
 */
internal fun memoryWireScope(tag: UsageTag, setting: ProviderSetting, params: TextGenerationParams): String? {
    if (tag.source != UsageSource.MEMORY) return null
    val actor = tag.assistantId ?: return null
    val reuse = params.promptCacheKey?.toString()
    val single = if (reuse == null) tag.runtimeAttemptId ?: return null else null
    val scope = listOf(actor.toString(), setting.id.toString(), tag.memoryStage.orEmpty(),
        reuse ?: "single:$single").joinToString("") { "${it.length}:$it" }
    return "memory/" + java.util.UUID.nameUUIDFromBytes(scope.toByteArray(Charsets.UTF_8))
}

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
    private val wire = WirePrefixTracker()
    // Keep background work from evicting the chat conversation's bounded history.
    private val memoryWire = WirePrefixTracker()
    private fun capture(tag: UsageTag, setting: ProviderSetting, params: TextGenerationParams,
        messages: List<UIMessage>, isolatedMemoryTransport: Boolean = false): WirePrefixTracker.Capture? {
        if (setting !is ProviderSetting.ChatGPT && setting !is ProviderSetting.OpenAI) return null
        if (tag.source == UsageSource.MEMORY) {
            val scope = memoryWireScope(tag, setting, params) ?: return null
            // Never provide a debug-buffer attempt ID for private memory work.
            // Only the HMAC comparison and fixed codes/counts may leave the tracker.
            return memoryWire.begin(scope, setting.id.toString(), setting is ProviderSetting.ChatGPT,
                params.promptCacheKey?.toString(), tag.runtimeAttemptId, attemptId = null,
                isolatedMemorySessionId = params.sessionId.takeIf { isolatedMemoryTransport })
        }
        if (tag.source != UsageSource.CHAT) return null
        val conversation = tag.conversationId?.toString() ?: return null
        val turn = messages.lastOrNull {
            it.role == MessageRole.USER && !it.isSynthetic && !it.developerInstruction
        }?.id?.toString()
        return wire.begin(conversation, setting.id.toString(),
            setting is ProviderSetting.ChatGPT, params.contextSegmentId, turn, tag.runtimeAttemptId)
    }

    private fun WirePrefixTracker.Capture?.finish(actual: ProviderReportedModel?): WirePrefixEvidence? =
        runCatching { this?.complete(actual?.name) }.getOrNull()

    fun <T : ProviderSetting> wrap(provider: Provider<T>, tag: UsageTag): Provider<T> =
        UsageRecordingProvider(provider, tag)

    internal fun <T : ProviderSetting> wrapMemory(provider: Provider<T>, tag: UsageTag,
        diagnostic: (MemoryWireDiagnostic?) -> Unit): Provider<T> {
        require(tag.source == UsageSource.MEMORY)
        return UsageRecordingProvider(provider, tag, diagnostic)
    }

    /** Use only an actual provider receipt; a missing response must remain unknown in the dispatch budget. */
    internal fun recordObservedUsage(tag: UsageTag, providerSetting: ProviderSetting,
        params: TextGenerationParams, usage: TokenUsage, durationMs: Long,
        actualModel: String? = null, modelEvidenceSource: String? = null) {
        record(tag, providerSetting, params, usage, durationMs, null,
            providerReportedModel(actualModel, modelEvidenceSource),
            invalidReportedModel(actualModel, modelEvidenceSource))
    }

    private fun record(
        tag: UsageTag,
        providerSetting: ProviderSetting,
        params: TextGenerationParams,
        usage: TokenUsage,
        durationMs: Long,
        prefix: WirePrefixEvidence?,
        actual: ProviderReportedModel? = null,
        contradictoryModelEvidence: Boolean = false,
    ) {
        if (usage.promptTokens <= 0 && usage.completionTokens <= 0) return
        val officialExplicit = providerSetting.isOfficialOpenAI() && providerSetting is ProviderSetting.OpenAI &&
            providerSetting.useResponseApi && supportsExplicitResponseCache(params.model.modelId)
        val estimatedCost = if (contradictoryModelEvidence) null
            else usageReceiptEstimateMicros(providerSetting, params, usage, actualModel = actual?.name)
        if (providerSetting.isOfficialOpenAI()) {
            usageDiagnostic { Log.i(TAG, "Official API service_tier=${usage.serviceTier?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) } ?: "unconfirmed"}; token estimate only, not invoice") }
        }
        if (officialExplicit && usage.cacheWriteTokens > 0) {
            val split = usage.cacheWriteTtlUsage?.takeIf { it.total == usage.cacheWriteTokens }
            usageDiagnostic { Log.i(TAG, "Official cache receipt: read=${usage.cachedTokens}, write=${usage.cacheWriteTokens}, " +
                "30m=${split?.ttl30mTokens ?: "unknown"}, 12h=${split?.ttl12hTokens ?: "unknown"}; " +
                (if (split == null) "upper-bound write estimate" else "token estimate, not invoice")) }
        }
        val split = usage.cacheWriteTtlUsage?.takeIf { it.total == usage.cacheWriteTokens && it.ttl30mTokens >= 0 && it.ttl12hTokens >= 0 }
        val record = UsageRecordEntity(
            createdAt = System.currentTimeMillis(),
            source = tag.source.name,
            providerId = providerSetting.id.toString(),
            modelId = params.model.id.toString(),
            modelName = params.model.modelId,
            actualModelName = actual?.name?.takeUnless { contradictoryModelEvidence },
            actualModelEvidenceSource = actual?.source?.takeUnless { contradictoryModelEvidence },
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
            serviceTier = usage.serviceTier?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) },
            cacheReadReported = usage.cacheReadReported,
            cacheWriteReported = usage.cacheWriteReported,
            cacheWrite30mTokens = split?.ttl30mTokens,
            cacheWrite12hTokens = split?.ttl12hTokens,
            estimatedCostKnown = estimatedCost != null,
            // Versioned fixed codes in the existing diagnostic TEXT column (no schema migration).
            // Older rows retain their original projection-only relation codes.
            prefixRelation = prefix?.let { "WIRE/" + it.relation + "/" + it.route + "/" + it.cacheMode +
                "/" + it.eligibleBoundary + "/" + it.reasoningContext + "/" + (it.prefixMismatchCount?.toString() ?: "UNKNOWN") +
                "/" + (it.commonInputItems ?: -1) + "/" + (it.previousInputItems ?: -1) +
                "/" + (it.currentInputItems ?: -1) + "/" + (it.firstChangedInputKind ?: "UNKNOWN") +
                "/" + (it.matchedRemovedReasoning ?: -1) + "/" + (it.repeatedRemovedReasoning ?: -1) +
                "/" + (it.firstRemovedReasoningIndex ?: -1) },
            prefixSameSegment = prefix?.sameSegment,
            prefixCommonChars = prefix?.commonTextChars,
            prefixPreviousChars = prefix?.previousTextChars,
            prefixCurrentChars = prefix?.currentTextChars,
            prefixChangeKind = prefix?.changeKind,
            prefixSameTools = prefix?.sameTools,
            prefixLimited = prefix?.limited,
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
            }.onFailure { error -> usageDiagnostic { Log.w(TAG, "Failed to record usage", error) } }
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
        private val memoryDiagnostic: ((MemoryWireDiagnostic?) -> Unit)? = null,
    ) : Provider<T> by delegate {
        private fun publishMemoryDiagnostic(evidence: WirePrefixEvidence?) =
            usageDiagnostic { memoryDiagnostic?.invoke(MemoryWireDiagnostic.from(evidence)) }
        override suspend fun generateText(
            providerSetting: T,
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): TextGenerationResult {
            publishMemoryDiagnostic(null)
            val capture = capture(tag, providerSetting, params, messages, isolatedMemoryTransport = memoryDiagnostic != null)
            val started = TimeSource.Monotonic.markNow()
            try {
                return delegate.generateText(providerSetting, messages, params.copy(wirePrefixCapture = capture)).also { result ->
                    val actual = providerReportedModel(result.model, result.modelEvidenceSource)
                    val contradictory = invalidReportedModel(result.model, result.modelEvidenceSource)
                    val evidence = capture.finish(actual.takeUnless { contradictory })
                    publishMemoryDiagnostic(evidence)
                    result.usage?.let {
                        record(tag, providerSetting, params, it, started.elapsedNow().inWholeMilliseconds, evidence,
                            actual, contradictory)
                    }
                }
            } finally {
                capture.finish(null)?.let { publishMemoryDiagnostic(it) }
            }
        }

        override suspend fun streamText(
            providerSetting: T,
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): Flow<StreamChunk> {
            return flow {
                // 同一次请求里的 usage 是逐步更新的快照，按 merge 合并；中途取消或出错时已经产生的用量也要记下
                var usage: TokenUsage? = null
                var actual: ProviderReportedModel? = null
                var contradictory = false
                publishMemoryDiagnostic(null)
                val capture = capture(tag, providerSetting, params, messages, isolatedMemoryTransport = memoryDiagnostic != null)
                val started = TimeSource.Monotonic.markNow()
                try {
                    delegate.streamText(providerSetting, messages, params.copy(wirePrefixCapture = capture)).collect { chunk ->
                        if (chunk is StreamChunk.Usage) usage = usage.merge(chunk.usage)
                        if (chunk is StreamChunk.Finish) {
                            if (invalidReportedModel(chunk.model, chunk.modelEvidenceSource)) contradictory = true
                            providerReportedModel(chunk.model, chunk.modelEvidenceSource)?.let { observed ->
                                if (actual != null && actual != observed) contradictory = true
                                actual = observed
                            }
                        }
                        emit(chunk)
                    }
                } finally {
                    val evidence = capture.finish(actual.takeUnless { contradictory })
                    publishMemoryDiagnostic(evidence)
                    usage?.let { record(tag, providerSetting, params, it, started.elapsedNow().inWholeMilliseconds, evidence,
                        actual, contradictory) }
                }
            }
        }
    }
}


/**
 * Estimate this request, not cumulative message tokens. The configured/advertised
 * price applies only when the corresponding actual receipt tier is known.
 * Missing tier or a priority/unsupported tier has no verified multiplier here.
 * Never infer the temporary official model price from a compatible gateway name.
 */
internal fun usageReceiptEstimateMicros(
    provider: ProviderSetting,
    params: TextGenerationParams,
    usage: TokenUsage,
    nowEpochMillis: Long = System.currentTimeMillis(),
    actualModel: String? = null,
): Long? {
    val official = provider.isOfficialOpenAI()
    val knownAlias = official && params.model.modelId == "gpt-5.6" && actualModel == "gpt-5.6-sol"
    if (actualModel != null && actualModel != params.model.modelId && !knownAlias) return null
    val flex = official && usage.serviceTier == "flex" && params.model.supportsOfficialFlex()
    if (official && usage.serviceTier !in setOf("default", "standard") && !flex) return null
    if (!official && usage.serviceTier != null && usage.serviceTier !in setOf("default", "standard", "auto")) return null

    // A custom model override can produce a receipt for a differently priced model.
    val override = (params.model.customBodies + params.customBody).lastOrNull { it.key == "model" }?.value
    if (override != null &&
        (override !is kotlinx.serialization.json.JsonPrimitive || !override.isString || override.content != params.model.modelId))
        return null

    if (usage.promptTokens < 0 || usage.completionTokens < 0 || usage.cachedTokens < 0 ||
        usage.cacheWriteTokens < 0 || usage.reasoningTokens !in 0..usage.completionTokens ||
        usage.cachedTokens.toLong() + usage.cacheWriteTokens > usage.promptTokens.toLong()) return null

    val pricing = if (official) params.model.officialApiPricing(nowEpochMillis) else params.model.pricing
    if (listOfNotNull(pricing.inputPerMillion, pricing.cachedInputPerMillion, pricing.cacheWritePerMillion,
            pricing.outputPerMillion, pricing.reasoningPerMillion).any { !it.isFinite() || it < 0.0 } ||
        pricing.longContextThreshold?.let { it < 0 } == true ||
        !pricing.longContextInputMultiplier.isFinite() || pricing.longContextInputMultiplier <= 0.0 ||
        !pricing.longContextOutputMultiplier.isFinite() || pricing.longContextOutputMultiplier <= 0.0) return null

    val explicit = official && provider is ProviderSetting.OpenAI && provider.useResponseApi &&
        supportsExplicitResponseCache(params.model.modelId)
    // A known aggregate cache-write receipt with unknown lifetime may use the existing
    // upper-bound rate; an omitted aggregate cannot establish a billable write quantity.
    if (official && supportsExplicitResponseCache(params.model.modelId) && usage.cacheWriteReported != true) return null
    if (usage.cacheWriteTtlUsage?.let {
            it.ttl30mTokens < 0 || it.ttl12hTokens < 0 || it.total != usage.cacheWriteTokens
        } == true) return null
    if (usage.cachedTokens > 0 && pricing.cachedInputPerMillion == null) return null
    if (!explicit && usage.cacheWriteTokens > 0 && pricing.cacheWritePerMillion == null) return null
    if (usage.cacheReadReported != true &&
        (if (official) pricing.cachedInputPerMillion != null && pricing.cachedInputPerMillion != pricing.inputPerMillion
         else (pricing.cachedInputPerMillion ?: pricing.inputPerMillion ?: 0.0) > (pricing.inputPerMillion ?: 0.0))) return null

    val standard = runCatching {
        usage.estimatedCostMicros(pricing, officialExplicitCache = explicit)
    }.getOrNull()?.takeIf { it >= 0 && it < Long.MAX_VALUE } ?: return null
    // Round the half-micro result upward instead of silently dropping a billable half unit.
    return if (flex) standard / 2 + standard % 2 else standard
}

/** A provider's explicit response model field, not the requested name or a behavior guess.
 * A compatible endpoint's receipt is what that endpoint reports, not independent attestation of weights. */
internal data class ProviderReportedModel(val name: String, val source: String)
internal fun providerReportedModel(name: String?, source: String?): ProviderReportedModel? {
    if (source != "response.model") return null
    val safe = name?.takeIf { it.matches(Regex("[A-Za-z0-9._:/@+\\-]{1,160}")) &&
        !it.startsWith("sk-", ignoreCase = true) && !it.startsWith("Bearer", ignoreCase = true) } ?: return null
    return ProviderReportedModel(safe, source)
}

internal fun invalidReportedModel(name: String?, source: String?): Boolean =
    source == "response.model" && !name.isNullOrBlank() && providerReportedModel(name, source) == null

internal fun reportedModelDiffers(name: String?, source: String?, configured: String): Boolean =
    source == "response.model" && !name.isNullOrBlank() && name != configured
