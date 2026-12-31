package me.rerere.rikkahub.service

import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.reconcileTools
import me.rerere.ai.ui.withToolLifecycle
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.forGeneration
import me.rerere.rikkahub.data.model.isAwaitingToolApproval
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.model.withToolApproval
import org.junit.Assert.*
import org.junit.Test

class ChatRecoveryTest {
    private val id = Uuid.random()
    private val turn = "turn"
    private val call =
        UIMessagePart.Tool("one", "read", "{}", approvalState = ToolApprovalState.Pending)
    private val pending =
        UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call), runtimeTaskId = turn)
            .withToolLifecycle(id, TurnPhase.AWAITING_APPROVAL)

    private fun chat(vararg messages: UIMessage) =
        Conversation.ofId(id).copy(messageNodes = messages.map { it.toMessageNode() })

    @Test
    fun runtimeWakeCannotSkipAnApprovalOrRunTheTurnTwice() {
        val chat = chat(pending)
        val key = chatCheckpoint(id, chat.messageNodes.last().id, null)
        assertEquals(ChatRecovery.AWAIT_DECISION, chat.recoveryFor(turn, key))
        val approved = chat.withToolApproval("one", ToolApprovalState.Approved)!!
        assertEquals(ChatRecovery.RESUME, approved.recoveryFor(turn, key))
        assertNull(approved.withToolApproval("one", ToolApprovalState.Approved))
        assertEquals(ChatRecovery.STALE, approved.recoveryFor("different-turn", key))
        assertEquals(ChatRecovery.STALE, approved.copy(id = Uuid.random()).recoveryFor(turn, key))
    }

    @Test
    fun aFirstTokenRetryIsBoundToTheExactSourceNotItsText() {
        val line = UIMessage.user("same")
        val key = chatCheckpoint(id, Uuid.random(), line.id)
        assertEquals(ChatRecovery.RESUME, chat(line).recoveryFor(turn, key))
        assertEquals(ChatRecovery.STALE, chat(line, UIMessage.user("same")).recoveryFor(turn, key))
        assertEquals(ChatRecovery.STALE, chat(line).copy(id = Uuid.random()).recoveryFor(turn, key))
        assertEquals(
            ChatRecovery.STALE,
            chat(line).recoveryFor(turn, chatCheckpoint(id, Uuid.random(), null)),
        )
        assertEquals(
            ChatRecovery.STALE,
            chat(line).recoveryFor(turn, "chat:$id:bad:from:${line.id}"),
        )
        assertEquals(ChatRecovery.STALE, chat().recoveryFor(turn, key))
    }

    @Test
    fun oldTaskCannotTakeOverANewerTurnOrReopenAnUnknownWrite() {
        val key = chatCheckpoint(id, Uuid.random(), Uuid.random())
        assertEquals(
            ChatRecovery.STALE,
            chat(pending, UIMessage.user("new")).recoveryFor(turn, key),
        )
        val started =
            pending.copy(parts = listOf(call.copy(startedAt = kotlin.time.Clock.System.now())))
        val write =
            started.reconcileTools(
                id,
                isTail = true,
                waitingForConfirmation = true,
                resumable = false,
            )
        assertFalse(chat(write).isAwaitingToolApproval)
        assertEquals(ChatRecovery.STALE, chat(write).recoveryFor(turn, key))
        assertTrue(
            (write.getTools().single().output.single() as UIMessagePart.Text)
                .text
                .contains("unknown")
        )
    }

    @Test
    fun terminalRuntimeRecordClearsPendingAtRestartAndAllowsTheNextInput() {
        val closed =
            pending.reconcileTools(
                id,
                isTail = true,
                waitingForConfirmation = true,
                resumable = true,
                terminalTask = true,
            )
        val current = chat(closed)
        assertFalse(current.isAwaitingToolApproval)
        assertEquals(ChatRecovery.STALE, current.recoveryFor(turn, null))
        assertNull(current.withToolApproval("one", ToolApprovalState.Approved))
    }

    @Test
    fun failedGrantStorageDoesNotCancelExplicitConsentOrSwallowCancellation() = runBlocking {
        var alerts = 0
        var resumed = 0
        saveApprovalGrant({ alerts++ }) { throw java.io.IOException() }
        resumed++
        try {
            saveApprovalGrant({ alerts++ }) { throw CancellationException() }
            resumed++
        } catch (_: CancellationException) {}
        assertEquals(1, alerts)
        assertEquals(1, resumed)
    }

    @Test
    fun freshSendPassesPausedDraftWithoutReplayingIt() {
        val draft = QueuedMessage(parts = listOf(UIMessagePart.Text("draft")))
        for (restart in listOf(true, false)) {
            val inbox = ConversationInbox()
            if (restart) inbox.restore(listOf(draft))
            else {
                inbox.enqueue(draft)
                inbox.pause()
            }
            val sends = List(2) { QueuedMessage(parts = listOf(UIMessagePart.Text("send $it"))) }
            sends.forEach(inbox::submit)
            assertEquals(
                sends.map { it.id },
                List(2) { (inbox.takeNext() as InboxTurn.Message).message.id },
            )
            assertNull(inbox.takeNext())
            assertTrue(inbox.state.value.paused)
            assertEquals(draft.id, inbox.state.value.messages.single().id)
        }
    }

    @Test
    fun firstPersistedPartIdDoesNotInvalidateAnApprovalInFlight() {
        val stored = call.copy(partId = Uuid.random())
        assertTrue(stored.sameRequestAs(call))
        assertFalse(stored.copy(input = """{"action":"other"}""").sameRequestAs(call))
        assertFalse(stored.copy(toolName = "write").sameRequestAs(call))
        assertFalse(stored.copy(partId = Uuid.random()).sameRequestAs(stored))
    }

    @Test
    fun retryAnIsolatedSafeReadOnlyWithTheMatchingRuntimeNameAndTurn() {
        val read =
            pending
                .copy(parts = listOf(call.copy(approvalState = ToolApprovalState.Auto)))
                .withToolLifecycle(id, TurnPhase.APPLYING_RESULT)
                .reconcileTools(id, true, false, true, retryableTool = "read")
        assertNull(read.forGeneration(true, null, turn, id))
        assertNull(read.forGeneration(true, null, "another", id, "read"))
        assertNull(read.forGeneration(true, null, turn, id, "write"))
        val projected = read.forGeneration(true, null, turn, id, "read")!!
        assertEquals(ToolApprovalState.Auto, projected.getTools().single().approvalState)
    }
}
