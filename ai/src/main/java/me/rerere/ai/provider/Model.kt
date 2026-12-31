package me.rerere.ai.provider

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
import me.rerere.ai.provider.providers.openai.OfficialOpenAICacheTtl
import kotlin.time.Clock
import kotlin.uuid.Uuid

@Serializable
data class Model(
    val modelId: String = "",
    val displayName: String = "",
    val id: Uuid = Uuid.random(),
    val type: ModelType = ModelType.CHAT,
    val customHeaders: List<CustomHeader> = emptyList(),
    val customBodies: List<CustomBody> = emptyList(),
    val inputModalities: List<Modality> = listOf(Modality.TEXT),
    val outputModalities: List<Modality> = listOf(Modality.TEXT),
    val abilities: List<ModelAbility> = emptyList(),
    /**
     * Provider-advertised or user-selected levels. Empty legacy records use all app effort levels.
     */
    val reasoningLevels: List<ReasoningLevel> = emptyList(),
    val tools: Set<BuiltInTools> = emptySet(),
    val providerOverwrite: ProviderSetting? = null,
    // 上下文窗口大小(token)
    val contextLength: Int = 1_000_000,
    // Provider/model 级输出上限；null = provider auto
    val maxOutputTokens: Int? = null,
    // 每百万 token 的美元价格；留空表示不估算费用
    val pricing: ModelPricing = ModelPricing(),
    /** Explicit official processing choice, never forwarded as a generic provider override. */
    val officialProcessingTier: OfficialOpenAITier? = null,
    /** Opt-in for the dedicated read-only task analysis only. Never applied to ordinary model calls. */
    val backgroundReviewWindow: String? = null,
    /** Default for supported direct Responses; explicit per-block or custom wire TTL may override. */
    val officialPromptCacheTtl: OfficialOpenAICacheTtl? = null,
)

@Serializable
data class ModelPricing(
    val inputPerMillion: Double? = null,
    val cachedInputPerMillion: Double? = null,
    val cacheWritePerMillion: Double? = null,
    val outputPerMillion: Double? = null,
    val reasoningPerMillion: Double? = null,
    val longContextThreshold: Int? = null,
    val longContextInputMultiplier: Double = 1.0,
    val longContextOutputMultiplier: Double = 1.0,
)

/** 用户配置优先；GPT-5.6 Sol 仅在官方促销有效期内使用内置短上下文价格。 */
fun Model.effectivePricing(nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds()): ModelPricing {
    if (pricing.inputPerMillion != null || pricing.outputPerMillion != null) return pricing
    val normalized = modelId.substringAfterLast('/').lowercase()
    return if (normalized == "gpt-5.6-sol" && nowEpochMillis < 1_796_112_000_000L) {
        ModelPricing(
            inputPerMillion = 4.0,
            cachedInputPerMillion = 0.4,
            cacheWritePerMillion = 5.0,
            outputPerMillion = 20.0,
            reasoningPerMillion = 20.0,
            longContextThreshold = 272_000,
            longContextInputMultiplier = 2.0,
            longContextOutputMultiplier = 1.5,
        )
    } else {
        pricing
    }
}

/**
 * Published standard short-context rates (USD / million tokens), checked 2026-12-30.
 * Call ONLY after establishing the direct official API route. Exact model ID, no
 * compatible aliases; explicit user prices take precedence. Official pricing table:
 * https://developers.openai.com/api/docs/pricing.md#text-tokens
 */
fun Model.officialApiPricing(nowEpochMillis: Long = Clock.System.now().toEpochMilliseconds()): ModelPricing {
    if (pricing.inputPerMillion != null || pricing.outputPerMillion != null) return pricing
    val (input, read, output) = when (modelId.lowercase()) {
        "gpt-5.6", "gpt-5.6-sol" -> if (nowEpochMillis < 1_796_112_000_000L) Triple(4.0,0.4,20.0) else Triple(5.0,0.5,30.0)
        "gpt-5.6-terra" -> Triple(2.0,0.2,12.0)
        "gpt-5.6-luna" -> Triple(0.2,0.02,1.2)
        "gpt-6-astra" -> Triple(10.0,1.0,50.0)
        "gpt-6-sol" -> Triple(2.0,0.2,10.0)
        "gpt-6-luna" -> Triple(0.1,0.01,0.5)
        "gpt-6.1-sol", "gpt-6.2-sol" -> Triple(2.0,0.1,10.0)
        "gpt-6.1-terra" -> Triple(1.0,0.05,5.0)
        "gpt-6.2-astra", "gpt-6.3-astra" -> Triple(8.0,0.4,40.0)
        else -> return pricing
    }
    return ModelPricing(inputPerMillion = input, cachedInputPerMillion = read,
        cacheWritePerMillion = input * 1.25, outputPerMillion = output, reasoningPerMillion = output,
        longContextThreshold = 272_000, longContextInputMultiplier = 2.0, longContextOutputMultiplier = 1.5)
}

/**
 * 按空格分隔的关键词筛选模型：忽略大小写，每个关键词都要命中模型 ID 或显示名称的一部分，
 * 关键词之间不要求顺序。没有关键词时返回原列表。
 */
fun List<Model>.filterByKeywords(query: String): List<Model> {
    val keywords = query.split(" ").filter { it.isNotBlank() }
    if (keywords.isEmpty()) return this
    return filter { model ->
        keywords.all { keyword ->
            model.modelId.contains(keyword, ignoreCase = true) ||
                model.displayName.contains(keyword, ignoreCase = true)
        }
    }
}

@Serializable
enum class ModelType {
    CHAT,
    IMAGE,
    EMBEDDING,
}

@Serializable
enum class Modality {
    TEXT,
    IMAGE,
}

@Serializable
enum class ModelAbility {
    TOOL,
    REASONING,
}

// 模型(提供商)提供的内置工具选项
@Serializable
sealed class BuiltInTools {
    // https://ai.google.dev/gemini-api/docs/google-search?hl=zh-cn
    @Serializable
    @SerialName("search")
    data object Search : BuiltInTools()

    // https://ai.google.dev/gemini-api/docs/url-context?hl=zh-cn
    @Serializable
    @SerialName("url_context")
    data object UrlContext : BuiltInTools()

    @Serializable
    @SerialName("image_generation")
    data object ImageGeneration : BuiltInTools()
}


/** Reasoning choices that are safe to offer for this exact model record. */
fun Model.supportedReasoningLevels(): List<ReasoningLevel> {
    if (ModelAbility.REASONING !in abilities) return listOf(ReasoningLevel.OFF)
    return (listOf(ReasoningLevel.OFF) + reasoningLevels.ifEmpty { ReasoningLevel.entries }).distinct()
}

/** Apply a persisted/user-selected effort without sending an unsupported effort to a provider. */
fun Model.coerceReasoningLevel(requested: ReasoningLevel): ReasoningLevel {
    val supported = supportedReasoningLevels()
    if (requested in supported) return requested
    return if (requested != ReasoningLevel.OFF && ReasoningLevel.AUTO in supported) {
        ReasoningLevel.AUTO
    } else {
        ReasoningLevel.OFF
    }
}
