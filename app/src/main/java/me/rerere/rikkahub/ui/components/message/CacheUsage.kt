package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.core.TokenUsage
import me.rerere.rikkahub.data.ai.reportedCacheRate

/** A numeric cache field may be a partial/legacy count. Only a true receipt flag
 * confirms an explicit zero and complete rate; ordinary input requires both fields. */
internal data class CacheUsage(
    val read: Int, val written: Int, val ordinary: Int?, val hitRate: String?,
    val readReported: Boolean?, val writeReported: Boolean?,
)

internal fun TokenUsage.cacheUsage(): CacheUsage? {
    if (promptTokens <= 0 || cachedTokens < 0 || cacheWriteTokens < 0 ||
        cachedTokens.toLong() + cacheWriteTokens > promptTokens.toLong()) return null
    if (cachedTokens == 0 && cacheWriteTokens == 0 && cacheReadReported != true && cacheWriteReported != true) return null
    val rate = reportedCacheRate(promptTokens.toLong(), cachedTokens.toLong(), cacheWriteTokens.toLong(),
        readReported = cacheReadReported == true)
    return CacheUsage(
        read = cachedTokens, written = cacheWriteTokens,
        ordinary = if (cacheReadReported == true && cacheWriteReported == true) promptTokens - cachedTokens - cacheWriteTokens else null,
        hitRate = rate, readReported = cacheReadReported, writeReported = cacheWriteReported,
    )
}
