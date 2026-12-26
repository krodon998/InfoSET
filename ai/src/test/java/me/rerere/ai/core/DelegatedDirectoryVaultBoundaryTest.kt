package me.rerere.ai.core

import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class DelegatedDirectoryVaultBoundaryTest {
    private fun tool(input: String, receipt: String? = null) = UIMessagePart.Tool(
        "call", "infoset_tool_directory", input,
        receipt?.let { listOf(UIMessagePart.Text(it)) }.orEmpty(),
        approvalState = if (receipt == null) ToolApprovalState.Pending else ToolApprovalState.Auto,
    )

    @Test fun ordinaryDelegatedApprovalAndActualReceiptSurviveThePersistedBoundary() {
        val pending = tool("""{"action":"delegate_execute","tool_name":"infoset_reading","arguments":{"action":"read_section","item_id":"fixture","document_version":1}}""")
        val result = tool("""{"action":"delegate_read","calls":[{"tool_name":"infoset_tasks","arguments":{"action":"list"}}]}""",
            """{"actor":"secretary","results":[{"status":"returned"},{"status":"permission_withdrawn"}]}""")
        for (part in listOf(pending, result)) {
            assertFalse(part.isProtectedVaultInvocation())
            val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(part))
            assertEquals(part, message.protectVaultToolProtocol().parts.single())
        }
    }

    @Test fun privateNestedIncompleteAndUnknownDirectoryControlsStaySealed() {
        val controls = listOf(
            """{"action":"delegate_execute","tool_name":"infoset_vault_read","arguments":{"body":"fixture-private"}}""",
            """{"action":"delegate_read","calls":[{"tool_name":"mcp__vault__read_decrypted_by_source_tag","arguments":{"body":"fixture-private"}}]}""",
            """{"action":"delegate_read","calls":[{"tool_name":"infoset_tool_directory","arguments":{"action":"execute","tool_name":"infoset_vault_read","body":"fixture-private"}}]}""",
            """{"action":"delegate_execute","tool_name":"infoset_reading","arguments":"fixture-private"}""",
            """{"action":"delegate_read","calls":[{"arguments":{"body":"fixture-private"}}]}""",
            """{"action":"delegate_read","body":"fixture-private"}""",
            """{"action":"delegate_execute","tool_name":"fixture-private"""",
            """{"action":"unknown","body":"fixture-private"}""",
        )
        for (input in controls) {
            val part = tool(input, "fixture-private")
            assertTrue(input, part.isProtectedVaultInvocation())
            val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(part))
            assertFalse(message.protectVaultToolProtocol().toString().contains("fixture-private"))
        }
    }
}
