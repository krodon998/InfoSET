package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SceneBuilderTest {
    @Test
    fun snapshotSeparatesLifecycleAndKeepsReviewOnlyAtomDrifting() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms =
                    listOf(
                        atom("seed-member", 1L),
                        atom("review-only", 2L),
                        atom("custom-member", 3L),
                        atom("deleted", 4L, MemoryAtomState.TOMBSTONED),
                    ),
                galaxies =
                    listOf(
                        galaxy("custom", null, "ACTIVE", 10L),
                        galaxy("review", null, "REVIEW", 3L),
                        galaxy("seed-current", "current_focus", "ACTIVE", 2L),
                        galaxy("seed-yin", "about_yin", "ACTIVE", 9L),
                        galaxy("archive", null, "ARCHIVED", 4L),
                        galaxy("merged", null, "MERGED", 5L),
                        galaxy("split", null, "SPLIT", 6L),
                    ),
                memberships =
                    listOf(
                        membership("seed-yin", "seed-member", "ANCHOR"),
                        membership("review", "review-only"),
                        membership("custom", "custom-member", "ANCHOR"),
                        membership("review", "deleted"),
                    ),
                events = emptyList(),
                proposals = emptyList(),
            )

        assertEquals(
            listOf("seed-yin", "seed-current", "custom"),
            snapshot.activeGalaxies.map { it.id },
        )
        assertEquals(listOf("review"), snapshot.reviewGalaxies.map { it.id })
        assertEquals(listOf("archive"), snapshot.archivedGalaxies.map { it.id })
        assertEquals(listOf("merged"), snapshot.mergedGalaxies.map { it.id })
        assertEquals(listOf("split"), snapshot.splitGalaxies.map { it.id })
        assertEquals(listOf("review-only"), snapshot.driftingAtoms.map { it.id })
        assertEquals("seed-yin", snapshot.anchorByAtom["seed-member"])
        assertFalse("deleted" in snapshot.searchTextByAtomId)
    }

    @Test
    fun overviewSceneIsDeterministicAndUsesSoAArrays() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms =
                    listOf(
                        atom("a", 1L, relations = listOf("b")),
                        atom("b", 2L, pinned = true, relations = listOf("a")),
                        atom("free", 3L),
                    ),
                galaxies =
                    listOf(
                        galaxy("g1", "about_yin", "ACTIVE", 1L, colorKey = "blue"),
                        galaxy("g2", "about_aire", "ACTIVE", 2L, colorKey = "silver"),
                    ),
                memberships =
                    listOf(
                        membership("g1", "a", "ANCHOR"),
                        membership("g1", "b"),
                        membership("g2", "b"),
                    ),
                events = emptyList(),
                proposals = emptyList(),
            )
        val viewport = UniverseViewport(1080f, 1920f)

        val first = SceneBuilder.build(snapshot, viewport, UniverseSceneMode.OVERVIEW)
        val second = SceneBuilder.build(snapshot, viewport, UniverseSceneMode.OVERVIEW)

        assertSceneArraysEqual(first, second)
        assertEquals(listOf("g1", "g2"), first.galaxyIds.toList())
        assertEquals(listOf("a", "b", "free"), first.starAtomIds.toList())
        assertEquals(1, first.relationFromStar.size)
        assertEquals(1, first.secondaryMembershipStar.size)
        assertTrue(
            first.starFlags[first.starAtomIds.indexOf("free")] and SceneStarFlags.DRIFTING != 0
        )
    }

    @Test
    fun focusedSceneRecentersGalaxyAndDoesNotDuplicateDriftingAtoms() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = listOf(atom("a", 1L), atom("free", 2L)),
                galaxies = listOf(galaxy("g", "about_yin", "ACTIVE", 1L)),
                memberships = listOf(membership("g", "a", "ANCHOR")),
                events = emptyList(),
                proposals = emptyList(),
            )

        val scene =
            SceneBuilder.build(
                snapshot = snapshot,
                viewport = UniverseViewport(720f, 1280f),
                mode = UniverseSceneMode.FOCUSED,
                focusedGalaxyId = "g",
            )

        assertEquals(listOf("a"), scene.starAtomIds.toList())
        assertEquals(0f, scene.galaxyWorldX.single(), 0f)
        assertEquals(0f, scene.galaxyWorldY.single(), 0f)
        assertEquals(0f, scene.galaxyWorldZ.single(), 0f)
        assertEquals(.96f, scene.galaxyExtent.single(), 0f)
    }

    @Test
    fun emptySnapshotBuildsEmptyScene() {
        val scene =
            SceneBuilder.build(
                UniverseSnapshotFixture.empty(),
                UniverseViewport(0f, 0f),
                UniverseSceneMode.OVERVIEW,
            )

        assertEquals(0, scene.galaxyIds.size)
        assertEquals(0, scene.starAtomIds.size)
        assertEquals(0, scene.dustWorldX.size)
    }

    private fun assertSceneArraysEqual(
        expected: Scene,
        actual: Scene,
    ) {
        assertEquals(expected.sourceVersion, actual.sourceVersion)
        assertEquals(expected.viewport, actual.viewport)
        assertEquals(expected.mode, actual.mode)
        assertEquals(expected.focusedGalaxyId, actual.focusedGalaxyId)
        assertArrayEquals(expected.galaxyIds, actual.galaxyIds)
        assertArrayEquals(expected.galaxyNames, actual.galaxyNames)
        assertArrayEquals(expected.galaxyWorldX, actual.galaxyWorldX, 0f)
        assertArrayEquals(expected.galaxyWorldY, actual.galaxyWorldY, 0f)
        assertArrayEquals(expected.galaxyWorldZ, actual.galaxyWorldZ, 0f)
        assertArrayEquals(expected.galaxyExtent, actual.galaxyExtent, 0f)
        assertArrayEquals(expected.galaxyColorBuckets, actual.galaxyColorBuckets)
        assertArrayEquals(expected.galaxyMemberCounts, actual.galaxyMemberCounts)
        assertArrayEquals(expected.galaxyLabelIndices, actual.galaxyLabelIndices)
        assertArrayEquals(expected.starAtomIds, actual.starAtomIds)
        assertArrayEquals(expected.starWorldX, actual.starWorldX, 0f)
        assertArrayEquals(expected.starWorldY, actual.starWorldY, 0f)
        assertArrayEquals(expected.starWorldZ, actual.starWorldZ, 0f)
        assertArrayEquals(expected.starBaseRadius, actual.starBaseRadius, 0f)
        assertArrayEquals(expected.starAlpha, actual.starAlpha, 0f)
        assertArrayEquals(expected.starColorBuckets, actual.starColorBuckets)
        assertArrayEquals(expected.starFlags, actual.starFlags)
        assertArrayEquals(expected.starGalaxyIndex, actual.starGalaxyIndex)
        assertArrayEquals(expected.relationFromStar, actual.relationFromStar)
        assertArrayEquals(expected.relationToStar, actual.relationToStar)
        assertArrayEquals(expected.secondaryMembershipStar, actual.secondaryMembershipStar)
        assertArrayEquals(expected.secondaryMembershipGalaxy, actual.secondaryMembershipGalaxy)
        assertArrayEquals(expected.dustWorldX, actual.dustWorldX, 0f)
        assertArrayEquals(expected.dustWorldY, actual.dustWorldY, 0f)
        assertArrayEquals(expected.dustWorldZ, actual.dustWorldZ, 0f)
        assertArrayEquals(expected.dustSizeBuckets, actual.dustSizeBuckets)
        assertArrayEquals(expected.dustGalaxyIndex, actual.dustGalaxyIndex)
    }

    private fun atom(
        id: String,
        time: Long,
        state: MemoryAtomState = MemoryAtomState.ACTIVE,
        pinned: Boolean = false,
        relations: List<String> = emptyList(),
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = "Memory " + id,
            topic = "Topic " + id,
            occurredAt = time,
            state = state,
            pinned = pinned,
            relations = relations,
            createdAt = time,
            updatedAt = time,
        )

    private fun galaxy(
        id: String,
        seedKey: String?,
        status: String,
        createdAt: Long,
        colorKey: String? = null,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = "Galaxy " + id,
            colorKey = colorKey,
            createdByActorId = "test",
            createdAt = createdAt,
            updatedAt = createdAt,
            seedKey = seedKey,
            status = status,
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

    private object UniverseSnapshotFixture {
        fun empty() =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = emptyList(),
                galaxies = emptyList(),
                memberships = emptyList(),
                events = emptyList(),
                proposals = emptyList(),
            )
    }

    private companion object {
        const val LIBRARY = "test:p7"
    }
}
