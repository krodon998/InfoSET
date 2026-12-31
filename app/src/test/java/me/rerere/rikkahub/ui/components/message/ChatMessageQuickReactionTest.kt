package me.rerere.rikkahub.ui.components.message

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatMessageQuickReactionTest {
    @Test
    fun `quick reactions keep the requested two-row order before custom add`() {
        assertEquals(
            listOf(
                "💙", "🥺", "😭", "😳", "🏳️",
                "😋", "😡", "☑️", "🚫",
            ),
            quickReactionEmoji,
        )
    }

    @Test
    fun `simple streamed and settled lines share a text layout`() {
        for (prefix in listOf("收到", "收到，", "收到，明天聊。", "See", "See you")) {
            assertEquals(true, canDrawNativeBubble(prefix, streaming = true))
            assertEquals(true, canDrawNativeBubble(prefix, streaming = false))
        }
        assertEquals(true, canDrawNativeBubble("See ", streaming = true))
        assertEquals(false, canDrawNativeBubble("See  ", streaming = true))
    }

    @Test
    fun `partial and complete markdown use the rich renderer`() {
        for (fragment in listOf("**加粗", ">*", "~~~", "| 标题 |", "1. ", "见 [原文](1)", "第一行\n第二行")) {
            assertEquals(false, canDrawNativeBubble(fragment, streaming = true))
            assertEquals(false, canDrawNativeBubble(fragment, streaming = false))
        }
    }
}
