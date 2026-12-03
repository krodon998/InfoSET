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
}
