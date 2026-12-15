package me.rerere.rikkahub.ui.pages.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class WindowPlacementTest {
    @Test
    fun previewsNeverMutateTheOrderAndReversalUsesOriginalSlots() {
        val saved = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), previewWindowOrder(saved, 0, 2))
        assertEquals(listOf("d", "a", "b", "c"), previewWindowOrder(saved, 3, 0))
        assertSame(saved, previewWindowOrder(saved, 3, 3))
        assertSame(saved, previewWindowOrder(saved, -1, 0))
        assertSame(saved, previewWindowOrder(saved, 0, 4))
        assertEquals(listOf("a", "b", "c", "d"), saved)
    }

    @Test
    fun excludesHeadersAndHandlesFilteredOrEmptyLists() {
        assertNull(visibleWindowSlot(0, 6, 4))
        assertNull(visibleWindowSlot(1, 6, 4))
        assertEquals(0, visibleWindowSlot(2, 6, 4))
        assertEquals(3, visibleWindowSlot(5, 6, 4))
        assertNull(visibleWindowSlot(6, 6, 4))
        assertEquals(0, visibleWindowSlot(0, 1, 1))
        assertNull(visibleWindowSlot(0, 1, 0))
    }
}
