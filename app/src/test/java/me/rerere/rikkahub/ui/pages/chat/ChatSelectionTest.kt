package me.rerere.rikkahub.ui.pages.chat

import kotlin.uuid.Uuid
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatSelectionTest {
    private val ids = List(4) { Uuid.random() }

    @Test
    fun `selecting a bubble starts with just that node`() {
        val state = ChatSelectionState()
        state.start(listOf(ids[2]))
        assertEquals(listOf(ids[2]), state.selectedItems.toList())
        state.toggleAll(ids)
        assertEquals(ids, state.selectedItems.toList())
        state.cancel()
        assertEquals(false, state.selecting)
        assertEquals(emptyList<Uuid>(), state.selectedItems.toList())
    }

    @Test
    fun `window select all toggles to deselect all`() {
        val windows = listOf("a", "b", "c")
        val all = toggledWindowSelection(listOf("a"), windows)
        assertEquals(windows, all)
        assertEquals(true, windowSelectionIsAllSelected(all, windows))

        val none = toggledWindowSelection(all, windows)
        assertEquals(emptyList<String>(), none)
        assertEquals(false, windowSelectionIsAllSelected(none, windows))
    }
}
