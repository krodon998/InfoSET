package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.datastore.GraphEdgeStyle
import me.rerere.rikkahub.data.datastore.graphEdgeKey
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln

class CoreScoreTest {
    @Test
    fun pinnedAndNullDefaultsUseRequiredWeights() {
        val plain = atom("plain", pinned = false, importance = null, stability = null)
        val pinned = atom("pinned", pinned = true, importance = null, stability = null)

        val scores = calculateGalaxyCoreScores(listOf(plain, pinned))

        assertEquals(0.111, scores.getValue("plain").score, 0.000001)
        assertEquals(0.411, scores.getValue("pinned").score, 0.000001)
        assertEquals(0.3, scores.getValue("plain").factors.importance, 0.0)
        assertEquals(0.3, scores.getValue("plain").factors.stability, 0.0)
    }

    @Test
    fun maxDegreeZeroProducesZeroCentrality() {
        val result = calculateGalaxyCoreScores(listOf(atom("a"), atom("b")))

        assertEquals(0.0, result.getValue("a").factors.centrality, 0.0)
        assertEquals(0.0, result.getValue("b").factors.centrality, 0.0)
    }

    @Test
    fun bidirectionalRelationMultipliesStyleWeightAndAddsPinnedEdgeBonus() {
        val a = atom("a", relations = listOf("b"))
        val b = atom("b", relations = listOf("a"))
        val style = GraphEdgeStyle(weight = 0.75f, pinned = true)

        val result =
            calculateGalaxyCoreScores(
                galaxyMembers = listOf(a, b),
                graphEdgeStyles = mapOf(graphEdgeKey("a", "b") to style),
            )

        // 1 base × 1.2 bidirectional × 0.75 style + 0.5 pinned edge.
        assertEquals(1.4, result.getValue("a").factors.weightedDegree, 0.000001)
        assertEquals(1.4, result.getValue("b").factors.weightedDegree, 0.000001)
        assertEquals(1.0, result.getValue("a").factors.centrality, 0.000001)
    }

    @Test
    fun unidirectionalRelationUsesGraphEdgeStyleWeight() {
        val a = atom("a", relations = listOf("b"))
        val b = atom("b")

        val result =
            calculateGalaxyCoreScores(
                galaxyMembers = listOf(a, b),
                graphEdgeStyles =
                mapOf(
                    graphEdgeKey("a", "b") to GraphEdgeStyle(weight = 0.25f),
                ),
            )

        assertEquals(0.25, result.getValue("a").factors.weightedDegree, 0.000001)
        assertEquals(0.25, result.getValue("b").factors.weightedDegree, 0.000001)
    }

    @Test
    fun evidenceUsesBatchSourceCountPlusIncomingRelations() {
        val target = atom("target")
        val incomingA = atom("incoming-a", relations = listOf("target"))
        val incomingB = atom("incoming-b", relations = listOf("target"))

        val result =
            calculateGalaxyCoreScores(
                galaxyMembers = listOf(target),
                allAtoms = listOf(target, incomingA, incomingB),
                sourceEdgeCounts = mapOf("target" to 1),
            ).getValue("target")

        val expected = (ln(4.0) / ln(2.0)) / 3.0
        assertEquals(expected, result.factors.evidence, 0.000001)
        assertEquals(1, result.factors.sourceEdgeCount)
        assertEquals(2, result.factors.incomingRelationCount)
    }

    @Test
    fun scoreAndInputsAreClampedToZeroOne() {
        val extreme =
            atom(
                "extreme",
                pinned = true,
                importance = 9.0,
                stability = -4.0,
            )

        val result =
            calculateGalaxyCoreScores(
                listOf(extreme),
                sourceEdgeCounts = mapOf("extreme" to 1_000_000),
            ).getValue("extreme")

        assertTrue(result.score in 0.0..1.0)
        assertEquals(1.0, result.factors.importance, 0.0)
        assertEquals(0.0, result.factors.stability, 0.0)
        assertEquals(1.0, result.factors.evidence, 0.0)
    }

    @Test
    fun explanationComesFromSameFactsAndNeverUsesAgeAsCoreReason() {
        val a =
            atom(
                "a",
                pinned = true,
                importance = 0.9,
                stability = 0.8,
                relations = listOf("b"),
            )
        val b = atom("b", relations = listOf("a"))

        val result =
            calculateGalaxyCoreScores(
                galaxyMembers = listOf(a, b),
                sourceEdgeCounts = mapOf("a" to 6),
            ).getValue("a")

        assertTrue("已置顶" in result.explanationFacts)
        assertTrue("重要性较高" in result.explanationFacts)
        assertTrue("稳定性较高" in result.explanationFacts)
        assertTrue("与本 Galaxy 1 条记忆相关" in result.explanationFacts)
        assertTrue("有 6 条来源证据" in result.explanationFacts)
        assertFalse(result.explanationFacts.any { "最早" in it || "更早" in it })
    }

    @Test
    fun resultIsDeterministicRegardlessOfMemberInputOrder() {
        val a = atom("a", relations = listOf("b"), importance = 0.7)
        val b = atom("b", relations = listOf("a"), stability = 0.8)
        val style = mapOf(graphEdgeKey("a", "b") to GraphEdgeStyle(weight = 0.9f, pinned = true))

        val first = calculateGalaxyCoreScores(listOf(a, b), graphEdgeStyles = style)
        val second = calculateGalaxyCoreScores(listOf(b, a), graphEdgeStyles = style)

        assertEquals(first, second)
    }

    private fun atom(
        id: String,
        pinned: Boolean = false,
        importance: Double? = null,
        stability: Double? = null,
        relations: List<String> = emptyList(),
    ) =
        MemoryAtom(
            id = id,
            memoryId = LIBRARY,
            statement = id,
            importance = importance,
            stability = stability,
            relations = relations,
            pinned = pinned,
            createdAt = 1L,
            updatedAt = 1L,
        )

    private companion object {
        const val LIBRARY = "test:p9-core"
    }
}
