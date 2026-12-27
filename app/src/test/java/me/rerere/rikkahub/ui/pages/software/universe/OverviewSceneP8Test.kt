package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.buildUniverseSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverviewSceneP8Test {
    @Test
    fun reviewGalaxyStaysOutAndReviewOnlyAtomBecomesMarkedDriftingStar() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms =
                listOf(
                    atom("active", NOW - days(2)),
                    atom("review-only", NOW - days(3)),
                    atom("both", NOW - days(4)),
                ),
                galaxies =
                listOf(
                    galaxy("active-g", "ACTIVE", NOW - days(200)),
                    galaxy("review-g", "REVIEW", NOW - days(100)),
                ),
                memberships =
                listOf(
                    membership("active-g", "active", "ANCHOR"),
                    membership("review-g", "review-only"),
                    membership("active-g", "both", "ANCHOR"),
                    membership("review-g", "both"),
                ),
                events = emptyList(),
                proposals = emptyList(),
            )
        val scene =
            SceneBuilder.build(
                snapshot = snapshot,
                viewport = UniverseViewport(360f, 720f),
                mode = UniverseSceneMode.OVERVIEW,
                overviewInputs =
                OverviewSceneInputs(
                    galaxyPositions = mapOf("active-g" to GalaxyLayoutPoint(0f, 0f)),
                    nowMillis = NOW,
                ),
            )

        assertEquals(listOf("active-g"), scene.galaxyIds.toList())
        assertEquals(1, scene.reviewGalaxyCount)
        assertFalse("review-g" in scene.galaxyIds)

        val reviewIndex = scene.starAtomIds.indexOf("review-only")
        assertTrue(reviewIndex >= 0)
        assertTrue(scene.starFlags[reviewIndex] and SceneStarFlags.DRIFTING != 0)
        assertTrue(scene.starFlags[reviewIndex] and SceneStarFlags.REVIEW_ONLY != 0)

        val bothIndex = scene.starAtomIds.indexOf("both")
        assertTrue(bothIndex >= 0)
        assertTrue(scene.starGalaxyIndex[bothIndex] >= 0)
        assertEquals(0, scene.starFlags[bothIndex] and SceneStarFlags.DRIFTING)
        val hits = HitIndex()
        val frame = UniverseFrameProjector(scene, hits).project(
            scene, 360f, 720f, 48f, SKY_YAW, SKY_PITCH, .84f, 0f, 0f, 0f,
        )
        assertEquals(0, frame.starVisible[reviewIndex].toInt())
        assertEquals(-1, hits.hitStar(frame.starX[bothIndex], frame.starY[bothIndex]))
        assertEquals(0, hits.hitGalaxy(frame.galaxyX.single(), frame.galaxyY.single()))
    }

    @Test
    fun currentFocusDormancyRingAndBridgeUseP8SceneFacts() {
        val focusAtoms =
            listOf(
                atom(
                    id = "focus-recent",
                    time = NOW - days(20),
                    lastRecalledAt = NOW - days(1),
                    relations = listOf("dormant-0"),
                ),
                atom("shared-1", NOW - days(80)),
                atom("shared-2", NOW - days(90)),
                atom("shared-3", NOW - days(100)),
            )
        val dormantAtoms =
            (0 until 12).map { index ->
                atom(
                    id = "dormant-" + index,
                    time = NOW - days(150 + index.toLong()),
                    state = MemoryAtomState.DORMANT,
                    stability = .9,
                )
            }
        val atoms = focusAtoms + dormantAtoms
        val memberships =
            buildList {
                focusAtoms.forEachIndexed { index, atom ->
                    add(membership("focus", atom.id, if (index == 0) "ANCHOR" else "MEMBER"))
                }
                dormantAtoms.forEachIndexed { index, atom ->
                    add(membership("dormant", atom.id, if (index == 0) "ANCHOR" else "MEMBER"))
                }
                add(membership("dormant", "shared-1"))
                add(membership("dormant", "shared-2"))
                add(membership("dormant", "shared-3"))
            }
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = atoms,
                galaxies =
                listOf(
                    galaxy("focus", "ACTIVE", NOW - days(300), seedKey = "current_focus"),
                    galaxy("dormant", "ACTIVE", NOW - days(300)),
                ),
                memberships = memberships,
                events = emptyList(),
                proposals = emptyList(),
                lineage =
                listOf(
                    MemoryGalaxyLineageEntity(
                        memoryId = LIBRARY,
                        parentId = "old-topic",
                        childId = "dormant",
                        kind = "MERGE",
                        changeId = "merge-1",
                        createdAt = NOW - days(7),
                    ),
                ),
            )
        val bridges = Coupling.bridgeCandidates(snapshot)
        val scene =
            SceneBuilder.build(
                snapshot = snapshot,
                viewport = UniverseViewport(360f, 720f),
                mode = UniverseSceneMode.OVERVIEW,
                overviewInputs =
                OverviewSceneInputs(
                    galaxyPositions =
                    mapOf(
                        "focus" to GalaxyLayoutPoint(-.35f, 0f),
                        "dormant" to GalaxyLayoutPoint(.35f, 0f),
                    ),
                    currentFocusGalaxyId = "focus",
                    nowMillis = NOW,
                    bridges = bridges,
                ),
            )

        val focus = scene.galaxyIds.indexOf("focus")
        val dormant = scene.galaxyIds.indexOf("dormant")
        assertTrue(scene.galaxyFlags[focus] and GalaxySceneFlags.CURRENT_FOCUS != 0)
        assertTrue(scene.galaxyFlags[focus] and GalaxySceneFlags.NEAR_FIELD != 0)
        assertTrue(scene.galaxyDepthBias[focus] > 0f)

        assertTrue(scene.galaxyFlags[dormant] and GalaxySceneFlags.DORMANT != 0)
        assertTrue(scene.galaxyFlags[dormant] and GalaxySceneFlags.FAR_FIELD != 0)
        assertTrue(scene.galaxyDepthBias[dormant] < 0f)
        assertEquals(GalaxyMorphologyCode.RING, scene.galaxyMorphology[dormant])

        assertEquals(1, scene.bridgeFromGalaxy.size)
        assertEquals(3, scene.bridgeSharedAtomCount.single())
        assertTrue(scene.bridgeStrength.single() > Coupling.BRIDGE_THRESHOLD)
        assertTrue(scene.bridgeEvidenceStar.isNotEmpty())
    }

    @Test
    fun spinOffLayoutRequestKeepsParentLineage() {
        val snapshot =
            buildUniverseSnapshot(
                memoryId = LIBRARY,
                atoms = emptyList(),
                galaxies =
                listOf(
                    galaxy("parent", "ACTIVE", NOW - days(200)),
                    galaxy("child", "ACTIVE", NOW - days(1)),
                ),
                memberships = emptyList(),
                events = emptyList(),
                proposals = emptyList(),
                lineage =
                listOf(
                    MemoryGalaxyLineageEntity(
                        memoryId = LIBRARY,
                        parentId = "parent",
                        childId = "child",
                        kind = "SPIN_OFF",
                        changeId = "split-1",
                        createdAt = NOW - days(1),
                    ),
                ),
            )

        val child = galaxyLayoutRequests(snapshot).single { it.galaxyId == "child" }
        assertEquals(GalaxyPlacementKind.SPIN_OFF, child.kind)
        assertEquals("parent", child.parentGalaxyId)
    }

    private fun atom(
        id: String,
        time: Long,
        state: MemoryAtomState = MemoryAtomState.ACTIVE,
        lastRecalledAt: Long? = null,
        stability: Double? = null,
        relations: List<String> = emptyList(),
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = "Memory " + id,
            occurredAt = time,
            stability = stability,
            relations = relations,
            lastRecalledAt = lastRecalledAt,
            state = state,
            createdAt = time,
            updatedAt = time,
        )

    private fun galaxy(
        id: String,
        status: String,
        createdAt: Long,
        seedKey: String? = null,
    ) =
        MemoryGalaxyEntity(
            id = id,
            memoryId = LIBRARY,
            name = "Galaxy " + id,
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
            createdAt = NOW,
            role = role,
        )

    private companion object {
        const val LIBRARY = "test:p8-overview"
        const val DAY_MS = 86_400_000L
        const val NOW = 2_000_000_000_000L

        fun days(value: Long) = value * DAY_MS
    }
}
