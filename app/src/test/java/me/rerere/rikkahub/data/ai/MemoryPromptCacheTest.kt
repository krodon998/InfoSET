package me.rerere.rikkahub.data.ai

import kotlin.uuid.Uuid
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.runtime.TaskContextPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryPromptCacheTest {
    private val actor = Uuid.random()
    private val model = Model(modelId = "fixture", customBodies = listOf(
        CustomBody(" Prompt_Cache_Key ", JsonPrimitive("conversation")),
        CustomBody("temperature", JsonPrimitive(0.3)),
    ))

    @Test fun prefixIsStableAcrossTasksWithoutSharingSessionsOrAcceptingChatOverrides() {
        for (policy in listOf(TaskContextPolicy.EXTRACTION, TaskContextPolicy.ORGANIZATION)) {
            val key = memoryCacheSession(actor, "library", policy.name, "window", model.id.toString())
            fun task(id: String) = policy.textParams(memoryTextGenerationParams(model, key, ReasoningLevel.OFF), id)
            val first = task("task-a")
            val next = task("task-b")
            assertEquals(key, first.promptCacheKey)
            assertEquals(key, next.promptCacheKey)
            assertNotEquals(first.sessionId, next.sessionId)
            assertNotEquals(key.toString(), first.sessionId)
            assertEquals(first.sessionId, task("task-a").sessionId)
            assertEquals(listOf("temperature"), next.customBody.map { it.key })
            assertNull(next.contextSegmentId)
        }
    }

    @Test fun ledgerRulesStayInSharedPrefixAcrossChangingBackground() {
        val first = MemoryStagePromptParts("identity\nmode", "background guard\nprior A")
        val next = MemoryStagePromptParts("identity\nmode", "background guard\nprior B")
        val rules = "ledger rules\noutput schema"
        val expectedPrefix = "identity\nmode\nledger rules\noutput schema\nbackground guard\nprior "
        val a = first.withTask(rules)
        val b = next.withTask(rules)
        assertEquals(expectedPrefix, a.commonPrefixWith(b))
        assertEquals(expectedPrefix + "A", a)
        assertEquals("identity\nmode\nbackground guard\nprior A", first.legacy())
        assertNotEquals(a, b)
        assertNotEquals(a, first.withTask("other task"))
    }

    @Test fun longLedgerTotalsKeepTheirPrecisionAndValidateAllParts() {
        assertEquals("33.3%", cachePercentage(9_000_000_000, 3_000_000_000, 1_000_000_000))
        assertEquals("—", cachePercentage(10, 0))
        assertEquals("—", cachePercentage(Long.MAX_VALUE, 1, Long.MAX_VALUE))
        assertEquals("0%", cachePercentage(50, 0, 30))
    }

    @Test fun onlyExplicitMemoryWorkUsesTheHint() {
        val key = memoryCacheSession(actor, "library", "extract", "window", "model")
        val plain = backgroundTextGenerationParams(model, actor)
        assertNull(TaskContextPolicy.EXTRACTION.textParams(plain, "a").promptCacheKey)
        assertEquals(plain, TaskContextPolicy.CHAT.textParams(plain, "b"))
        val batch = memoryTextGenerationParams(model, key, ReasoningLevel.OFF)
        assertNull(TaskContextPolicy.TRANSCRIPT.textParams(batch, "c").promptCacheKey)
        assertNull(TaskContextPolicy.TOOL.textParams(batch, "d").promptCacheKey)
        assertNotEquals(key, memoryCacheSession(actor, "other", "extract", "window", "model"))
        assertNotEquals(key, memoryCacheSession(actor, "library", "review", "window", "model"))
        assertNotEquals(key, memoryCacheSession(actor, "library", "extract", "other", "model"))
    }
}
