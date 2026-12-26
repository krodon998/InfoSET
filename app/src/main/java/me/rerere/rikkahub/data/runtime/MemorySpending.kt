package me.rerere.rikkahub.data.runtime

import kotlinx.serialization.Serializable
import java.math.BigDecimal
import java.math.RoundingMode
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.isOfficialOpenAI
import me.rerere.ai.provider.providers.openai.supportsOfficialFlex
import me.rerere.ai.provider.providers.openai.supportsExplicitResponseCache
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** CNY only. Quantities are integer micro-yuan. No fallback to the model's USD prices. */
@Serializable
internal data class MemoryPrice(val input: String, val output: String, val cached: String = "") {
    private fun price(value: String) = value.toBigDecimalOrNull()?.takeIf {
        it.scale() in 0..8 && it >= BigDecimal.ZERO && it <= BigDecimal(1000000)
    }
    fun valid() = price(input) != null && price(output) != null &&
        (cached.isEmpty() || price(cached)?.let { it <= price(input)!! } == true)
    fun quote(prompt: Int, completion: Int, hits: Int = 0, writes30m: Int = 0, writes12h: Int = 0,
        flex: Boolean = false): Long {
        require(valid() && hits >= 0 && writes30m >= 0 && writes12h >= 0 &&
            hits.toLong() + writes30m + writes12h <= prompt && completion >= 0)
        val normal = price(input)!!
        val total = normal * (prompt - hits - writes30m - writes12h).toBigDecimal() +
            (price(cached) ?: normal) * hits.toBigDecimal() +
            normal * BigDecimal("1.25") * writes30m.toBigDecimal() +
            normal * BigDecimal("2.5") * writes12h.toBigDecimal() +
            price(output)!! * completion.toBigDecimal()
        return (if (flex) total * BigDecimal("0.5") else total).setScale(0, RoundingMode.CEILING).longValueExact()
    }

}

/** Snapshot actual route at reservation time. Never infer discount from a model name
 * on a compatible gateway, or from the requested (rather than returned) service tier. */
@Serializable
internal data class MemoryCostPolicy(
    val official: Boolean = false,
    val explicitWrite: Boolean = false,
    val flexEligible: Boolean = false,
    val unpricedTierRequested: Boolean = false,
) {
    fun reserve(price: MemoryPrice, prompt: Int, max: Int): Long? =
        if (unpricedTierRequested) null
        else price.quote(prompt, max, writes12h = if (explicitWrite) prompt else 0)

    companion object {
        fun forText(provider: ProviderSetting, params: TextGenerationParams): MemoryCostPolicy {
            if (!provider.isOfficialOpenAI()) return MemoryCostPolicy()
            val explicitWrite = provider is ProviderSetting.OpenAI && provider.useResponseApi &&
                supportsExplicitResponseCache(params.model.modelId)
            val tier = params.model.officialProcessingTier?.wire ?: params.customBody.lastOrNull { it.key == "service_tier" }
                ?.value?.let { (it as? JsonPrimitive)?.contentOrNull }
            return MemoryCostPolicy(true, explicitWrite, params.model.supportsOfficialFlex(),
                tier != null && tier !in setOf("default", "auto", "flex"))
        }
    }
}

@Serializable
internal data class MemoryLimits(
    val enabled: Boolean = false,
    val paused: Boolean = false,
    val daily: Long = 2_000_000,
    // Serialization compatibility: former task field is now a soft daily goal.
    val task: Long = 1_000_000,
    val prices: Map<String, MemoryPrice> = emptyMap(),
) {
    val dailyGoal get() = task.coerceAtMost(daily)
    fun validate() { require(task in 0..daily && daily in 0..1_000_000_000_000L) { "每日目标不得超过停发上限" } }
}

@Serializable
internal data class MemoryCharge(
    val id: String, val day: String, val task: String, val stage: String, val model: String,
    val reserved: Long?, val price: MemoryPrice?, val created: Long,
    val status: String = "请求中", val estimate: Long? = null, val input: Int? = null,
    val output: Int? = null, val hits: Int? = null, val reasoning: Int? = null,
    val pricing: MemoryCostPolicy = MemoryCostPolicy(),
    val writes30m: Int? = null, val writes12h: Int? = null, val writeTotal: Int? = null,
    val serviceTier: String? = null, val cacheEvidenceComplete: Boolean? = null,
) {
    val counted get() = when {
        status == "费率待核" -> null
        unresolved -> listOfNotNull(estimate, reserved).maxOrNull()
        else -> estimate ?: reserved
    }
    val unresolved get() = status !in setOf("用量估算", "保守估算", "手动核对")
}

internal class MemoryBudgetStop(message: String) : IllegalStateException(message)

@Serializable
internal data class MemorySpending(
    val limits: MemoryLimits = MemoryLimits(),
    val charges: List<MemoryCharge> = emptyList(),
) {
    fun reserve(request: MemoryCharge): MemorySpending {
        if (limits.paused) throw MemoryBudgetStop("记忆模型请求已暂停")
        check(charges.none { it.id == request.id })
        // Outstanding holds and unknown charges cannot disappear at a date rollover.
        val today = charges.filter { it.day == request.day || it.unresolved }
        if (limits.enabled) {
            val amount = request.reserved ?: throw MemoryBudgetStop("请先填写当前记忆模型的人民币单价")
            fun fits(rows: List<MemoryCharge>, ceiling: Long): Boolean {
                var left = ceiling
                for (row in rows) {
                    val value = row.counted ?: throw MemoryBudgetStop("有未定价请求，请先核对本机记忆用量")
                    if (value > left) return false
                    left -= value
                }
                return amount <= left
            }
            if (!fits(today, limits.daily)) throw MemoryBudgetStop("本次预留将超过今日记忆预算")
        }
        return copy(charges = charges + request)
    }

    /** Recover process-death reservations without releasing possibly billed work. */
    fun recoverInterrupted(active: Set<String>): MemorySpending {
        if (charges.none { it.status == "请求中" && it.id !in active }) return this
        return copy(charges = charges.map {
            if (it.status == "请求中" && it.id !in active) it.copy(status = "中断待核") else it
        })
    }

    fun retainSince(earliest: String): MemorySpending =
        copy(charges = charges.filter { it.day >= earliest || it.unresolved })

    fun finish(id: String, prompt: Int?, output: Int?, hits: Int?, reasoning: Int?, failed: Boolean,
        writeTotal: Int? = null, writes30m: Int? = null, writes12h: Int? = null,
        serviceTier: String? = null, readReported: Boolean? = null, writeReported: Boolean? = null): MemorySpending =
        copy(charges = charges.map { row ->
            if (row.id != id || row.status != "请求中") return@map row
            val policy = row.pricing
            val valid = prompt != null && prompt > 0 && output != null && output > 0 &&
                (hits == null || hits in 0..prompt) && (reasoning == null || reasoning >= 0) &&
                (writeTotal == null || writeTotal >= 0) && (writes30m == null || writes30m >= 0) &&
                (writes12h == null || writes12h >= 0) &&
                (hits ?: 0).toLong() + (writeTotal ?: 0) <= prompt
            val verifiedTtl = writes30m != null && writes12h != null && writeTotal != null &&
                writes30m.toLong() + writes12h == writeTotal.toLong()
            val unknownRate = policy.official && serviceTier != null &&
                serviceTier !in setOf("default", "standard", "auto") && !(policy.flexEligible && serviceTier == "flex") ||
                !policy.explicitWrite && (writeTotal ?: 0) > 0
            val cacheRead = if (readReported == false) 0 else hits ?: 0
            val thirty = if (verifiedTtl && policy.explicitWrite && writeReported != false) requireNotNull(writes30m) else 0
            val twelve = if (!policy.explicitWrite || !valid) 0
                else if (verifiedTtl && writeReported != false) requireNotNull(writes12h)
                else if (writeReported == true && writeTotal != null) writeTotal
                else requireNotNull(prompt) - cacheRead
            val conservative = (policy.official && (serviceTier == null || serviceTier == "auto")) ||
                readReported == false || policy.explicitWrite && (!verifiedTtl || writeReported != true)
            val charge = if (valid && !unknownRate) row.price?.let { price ->
                runCatching { price.quote(requireNotNull(prompt), maxOf(requireNotNull(output), reasoning ?: 0),
                    cacheRead, thirty, twelve, policy.flexEligible && serviceTier == "flex") }.getOrNull()
            } else null
            row.copy(input = prompt, output = output, hits = hits, reasoning = reasoning, estimate = charge,
                writes30m = writes30m, writes12h = writes12h, writeTotal = writeTotal, serviceTier = serviceTier,
                cacheEvidenceComplete = readReported == true && (!policy.explicitWrite || verifiedTtl && writeReported == true),
                status = when {
                    unknownRate -> "费率待核"
                    failed -> "失败待核"
                    !valid -> "用量待核"
                    charge == null -> "未定价"
                    conservative -> "保守估算"
                    else -> "用量估算"
                })
        })

    fun reconcile(id: String, micros: Long): MemorySpending {
        require(micros in 0..1_000_000_000_000L)
        require(charges.any { it.id == id })
        return copy(charges = charges.map { if (it.id == id) it.copy(estimate = micros, status = "手动核对") else it })
    }
}
