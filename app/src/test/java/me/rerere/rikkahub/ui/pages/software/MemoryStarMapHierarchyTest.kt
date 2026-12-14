package me.rerere.rikkahub.ui.pages.software

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.data.repository.primaryMemoryGalaxies
import me.rerere.rikkahub.data.repository.projectMemoryStars
import org.junit.Assert.assertEquals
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
            seedKey = "about_yin",
        )
        val second = MemoryGalaxy(
            id = "g-second", memoryId = "m", name = "Second", description = null, colorKey = null,
            createdByActorId = "actor", createdAt = 2L, updatedAt = 2L, atomIds = setOf("a"),
            seedKey = "about_aire",
        )
        val primary = memoryPrimaryGalaxyByAtom(listOf(second, first))
        assertEquals("g-first", primary["a"])
        assertEquals("g-first", primary["b"])
    }

    @Test
    fun `primary galaxy projection hides topic galaxies and keeps canonical order`() {
        val topic = MemoryGalaxy(
            id = "topic", memoryId = "m", name = "InfoSET", description = null, colorKey = null,
            createdByActorId = "actor", createdAt = 0L, updatedAt = 0L, atomIds = setOf("a"),
        )
        val now = MemoryGalaxy(
            id = "now", memoryId = "m", name = "当前关注", description = null, colorKey = "cyan",
            createdByActorId = "actor", createdAt = 1L, updatedAt = 1L, atomIds = emptySet(),
            seedKey = "current_focus",
        )
        val yin = MemoryGalaxy(
            id = "yin", memoryId = "m", name = "关于隐", description = null, colorKey = "blue",
            createdByActorId = "actor", createdAt = 2L, updatedAt = 2L, atomIds = emptySet(),
            seedKey = "about_yin",
        )

        assertEquals(listOf("关于隐", "当前关注"), primaryMemoryGalaxies(listOf(topic, now, yin)).map { it.name })
    }

    @Test
    fun `review galaxy stays out of old star map and its atom remains drifting`() {
        val review =
            MemoryGalaxy(
                id = "review",
                memoryId = "m",
                name = "历史主题",
                description = null,
                colorKey = null,
                createdByActorId = "actor",
                createdAt = 1L,
                updatedAt = 1L,
                atomIds = setOf("a"),
                status = "REVIEW",
            )
        val activeSeed =
            MemoryGalaxy(
                id = "seed",
                memoryId = "m",
                name = "当前关注",
                description = null,
                colorKey = "cyan",
                createdByActorId = "actor",
                createdAt = 2L,
                updatedAt = 2L,
                atomIds = emptySet(),
                seedKey = "current_focus",
                status = "ACTIVE",
            )
        val atom =
            MemoryAtom(
                id = "a",
                memoryId = "m",
                statement = "drifting",
                createdAt = 1L,
                updatedAt = 1L,
            )

        val projectedGalaxies = primaryMemoryGalaxies(listOf(review, activeSeed))
        val groups = projectMemoryStars(listOf(atom), projectedGalaxies)

        assertEquals(listOf("seed"), projectedGalaxies.map { it.id })
        assertEquals(listOf("a"), groups.unassigned.map { it.id })
    }

    @Test
    fun `focused galaxy reverses both drag components while overview stays unchanged`() {
        assertEquals(18f, memoryGalaxyDragComponent(18f, focused = false), 0.0001f)
        assertEquals(-18f, memoryGalaxyDragComponent(18f, focused = true), 0.0001f)
        assertEquals(23f, memoryGalaxyDragComponent(-23f, focused = true), 0.0001f)
    }

    @Test
    fun `vertical drag maps down to top face and up to bottom face`() {
        assertTrue(memoryPitchAfterVerticalDrag(0f, 210f) > 0f)
        assertTrue(memoryPitchAfterVerticalDrag(0f, -210f) < 0f)
        assertTrue(memoryPitchAfterVerticalDrag(.56f, -500f) < 0f)
    }

    @Test
    fun `overview can pass either pole and complete a turn`() {
        val turn = 2f * kotlin.math.PI.toFloat()
        assertTrue(memoryPitchAfterVerticalDrag(1f, 420f) > 1.57f)
        assertTrue(memoryPitchAfterVerticalDrag(-1f, -420f) < -1.57f)
        assertEquals(.5f, memoryPitchAfterVerticalDrag(.5f, turn * 420f), .0001f)
    }
}
