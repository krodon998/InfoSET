package me.rerere.rikkahub.data.runtime

import kotlinx.serialization.Serializable
import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.data.datastore.ModelCandidateRef

@Serializable
data class TaskRequestProfile(
    val name: String,
    val contextTokens: Int? = null,
    val outputTokens: Int? = null,
    val recallTokens: Int? = null,
    val toolTokens: Int? = null,
    val reasoning: ReasoningLevel? = null,
    val model: ModelCandidateRef? = null,
    val costBudgetMicros: Long? = null,
) {
    init {
        require(costBudgetMicros == null || costBudgetMicros >= 0)
        require(contextTokens == null || contextTokens > 0)
        require(outputTokens == null || outputTokens > 0)
        require(recallTokens == null || recallTokens >= 0)
        require(toolTokens == null || toolTokens >= 0)
    }

    fun outputLimit(assistantLimit: Int?, modelLimit: Int?, window: Int): Int? {
        val requested = outputTokens ?: return assistantLimit ?: modelLimit
        return listOfNotNull(requested, assistantLimit, modelLimit, window.takeIf { it > 1 }?.minus(1)).min()
    }

    companion object {
        fun preset(name: String): TaskRequestProfile = when (name.lowercase()) {
            "daily" -> TaskRequestProfile("daily", contextTokens = 32_000)
            "work" -> TaskRequestProfile("work", contextTokens = 48_000)
            "deep_work" -> TaskRequestProfile("deep_work", contextTokens = 64_000, reasoning = ReasoningLevel.HIGH)
            "creative" -> TaskRequestProfile("creative", contextTokens = 48_000)
            "cheap" -> TaskRequestProfile("cheap", 16_000, 2048, 1000, 2000, ReasoningLevel.LOW)
            "minimal" -> TaskRequestProfile("minimal", 8000, 1024, 500, 1000, ReasoningLevel.OFF)
            "debug" -> TaskRequestProfile("debug", contextTokens = 32_000, reasoning = ReasoningLevel.MEDIUM)
            "custom" -> TaskRequestProfile("custom")
            else -> error("Unknown task profile")
        }

        fun suggested(query: String): TaskRequestProfile? {
            if (listOf("别开工作模式", "不要开工作模式", "不要进入工作模式", "保持日常模式").any(query::contains)) return null
            if (listOf("别烧太多钱", "用省钱模式").any(query::contains)) return preset("cheap")
            val bulk = listOf("整个", "全仓", "全部", "整库").any(query::contains)
            return if (bulk && listOf("仓库", "记忆库", "工作区", "项目").any(query::contains)) preset("work") else null
        }
    }
}

@Serializable
data class TaskProfileChange(val at: Long, val profile: TaskRequestProfile?)

/** Uses configured USD prices per million tokens. The same numeric rates are USD micros per token. */
internal fun affordableOutput(
    pricing: me.rerere.ai.provider.ModelPricing,
    remainingMicros: Long,
    estimatedInput: Long,
    maxOutput: Int,
): Int {
    require(remainingMicros >= 0 && estimatedInput >= 0 && maxOutput > 0)
    val inputPrice = requireNotNull(pricing.inputPerMillion) { "该模型缺少输入定价，无法执行本次费用预算" }
    val outputPrice = requireNotNull(pricing.outputPerMillion) { "该模型缺少输出定价，无法执行本次费用预算" }
    val input = listOfNotNull(inputPrice, pricing.cachedInputPerMillion, pricing.cacheWritePerMillion)
    val output = listOfNotNull(outputPrice, pricing.reasoningPerMillion)
    val multipliers = listOf(pricing.longContextInputMultiplier, pricing.longContextOutputMultiplier)
    require((input + output + multipliers).all { it.isFinite() && it >= 0 })
    val longContext = pricing.longContextThreshold?.let { estimatedInput > it } == true
    val inputCost = kotlin.math.ceil(estimatedInput * input.max() * if (longContext) pricing.longContextInputMultiplier else 1.0)
    val outputRate = output.max() * if (longContext) pricing.longContextOutputMultiplier else 1.0
    val remaining = remainingMicros.toDouble() - inputCost
    check(remaining >= 0) { "当前输入已超出本任务剩余费用预算" }
    val affordable = if (outputRate == 0.0) maxOutput else minOf(maxOutput, kotlin.math.floor(remaining / outputRate).toInt())
    check(affordable > 0) { "本任务费用预算不足以生成回复" }
    return affordable
}
