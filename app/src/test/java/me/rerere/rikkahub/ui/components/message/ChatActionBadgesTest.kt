package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class ChatActionBadgesTest {
    private fun tool(name: String, id: String, input: String = "{}", output: String? = """{"success":true}""") =
        UIMessagePart.Tool(id, name, input,
            output = output?.let { listOf(UIMessagePart.Text(it)) }.orEmpty())

    @Test fun separateTextPartsOwnTheirChronologicalRuns() {
        val recalled = tool("memory_recall", "1")
        val delegated = tool(DIRECTORY, "2", """{"action":"delegate_read"}""")
        val written = tool("infoset_diary", "3", """{"action":"write"}""")
        val parts = listOf(recalled, UIMessagePart.Text("A"), delegated, UIMessagePart.Text("B"), written, UIMessagePart.Text("C"))
        val blocks = parts.groupMessageParts()
        assertEquals(mapOf(0 to 1, 2 to 3, 4 to 5), chronologicalBadgeTargets(blocks))
        val badges = blocks.filterIsInstance<MessagePartBlock.ThinkingBlock>().map { groupChatActionBadges(it.steps, false).single() }
        assertEquals(listOf(ChatActionKind.Memory, ChatActionKind.Reading, ChatActionKind.Writing), badges.map { it.kind })
        assertEquals(listOf(false, true, false), badges.map { it.secretary })
    }

    @Test fun completedAndLivePhasesAreNotConfused() {
        val complete = tool("memory_recall", "1")
        val unfinished = tool("memory_recall", "2", output = null)
        val badges = groupChatActionBadges(listOf(ThinkingStep.ToolStep(complete), ThinkingStep.ToolStep(unfinished)), true)
        assertEquals(2, badges.single().count)
        assertTrue(badges.single().active)
        val stopped = groupChatActionBadges(listOf(ThinkingStep.ToolStep(complete), ThinkingStep.ToolStep(unfinished)), false)
        assertFalse(stopped.single().active)
        assertTrue(stopped.single().needsAttention)
    }

    @Test fun alternatingKindsKeepReceiptOrderAndFailureIsNotUnfinished() {
        val steps = listOf(tool("conversation_read", "a"), tool("memory_write", "b", output = """{"ok":false}"""),
            tool("conversation_read", "c", output = null)).map { ThinkingStep.ToolStep(it) }
        val badges = groupChatActionBadges(steps, false)
        assertEquals(listOf(ChatActionKind.Reading, ChatActionKind.Writing, ChatActionKind.Reading), badges.map { it.kind })
        assertEquals(listOf(false, true, false), badges.map { it.failed })
        assertTrue(badges.last().needsAttention)
        assertFalse(badges.last().active)
    }

    @Test fun approvalsCannotBeCollapsedBehindBadges() {
        val pending = tool("memory_delete", "pending", output = null).copy(approvalState = ToolApprovalState.Pending)
        val blocks = listOf(pending, UIMessagePart.Text("next")).groupMessageParts()
        assertTrue(chronologicalBadgeTargets(blocks).isEmpty())
        assertFalse((blocks.first() as MessagePartBlock.ThinkingBlock).steps.single().canFoldTool())
    }
}
