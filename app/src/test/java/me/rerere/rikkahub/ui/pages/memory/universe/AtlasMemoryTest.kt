package me.rerere.rikkahub.ui.pages.memory.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test

class AtlasMemoryTest {
    private fun galaxy(id: String) = MemoryGalaxyEntity(id, "book", id, createdByActorId = "me",
        createdAt = 1, updatedAt = 1)
    private fun atom(id: String) = MemoryAtom(id, "book", "偏好 $id", createdAt = 1, updatedAt = 1)

    @Test fun largeArchiveKeepsSecondaryMembershipsAndSearchEvenWhenSkyIsDeferred() {
        val atoms = List(10000) { atom("a$it") }
        val entries = atoms.map { MemoryGalaxyMembershipEntity("a", it.id, "me", 1) } +
            MemoryGalaxyMembershipEntity("b", "a7", "me", 1, role = "ANCHOR")
        val view = buildUniverseSnapshot("book", atoms, listOf(galaxy("b"), galaxy("a")), entries,
            emptyList(), emptyList())
        assertEquals(10000, view.membersByGalaxy.getValue("a").size)
        assertEquals("b", view.anchorByAtom.getValue("a7"))
        assertEquals(listOf("a", "b"), view.multiMembershipsByAtom["a7"])
        assertTrue(view.searchTextByAtomId.getValue("a9999").contains("偏好"))
        assertFalse(view.canBuildSky(30L * 1024 * 1024))
        assertTrue(view.canBuildSky(160L * 1024 * 1024))
    }

    @Test fun denseSharedEvidenceIsDetectedBeforeBuildingTheQuadraticBridgeGraph() {
        val galaxies = List(1500) { galaxy("g$it") }
        val view = buildUniverseSnapshot("book", listOf(atom("a")), galaxies,
            galaxies.map { MemoryGalaxyMembershipEntity(it.id, "a", "me", 1) }, emptyList(), emptyList())
        assertFalse(view.canBuildSky(512L * 1024 * 1024))
        assertEquals(1500, view.activeMembershipsByAtom.getValue("a").size)
    }
}
