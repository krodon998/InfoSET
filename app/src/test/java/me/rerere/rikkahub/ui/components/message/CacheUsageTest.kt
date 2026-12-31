package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.sum
import org.junit.Assert.*
import org.junit.Test

class CacheUsageTest {
    @Test fun explicitReadAndWritesPartitionPrompt() {
        val usage = TokenUsage(promptTokens = 1000, cachedTokens = 600, cacheWriteTokens = 250,
            completionTokens = 20, cacheReadReported = true, cacheWriteReported = true)
        assertEquals(CacheUsage(600, 250, 150, "60%", true, true), usage.cacheUsage())
        assertEquals("0%", usage.copy(cachedTokens = 0).cacheUsage()?.hitRate)
        assertEquals("100%", usage.copy(cachedTokens = 1000, cacheWriteTokens = 0).cacheUsage()?.hitRate)
        assertEquals("0%", TokenUsage(promptTokens = 1000, cacheReadReported = true).cacheUsage()?.hitRate)
    }

    @Test fun missingReceiptDoesNotInventHitRate() {
        val a = TokenUsage(promptTokens = 900, cachedTokens = 810, cacheReadReported = true, cacheWriteReported = true)
        val b = TokenUsage(promptTokens = 100, cacheWriteTokens = 50, cacheReadReported = false, cacheWriteReported = true)
        val incomplete = a.sum(b)?.cacheUsage()
        assertEquals(810, incomplete?.read)
        assertNull(incomplete?.hitRate)
        assertNull(incomplete?.ordinary)
        assertEquals("81%", a.sum(b.copy(cacheReadReported = true))?.cacheUsage()?.hitRate)
    }

    @Test fun unreportedAndInconsistentCountsDoNotFabricateAHitRate() {
        for (usage in listOf(
            TokenUsage(), TokenUsage(promptTokens = 3), TokenUsage(promptTokens = 2, cachedTokens = 3),
            TokenUsage(promptTokens = 2, cachedTokens = 2, cacheWriteTokens = 1),
            TokenUsage(promptTokens = 2, cachedTokens = -1),
            TokenUsage(promptTokens = Int.MAX_VALUE, cachedTokens = 1, cacheWriteTokens = Int.MAX_VALUE),
        )) assertNull(usage.cacheUsage())
        assertNull(TokenUsage(promptTokens = 100, cachedTokens = 40).cacheUsage()?.hitRate)
    }
}
