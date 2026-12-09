package me.rerere.rikkahub.ui.pages.software.universe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CouplingTest {
    @Test
    fun noRelationsAndNoSharedAtomsIsZero() {
        assertEquals(
            0.0,
            Coupling.strength(
                sharedAtomCount = 0,
                crossRelationCount = 0,
                galaxyASize = 20,
                galaxyBSize = 20,
            ),
            0.0,
        )
    }

    @Test
    fun sharedAtomsAndCrossRelationsAreNormalizedByGalaxySizes() {
        val sharedOnly =
            Coupling.strength(
                sharedAtomCount = 2,
                crossRelationCount = 0,
                galaxyASize = 10,
                galaxyBSize = 10,
            )
        val relationOnly =
            Coupling.strength(
                sharedAtomCount = 0,
                crossRelationCount = 2,
                galaxyASize = 10,
                galaxyBSize = 10,
            )
        val largerGalaxies =
            Coupling.strength(
                sharedAtomCount = 2,
                crossRelationCount = 0,
                galaxyASize = 40,
                galaxyBSize = 40,
            )

        assertEquals(0.2, sharedOnly, 1e-9)
        assertEquals(0.2, relationOnly, 1e-9)
        assertTrue(largerGalaxies < sharedOnly)
    }

    @Test
    fun thresholdIsStrictAndCandidatesKeepRealEvidence() {
        val exactlyThreshold =
            Coupling.bridgeCandidates(
                evidence =
                    listOf(
                        CouplingEvidence(
                            galaxyA = "a",
                            galaxyB = "b",
                            sharedAtomIds = setOf("s1", "s2", "s3"),
                        ),
                    ),
                galaxySizes = mapOf("a" to 20, "b" to 20),
            )
        assertTrue(exactlyThreshold.isEmpty())

        val candidates =
            Coupling.bridgeCandidates(
                evidence =
                    listOf(
                        CouplingEvidence(
                            galaxyA = "a",
                            galaxyB = "b",
                            sharedAtomIds = setOf("shared"),
                            crossRelations =
                                listOf(
                                    CrossGalaxyRelationEvidence("a1", "b1"),
                                    CrossGalaxyRelationEvidence("a2", "b2"),
                                    CrossGalaxyRelationEvidence("a2", "b2"),
                                ),
                        ),
                    ),
                galaxySizes = mapOf("a" to 10, "b" to 10),
            )

        assertEquals(1, candidates.size)
        assertEquals(listOf("shared"), candidates.single().sharedAtomIds)
        assertEquals(listOf("a1", "a2", "b1", "b2"), candidates.single().relationEndpointAtomIds)
        assertEquals(2, candidates.single().crossRelationCount)
        assertEquals(0.3, candidates.single().strength, 1e-9)
    }

    @Test
    fun topEightUsesStableTieBreak() {
        val evidence =
            (0 until 10).map { index ->
                CouplingEvidence(
                    galaxyA = "root",
                    galaxyB = "g" + index.toString().padStart(2, '0'),
                    sharedAtomIds = setOf("shared-" + index),
                    crossRelations = listOf(CrossGalaxyRelationEvidence("r", "x-" + index)),
                )
            }

        val candidates =
            Coupling.bridgeCandidates(
                evidence = evidence.reversed(),
                galaxySizes =
                    buildMap {
                        put("root", 10)
                        repeat(10) { index ->
                            put("g" + index.toString().padStart(2, '0'), 10)
                        }
                    },
            )

        assertEquals(8, candidates.size)
        assertEquals(
            (0 until 8).map { "g" + it.toString().padStart(2, '0') },
            candidates.map { if (it.galaxyA == "root") it.galaxyB else it.galaxyA },
        )
    }
}
