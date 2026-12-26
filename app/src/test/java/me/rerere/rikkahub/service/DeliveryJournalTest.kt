package me.rerere.rikkahub.service

import kotlin.uuid.Uuid
import kotlinx.coroutines.CompletableDeferred
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DeliveryJournalTest {
    private fun queued(text: String) = QueuedMessage(parts = listOf(UIMessagePart.Text(text)))

    private fun book() = DeliveryLedger(Uuid.random().toString())

    @Test
    fun restartAfterClickKeepsInputAndReferencesWithoutPlayingIt() {
        val item =
            queued("hello")
                .copy(
                    annotations = listOf(
                        UIMessageAnnotation.MomentReference("moment"),
                        UIMessageAnnotation.LetterReference("letter"),
                        UIMessageAnnotation.ChatObjectReference("reading_item", "reading:fixture", 3),
                        UIMessageAnnotation.ChatObjectReference("shared_diary", "11111111-1111-1111-1111-111111111111"),
                    ),
                    immediate = true,
                    isEditing = true,
                    answer = false,
                    reply = CompletableDeferred(),
                )
        val saved = book().add(item)
        val afterKill = ConversationInbox()
        repeat(2) { afterKill.restore(saved.pending.map { it.recover() }) }
        val restored = afterKill.state.value.messages.single()
        assertEquals(item.copy(immediate = false, isEditing = false, reply = null), restored)
        afterKill.resume()
        assertNull(afterKill.takeNext())
        assertTrue(afterKill.state.value.paused)
        afterKill.resume(confirmed = true)
        assertEquals(InboxTurn.Message(restored), afterKill.takeNext())
        assertNull(afterKill.takeNext())
    }

    @Test
    fun crashAfterHistoryCommitBeforeReceiptDoesNotDuplicateMessage() {
        val first = queued("same")
        val second = queued("same")
        val saved = book().add(first).add(second)
        val reconciled = saved.reconcile(setOf(first.id.toString()))
        assertEquals(listOf(second.id), reconciled.pending.map { it.recover().id })
        assertSame(reconciled, reconciled.reconcile(setOf(first.id.toString())))
        assertTrue(runCatching { reconciled.add(first) }.isFailure)
        assertTrue(runCatching { saved.add(second) }.isFailure)
    }

    @Test
    fun editWithdrawAndOrderedInterruptPersistBeforeDelivery() {
        val first = queued("draft")
        val second = queued("next")
        val priority = queued("first").copy(immediate = true)
        val edited = first.copy(parts = listOf(UIMessagePart.Image("file:///photo")))
        val saved =
            book()
                .add(first)
                .add(second)
                .add(priority)
                .edit(edited)
                .finish(second.id.toString(), "withdrawn")
        assertEquals(
            listOf(priority.copy(immediate = false), edited),
            saved.pending.map { it.recover() },
        )
        assertEquals("withdrawn", saved.receipts.last().event)
        assertTrue(runCatching { saved.edit(second) }.isFailure)
    }

    @Test
    fun manualSendOfOneRecoveredInputLeavesTheRestPaused() {
        val queued = listOf(queued("one"), queued("two"))
        val inbox = ConversationInbox()
        inbox.restore(queued)
        assertTrue(inbox.promote(queued.last().id))
        inbox.resume()
        assertEquals(queued.last().id, (inbox.takeNext() as InboxTurn.Message).message.id)
        assertTrue(inbox.state.value.paused)
        assertNull(inbox.takeNext())
        assertEquals(queued.first(), inbox.state.value.messages.single())
    }

    @Test
    fun noticesAndToolArgumentsAreNotPersisted() {
        val item = queued("draft")
        val notice = UIMessagePart.Notice(title = "job", text = "notice")
        val tool = UIMessagePart.Tool("call", "write", "{}")
        for (extra in listOf(notice, tool)) {
            assertTrue(runCatching { book().add(item.copy(parts = item.parts + extra)) }.isFailure)
        }
    }

    @Test
    fun retiredRecordsHaveBoundedReceiptsAndNoBodies() {
        var saved = book()
        repeat(80) {
            val item = queued("never retain this text")
            saved = saved.add(item).finish(item.id.toString(), "archived")
        }
        assertEquals(64, saved.receipts.size)
        assertTrue(saved.pending.isEmpty())
        assertFalse(saved.toString().contains("never retain this text"))
    }
}
