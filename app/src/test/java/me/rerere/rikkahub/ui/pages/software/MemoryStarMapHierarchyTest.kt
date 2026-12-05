package me.rerere.rikkahub.ui.pages.software

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryStarMapHierarchyTest {
    @Test
    fun `overview opens galaxy before selecting a star`() {
        assertTrue(memoryStarMapShouldOpenGalaxy(focusedGalaxyId = null, hitGalaxyId = "galaxy-a"))
        assertFalse(memoryStarMapShouldOpenGalaxy(focusedGalaxyId = "galaxy-a", hitGalaxyId = "galaxy-a"))
        assertFalse(memoryStarMapShouldOpenGalaxy(focusedGalaxyId = null, hitGalaxyId = null))
    }
}
