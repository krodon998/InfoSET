package me.rerere.rikkahub.service

import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.toMessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyCheckpointsTest {
    @Test
    fun firstContentApprovalsAndRollbacksAreImmediate() {
        val gate = ReplyCheckpoints()
        assertFalse(gate.shouldSave(0, false, 0L))
        assertTrue(gate.shouldSave(1, false, 1L))
        assertFalse(gate.shouldSave(1, false, 999_999_999L))
        assertTrue(gate.shouldSave(2, false, 1_000_000_001L))
        assertTrue(gate.shouldSave(2, true, 1_000_000_002L))
        assertTrue(gate.shouldSave(0, false, 1_000_000_003L))
        assertTrue(gate.shouldSave(1, false, 1_000_000_004L))
    }

    @Test
    fun newSessionCanReadPartialBeforeFinalFlush() = runBlocking {
        val id = Uuid.random()
        val base =
            Conversation.ofId(id)
                .copy(messageNodes = listOf(UIMessage.user("hello").toMessageNode()))
        val store = FakeConversationStore(base)
        val session = ConversationSession(id, Conversation.ofId(id), this, store, {})
        session.initialize(load = { store.persisted })
        val partial = UIMessage.assistant("first reply")
        val replyNodeId = Uuid.random()
        session.update { it.upsertMessage(replyNodeId, partial) }

        assertTrue(
            session.checkpointReply(replyNodeId, partial.id) { window, index, node ->
                assertEquals(id, window)
                assertEquals(1, index)
                store.persisted = base.copy(messageNodes = base.messageNodes + node)
            }
        )
        val restored = ConversationSession(id, Conversation.ofId(id), this, store, {})
        restored.initialize(load = { store.persisted })
        assertEquals(base.currentMessages + partial, restored.state.value.currentMessages)
        assertTrue(store.writes.isEmpty())
        session.flush()
        assertEquals(1, store.writes.size)
        assertEquals(base, store.writes.single().first)
    }

    @Test
    fun delayedSnapshotDoesNotRewriteAnUnrelatedNode() = runBlocking {
        val old = UIMessage.assistant("old")
        val base = Conversation.ofId(Uuid.random()).copy(messageNodes = listOf(old.toMessageNode()))
        val store = FakeConversationStore(base)
        val session = ConversationSession(base.id, Conversation.ofId(base.id), this, store, {})
        session.initialize(load = { base })
        val replacement = UIMessage.assistant("other")
        session.update { it.copy(messageNodes = listOf(replacement.toMessageNode())) }
        assertFalse(
            session.checkpointReply(base.messageNodes.single().id, old.id) { _, _, _ ->
                error("stale write")
            }
        )
        assertFalse(
            session.checkpointReply(session.state.value.messageNodes.single().id, replacement.id) {
                _,
                _,
                _ ->
                error("node order changed")
            }
        )
    }
}
