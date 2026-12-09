package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class P8EmptyStateTest {
    @Test
    fun zeroAtomsBuildsNormally() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = emptyList(),
                galaxies = emptyList(),
                memberships = emptyList(),
                events = emptyList(),
                proposals = emptyList(),
            )

        val scene = overview(snapshot)
        assertEquals(0, scene.galaxyIds.size)
        assertEquals(0, scene.starAtomIds.size)
    }

    @Test
    fun seedWithoutMembersRemainsVisible() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = emptyList(),
                galaxies = listOf(galaxy("seed", "ACTIVE", "current_focus")),
                memberships = emptyList(),
                events = emptyList(),
                proposals = emptyList(),
            )

        val scene = overview(snapshot)
        assertEquals(listOf("seed"), scene.galaxyIds.toList())
        assertEquals(0, scene.starAtomIds.size)
    }

    @Test
    fun driftingOnlyUniverseStillHasReachableStar() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = listOf(atom("free")),
                galaxies = emptyList(),
                memberships = emptyList(),
                events = emptyList(),
                proposals = emptyList(),
            )

        val scene = overview(snapshot)
        assertEquals(listOf("free"), scene.starAtomIds.toList())
        assertTrue(scene.starFlags.single() and SceneStarFlags.DRIFTING != 0)
    }

    @Test
    fun allArchivedLeavesMainOverviewEmptyAndAtomsDrifting() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = listOf(atom("archived-member")),
                galaxies = listOf(galaxy("archive", "ARCHIVED")),
                memberships = listOf(membership("archive", "archived-member")),
                events = emptyList(),
                proposals = emptyList(),
            )

        val scene = overview(snapshot)
        assertEquals(0, scene.galaxyIds.size)
        assertEquals(listOf("archive"), snapshot.archivedGalaxies.map { it.id })
        assertEquals(listOf("archived-member"), snapshot.driftingAtoms.map { it.id })
        assertEquals(listOf("archived-member"), scene.starAtomIds.toList())
    }

    private fun overview(snapshot: me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot) =
        SceneBuilder.build(
            snapshot = snapshot,
            viewport = UniverseViewport(360f, 720f),
            mode = UniverseSceneMode.OVERVIEW,
            overviewInputs =
                OverviewSceneInputs(
                    galaxyPositions =
                        snapshot.activeGalaxies.associate { galaxy ->
                            galaxy.id to GalaxyLayoutPoint(0f, 0f)
                        },
                    currentFocusGalaxyId = "seed",
                    nowMillis = NOW,
                ),
        )

    private fun atom(id: String) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = "Memory " + id,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private fun galaxy(
        id: String,
        status: String,
        seedKey: String? = null,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = "Galaxy " + id,
            createdByActorId = "test",
            createdAt = 1L,
            updatedAt = 1L,
            status = status,
            seedKey = seedKey,
        )

    private fun membership(
        galaxyId: String,
        atomId: String,
    ) =
        MemoryGalaxyMembershipEntity(
            galaxyId = galaxyId,
            atomId = atomId,
            addedByActorId = "test",
            createdAt = 1L,
        )

    private companion object {
        const val LIBRARY = "test:p8-empty"
        const val NOW = 2_000_000_000_000L
    }
}
