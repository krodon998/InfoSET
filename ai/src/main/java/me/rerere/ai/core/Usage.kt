package me.rerere.ai.core

import kotlinx.serialization.Serializable

@Serializable
data class CacheWriteTtlUsage(val ttl30mTokens: Int, val ttl12hTokens: Int) {
    val total: Int get() = (ttl30mTokens.toLong() + ttl12hTokens).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
}

@Serializable
data class TokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val cachedTokens: Int = 0,
    val totalTokens: Int = 0,
    val cacheWriteTokens: Int = 0,
    val reasoningTokens: Int = 0,
    /** Provider-reported effective service tier; absent is not billing evidence. */
    val serviceTier: String? = null,
    // Null means no matching provider receipt, not zero writes at these lifetimes.
    val cacheWriteTtlUsage: CacheWriteTtlUsage? = null,
    /** True: explicit complete receipt; false: omitted/incomplete; null: legacy. */
    val cacheReadReported: Boolean? = null,
    val cacheWriteReported: Boolean? = null,
)

/**
 * 合并同一次请求内的 usage 快照：各字段取最新的非零值。
 * 跨请求（如多轮工具调用的各个步骤）累计请用 [sum]。
 */
fun TokenUsage?.merge(other: TokenUsage): TokenUsage {
    val promptTokens = if (other.promptTokens > 0) {
        other.promptTokens
    } else {
        this?.promptTokens ?: 0
    }
    val completionTokens = if (other.completionTokens > 0) {
        other.completionTokens
    } else {
        this?.completionTokens ?: 0
    }
    val totalTokens = promptTokens + completionTokens
    val cachedTokens = if (other.cacheReadReported == true || other.cachedTokens > 0) {
        other.cachedTokens
    } else {
        this?.cachedTokens ?: 0
    }
    val cacheWriteTokens = if (other.cacheWriteReported == true || other.cacheWriteTokens > 0) {
        other.cacheWriteTokens
    } else {
        this?.cacheWriteTokens ?: 0
    }
    val reasoningTokens = if (other.reasoningTokens > 0) {
        other.reasoningTokens
    } else {
        this?.reasoningTokens ?: 0
    }
    return TokenUsage(
        promptTokens = promptTokens,
        completionTokens = completionTokens,
        totalTokens = totalTokens,
        cachedTokens = cachedTokens,
        cacheWriteTokens = cacheWriteTokens,
        reasoningTokens = reasoningTokens,
        serviceTier = other.serviceTier ?: this?.serviceTier,
        cacheWriteTtlUsage = other.cacheWriteTtlUsage?.takeIf { it.total == cacheWriteTokens }
            ?: this?.cacheWriteTtlUsage?.takeIf { other.cacheWriteReported != true && other.cacheWriteTokens == 0 && it.total == cacheWriteTokens },
        cacheReadReported = mergedReceipt(this?.cacheReadReported, other.cacheReadReported),
        cacheWriteReported = mergedReceipt(this?.cacheWriteReported, other.cacheWriteReported),
    )
}

/**
 * 累加多次请求的 usage，每次请求都会按完整上下文计费，因此 prompt 也直接相加。
 */
fun TokenUsage?.sum(other: TokenUsage?): TokenUsage? {
    if (this == null) return other
    if (other == null) return this
    return TokenUsage(
        promptTokens = promptTokens + other.promptTokens,
        completionTokens = completionTokens + other.completionTokens,
        cachedTokens = cachedTokens + other.cachedTokens,
        cacheWriteTokens = cacheWriteTokens + other.cacheWriteTokens,
        reasoningTokens = reasoningTokens + other.reasoningTokens,
        totalTokens = totalTokens + other.totalTokens,
        serviceTier = serviceTier?.takeIf { it == other.serviceTier },
        cacheWriteTtlUsage = sumCacheWriteTtl(this, other),
        cacheReadReported = summedReceipt(cacheReadReported, other.cacheReadReported),
        cacheWriteReported = summedReceipt(cacheWriteReported, other.cacheWriteReported),
    )
}

private fun sumCacheWriteTtl(left: TokenUsage, right: TokenUsage): CacheWriteTtlUsage? {
    fun split(usage: TokenUsage) = usage.cacheWriteTtlUsage?.takeIf { it.total == usage.cacheWriteTokens }
        ?: if (usage.cacheWriteReported == true && usage.cacheWriteTokens == 0) CacheWriteTtlUsage(0, 0) else null
    if (left.cacheWriteTtlUsage == null && right.cacheWriteTtlUsage == null) return null
    val a = split(left) ?: return null
    val b = split(right) ?: return null
    val short = a.ttl30mTokens.toLong() + b.ttl30mTokens
    val long = a.ttl12hTokens.toLong() + b.ttl12hTokens
    if (short + long > Int.MAX_VALUE) return null
    return CacheWriteTtlUsage(short.toInt(), long.toInt())
}

// Within one request an omitted later incremental snapshot never erases a receipt.
// Independent requests require every receipt for a complete aggregate.
private fun mergedReceipt(old: Boolean?, next: Boolean?): Boolean? = when {
    old == true || next == true -> true
    old == false || next == false -> false
    else -> null
}
private fun summedReceipt(left: Boolean?, right: Boolean?): Boolean? = when {
    left == true && right == true -> true
    left == null && right == null -> null
    else -> false
}
