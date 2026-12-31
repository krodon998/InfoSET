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
        // Since 0e128392, ask_user is non-foldable: it splits the ThinkingBlock run.
        // groupMessageParts() on [reasoning, tool(ask_user), reasoning, answer] now yields 4 blocks:
        //   ThinkingBlock([ReasoningStep]), ThinkingBlock([ToolStep(ask_user)]),
        //   ThinkingBlock([ReasoningStep]), ContentBlock(answer, 3)
        val allBlocks = parts.groupMessageParts()
        assertEquals(4, allBlocks.size)
        assertEquals(1, (allBlocks[0] as MessagePartBlock.ThinkingBlock).steps.size)
        assertEquals(ThinkingStep.ReasoningStep(reasoning), (allBlocks[0] as MessagePartBlock.ThinkingBlock).steps[0])
        assertEquals(ThinkingStep.ToolStep(tool), (allBlocks[1] as MessagePartBlock.ThinkingBlock).steps[0])
        assertEquals(ThinkingStep.ReasoningStep(reasoning), (allBlocks[2] as MessagePartBlock.ThinkingBlock).steps[0])
        assertEquals(MessagePartBlock.ContentBlock(answer, 3), allBlocks[3])
    }
}
