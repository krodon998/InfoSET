package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class DelegatedActionBadgeTest {
    private fun tool(target: String, action: String, status: String? = "returned") =
        UIMessagePart.Tool("call", DIRECTORY,
            """{"action":"delegate_execute","tool_name":"$target","arguments":{"action":"$action"}}""",
            output = status?.let { listOf(UIMessagePart.Text("""{"actor":"secretary","status":"$it"}""")) }.orEmpty())

    @Test fun delegatedExternalAndSharedReadUseRealKindsAndNoFakeSuccess() {
        val external = tool("mcp_example", "work")
        val shared = tool("infoset_reading", "read_section")
        val badges = groupChatActionBadges(listOf(ThinkingStep.ToolStep(external), ThinkingStep.ToolStep(shared)), false)
        assertTrue(badges.all { it.secretary })
        assertEquals(setOf(ChatActionKind.Tool, ChatActionKind.Reading), badges.map { it.kind }.toSet())
        assertEquals(ToolPhase.Returned, external.toolLine(false).phase)
        val denied = tool("mcp_example", "work", "not_permitted")
        assertEquals(ToolPhase.Denied, denied.toolLine(false).phase)
        assertTrue(groupChatActionBadges(listOf(ThinkingStep.ToolStep(denied)), false).single().needsAttention)
        val uncertain = tool("mcp_example", "work", "unavailable_verify_before_retry")
        assertEquals(ToolPhase.NeedsReview, uncertain.toolLine(false).phase)
    }

    @Test fun exactApprovedArgumentsStayDedicatedAndVisible() {
        val pending = tool("infoset_reading", "read_section", null).copy(approvalState = ToolApprovalState.Pending)
        assertEquals("infoset_reading", pending.delegatedExecution()?.first)
        assertEquals("""{"action":"read_section"}""", pending.delegatedExecution()?.second.toString())
        assertFalse(ThinkingStep.ToolStep(pending).canFoldTool())
        assertTrue(groupChatActionBadges(listOf(ThinkingStep.ToolStep(pending)), true).single().needsAttention)
    }

    @Test fun readReceiptWithPartialFailureNeverLooksSuccessful() {
        val delegated = UIMessagePart.Tool("delegate", DIRECTORY, """{"action":"delegate_read"}""",
            output = listOf(UIMessagePart.Text("""{"actor":"secretary","results":[{"status":"returned"},{"status":"permission_withdrawn"}]}""")))
        assertEquals(ToolPhase.NeedsReview, delegated.toolLine(false).phase)
    }
}
