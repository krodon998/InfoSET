package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.sum
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CacheUsageTest {
    @Test fun readsWritesAndOrdinaryInputPartitionThePrompt() {
        val usage = TokenUsage(promptTokens = 1000, cachedTokens = 600, cacheWriteTokens = 250, completionTokens = 20)
        assertEquals(CacheUsage(600, 250, 150, "60%"), usage.cacheUsage())
        assertEquals("0%", usage.copy(cachedTokens = 0).cacheUsage()?.hitRate)
        assertEquals("100%", usage.copy(cachedTokens = 1000, cacheWriteTokens = 0).cacheUsage()?.hitRate)
    }

    @Test fun cumulativeRateUsesTotalInputRatherThanTheMeanOfTheSteps() {
        val a = TokenUsage(promptTokens = 900, cachedTokens = 810)
        val b = TokenUsage(promptTokens = 100, cacheWriteTokens = 50)
        assertEquals(CacheUsage(810, 50, 140, "81%"), a.sum(b)?.cacheUsage())
    }

    @Test fun unreportedAndInconsistentCountsDoNotFabricateAHitRate() {
        for (usage in listOf(
            TokenUsage(), TokenUsage(promptTokens = 3), TokenUsage(promptTokens = 2, cachedTokens = 3),
            TokenUsage(promptTokens = 2, cachedTokens = 2, cacheWriteTokens = 1),
            TokenUsage(promptTokens = 2, cachedTokens = -1),
            TokenUsage(promptTokens = Int.MAX_VALUE, cachedTokens = 1, cacheWriteTokens = Int.MAX_VALUE),
        )) assertNull(usage.cacheUsage())
    }
}
