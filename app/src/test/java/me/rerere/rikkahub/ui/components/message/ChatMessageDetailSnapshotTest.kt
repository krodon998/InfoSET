package me.rerere.rikkahub.ui.components.message

import kotlinx.datetime.LocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.ContextBlockSnapshot
import me.rerere.ai.ui.ModelCallEvidence
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMessageDetailSnapshotTest {
    @Test
    fun `detail snapshot keeps request attribution usage timing and safe raw structure`() {
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("hello")),
            createdAt = LocalDateTime(2026, 12, 1, 9, 0),
            finishedAt = LocalDateTime(2026, 12, 1, 9, 0, 2),
            providerSnapshot = "OpenAI · personal",
            reasoningLevel = ReasoningLevel.HIGH,
            usage = TokenUsage(promptTokens = 120, completionTokens = 30, cachedTokens = 80),
            lastUsage = TokenUsage(promptTokens = 70, completionTokens = 20, cachedTokens = 50, reasoningTokens = 4),
            stepCount = 2,
            contextSegmentId = "segment-7",
            contextBlocks = listOf(ContextBlockSnapshot("RECENT_RAW", 42, 3)),
            estimatedCostMicros = 1250,
            modelCalls = listOf(
                ModelCallEvidence(
                    providerName = "ChatGPT / Codex OAuth",
                    configuredModel = "saved-alias",
                    requestedModel = "gpt-5.6-sol",
                    actualModel = "gpt-5.6-sol",
                    actualModelEvidenceSource = "response.model",
                    attemptId = "attempt-1",
                    responseId = "resp-1",
                    timestampEpochMillis = 1_796_300_000_000,
                )
            ),
        )

        val snapshot = message.toChatMessageDetailSnapshot("gpt-test")

        assertEquals("ChatGPT / Codex OAuth", snapshot.provider)
        assertEquals("gpt-5.6-sol", snapshot.model)
        assertEquals("response.model", snapshot.modelCalls.single().actualModelEvidenceSource)
        assertEquals(2, snapshot.stepCount)
        assertEquals(2_000L, snapshot.durationMillis)
        assertEquals(50, snapshot.lastUsage?.cachedTokens)
        assertEquals(4, snapshot.lastUsage?.reasoningTokens)
        assertEquals("segment-7", snapshot.contextSegmentId)
        assertTrue(snapshot.rawJson.contains("hello"))
        assertTrue(snapshot.rawJson.contains("OpenAI · personal"))
    }
}
