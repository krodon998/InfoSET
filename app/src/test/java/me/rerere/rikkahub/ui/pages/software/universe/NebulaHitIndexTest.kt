package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NebulaHitIndexTest {
    @Test
    fun ellipseHitReturnsOnlyNebulaRegion() {
        val index = NebulaHitIndex()
        index.rebuild(listOf(NebulaHitTarget("fp", Offset(100f, 100f), 50f, 30f)))
        assertEquals("fp", index.hit(100f, 100f))
        assertEquals("fp", index.hit(140f, 100f))
        assertNull(index.hit(160f, 100f))
        assertNull(index.hit(100f, 140f))
    }
}
