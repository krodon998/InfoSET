package me.rerere.rikkahub.data.model

import kotlin.uuid.Uuid
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withToolLifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationToolCallsTest {
    @Test
    fun `a stale call does not erase earlier text or completed tool receipts`() {
        val pending = toolReply(ToolApprovalState.Pending)
        val text = UIMessagePart.Text("已搬好第一封信。")
        val receipt =
            pending
                .getTools()
                .single()
                .copy(toolCallId = "written", output = listOf(UIMessagePart.Text("done")))
        val reply = pending.copy(parts = listOf(text, receipt) + pending.parts)
        val input = requireNotNull(reply.forGeneration(false, null, null))
        assertEquals(reply.id, input.id)
        assertEquals(listOf(text, receipt), input.parts)
        assertTrue(reply.getTools().last().isPending)
        assertEquals(3, reply.parts.size)
    }

    @Test
    fun `a tool only historical branch is skipped without selecting a sibling`() {
        val stale = toolReply(ToolApprovalState.Pending)
        val sibling = UIMessage.assistant("do not send")
        val node = MessageNode(messages = listOf(sibling, stale), selectIndex = 1)
        assertNull(node.currentMessage.forGeneration(false, null, null))
        assertSame(stale, node.currentMessage)
        assertEquals(listOf(sibling, stale), node.messages)
        assertNull(toolReply(ToolApprovalState.Auto).forGeneration(true, null, null))
    }

    @Test
    fun `only matching tail approval or matching task may resume an approved call`() {
        val approved = toolReply(ToolApprovalState.Approved).copy(runtimeTaskId = "task")
        assertSame(approved, approved.forGeneration(true, approved.id, null))
        assertSame(approved, approved.forGeneration(true, null, "task"))
        assertNull(approved.forGeneration(false, approved.id, "task"))
        assertNull(approved.forGeneration(true, Uuid.random(), "other"))
        assertNull(approved.forGeneration(true, null, null))
        val done = UIMessage.assistant("done")
        assertSame(done, done.forGeneration(false, null, null))
    }

    @Test
    fun `recovery never repeats an already started write or runs an unapproved tool`() {
        val pending = toolReply(ToolApprovalState.Pending).copy(runtimeTaskId = "task")
        assertNull(pending.forGeneration(true, null, "task"))
        val write = toolReply(ToolApprovalState.Approved).getTools().single()
        val inFlight =
            pending.copy(parts = listOf(write.copy(startedAt = kotlin.time.Clock.System.now())))
        assertNull(inFlight.forGeneration(true, inFlight.id, "task"))
        val mixed = pending.copy(parts = listOf(write) + pending.parts)
        assertNull(mixed.forGeneration(true, mixed.id, "task"))
        val auto = toolReply(ToolApprovalState.Auto)
        val recovered = pending.copy(parts = listOf(write) + auto.parts)
        assertEquals(listOf(write), recovered.forGeneration(true, null, "task")?.parts)
    }

    @Test
    fun `interrupted missing and duplicate call IDs cannot execute on resume`() {
        val window = Uuid.random()
        val approved = toolReply(ToolApprovalState.Approved).copy(runtimeTaskId = "turn")
        val live = approved.withToolLifecycle(window, TurnPhase.APPLYING_RESULT)
        assertSame(live, live.forGeneration(true, null, "turn", window))
        assertNull(live.forGeneration(true, null, "turn", Uuid.random()))
        val dead = approved.withToolLifecycle(window, TurnPhase.CANCELLED)
        assertNull(dead.forGeneration(true, null, "turn", window))
        val call = approved.getTools().single()
        for (parts in
            listOf(
                listOf(call.copy(input = "{")),
                listOf(call.copy(toolCallId = "")),
                listOf(call, call),
            )) {
            assertNull(approved.copy(parts = parts).forGeneration(true, null, "turn", window))
        }
    }

    @Test
    fun `historical requests do not block a new user turn`() {
        val pending = toolReply(ToolApprovalState.Pending)
        val user = UIMessage.user("next")
        val chat =
            Conversation.ofId(Uuid.random())
                .copy(messageNodes = listOf(pending.toMessageNode(), user.toMessageNode()))
        assertFalse(chat.isAwaitingToolApproval)
        assertTrue(chat.pendingToolCalls.isEmpty())
        assertTrue(chat.currentMessages.first().getTools().single().isPending)
    }

    @Test
    fun `awaiting approval only looks at the selected branch`() {
        val pending = toolReply(ToolApprovalState.Pending)
        val other = UIMessage.assistant("other branch")
        val selectingPending =
            Conversation.ofId(Uuid.random())
                .copy(
                    messageNodes =
                        listOf(MessageNode(messages = listOf(other, pending), selectIndex = 1))
                )

        assertTrue(selectingPending.isAwaitingToolApproval)
        assertFalse(
            selectingPending
                .copy(
                    messageNodes =
                        listOf(selectingPending.messageNodes.single().copy(selectIndex = 0))
                )
                .isAwaitingToolApproval
        )
    }

    private fun toolReply(approvalState: ToolApprovalState) =
        UIMessage(
            role = MessageRole.ASSISTANT,
            parts =
                listOf(
                    UIMessagePart.Tool(
                        toolCallId = Uuid.random().toString(),
                        toolName = "workspace_shell",
                        input = "{}",
                        approvalState = approvalState,
                    )
                ),
        )
}
