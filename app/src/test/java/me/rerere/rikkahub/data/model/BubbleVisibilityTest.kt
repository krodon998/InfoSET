package me.rerere.rikkahub.data.model

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.derivedMessageSegments
import me.rerere.ai.ui.withStablePartIds
import me.rerere.rikkahub.ui.components.message.visibilityKey
import org.junit.Assert.*
import org.junit.Test

class BubbleVisibilityTest {
    private val first = "reply/part/0/8/351"
    private val second = "reply/part/10/19/351"

    @Test
    fun splitUserAndAssistantBubblesSurvivePartIdMigrationAndRestoreOnlyTheirOwnRange() {
        for (role in listOf(MessageRole.USER, MessageRole.ASSISTANT)) {
            val original = UIMessage(role = role, parts = listOf(UIMessagePart.Text("重复"), UIMessagePart.Text("重复")))
            val parts = original.derivedMessageSegments(AssistantMessageBreakMode.OFF)
            val key = parts[1].visibilityKey(original)
            val hidden = original.copy(hiddenSegments = setOf(key)).withStablePartIds()
            assertEquals(key, parts[1].visibilityKey(hidden))
            assertNotEquals(key, parts[0].visibilityKey(hidden))
            val legacy = "${original.id}/1/0/1/${"重复".hashCode()}"
            val old = hidden.copy(hiddenSegments = setOf(legacy))
            assertEquals(legacy, parts[1].visibilityKey(old))
            assertNotEquals(legacy, parts[0].visibilityKey(old))
            assertEquals(original.id, hidden.id)
        }
        val paragraphs = UIMessage.assistant("相同句子。\n\n相同句子。")
        val segments = paragraphs.derivedMessageSegments(AssistantMessageBreakMode.FRONTEND_AUTO)
        assertEquals(2, segments.size)
        assertNotEquals(segments[0].visibilityKey(paragraphs), segments[1].visibilityKey(paragraphs))
    }

    @Test
    fun equalTextInTwoBubblesCanBeRestoredSeparately() {
        val one = updateBubbleVisibility(emptySet(), "reply", first, true, false)
        val two = updateBubbleVisibility(one, "reply", second, true, false)
        assertEquals(setOf(first, second), two)
        assertEquals(setOf(second), updateBubbleVisibility(two, "reply", first, false, false))
        assertTrue(updateBubbleVisibility(two, "reply", "", false, false).isEmpty())
    }

    @Test
    fun staleOrEmptySelectionsNeverHideOtherContent() {
        val original = setOf(first)
        assertSame(original, updateBubbleVisibility(original, "reply", "", true, false))
        assertSame(original, updateBubbleVisibility(original, "replacement", second, true, false))
        assertSame(original, updateBubbleVisibility(original, "reply", second, true, true))
    }
}
