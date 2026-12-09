package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UniverseSemanticsTest {
    @Test
    fun overviewPrioritizesSelectedThenCurrentFocusAndCapsAtFifty() {
        val galaxies =
            (0 until 52).map { index ->
                galaxy(
                    id = "g-" + index.toString().padStart(2, '0'),
                    seedKey = if (index == 1) "current_focus" else null,
                )
            }
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = emptyList(),
                galaxies = galaxies,
                memberships = emptyList(),
                events = emptyList(),
                proposals = emptyList(),
            )
        val positions =
            galaxies.associate { galaxy ->
                galaxy.id to GalaxyLayoutPoint(0f, 0f)
            }
        val scene =
            SceneBuilder.build(
                snapshot = snapshot,
                viewport = UniverseViewport(360f, 720f),
                mode = UniverseSceneMode.OVERVIEW,
                overviewInputs =
                    OverviewSceneInputs(
                        galaxyPositions = positions,
                        currentFocusGalaxyId = "g-01",
                        nowMillis = NOW,
                    ),
            )

        val items =
            UniverseSemantics.items(
                snapshot = snapshot,
                scene = scene,
                focusedGalaxyId = null,
                selectedGalaxyId = "g-17",
            )

        assertEquals(UniverseSemantics.MAX_ITEMS, items.size)
        assertEquals("g-17", items.first().id)
        assertEquals("g-01", items[1].id)
        assertTrue(items.all { it.kind == UniverseSemanticKind.GALAXY })
    }

    @Test
    fun focusedListProvidesOnlyReachableAtomsAndPinnedFirst() {
        val atoms =
            listOf(
                atom("plain", pinned = false, importance = .8),
                atom("pinned", pinned = true, importance = .2),
                atom("other", pinned = false, importance = .9),
            )
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = atoms,
                galaxies = listOf(galaxy("focus"), galaxy("other-g")),
                memberships =
                    listOf(
                        membership("focus", "plain", "ANCHOR"),
                        membership("focus", "pinned"),
                        membership("other-g", "other", "ANCHOR"),
                    ),
                events = emptyList(),
                proposals = emptyList(),
            )
        val scene =
            SceneBuilder.build(
                snapshot = snapshot,
                viewport = UniverseViewport(360f, 720f),
                mode = UniverseSceneMode.FOCUSED,
                focusedGalaxyId = "focus",
            )

        val items =
            UniverseSemantics.items(
                snapshot = snapshot,
                scene = scene,
                focusedGalaxyId = "focus",
            )

        assertEquals(listOf("pinned", "plain"), items.map { it.id })
        assertTrue(items.all { it.kind == UniverseSemanticKind.ATOM })
    }

    private fun atom(
        id: String,
        pinned: Boolean,
        importance: Double,
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = "Memory " + id,
            importance = importance,
            pinned = pinned,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private fun galaxy(
        id: String,
        seedKey: String? = null,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = "Galaxy " + id,
            createdByActorId = "test",
            createdAt = 1L,
            updatedAt = 1L,
            status = "ACTIVE",
            seedKey = seedKey,
        )

    private fun membership(
        galaxyId: String,
        atomId: String,
        role: String = "MEMBER",
    ) =
        MemoryGalaxyMembershipEntity(
            galaxyId = galaxyId,
            atomId = atomId,
            addedByActorId = "test",
            createdAt = 1L,
            role = role,
        )

    private companion object {
        const val LIBRARY = "test:p8-semantics"
        const val NOW = 2_000_000_000_000L
    }
}
