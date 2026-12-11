package me.rerere.rikkahub.ui.pages.software.universe

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.encodeToString
import me.rerere.rikkahub.data.memory.universe.analyzer.AnalyzerNebula
import me.rerere.rikkahub.data.memory.universe.analyzer.ClusterMetrics
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalBasis
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseMembership
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseProposal
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NebulaLayerTest {
    @Test
    fun analyzerAndPendingBirthMergeByFingerprintAndKeepProposalEntry() {
        val analyzer =
            nebula(
                fingerprint = "fp",
                members = listOf("a", "b", "c"),
                cohesion = .74,
                days = 3,
                sources = 2,
                runs = 2,
            )
        val proposal =
            proposal(
                id = "proposal-birth",
                fingerprint = "fp",
                members = listOf("b", "c", "d"),
                cohesion = .88,
                days = 5,
                sources = 4,
                runs = 6,
            )
        val snapshot =
            UniverseSnapshot.empty("m").copy(
                activeMembershipsByAtom =
                    mapOf(
                        "a" to listOf(membership("a", "g1")),
                        "b" to listOf(membership("b", "g1")),
                        "d" to listOf(membership("d", "g2")),
                    )
            )

        val result = NebulaReadModel.build(listOf(analyzer), listOf(proposal), snapshot)

        assertEquals(1, result.size)
        assertEquals(listOf("a", "b", "c", "d"), result.single().memberIds)
        assertEquals(.88, result.single().cohesion, .0001)
        assertEquals(5, result.single().days)
        assertEquals(4, result.single().sources)
        assertEquals(6, result.single().persistence)
        assertEquals("proposal-birth", result.single().proposalId)
        assertEquals(listOf("g1", "g2"), result.single().anchorGalaxyIds)
        assertFalse(result.single().drifting)
    }

    @Test
    fun maxFourAndCohesionSortWithStableFingerprintTieBreak() {
        val analyzer =
            listOf(
                nebula("z", listOf("z1", "z2", "z3"), .80),
                nebula("a", listOf("a1", "a2", "a3"), .80),
                nebula("b", listOf("b1", "b2", "b3"), .91),
                nebula("c", listOf("c1", "c2", "c3"), .70),
                nebula("d", listOf("d1", "d2", "d3"), .60),
                nebula("e", listOf("e1", "e2", "e3"), .50),
            )

        val result = NebulaReadModel.build(analyzer, emptyList(), UniverseSnapshot.empty("m"))

        assertEquals(4, result.size)
        assertEquals(listOf("b", "a", "z", "c"), result.map { it.fingerprint })
    }

    @Test
    fun nonBirthPendingProposalNeverCreatesNebula() {
        val proposal =
            proposal("p", "fp", listOf("a", "b", "c"), .9)
                .copy(kind = "MERGE")

        assertTrue(
            NebulaReadModel.build(emptyList(), listOf(proposal), UniverseSnapshot.empty("m")).isEmpty()
        )
    }

    @Test
    fun driftingUsesColdColorAndAnchoredMembersMixGalaxyColors() {
        val palette =
            UniverseRenderPalette(
                base = Color.Black,
                ink = Color.White,
                ink2 = Color.Gray,
                lineFaint = Color.Gray,
                accent = Color.Cyan,
                steel = Color(0xFFD0D0D0),
                gold = Color.Yellow,
            )
        val scene = scene()
        val drifting =
            NebulaVisual(
                fingerprint = "drift",
                memberIds = listOf("drift"),
                cohesion = .6,
                days = 2,
                sources = 2,
                persistence = 2,
                proposalId = null,
                anchorGalaxyIds = emptyList(),
            )
        val mixed =
            NebulaVisual(
                fingerprint = "mix",
                memberIds = listOf("a", "b"),
                cohesion = .7,
                days = 2,
                sources = 2,
                persistence = 2,
                proposalId = null,
                anchorGalaxyIds = listOf("g0", "g1"),
            )

        val cold = NebulaColorResolver.resolve(drifting, scene, palette)
        val mixedColor = NebulaColorResolver.resolve(mixed, scene, palette)

        assertEquals(NebulaColorResolver.driftingColor, cold)
        assertNotEquals(cold, mixedColor)
        assertTrue(mixedColor.red > 0f)
        assertTrue(mixedColor.blue > 0f)
    }

    private fun nebula(
        fingerprint: String,
        members: List<String>,
        cohesion: Double,
        days: Int = 2,
        sources: Int = 2,
        runs: Int = 2,
    ) =
        AnalyzerNebula(
            clusterLabel = fingerprint,
            memberIds = members,
            fingerprint = fingerprint,
            runsObserved = runs,
            firstSeenAt = 1L,
            lastSeenAt = 2L,
            metrics =
                ClusterMetrics(
                    substantiveSize = members.size,
                    cohesion = cohesion,
                    distinctDays = days,
                    distinctSources = sources,
                    spanDays = days,
                    maxOverlap = 0.1,
                    maxOverlapGalaxyId = null,
                ),
            reason = "forming",
        )

    private fun proposal(
        id: String,
        fingerprint: String,
        members: List<String>,
        cohesion: Double,
        days: Int = 2,
        sources: Int = 2,
        runs: Int = 2,
    ): UniverseProposal {
        val basis =
            UniverseProposalBasis(
                memberIds = members,
                cohesion = cohesion,
                distinctDays = days,
                distinctSources = sources,
                runsObserved = runs,
            )
        return UniverseProposal(
            id = id,
            fingerprint = fingerprint,
            kind = "BIRTH",
            status = "PENDING",
            payloadJson = "{}",
            basisJson = JsonInstant.encodeToString(basis),
            score = cohesion,
            updatedAt = 2L,
        )
    }

    private fun membership(atom: String, galaxy: String) =
        UniverseMembership(
            galaxyId = galaxy,
            atomId = atom,
            role = "MEMBER",
            origin = "AUTO",
            locked = false,
            confidence = .8,
        )

    private fun scene() =
        Scene(
            sourceVersion = 1L,
            viewport = UniverseViewport(400f, 800f),
            mode = UniverseSceneMode.FOCUSED,
            focusedGalaxyId = "g0",
            galaxyIds = arrayOf("g0", "g1"),
            galaxyNames = arrayOf("G0", "G1"),
            galaxyWorldX = floatArrayOf(0f, 1f),
            galaxyWorldY = floatArrayOf(0f, 1f),
            galaxyWorldZ = floatArrayOf(0f, 0f),
            galaxyExtent = floatArrayOf(1f, 1f),
            galaxyColorBuckets = byteArrayOf(0, 3),
            galaxyMemberCounts = intArrayOf(1, 1),
            galaxyLabelIndices = intArrayOf(0, 1),
            starAtomIds = arrayOf("a", "b", "drift"),
            starWorldX = floatArrayOf(0f, 1f, 2f),
            starWorldY = floatArrayOf(0f, 1f, 2f),
            starWorldZ = floatArrayOf(0f, 0f, 0f),
            starBaseRadius = floatArrayOf(3f, 3f, 3f),
            starAlpha = floatArrayOf(1f, 1f, 1f),
            starColorBuckets = byteArrayOf(0, 0, 0),
            starFlags = intArrayOf(0, 0, 0),
            starGalaxyIndex = intArrayOf(0, 1, -1),
            relationFromStar = intArrayOf(),
            relationToStar = intArrayOf(),
            secondaryMembershipStar = intArrayOf(),
            secondaryMembershipGalaxy = intArrayOf(),
            dustWorldX = floatArrayOf(),
            dustWorldY = floatArrayOf(),
            dustWorldZ = floatArrayOf(),
            dustSizeBuckets = byteArrayOf(),
            dustGalaxyIndex = intArrayOf(),
        )
}
