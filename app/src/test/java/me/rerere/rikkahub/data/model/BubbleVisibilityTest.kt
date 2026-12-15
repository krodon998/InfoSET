package me.rerere.rikkahub.data.model

import org.junit.Assert.*
import org.junit.Test

class BubbleVisibilityTest {
    private val first = "reply/part/0/8/351"
    private val second = "reply/part/10/19/351"

    @Test
    fun equalTextInTwoBubblesCanBeRestoredSeparately() {
        val one = updateBubbleVisibility(emptySet(), "reply", first, true, false)
        val two = updateBubbleVisibility(one, "reply", second, true, false)
        assertEquals(setOf(first, second), two)
        assertEquals(setOf(second), updateBubbleVisibility(two, "reply", first, false, false))
        assertTrue(updateBubbleVisibility(two, "reply", "", false, false).isEmpty())
    }

    @Test
    fun staleOrEmptySelectionsNeverHideOtherContent() {
        val original = setOf(first)
        assertSame(original, updateBubbleVisibility(original, "reply", "", true, false))
        assertSame(original, updateBubbleVisibility(original, "replacement", second, true, false))
        assertSame(original, updateBubbleVisibility(original, "reply", second, true, true))
    }
}
