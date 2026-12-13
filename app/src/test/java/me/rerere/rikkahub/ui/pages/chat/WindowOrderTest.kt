package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.data.repository.movedWindowOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WindowOrderTest {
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
