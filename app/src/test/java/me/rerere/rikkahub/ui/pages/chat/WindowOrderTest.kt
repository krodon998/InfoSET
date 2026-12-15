package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.data.repository.movedWindowOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowOrderTest {
    @Test
    fun draggingSearchResultsUsesWindowIdsAndRejectsOtherPinBands() {
        val all = listOf("pin", "a", "otherFolder", "notInSearch", "b")
        val folder = listOf("a", "notInSearch", "b")
        val position = requireNotNull(windowDropPosition(folder, "a", "b"))
        assertEquals(3, position)
        assertEquals(
            listOf("pin", "notInSearch", "otherFolder", "b", "a"),
            movedWindowOrder(all, folder, "a", position)
        )
        assertEquals(1, windowDropPosition(folder, "b", "a"))
        assertEquals(null, windowDropPosition(folder, "b", "b"))
        assertEquals(null, windowDropPosition(folder, "b", "pin"))
        assertEquals(null, windowDropPosition(folder, "b", "otherFolder"))
        assertEquals(null, windowDropPosition(folder, "deleted", "a"))
    }

    @Test
    fun movesRespectOtherFoldersAndPinnedSlots() {
        val rows = listOf("pin", "a", "other", "b", "c")
        val shown = listOf("a", "b", "c")
        assertEquals(listOf("pin", "c", "other", "a", "b"), movedWindowOrder(rows, shown, "c", 1))
        assertEquals(listOf("pin", "b", "other", "c", "a"), movedWindowOrder(rows, shown, "a", 3))
        assertEquals(rows, movedWindowOrder(rows, shown, "b", 2))
        assertTrue(runCatching { movedWindowOrder(rows, shown, "missing", 1) }.isFailure)
        assertTrue(runCatching { movedWindowOrder(rows, shown.reversed(), "a", 1) }.isFailure)
        assertTrue(runCatching { movedWindowOrder(rows, shown, "b", 4) }.isFailure)
    }
}
