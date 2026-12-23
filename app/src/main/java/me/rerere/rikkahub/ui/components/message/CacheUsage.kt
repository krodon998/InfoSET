package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.core.TokenUsage
import me.rerere.rikkahub.data.ai.reportedCacheRate

/** The normalized prompt includes both reads and writes. Missing counts default to zero
 * upstream, so two zeroes alone cannot distinguish an unreported cache from a miss. */
internal data class CacheUsage(val read: Int, val written: Int, val ordinary: Int, val hitRate: String)

internal fun TokenUsage.cacheUsage(): CacheUsage? {
    val rate = reportedCacheRate(promptTokens.toLong(), cachedTokens.toLong(), cacheWriteTokens.toLong()) ?: return null
    return CacheUsage(
        read = cachedTokens,
        written = cacheWriteTokens,
        ordinary = promptTokens - cachedTokens - cacheWriteTokens,
        hitRate = rate,
    )
}
