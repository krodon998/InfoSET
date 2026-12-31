package me.rerere.rikkahub.ui.components.message

import kotlinx.serialization.json.Json
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.DisplaySetting
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReasoningVisibilityTest {
    @Test
    fun oldPreferenceAndIndependentSwitchesSurviveReload() {
        assertFalse(Json.decodeFromString<DisplaySetting>("{}").hideThinkingProcess)
        val old = Json.decodeFromString<DisplaySetting>("""{"showThinkingContent":false}""")
        assertTrue(old.hideThinkingProcess)
        val omitted = old.copy(hideThinkingProcess = false)
        assertEquals(omitted, Json.decodeFromString<DisplaySetting>(Json.encodeToString(DisplaySetting.serializer(), omitted)))
    }

    @Test
    fun hidingThinkingPreservesToolCardsAndOriginalTextIndices() {
        val reasoning = UIMessagePart.Reasoning("thinking", finishedAt = null)
        val tool = UIMessagePart.Tool("id", "ask_user", "{}")
        val answer = UIMessagePart.Text("answer")
        val parts = listOf(reasoning, tool, reasoning, answer)
        assertTrue(listOf(reasoning).groupMessageParts(hideThinkingProcess = true).isEmpty())
        assertEquals(listOf(
            MessagePartBlock.ThinkingBlock(listOf(ThinkingStep.ToolStep(tool))),
            MessagePartBlock.ContentBlock(answer, 3),
        ), parts.groupMessageParts(hideThinkingProcess = true))
        assertEquals(3, (parts.groupMessageParts().first() as MessagePartBlock.ThinkingBlock).steps.size)
    }
}
