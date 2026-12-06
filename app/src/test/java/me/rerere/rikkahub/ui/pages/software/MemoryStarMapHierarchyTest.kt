package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.data.repository.MemoryGalaxy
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
    fun `horizontal drag reverses the previous orbit direction`() {
        assertTrue(memoryYawAfterHorizontalDrag(0f, 180f) < 0f)
        assertTrue(memoryYawAfterHorizontalDrag(0f, -180f) > 0f)
    }

    @Test
    fun `multi-membership uses one stable primary galaxy in the overview`() {
        val first = MemoryGalaxy(
            id = "g-first", memoryId = "m", name = "First", description = null, colorKey = null,
            createdByActorId = "actor", createdAt = 1L, updatedAt = 1L, atomIds = setOf("a", "b"),
        )
        val second = MemoryGalaxy(
            id = "g-second", memoryId = "m", name = "Second", description = null, colorKey = null,
            createdByActorId = "actor", createdAt = 2L, updatedAt = 2L, atomIds = setOf("a"),
        )
        val primary = memoryPrimaryGalaxyByAtom(listOf(second, first))
        assertEquals("g-first", primary["a"])
        assertEquals("g-first", primary["b"])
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
