package me.rerere.rikkahub.ui.pages.software.universe.events

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhenomenaHitIndexTest {
    @Test
    fun onlyRegisteredMarkersAreReachableAndNearestWins() {
        val index = PhenomenaHitIndex()
        index.rebuild(
            listOf(
                PhenomenaStaticMarker("a", "ATOM", "a", Offset(20f, 20f), 20f, null),
                PhenomenaStaticMarker("b", "ATOM", "b", Offset(30f, 20f), 20f, null),
            )
        )

        assertEquals("a", index.hit(20f, 20f))
        assertEquals("b", index.hit(31f, 20f))
        assertNull(index.hit(100f, 100f))
    }

    @Test
    fun clearRemovesEveryEventTarget() {
        val index = PhenomenaHitIndex()
        index.rebuild(listOf(PhenomenaStaticMarker("a", "ATOM", "a", Offset.Zero, 20f, null)))
        index.clear()

        assertEquals(0, index.size())
        assertNull(index.hit(0f, 0f))
    }
}
