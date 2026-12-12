package me.rerere.rikkahub.data.memory.universe.analyzer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterDetectorTest {
    @Test
    fun anchoredLabelsAndStickinessAreDeterministic() {
        val graph = AffinityGraph(
            atomIds = listOf("c", "a", "b"),
            neighbors = mapOf(
                "a" to listOf(neighbor("b", 1.0), neighbor("c", 0.1)),
                "b" to listOf(neighbor("a", 1.0)),
                "c" to listOf(neighbor("a", 0.1)),
            ),
        )
        val params = UniverseAnalyzerParams(labelStickiness = 0.15)
        val first = ClusterDetector.detect(graph, mapOf("a" to "galaxy:a", "b" to "galaxy:a"), params)
        val second = ClusterDetector.detect(graph, mapOf("a" to "galaxy:a", "b" to "galaxy:a"), params)

        assertEquals(first, second)
        assertEquals("galaxy:a", first.labels.getValue("a"))
        assertEquals("galaxy:a", first.labels.getValue("b"))
        assertEquals("c", first.labels.getValue("c"))
        assertEquals(first.clusters.sortedBy { it.label }, first.clusters)
        assertTrue(first.iterations in 1..20)
    }

    @Test
    fun lexicalLabelBreaksExactScoreTies() {
        val graph = AffinityGraph(
            atomIds = listOf("a", "b", "c"),
            neighbors = mapOf(
                "a" to listOf(neighbor("b", 1.0), neighbor("c", 1.0)),
                "b" to listOf(neighbor("a", 1.0)),
                "c" to listOf(neighbor("a", 1.0)),
            ),
        )
        val result = ClusterDetector.detect(
            graph,
            activeAnchorGalaxyByAtom = mapOf("b" to "galaxy:b", "c" to "galaxy:c"),
            params = UniverseAnalyzerParams(labelStickiness = 0.0, maxLabelPropagationRounds = 1),
        )
        assertEquals("galaxy:b", result.labels.getValue("a"))
    }

    private fun neighbor(atomId: String, weight: Double) =
        AffinityNeighbor(atomId, weight, AffinitySignals(relation = weight))
}
