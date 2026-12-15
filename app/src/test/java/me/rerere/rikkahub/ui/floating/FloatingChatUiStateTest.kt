package me.rerere.rikkahub.ui.floating

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.GenerationPhase
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.service.InboxState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class FloatingChatUiStateTest {
    private fun state(conversation: Conversation, replyMessageId: Uuid?, generating: Boolean = false, hideThinking: Boolean = false) =
        buildFloatingChatUiState(
            conversation = conversation,
            replyMessageId = replyMessageId,
            generating = generating,
            processingStatus = null,
            queue = InboxState(),
            error = null,
            hideThinking = hideThinking,
        )

    private fun pendingToolReply() = UIMessage(
        role = MessageRole.ASSISTANT,
        parts = listOf(
            UIMessagePart.Tool(
                toolCallId = "1",
                toolName = "shell",
                input = "{}",
                approvalState = ToolApprovalState.Pending
            )
        ),
    )

    // 重新生成较早的助手消息：回复写回那个节点的新分支，后面的节点保留
    private fun regenerated(newBranch: UIMessage, selectIndex: Int = 1): Conversation {
        val node =
            MessageNode(messages = listOf(UIMessage.assistant("old answer"), newBranch), selectIndex = selectIndex)
        return Conversation.ofId(Uuid.random()).copy(
            messageNodes = listOf(
                UIMessage.user("first").toMessageNode(),
                node,
                UIMessage.user("second").toMessageNode(),
                UIMessage.assistant("tail answer").toMessageNode(),
            )
        )
    }

    @Test
    fun `hidden reasoning leaves only reply text and tool status in floating window`() {
        val thinking = UIMessagePart.Reasoning("English reasoning preview", finishedAt = null)
        val reply = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(thinking))
        val hidden = state(regenerated(reply), reply.id, generating = true, hideThinking = true)
        assertEquals("", hidden.preview)
        assertFalse(hidden.previewIsReasoning)
        assertEquals(GenerationPhase.Waiting, hidden.phase)
        assertEquals(thinking.reasoning, state(regenerated(reply), reply.id, generating = true).preview)
        val withText = reply.copy(parts = listOf(thinking, UIMessagePart.Text("正文")))
        assertEquals("正文", state(regenerated(withText), reply.id, hideThinking = true).preview)
        val tool = pendingToolReply()
        val pending = tool.copy(parts = listOf(thinking) + tool.parts)
        assertTrue(state(regenerated(pending), pending.id, hideThinking = true).pendingTools.isEmpty())
    }

    @Test
    fun `regenerating an earlier reply previews that reply instead of the tail`() {
        val reply = UIMessage.assistant("new answer")
        val state = state(regenerated(reply), reply.id, generating = true)
        assertEquals("new answer", state.preview)
        assertEquals(GenerationPhase.Writing("new answer"), state.phase)
    }

    @Test
    fun `switching the node back to the old branch keeps previewing the generating reply`() {
        val reply = UIMessage.assistant("new answer")
        val state = state(regenerated(reply, selectIndex = 0), reply.id, generating = true)
        assertEquals("new answer", state.preview)
    }

    @Test
    fun `only current approval has a card and no secret is exported to the overlay`() {
        val earlier = pendingToolReply()
        val conversation = regenerated(earlier)
        assertTrue(state(conversation, earlier.id).pendingTools.isEmpty())
        assertTrue(state(conversation, null).pendingTools.isEmpty())
        val latest = pendingToolReply()
        val tool = latest.getTools().single().copy(
            toolName = "mailbox_write_letter",
            input = """{"body":"secret"}""",
            partId = Uuid.random(),
        )
        val active = latest.copy(parts = listOf(tool)).toMessageNode()
        val current = conversation.copy(messageNodes = conversation.messageNodes + active)
        val card = state(current, null).pendingTools.single()
        assertEquals(active.id, card.nodeId)
        assertEquals(latest.id, card.messageId)
        assertEquals(tool.partId, card.partId)
        assertFalse(card.toString().contains("secret"))
        assertFalse(state(current, active.currentMessage.id).toString().contains("secret"))
    }

    @Test
    fun `new turn without output yet does not show the previous reply`() {
        val state = state(regenerated(UIMessage.assistant("new answer")), replyMessageId = null, generating = true)
        assertFalse(state.hasReply)
        assertEquals("", state.preview)
    }
}
