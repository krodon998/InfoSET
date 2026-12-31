package me.rerere.rikkahub.web

import kotlin.uuid.Uuid
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withToolLifecycle
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.web.dto.ToolApprovalRequest
import me.rerere.rikkahub.web.dto.toDto
import me.rerere.rikkahub.web.dto.webApprovalMessage
import org.junit.Assert.*
import org.junit.Test

class WebApprovalTest {
    private val chatId = Uuid.random()
    private val call = UIMessagePart.Tool("repeat", "fixture", "{}", approvalState = ToolApprovalState.Pending)
    private val legacy = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call))
    private val current = legacy.copy(runtimeTaskId = "turn").withToolLifecycle(chatId, TurnPhase.AWAITING_APPROVAL)
    private val chat = Conversation.ofId(chatId).copy(messageNodes = listOf(MessageNode.of(current)))
    private fun withTail(reply: UIMessage) = chat.copy(
        messageNodes = listOf(chat.messageNodes.last().copy(messages = listOf(reply)))
    )
    private val legacyRequest = ToolApprovalRequest(call.toolCallId, approved = true)

    private fun Conversation.request(): ToolApprovalRequest {
        val node = toDto().messages.last()
        val message = node.messages[node.selectIndex]
        return legacyRequest.copy(
            messageId = message.id,
            turnId = message.approvalTurnId,
            requestKey = message.approvalKeys.getValue(call.toolCallId),
        )
    }

    @Test
    fun staleMessageTurnConversationAndArgumentChangeCannotRedirectApproval() {
        val request = chat.request()
        assertEquals(current.id, chat.webApprovalMessage(request))
        assertNull(chat.webApprovalMessage(request.copy(turnId = "old")))
        assertNull(chat.webApprovalMessage(request.copy(requestKey = null)))
        assertNull(chat.webApprovalMessage(request.copy(messageId = Uuid.random().toString())))
        assertNull(chat.copy(assistantId = Uuid.random()).webApprovalMessage(request))
        val other = Uuid.random()
        val clone = current.withToolLifecycle(other, TurnPhase.AWAITING_APPROVAL)
        assertNull(withTail(clone).copy(id = other).webApprovalMessage(request))
        assertNull(withTail(current.copy(parts = listOf(call.copy(input = """{"target":"other"}"""))))
            .webApprovalMessage(request))
        assertNull(withTail(current.copy(runtimeTaskId = "new").withToolLifecycle(chatId, TurnPhase.AWAITING_APPROVAL))
            .webApprovalMessage(request))
    }

    @Test
    fun onlyTheCurrentSelectedTailIsActionableEvenWhenACallIdIsReused() {
        val historical = legacy.copy(id = Uuid.random())
        val inactive = legacy.copy(id = Uuid.random())
        val conversation = chat.copy(messageNodes = listOf(
            MessageNode.of(historical),
            MessageNode(messages = listOf(inactive, current), selectIndex = 1),
        ))
        val views = conversation.toDto().messages.flatMap { it.messages }
        assertTrue(views.dropLast(1).all { it.approvalKeys.isEmpty() && it.parts.none { p -> p is UIMessagePart.Tool } })
        assertEquals(setOf(call.toolCallId), views.last().approvalKeys.keys)
        assertEquals(current.id, conversation.webApprovalMessage(conversation.request()))
        assertNull(conversation.webApprovalMessage(legacyRequest))
        assertNull(chat.webApprovalMessage(legacyRequest))
        assertEquals(legacy.id, withTail(legacy).webApprovalMessage(legacyRequest))
        val ambiguous = conversation.copy(messageNodes = listOf(MessageNode(messages = listOf(legacy, inactive))))
        assertNull(ambiguous.webApprovalMessage(legacyRequest))
    }

    @Test
    fun orphanedCancelledHiddenAndMalformedControlsCannotBeApprovedFromWeb() {
        val request = chat.request()
        for (reply in listOf(
            current.withToolLifecycle(chatId, TurnPhase.CANCELLED),
            current.copy(parts = listOf(call, call)),
            current.copy(parts = listOf(call.copy(input = "{"))),
            current.copy(parts = listOf(call.copy(toolName = "infoset_vault_read"))),
            current.copy(parts = listOf(call.copy(toolName = "mailbox_write_letter"))),
            current.copy(parts = listOf(call.copy(output = listOf(UIMessagePart.Text("""{"status":"cancel_requested"}"""))))),
        )) {
            val conversation = withTail(reply)
            assertTrue(conversation.toDto().messages.single().messages.single().approvalKeys.isEmpty())
            assertNull(conversation.webApprovalMessage(request))
        }
    }

    @Test
    fun siblingResultDoesNotInvalidateAnotherPendingControl() {
        val sibling = call.copy(toolCallId = "peer")
        val both = current.copy(parts = listOf(call, sibling)).withToolLifecycle(chatId, TurnPhase.AWAITING_APPROVAL)
        val pending = withTail(both)
        val done = sibling.copy(output = listOf(UIMessagePart.Text("ok")))
        val next = withTail(both.copy(parts = listOf(call, done)).withToolLifecycle(chatId, TurnPhase.AWAITING_APPROVAL))
        assertEquals(current.id, next.webApprovalMessage(pending.request()))
        assertEquals(setOf(call.toolCallId), next.toDto().messages.single().messages.single().approvalKeys.keys)
    }
}
