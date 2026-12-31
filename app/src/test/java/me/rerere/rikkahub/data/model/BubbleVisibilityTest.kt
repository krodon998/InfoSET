package me.rerere.rikkahub.data.model

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.derivedMessageSegments
import me.rerere.ai.ui.withStablePartIds
import me.rerere.rikkahub.ui.components.message.hiddenBubbleKeys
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
    fun hiddenLegacyTailStaysHiddenAsOneRestorableRange() {
        val lead = (1..11).joinToString("\r\n\r\n") { "段落 $it" } + "\r\n\r\n"
        val tail = "同文\r\n~~~text\r\n内容\r\n~~~\r\n同文"
        val message = UIMessage.assistant(lead + tail)
        val mode = AssistantMessageBreakMode.FRONTEND_AUTO
        val segments = message.derivedMessageSegments(mode)
        assertEquals(14, segments.size)
        val key = segments[11].copy(text = tail, sourceRange = lead.length until (lead + tail).length)
            .visibilityKey(message)
        val legacy = "${message.id}/0/${lead.length}/${(lead + tail).lastIndex}/${tail.hashCode()}"
        for (prior in listOf(key, legacy)) {
            val hidden = message.copy(hiddenSegments = setOf(prior)).withStablePartIds()
            val keys = hidden.hiddenBubbleKeys(hidden.derivedMessageSegments(mode))
            assertEquals(mapOf(11 to prior, 12 to prior, 13 to prior), keys)
            val restored = updateBubbleVisibility(hidden.hiddenSegments, message.id.toString(), prior, false, false)
            assertTrue(hidden.copy(hiddenSegments = restored).hiddenBubbleKeys(segments).isEmpty())
            val changed = hidden.copy(parts = listOf(UIMessagePart.Text(lead + tail.replace("内容", "新文"))))
            assertTrue(changed.hiddenBubbleKeys(changed.derivedMessageSegments(mode)).isEmpty())
        }
        val one = segments.last().visibilityKey(message)
        assertEquals(mapOf(13 to one), message.copy(hiddenSegments = setOf(one)).hiddenBubbleKeys(segments))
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
