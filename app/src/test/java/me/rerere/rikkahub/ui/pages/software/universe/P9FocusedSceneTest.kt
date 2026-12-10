package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.datastore.GraphEdgeStyle
import me.rerere.rikkahub.data.datastore.graphEdgeKey
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class P9FocusedSceneTest {
    @Test
    fun coreLayoutAppearanceSystemsAndCompanionsAreWiredOnlyInFocusedP9() {
        val oldLow =
            atom(
                id = "old-low",
                time = 1L,
                importance = 0.0,
                stability = 0.0,
            )
        val newHigh =
            atom(
                id = "new-high",
                time = 100L,
                importance = 1.0,
                stability = 1.0,
                pinned = true,
                relations = listOf("partner"),
            )
        val partner =
            atom(
                id = "partner",
                time = 50L,
                relations = listOf("new-high"),
            )
        val dormant =
            atom(
                id = "dormant",
                time = 40L,
                importance = 0.8,
                state = MemoryAtomState.DORMANT,
                sourceKind = "MARKDOWN",
            )
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = listOf(oldLow, newHigh, partner, dormant),
                galaxies =
                listOf(
                    galaxy("g1", "about_yin", 1L, "blue"),
                    galaxy("g2", "about_aire", 2L, "gold"),
                ),
                memberships =
                listOf(
                    membership("g1", "old-low", "ANCHOR"),
                    membership("g1", "new-high"),
                    membership("g1", "partner"),
                    membership("g1", "dormant"),
                    membership("g2", "new-high"),
                ),
                events = emptyList(),
                proposals = emptyList(),
                sourceEdgeCounts = mapOf("new-high" to 8, "dormant" to 4),
                recallCount30d = mapOf("new-high" to 7),
            )
        val edgeStyles =
            mapOf(
                graphEdgeKey("new-high", "partner") to
                    GraphEdgeStyle(weight = 0.9f, pinned = true),
            )

        val scene =
            SceneBuilder.build(
                snapshot = snapshot,
                viewport = UniverseViewport(720f, 1280f),
                mode = UniverseSceneMode.FOCUSED,
                focusedGalaxyId = "g1",
                focusedInputs =
                    FocusedSceneInputs(
                        graphEdgeStyles = edgeStyles,
                        nowMillis = 200L * DAY,
                    ),
            )

        val oldIndex = scene.starAtomIds.indexOf("old-low")
        val newIndex = scene.starAtomIds.indexOf("new-high")
        val partnerIndex = scene.starAtomIds.indexOf("partner")
        val dormantIndex = scene.starAtomIds.indexOf("dormant")

        assertFalse(scene.starFlags[oldIndex] and SceneStarFlags.BULGE != 0)
        assertTrue(scene.starFlags[newIndex] and SceneStarFlags.BULGE != 0)
        assertTrue(scene.starFlags[newIndex] and SceneStarFlags.CORE != 0)
        assertTrue(scene.starFlags[newIndex] and SceneStarFlags.ACCRETION != 0)
        assertTrue(scene.starFlags[newIndex] and SceneStarFlags.BINARY != 0)
        assertTrue(scene.starFlags[partnerIndex] and SceneStarFlags.BINARY != 0)
        assertTrue(scene.starFlags[dormantIndex] and SceneStarFlags.WHITE_DWARF != 0)
        assertTrue(scene.starFlags[dormantIndex] and SceneStarFlags.MARKDOWN != 0)
        assertEquals(StarLifecycleCode.WHITE_DWARF, scene.starLifecycle[dormantIndex])
        assertEquals(1, scene.companionOwnerStar.count { it == newIndex })

        val relationIndex =
            scene.relationFromStar.indices.first {
                setOf(scene.relationFromStar[it], scene.relationToStar[it]) ==
                    setOf(newIndex, partnerIndex)
            }
        assertTrue(scene.relationFlags[relationIndex] and RelationSceneFlags.PINNED != 0)
        assertTrue(scene.relationFlags[relationIndex] and RelationSceneFlags.STELLAR_SYSTEM != 0)
    }

    @Test
    fun overviewRemainsOnP8LayoutEvenWhenP9FactsExist() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = listOf(atom("a", 1L, importance = 1.0, pinned = true)),
                galaxies = listOf(galaxy("g1", "about_yin", 1L, "blue")),
                memberships = listOf(membership("g1", "a", "ANCHOR")),
                events = emptyList(),
                proposals = emptyList(),
                sourceEdgeCounts = mapOf("a" to 9),
                recallCount30d = mapOf("a" to 9),
            )

        val scene =
            SceneBuilder.build(
                snapshot,
                UniverseViewport(720f, 1280f),
                UniverseSceneMode.OVERVIEW,
            )

        assertEquals(UniverseSceneMode.OVERVIEW, scene.mode)
        assertEquals(0f, scene.starCoreScore.single(), 0f)
    }

    private fun atom(
        id: String,
        time: Long,
        importance: Double? = null,
        stability: Double? = null,
        pinned: Boolean = false,
        relations: List<String> = emptyList(),
        state: MemoryAtomState = MemoryAtomState.ACTIVE,
        sourceKind: String? = null,
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = id,
            occurredAt = time,
            importance = importance,
            stability = stability,
            pinned = pinned,
            relations = relations,
            state = state,
            sourceKind = sourceKind,
            createdAt = time,
            updatedAt = time,
        )

    private fun galaxy(
        id: String,
        seedKey: String,
        createdAt: Long,
        colorKey: String,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = id,
            colorKey = colorKey,
            createdByActorId = "test",
            createdAt = createdAt,
            updatedAt = createdAt,
            seedKey = seedKey,
            status = "ACTIVE",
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
        const val LIBRARY = "test:p9-focused"
        const val DAY = 24L * 60L * 60L * 1000L
    }
}
