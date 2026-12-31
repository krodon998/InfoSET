package me.rerere.rikkahub.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

/** 只关心用户输入的测试用：下一轮是发送用户输入时返回它 */
internal fun ConversationInbox.nextMessage(): QueuedMessage? = (takeNext() as? InboxTurn.Message)?.message

internal fun ConversationInbox.removeMessage(id: Uuid): QueuedMessage? = remove(id) as QueuedMessage?

class ConversationInboxTest {
    @Test
    fun interruptTakesPriorityWithoutDroppingOrReorderingQueuedMessages() {
        val inbox = ConversationInbox()
        inbox.enqueue(text("a"))
        inbox.enqueue(text("b"))
        inbox.enqueue(text("interrupt"), first = true)
        assertEquals(listOf("interrupt", "a", "b").map(::text), List(3) { inbox.nextMessage()?.parts })
        assertNull(inbox.nextMessage())
    }

    @Test fun consecutiveInterruptsStayFifoBeforeQueuedMessages() {
        val inbox = ConversationInbox()
        inbox.enqueue(text("later"))
        inbox.enqueue(text("one"), first = true)
        inbox.enqueue(text("two"), first = true)
        assertEquals(listOf("one", "two", "later").map(::text), List(3) { inbox.nextMessage()?.parts })
    }

    @Test
    fun interruptedSubmissionReturnsAsDraftBehindConfirmedInterruptsOnly() {
        val inbox = ConversationInbox()
        val image = UIMessagePart.Image("file:///unsent.png")
        val prior = QueuedMessage(parts = listOf(image), reply = CompletableDeferred())
        inbox.submit(prior)
        val sending = requireNotNull(inbox.nextMessage())
        inbox.enqueue(text("later"))
        val one = QueuedMessage(parts = text("one"), immediate = true)
        val two = QueuedMessage(parts = text("two"), immediate = true)
        inbox.submit(one)
        inbox.submit(two)
        inbox.restore(listOf(sending), afterInterrupt = true)
        inbox.restore(listOf(sending), afterInterrupt = true)
        assertFalse(inbox.state.value.paused)
        assertEquals(one, inbox.nextMessage())
        assertEquals(two, inbox.nextMessage())
        assertTrue(inbox.state.value.paused)
        assertNull(inbox.takeNext())
        inbox.resume()
        assertNull(inbox.takeNext())
        inbox.resume(confirmed = true)
        assertEquals(prior.copy(reply = null), inbox.nextMessage())
        assertEquals(text("later"), inbox.nextMessage()?.parts)
        assertNull(inbox.takeNext())
    }

    @Test
    fun promotedRowStillLeadsWhenAnInterruptedSubmissionIsRestored() {
        val inbox = ConversationInbox()
        val other = QueuedMessage(parts = text("other"))
        val chosen = QueuedMessage(parts = text("chosen"))
        inbox.restore(listOf(other, chosen))
        assertTrue(inbox.promote(chosen.id))
        inbox.resume()
        val prior = QueuedMessage(parts = text("previous"), immediate = true)
        inbox.restore(listOf(prior), afterInterrupt = true)
        assertEquals(chosen.id, inbox.nextMessage()?.id)
        assertNull(inbox.takeNext())
        assertTrue(inbox.state.value.paused)
        assertEquals(listOf(prior.copy(immediate = false), other), inbox.state.value.messages)
    }

    @Test
    fun manualStopOrProcessRecoveryCannotReleaseAnImmediateRow() {
        for (manualStop in listOf(true, false)) {
            val inbox = ConversationInbox()
            inbox.enqueue(text("immediate"), first = true)
            if (manualStop) inbox.pause()
            val prior = QueuedMessage(parts = text("prior"))
            inbox.restore(listOf(prior), afterInterrupt = manualStop)
            assertEquals(prior, inbox.state.value.messages.first())
            assertTrue(inbox.state.value.paused)
            assertNull(inbox.takeNext())
            inbox.resume()
            assertNull(inbox.takeNext())
        }
    }

    @Test
    fun cancellationWithoutAnInterruptCannotReleaseQueuedDraftsOrNotices() {
        val inbox = ConversationInbox()
        inbox.enqueue(text("later"))
        inbox.post("event", notice("test"))
        inbox.restore(listOf(QueuedMessage(parts = text("prior"))), afterInterrupt = true)
        assertTrue(inbox.state.value.paused)
        assertNull(inbox.takeNext())
        assertEquals(listOf("prior", "later").map(::text), inbox.state.value.messages.map { it.parts })
        assertEquals(1, inbox.state.value.notices.size)
    }

    @Test fun promotePreservesReplyAndOnlySendsOnce() {
        val inbox = ConversationInbox()
        inbox.enqueue(text("first"))
        inbox.enqueue(text("next"))
        val target = inbox.state.value.messages.last()
        assertTrue(inbox.promote(target.id))
        assertEquals(target.id, inbox.nextMessage()?.id)
        assertFalse(inbox.promote(target.id))
        assertEquals(text("first"), inbox.nextMessage()?.parts)
    }

    @Test
    fun pausedArrowSendsExactlyTheSelectedRow() {
        val inbox = ConversationInbox()
        inbox.enqueue(text("earlier"), first = true)
        inbox.enqueue(text("selected"))
        inbox.enqueue(text("later"))
        inbox.pause()
        val items = inbox.state.value.messages
        assertTrue(inbox.promote(items[1].id))
        inbox.resume()
        assertFalse(inbox.promote(items[1].id))
        assertEquals(items[1].id, inbox.nextMessage()?.id)
        assertTrue(inbox.state.value.paused)
        inbox.resume()
        assertNull(inbox.takeNext())
        assertEquals(listOf("earlier", "later").map(::text), inbox.state.value.messages.map { it.parts })
        assertTrue(inbox.state.value.messages.none { it.immediate })
        assertTrue(inbox.promote(items[2].id))
        inbox.resume()
        assertEquals(items[2].id, inbox.nextMessage()?.id)
        assertNull(inbox.takeNext())
    }

    @Test
    fun withdrawingAnEditedRecoveredMessageKeepsOtherRowsPaused() {
        val inbox = ConversationInbox()
        val first = QueuedMessage(parts = text("one"))
        val second = QueuedMessage(parts = text("two"))
        inbox.restore(listOf(first, second))
        inbox.beginEdit(first.id)
        assertFalse(inbox.promote(first.id))
        inbox.finishEdit(first.id, text("changed"))
        assertEquals(text("changed"), inbox.removeMessage(first.id)?.parts)
        assertFalse(inbox.promote(first.id))
        inbox.resume()
        assertNull(inbox.takeNext())
        assertEquals(listOf(second), inbox.state.value.messages)
    }

    private fun text(value: String) = listOf(UIMessagePart.Text(value))

    private fun notice(name: String) = UIMessagePart.Notice(title = name, text = "<notice>$name</notice>")

    @Test
    fun `structured questionnaire events survive the input queue with their response policy`() {
        val inbox = ConversationInbox()
        val form = me.rerere.ai.ui.createInfoSetQuestionnaire(
            "Aire",
            "隐",
            me.rerere.ai.ui.InfoSetQuestionnaireType.FREE_TEXT,
            "你想做什么？"
        )
        val prompt = me.rerere.ai.ui.infoSetQuestionnaireNotice(form)
        val answer = me.rerere.ai.ui.infoSetQuestionnaireAnswerNotice(
            form,
            me.rerere.ai.ui.createInfoSetQuestionnaireAnswer(form, "隐", freeText = "画画")
        )
        inbox.enqueue(listOf(prompt), answer = false)
        inbox.enqueue(listOf(answer), answer = true)
        val posted = requireNotNull(inbox.nextMessage())
        assertEquals(listOf(prompt), posted.parts)
        assertFalse(posted.answer)
        val submitted = requireNotNull(inbox.nextMessage())
        assertEquals(listOf(answer), submitted.parts)
        assertTrue(submitted.answer)
    }

    @Test
    fun `editing a voice message preserves its reply observer and queue position`() {
        val queue = ConversationInbox()
        val reply = CompletableDeferred<String?>()
        queue.enqueue(text("original"), reply = reply)
        queue.enqueue(text("later"))
        val id = queue.state.value.messages.first().id
        queue.beginEdit(id)
        assertNull(queue.nextMessage())
        queue.finishEdit(id, text("edited"))
        val dispatched = queue.nextMessage()!!
        assertEquals(text("edited"), dispatched.parts)
        assertTrue(dispatched.reply === reply)
        assertFalse(reply.isCompleted)
        assertEquals(text("later"), queue.nextMessage()!!.parts)
    }

    @Test
    fun `pausing resolves voice observers but retains queued content for manual resume`() = runBlocking {
        val queue = ConversationInbox()
        val reply = CompletableDeferred<String?>()
        queue.enqueue(text("keep me"), reply = reply)
        queue.pause()
        assertTrue(reply.isCompleted)
        assertTrue(runCatching { reply.await() }.exceptionOrNull() is IllegalStateException)
        assertEquals(text("keep me"), queue.state.value.messages.single().parts)
        queue.resume()
        assertEquals(text("keep me"), queue.nextMessage()!!.parts)
    }

    @Test
    fun `tool approval can release reply observers without removing or resuming messages`() = runBlocking {
        val queue = ConversationInbox()
        val reply = CompletableDeferred<String?>()
        queue.enqueue(text("pending"), reply = reply)
        queue.failReplyWaiters("approval required")
        assertEquals("approval required", runCatching { reply.await() }.exceptionOrNull()?.message)
        assertEquals(1, queue.state.value.messages.size)
        assertFalse(queue.state.value.paused)
    }

    @Test
    fun `dispatches in submission order and preserves send without answer`() {
        val queue = ConversationInbox()
        queue.enqueue(text("first"))
        queue.enqueue(text("second"), answer = false)

        assertEquals(text("first"), queue.nextMessage()!!.parts)
        val second = queue.nextMessage()!!
        assertEquals(text("second"), second.parts)
        assertFalse(second.answer)
        assertNull(queue.nextMessage())
    }

    @Test
    fun `editing the head blocks later messages and keeps its position`() {
        val queue = ConversationInbox()
        queue.enqueue(text("first"))
        queue.enqueue(text("second"))
        val id = queue.state.value.messages.first().id

        queue.beginEdit(id)
        assertNull(queue.nextMessage())
        queue.finishEdit(id, text("edited"))

        val first = queue.nextMessage()!!
        assertEquals(id, first.id)
        assertEquals(text("edited"), first.parts)
        assertEquals(text("second"), queue.nextMessage()!!.parts)
    }

    @Test
    fun `editing a later message does not block earlier messages`() {
        val queue = ConversationInbox()
        queue.enqueue(text("first"))
        queue.enqueue(text("second"))
        queue.beginEdit(queue.state.value.messages.last().id)

        assertEquals(text("first"), queue.nextMessage()!!.parts)
        assertNull(queue.nextMessage())
    }

    @Test
    fun `cancelling an edit restores the original input and attachments`() {
        val queue = ConversationInbox()
        val parts = text("question") + UIMessagePart.Image("file:///test.png")
        queue.enqueue(parts)
        val id = queue.state.value.messages.single().id
        queue.beginEdit(id)
        queue.finishEdit(id)

        assertEquals(parts, queue.nextMessage()!!.parts)
    }

    @Test
    fun `removing a message skips it without changing following input`() {
        val queue = ConversationInbox()
        queue.enqueue(text("first"))
        queue.enqueue(text("second"))
        queue.removeMessage(queue.state.value.messages.first().id)

        assertEquals(text("second"), queue.nextMessage()!!.parts)
        assertNull(queue.nextMessage())
    }

    @Test
    fun `new input and edits cannot silently resume a paused queue`() {
        val queue = ConversationInbox()
        queue.enqueue(text("first"))
        queue.pause()
        queue.enqueue(text("second"))
        val id = queue.state.value.messages.first().id
        queue.beginEdit(id)
        queue.finishEdit(id, text("edited"))

        assertTrue(queue.state.value.paused)
        assertNull(queue.nextMessage())
        queue.resume()
        assertEquals(text("edited"), queue.nextMessage()!!.parts)
        assertEquals(text("second"), queue.nextMessage()!!.parts)
    }

    @Test
    fun `late edit cannot recreate a removed or dispatched message`() {
        val queue = ConversationInbox()
        queue.enqueue(text("first"))
        val id = queue.nextMessage()!!.id

        assertNull(queue.beginEdit(id))
        queue.finishEdit(id, text("late"))
        assertTrue(queue.state.value.messages.isEmpty())
    }

    @Test
    fun `rejects empty input but accepts attachment only input`() {
        val queue = ConversationInbox()
        queue.enqueue(text("  "))
        queue.enqueue(emptyList())
        assertNull(queue.nextMessage())

        val parts = listOf(UIMessagePart.Image("file:///test.png"))
        queue.enqueue(parts)
        assertEquals(parts, queue.nextMessage()!!.parts)
    }

    @Test
    fun `submission snapshots caller owned list`() {
        val queue = ConversationInbox()
        val parts = mutableListOf<UIMessagePart>(UIMessagePart.Text("original"))
        queue.enqueue(parts)
        parts.clear()

        assertEquals(text("original"), queue.nextMessage()!!.parts)
    }

    @Test
    fun `split bubbles and reply annotation remain one model turn`() {
        val queue = ConversationInbox()
        val target = Uuid.random()
        val parts = listOf("one", "two", "three").map { UIMessagePart.Text(it) }
        val reply = UIMessageAnnotation.ReplyReference(
            targetMessageId = target,
            targetPartIndex = 1,
            targetRole = MessageRole.ASSISTANT,
            speakerSnapshot = "Aire",
            previewSnapshot = "target",
        )

        queue.enqueue(parts, annotations = listOf(reply))

        val turn = queue.nextMessage()!!
        assertEquals(parts, turn.parts)
        assertEquals(listOf(reply), turn.annotations)
        assertNull(queue.nextMessage())
    }

    @Test
    fun `queues are isolated per conversation`() {
        val first = ConversationInbox()
        val second = ConversationInbox()
        first.enqueue(text("first"))
        second.enqueue(text("second"))
        first.pause()

        assertNull(first.nextMessage())
        assertEquals(text("second"), second.nextMessage()!!.parts)
    }

    @Test
    fun `notices start a turn only when no user input is waiting`() {
        val inbox = ConversationInbox()
        inbox.post("a", notice("a"))
        inbox.enqueue(text("question"))

        assertEquals(text("question"), (inbox.takeNext() as InboxTurn.Message).message.parts)
        assertEquals(InboxTurn.Notices, inbox.takeNext())
        // 开始一轮不会取走通知，由那一轮自己取
        assertEquals(listOf(notice("a")), inbox.takeNotices())
        assertNull(inbox.takeNext())
    }

    @Test
    fun `pausing holds back notice turns but a running turn can still take them`() {
        val inbox = ConversationInbox()
        inbox.post("a", notice("a"))
        inbox.pause()

        assertNull(inbox.takeNext())
        assertEquals(listOf(notice("a")), inbox.takeNotices())
        assertTrue(inbox.state.value.items.isEmpty())
    }

    @Test
    fun `an edited head blocks later input but not notices`() {
        val inbox = ConversationInbox()
        inbox.enqueue(text("first"))
        inbox.beginEdit(inbox.state.value.messages.single().id)
        inbox.post("a", notice("a"))

        assertEquals(InboxTurn.Notices, inbox.takeNext())
    }

    @Test
    fun `withdrawing removes only the unsent notice with that key`() {
        val inbox = ConversationInbox()
        inbox.post("a", notice("a"))
        inbox.post("b", notice("b"))
        inbox.withdraw("a")
        inbox.withdraw("missing")

        assertEquals(listOf(notice("b")), inbox.takeNotices())
    }

    @Test
    fun `posting the same key again replaces the notice in place`() {
        val inbox = ConversationInbox()
        inbox.post("a", notice("old"))
        inbox.enqueue(text("question"))
        inbox.post("a", notice("new"))

        assertEquals(listOf("a", null), inbox.state.value.items.map { (it as? QueuedNotice)?.key })
        assertEquals(listOf(notice("new")), inbox.takeNotices())
    }

    @Test
    fun `removing a notice drops it`() {
        val inbox = ConversationInbox()
        inbox.post("a", notice("a"))
        val removed = inbox.remove(inbox.state.value.items.single().id)

        assertTrue(removed is QueuedNotice)
        assertTrue(inbox.takeNotices().isEmpty())
    }
}
