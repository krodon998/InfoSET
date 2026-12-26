package me.rerere.ai.provider

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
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
