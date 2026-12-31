package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.components.ui.previewLiftOrder
import me.rerere.rikkahub.ui.components.ui.visibleLiftSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class WindowPlacementTest {
    @Test
    fun previewsNeverMutateTheOrderAndReversalUsesOriginalSlots() {
        val saved = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), previewLiftOrder(saved, 0, 2))
        assertEquals(listOf("d", "a", "b", "c"), previewLiftOrder(saved, 3, 0))
        assertSame(saved, previewLiftOrder(saved, 3, 3))
        assertSame(saved, previewLiftOrder(saved, -1, 0))
        assertSame(saved, previewLiftOrder(saved, 0, 4))
        assertEquals(listOf("a", "b", "c", "d"), saved)
    }

    @Test
    fun excludesHeadersAndHandlesFilteredOrEmptyLists() {
        assertNull(visibleLiftSlot(0, 6, 4))
        assertNull(visibleLiftSlot(1, 6, 4))
        assertEquals(0, visibleLiftSlot(2, 6, 4))
        assertEquals(3, visibleLiftSlot(5, 6, 4))
        assertNull(visibleLiftSlot(6, 6, 4))
        assertEquals(0, visibleLiftSlot(0, 1, 1))
        assertNull(visibleLiftSlot(0, 1, 0))
    }
}
