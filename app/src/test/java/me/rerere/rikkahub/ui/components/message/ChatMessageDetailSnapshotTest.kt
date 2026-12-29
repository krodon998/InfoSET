package me.rerere.rikkahub.ui.components.message

import kotlinx.datetime.LocalDateTime
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.ContextBlockSnapshot
import me.rerere.ai.ui.ModelCallEvidence
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.pages.chat.historyBubbleGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatMessageDetailSnapshotTest {
    @Test
    fun `old cumulative usage is not represented as a confirmed last request`() {
        val usage = TokenUsage(promptTokens = 379386, completionTokens = 300, cachedTokens = 2560)
        val multi = UIMessage.assistant("fixture").copy(usage = usage, stepCount = 8)
        assertEquals(null, multi.confirmedLastUsage(null))
        assertEquals(null, multi.toChatMessageDetailSnapshot(null).lastUsage)
        assertEquals(usage, multi.toChatMessageDetailSnapshot(null).totalUsage)
        assertEquals(usage, multi.copy(stepCount = 1).confirmedLastUsage(null))
    }

    @Test
    fun `copy detail edit and history agree on identical paragraphs in a later part`() {
        val raw = "重复\r\n\r\n重复"
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("开头"), UIMessagePart.Text(raw)),
        )
        val mode = AssistantMessageBreakMode.FRONTEND_AUTO
        val target = MessageBubbleTarget(partIndex = 1, segmentIndex = 2)
        assertEquals("重复", message.textForBubbleTarget(target, mode, 1))
        val range = requireNotNull(message.segmentForBubbleTarget(target, mode, 1)).sourceRange
        assertEquals("重复\r\n\r\n新段", raw.replaceRange(range, "新段"))
        assertEquals(listOf("开头", "重复", "重复"), message.historyBubbleGroups(mode, 1).map { it.single().second })
        assertEquals(1, message.historyBubbleGroups(AssistantMessageBreakMode.OFF, 1).size)
        assertEquals(null, message.segmentForBubbleTarget(target, AssistantMessageBreakMode.OFF, 1))
        assertEquals(raw, (message.parts[1] as UIMessagePart.Text).text)
    }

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
