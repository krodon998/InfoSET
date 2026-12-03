package me.rerere.rikkahub.ui.pages.chat

import kotlin.uuid.Uuid
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatSelectionTest {
    private val ids = List(4) { Uuid.random() }

    @Test
    fun `custom preset starts with no preselected message`() {
        assertEquals(emptyList<Uuid>(), selectionIdsForPreset(ids, ids[2], ChatSelectionPreset.CUSTOM))
    }

    @Test
    fun `this-message preset selects only the pressed bubble`() {
        assertEquals(listOf(ids[2]), selectionIdsForPreset(ids, ids[2], ChatSelectionPreset.THIS_MESSAGE))
    }

    @Test
    fun `through-message preset selects the pressed bubble and everything above it`() {
        assertEquals(ids.take(3), selectionIdsForPreset(ids, ids[2], ChatSelectionPreset.THROUGH_MESSAGE))
    }
}
