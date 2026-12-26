package me.rerere.rikkahub.ui.components.message.tools

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.data.vault.forOrdinaryExport
import org.junit.Assert.assertEquals
import org.junit.Test

class MailboxToolUITest {
    @Test
    fun pendingApprovalKeepsItsCallIdWithoutExposingTheInput() {
        val tool = UIMessagePart.Tool("pending", "mailbox_write_letter", """{"body":"合成私信"}""",
            approvalState = me.rerere.ai.ui.ToolApprovalState.Pending)
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool))
        val view = message.forOrdinaryChat(keepPendingApproval = true).parts.single() as UIMessagePart.Tool
        assertEquals("pending", view.toolCallId)
        assertEquals(true, view.isPending)
        assertEquals("{}", view.input)
        assertEquals(true, message.forOrdinaryExport().parts.single() is UIMessagePart.Text)
    }

    @Test
    fun expiredAndMalformedLettersRemainReceiptsOnOrdinarySurfaces() {
        for (time in listOf("1", "invalid", "9999999999999")) {
            val tool = UIMessagePart.Tool("call", "mailbox_write_letter",
                """{"unlock_at":"$time","body":"秘密正文"}""", listOf(UIMessagePart.Text("秘密回显")))
            val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(tool))
            for (projection in listOf(message.forOrdinaryChat(), message.forOrdinaryExport())) {
                assertEquals("未来信 · 请前往信箱查看", (projection.parts.single() as UIMessagePart.Text).text)
            }
        }
    }
}
