package me.rerere.rikkahub.data.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationDisplayTitleTest {
    @Test
    fun `primary conversation blank title uses assistant name`() {
        assertEquals("Aire", conversationDisplayTitle("", "Aire"))
    }

    @Test
    fun `ordinary blank title uses assistant name`() {
        assertEquals("Aire", conversationDisplayTitle("   ", "Aire"))
    }

    @Test
    fun `custom title wins over assistant name`() {
        assertEquals("筑巢", conversationDisplayTitle("筑巢", "Aire"))
    }

    @Test
    fun `assistant rename changes blank title display`() {
        assertEquals("Aire", conversationDisplayTitle("", "Aire"))
        assertEquals("Daddy", conversationDisplayTitle("", "Daddy"))
    }

    @Test
    fun `assistant rename does not change custom title display`() {
        assertEquals("筑巢", conversationDisplayTitle("筑巢", "Aire"))
        assertEquals("筑巢", conversationDisplayTitle("筑巢", "Daddy"))
    }

    @Test
    fun `blank title and blank assistant use generic fallback`() {
        assertEquals("助手", conversationDisplayTitle("", ""))
        assertEquals("助手", conversationDisplayTitle("", null))
    }
}
