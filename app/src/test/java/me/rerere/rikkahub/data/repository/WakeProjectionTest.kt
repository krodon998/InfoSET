package me.rerere.rikkahub.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test

class WakeProjectionTest {
    @Test fun addedPinsAwaitNextSegmentWhileWithdrawalsAreImmediate() {
        val a = WakeRef("a", 1, "a1")
        val b = WakeRef("b", 2, "b1")
        val original = WakeProjection().advance("one", listOf(a))
        assertEquals(listOf(a), original.advance("one", listOf(a, b)).refs)
        assertEquals(emptyList<WakeRef>(), original.advance("one", listOf(b)).refs)
        assertEquals(listOf(b), original.advance("two", listOf(b)).refs)
        assertEquals(emptyList<WakeRef>(), original.advance("one", listOf(a.copy(revision = "new"))).refs)
    }
}
