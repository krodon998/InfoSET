package me.rerere.rikkahub.service

import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.agent.TurnControl
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withToolLifecycle
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.ui.pages.chat.pendingReplies
import org.junit.Assert.*
import org.junit.Test

class ChatNotificationEventTest {
    private val control = TurnControl("turn")
    private val first = UIMessagePart.Tool(
        "first", "mailbox_write_letter", """{"body":"sealed"}""",
        approvalState = ToolApprovalState.Pending, partId = Uuid.random(),
    )
    private val second = first.copy(toolCallId = "second", partId = Uuid.random())
    private val chat = Conversation(assistantId = Uuid.random(), messageNodes = emptyList())
    private val answer = UIMessage(role = MessageRole.ASSISTANT, parts = emptyList(), runtimeTaskId = "turn")
    private val owner = MessageNode(messages = listOf(answer))
    private val waiting = AgentFinishReason.AwaitingApproval(setOf("first", "second"))

    private fun page(vararg parts: UIMessagePart, phase: TurnPhase = TurnPhase.AWAITING_APPROVAL): Conversation {
        val reply = answer.copy(parts = parts.toList()).withToolLifecycle(chat.id, phase)
        return chat.copy(messageNodes = listOf(owner.copy(messages = listOf(reply))))
    }

    @Test
    fun approvalUsesOnlyLiveCardAddressesAndMovesToRemainingSibling() = runBlocking {
        control.enter(TurnPhase.AWAITING_APPROVAL)
        val both = page(first, second)
        val cancelled = first.copy(output = listOf(UIMessagePart.Text("""{"status":"cancel_requested"}""")))
        val partial = page(cancelled, second)
        val done = page(cancelled, second.copy(output = listOf(UIMessagePart.Text("done"))))
        val end = chatNotificationEvent(both, "user", waiting, control, flowOf(both, partial, done))
        assertNull(end.contentPreview)
        val targets = requireNotNull(end.approval).toList()
        assertEquals(listOf(first.partId, second.partId, null), targets.map { it?.part })
        assertEquals(pendingReplies(both, true).single().calls.map { it.target }, targets.filterNotNull())
        assertFalse(targets.toString().contains("sealed"))
        assertFalse(requireNotNull(targets[0]).isActive(partial))
        assertTrue(requireNotNull(targets[1]).isActive(partial))
        assertTrue(pendingReplies(done, true).isEmpty())
    }

    @Test
    fun alertClearsOnSessionEvictionBranchChangeOrAnotherConversation() = runBlocking {
        control.enter(TurnPhase.AWAITING_APPROVAL)
        val source = page(first)
        val moved = source.copy(messageNodes = listOf(owner.copy(
            messages = listOf(source.messageNodes.single().currentMessage.copy(id = Uuid.random()))
        )))
        for (lost in listOf(null, chat, moved, source.copy(id = Uuid.random()))) {
            val event = chatNotificationEvent(source, "user", waiting, control, flowOf(source, lost))
            val targets = requireNotNull(event.approval).toList()
            assertTrue(requireNotNull(targets.first()).isActive(source))
            assertNull(targets.last())
        }
    }

    @Test
    fun brokenOrClosedObjectsCannotProduceApprovalAlerts() {
        control.enter(TurnPhase.AWAITING_APPROVAL)
        for (source in listOf(
            page(first.copy(input = "null")),
            page(first.copy(input = "{")),
            page(first, first.copy(partId = Uuid.random())),
            page(first, phase = TurnPhase.INTERRUPTED),
            page(first, phase = TurnPhase.CANCELLED),
        )) {
            val event = chatNotificationEvent(source, "user", waiting, control, flowOf(source))
            assertNull(event.approval)
            assertNull(event.contentPreview)
            assertTrue(pendingReplies(source, true).isEmpty())
        }
    }

    @Test
    fun cancellationAndFailureNeverNotifyCompletionOrEchoTheUsersMessage() {
        val text = UIMessagePart.Text("complete")
        val finished = page(text, phase = TurnPhase.COMPLETED)
        fun preview(reason: AgentFinishReason?, current: Conversation = finished) =
            chatNotificationEvent(current, "user", reason, control, flowOf(current)).contentPreview
        assertNull(preview(null))
        assertNull(preview(AgentFinishReason.Completed))
        control.enter(TurnPhase.COMPLETED)
        assertEquals("complete", preview(AgentFinishReason.Completed))
        val user = chat.copy(messageNodes = listOf(owner.copy(messages = listOf(UIMessage.user("secret")))))
        assertNull(preview(AgentFinishReason.Completed, user))
        assertNull(preview(AgentFinishReason.Paused))
        assertNull(preview(AgentFinishReason.StepLimitReached))
    }
}
