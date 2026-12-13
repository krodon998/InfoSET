package me.rerere.rikkahub.ui.components.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChatInputHoldTargetTest {
    private val buttonSize = 48f
    private val gap = 10f

    @Test
    fun `release on send button sends normally`() {
        assertEquals(
            SendHoldTarget.SEND,
            resolveSendHoldTarget(19f, 19f, buttonSize, gap, queueVisible = true),
        )
    }

    @Test
    fun `release on clock queues without requesting api`() {
        val clockTop = holdPopupTop(buttonSize, gap)

        assertEquals(
            SendHoldTarget.QUEUE,
            resolveSendHoldTarget(19f, clockTop + 19f, buttonSize, gap, queueVisible = true),
        )
    }

    @Test
    fun `popup visual top uses the same local origin as hit testing`() {
        assertEquals(-58f, holdPopupTop(buttonSize, gap), 0f)

        val choicesHeight = 48f * 7
        assertEquals(-346f, holdPopupTop(choicesHeight, gap), 0f)
    }

    @Test
    fun `release between or outside choices does nothing`() {
        assertEquals(
            SendHoldTarget.NONE,
            resolveSendHoldTarget(19f, -5f, buttonSize, gap, queueVisible = true),
        )
        assertEquals(
            SendHoldTarget.NONE,
            resolveSendHoldTarget(60f, -29f, buttonSize, gap, queueVisible = true),
        )
    }

    @Test
    fun `stop button never exposes queue target`() {
        assertEquals(
            SendHoldTarget.NONE,
            resolveSendHoldTarget(19f, -29f, buttonSize, gap, queueVisible = false),
        )
    }

    @Test
    fun `reasoning release maps top and bottom rows`() {
        val choices = 7
        val rowHeight = 48f
        val popupTop = holdPopupTop(rowHeight * choices, gap)

        assertEquals(
            0,
            resolveReasoningHoldIndex(58f, popupTop + 21f, 116f, rowHeight, choices, gap),
        )
        assertEquals(
            choices - 1,
            resolveReasoningHoldIndex(58f, -gap - 21f, 116f, rowHeight, choices, gap),
        )
    }

    @Test
    fun `reasoning release outside choices does nothing`() {
        assertNull(resolveReasoningHoldIndex(140f, -31f, 116f, 42f, 7, gap))
        assertNull(resolveReasoningHoldIndex(58f, -5f, 116f, 42f, 7, gap))
    }

    @Test
    fun `enter only sends a committed nonempty draft when enabled`() {
        assertEquals(false, shouldSendOnKeyboardAction(sendOnEnter = true, empty = false, composing = true))
        assertEquals(true, shouldSendOnKeyboardAction(sendOnEnter = true, empty = false, composing = false))
        assertEquals(false, shouldSendOnKeyboardAction(sendOnEnter = false, empty = false, composing = false))
        assertEquals(false, shouldSendOnKeyboardAction(sendOnEnter = true, empty = true, composing = false))
    }

    @Test
    fun `the glass edge stays inside the same hit region during a hold`() {
        assertEquals(SendHoldTarget.SEND, resolveSendHoldTarget(46f, 43f, buttonSize, gap, true))
        assertEquals(SendHoldTarget.QUEUE, resolveSendHoldTarget(46f, -54f, buttonSize, gap, true))
        assertEquals(SendHoldTarget.NONE, resolveSendHoldTarget(49f, 43f, buttonSize, gap, true))
    }
}
