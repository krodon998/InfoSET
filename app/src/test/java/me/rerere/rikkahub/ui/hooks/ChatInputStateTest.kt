package me.rerere.rikkahub.ui.hooks

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.text.TextRange
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

class ChatInputStateTest {
    @Test fun letterShareWaitsForNewTurnAndPreservesDraft() {
        val state = ChatInputState()
        state.setMessageText("draft")
        state.editingMessage = Uuid.random()
        state.attachLetter("id", "letter")
        assertEquals(listOf(UIMessagePart.Text("draft")), state.getContents())
        state.clearInput()
        state.attachLetter("id", "letter")
        state.appendText("after")
        assertEquals(listOf(UIMessagePart.Text("after")), state.getContents())
        assertEquals(listOf(UIMessageAnnotation.LetterReference("id")), state.outgoingAnnotations())
        state.removeLetter("id")
        assertEquals(listOf(UIMessagePart.Text("after")), state.getContents())
        state.attachLetter("id", "letter")
        state.clearInput()
        assertEquals(true, state.isEmpty())
    }

    @Test fun referenceOnlyLetterHasCaptionAndNeverExposesDraftBody() {
        val state = ChatInputState()
        state.attachLetter("letter-123", "private draft body")
        assertEquals(false, state.isEmpty())
        assertEquals(listOf(UIMessagePart.Text("分享信件")), state.getContents())
        assertEquals(listOf(UIMessageAnnotation.LetterReference("letter-123")), state.outgoingAnnotations())
    }

    @Test
    fun rapidSendsCoalesceOnlyTheSameUnsavedDraft() = runBlocking {
        val state = ChatInputState()
        val pending = mutableListOf<CompletableDeferred<Boolean>>()
        fun send() = state.submitInput(this) { CompletableDeferred<Boolean>().also { pending.add(it) } }
        state.setMessageText("first")
        send()
        send()
        state.setMessageText("second")
        send()
        assertEquals(2, pending.size)
        pending[0].complete(true)
        yield()
        assertEquals("second", state.textContent.text.toString())
        pending[1].complete(false)
        yield()
        assertEquals("second", state.textContent.text.toString())
        send()
        assertEquals(3, pending.size)
        pending[2].complete(true)
        yield()
        assertEquals("", state.textContent.text.toString())
    }

    @Test
    fun anOldSendNeverClearsANewReferenceOrAnotherWindowsInput() = runBlocking {
        val first = ChatInputState()
        val second = ChatInputState()
        first.setMessageText("same")
        second.setMessageText("same")
        val saving = CompletableDeferred<Boolean>()
        first.submitInput(this) { saving }
        first.attachMoment("later")
        saving.complete(true)
        yield()
        assertEquals(listOf("later"), first.momentIds)
        assertEquals("same", first.textContent.text.toString())
        assertEquals("same", second.textContent.text.toString())
        val interrupted = CompletableDeferred<Boolean>()
        first.submitInput(this) { interrupted }
        interrupted.cancel()
        yield()
        first.submitInput(this) { CompletableDeferred(true) }
        assertEquals("", first.textContent.text.toString())
        assertEquals("same", second.textContent.text.toString())
    }

    private fun editing(parts: List<UIMessagePart>) = ChatInputState().apply {
        editingMessage = Uuid.random()
        setContents(parts)
    }

    @Test
    fun `reasoning and text message allows editing reasoning in place`() {
        val reasoning = UIMessagePart.Reasoning("old thought")
        val state = editing(listOf(reasoning, UIMessagePart.Text("answer")))

        assertNotNull(state.editingReasoning)
        assertEquals(emptyList<UIMessagePart>(), state.messageContent)

        state.editingReasoning!!.setTextAndPlaceCursorAtEnd("new thought")
        state.textContent.setTextAndPlaceCursorAtEnd("new answer")

        assertEquals(
            listOf(reasoning.copy(reasoning = "new thought"), UIMessagePart.Text("new answer")),
            state.getContents(),
        )
    }

    @Test
    fun `blank reasoning is dropped`() {
        val state = editing(listOf(UIMessagePart.Reasoning("old thought"), UIMessagePart.Text("answer")))

        state.editingReasoning!!.setTextAndPlaceCursorAtEnd("  ")

        assertEquals(listOf(UIMessagePart.Text("answer")), state.getContents())
    }

    @Test
    fun `signed reasoning is not editable and kept as is`() {
        val reasoning = UIMessagePart.Reasoning(
            reasoning = "thought",
            metadata = buildJsonObject { put("signature", JsonPrimitive("sig")) },
        )
        val state = editing(listOf(reasoning, UIMessagePart.Text("answer")))

        assertNull(state.editingReasoning)
        state.textContent.setTextAndPlaceCursorAtEnd("new answer")

        assertEquals(listOf(reasoning, UIMessagePart.Text("new answer")), state.getContents())
    }

    @Test
    fun `message with other parts is not editable`() {
        val state = editing(
            listOf(
                UIMessagePart.Reasoning("thought"),
                UIMessagePart.Text("answer"),
                UIMessagePart.Image("file:///image.png"),
            )
        )

        assertNull(state.editingReasoning)
    }

    @Test
    fun `clear input resets reasoning editing`() {
        val state = editing(listOf(UIMessagePart.Reasoning("thought"), UIMessagePart.Text("answer")))

        state.clearInput()

        assertNull(state.editingReasoning)
    }

    @Test
    fun `split send creates ordered non-empty text parts`() {
        val state = ChatInputState()
        state.textContent.setTextAndPlaceCursorAtEnd("第一句\n\n  \n\n第二句\r\n\r\n第三句")

        assertEquals(
            listOf("第一句", "第二句", "第三句"),
            state.getSplitContents().filterIsInstance<UIMessagePart.Text>().map { it.text },
        )
    }

    @Test
    fun `editing split bubbles keeps every text part and order`() {
        val original = listOf(
            UIMessagePart.Text("第一句"),
            UIMessagePart.Text("第二句"),
            UIMessagePart.Text("第三句"),
        )
        val state = editing(original)

        assertEquals("第一句\n\n第二句\n\n第三句", state.textContent.text.toString())
        state.textContent.setTextAndPlaceCursorAtEnd("第一句已改\n\n第二句\n\n第三句")

        assertEquals(
            listOf("第一句已改", "第二句", "第三句"),
            state.getContents().filterIsInstance<UIMessagePart.Text>().map { it.text },
        )
    }

    @Test
    fun `inline sticker is emitted at the current cursor`() {
        val state = ChatInputState()
        val sticker = UIMessagePart.Image("file:///sticker.webp")
        state.textContent.setTextAndPlaceCursorAtEnd("前后")
        state.textContent.edit { selection = TextRange(1) }

        state.insertInlinePart(sticker)

        assertEquals(
            listOf(UIMessagePart.Text("前"), sticker, UIMessagePart.Text("后")),
            state.getContents(),
        )
    }
}
