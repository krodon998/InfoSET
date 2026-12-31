package me.rerere.rikkahub.data.model

import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.service.ConversationInbox
import me.rerere.rikkahub.service.InboxTurn
import org.junit.Assert.*
import org.junit.Test

class ApprovalBoundaryTest {
    private fun pending(id: String) =
        UIMessagePart.Tool(
            toolCallId = id,
            toolName = "mailbox",
            input = "{}",
            approvalState = ToolApprovalState.Pending,
        )

    private fun reply(vararg parts: UIMessagePart) =
        UIMessage(role = MessageRole.ASSISTANT, parts = parts.toList())

    private fun chat(vararg messages: UIMessage) =
        Conversation.ofId(Uuid.random()).copy(messageNodes = messages.map { it.toMessageNode() })

    @Test
    fun interruptedPastTurnCannotStrandANewSendOrReceiveAnApproval() {
        val old = reply(pending("a"))
        val current = chat(old, UIMessage.user("hello"), UIMessage.assistant("done"))
        assertFalse(current.isAwaitingToolApproval)
        assertTrue(current.pendingToolCalls.isEmpty())
        assertNull(current.withToolApproval("a", ToolApprovalState.Approved))
    }

    @Test
    fun retireOnePastRequestRetainsTheAnswerAndReceipt() {
        val text = UIMessagePart.Text("partial answer")
        val receipt = pending("written").copy(output = listOf(UIMessagePart.Text("ok")))
        val old = reply(text, receipt, pending("check"))
        val newest = reply(pending("check"))
        val updated = chat(old, newest).dismissPastApproval(old.id)!!
        val first = updated.currentMessages.first()
        assertEquals(old.id, first.id)
        assertEquals(text, first.parts.first())
        assertEquals(receipt, first.parts[1])
        assertTrue(first.getTools().all { it.isExecuted })
        assertEquals(newest, updated.currentMessages.last())
        assertTrue(updated.isAwaitingToolApproval)
        assertNull(updated.dismissPastApproval(old.id))
        assertNull(updated.dismissPastApproval(newest.id))
    }

    @Test
    fun onlyTheLiveSelectedCallCanReceiveTheDecision() {
        val first = reply(pending("id"))
        val last = reply(pending("id"))
        val hidden = reply(pending("id"))
        val current = chat(first, last)
        val selected =
            current.copy(
                messageNodes =
                    listOf(
                        current.messageNodes.first(),
                        MessageNode(messages = listOf(hidden, last), selectIndex = 1),
                    )
            )
        val updated = selected.withToolApproval("id", ToolApprovalState.Denied("stop"))!!
        assertEquals(first, updated.currentMessages.first())
        assertEquals(hidden, updated.messageNodes.last().messages.first())
        assertFalse(updated.isAwaitingToolApproval)
        assertNull(updated.dismissPastApproval(hidden.id))
        assertNull(updated.withToolApproval("id", ToolApprovalState.Approved))
    }

    @Test
    fun queueWaitsUntilLastDecisionAndPreservesOrder() {
        val queue = ConversationInbox()
        val first = listOf(UIMessagePart.Text("first"))
        queue.enqueue(first)
        queue.enqueue(listOf(UIMessagePart.Text("second")))
        var current = chat(reply(pending("past")), reply(pending("1"), pending("2")))
        fun send() =
            if (current.isAwaitingToolApproval) null else queue.takeNext() as InboxTurn.Message?
        assertNull(send())
        current = current.withToolApproval("1", ToolApprovalState.Denied("stop"))!!
        assertNull(send())
        current = current.withToolApproval("2", ToolApprovalState.Approved)!!
        assertEquals(first, send()!!.message.parts)
        assertEquals(1, queue.state.value.messages.size)
    }
}
