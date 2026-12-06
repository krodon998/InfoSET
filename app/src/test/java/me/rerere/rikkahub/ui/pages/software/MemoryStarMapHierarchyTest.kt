package me.rerere.rikkahub.ui.pages.software

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryStarMapHierarchyTest {
    @Test
    fun `overview opens galaxy before selecting a star`() {
        assertTrue(memoryStarMapShouldOpenGalaxy(focusedGalaxyId = null, hitGalaxyId = "galaxy-a"))
        assertFalse(memoryStarMapShouldOpenGalaxy(focusedGalaxyId = "galaxy-a", hitGalaxyId = "galaxy-a"))
        assertFalse(memoryStarMapShouldOpenGalaxy(focusedGalaxyId = null, hitGalaxyId = null))
    }

    @Test
    fun `horizontal drag maps right to left face and left to right face`() {
        assertTrue(memoryYawAfterHorizontalDrag(0f, 180f) > 0f)
        assertTrue(memoryYawAfterHorizontalDrag(0f, -180f) < 0f)
    }

    @Test
    fun `vertical drag maps down to top face and up to bottom face`() {
        assertTrue(memoryPitchAfterVerticalDrag(0f, 210f) > 0f)
        assertTrue(memoryPitchAfterVerticalDrag(0f, -210f) < 0f)
        assertTrue(memoryPitchAfterVerticalDrag(.56f, -500f) < 0f)
    }

    @Test
    fun `vertical drag keeps the camera inside the supported hemisphere range`() {
        assertEquals(1.15f, memoryPitchAfterVerticalDrag(1f, 10_000f), 0.0001f)
        assertEquals(-1.15f, memoryPitchAfterVerticalDrag(-1f, -10_000f), 0.0001f)
    }
}
