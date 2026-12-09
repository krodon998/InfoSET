package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.datastore.GraphEdgeStyle
import me.rerere.rikkahub.data.datastore.graphEdgeKey
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AffinityGraphTest {
    @Test
    fun relationCoRecallSourceAndEmbeddingUseP5Weights() {
        val a = atom("a", relations = listOf("b"))
        val b = atom("b", relations = listOf("a"))
        val graph = AffinityGraphBuilder.build(
            AffinityGraphInput(
                atoms = listOf(a, b),
                coRecall = listOf(RecallCoOccurrence("a", "b", 7)),
                sources = listOf(
                    SourceAffinityRef("a", SourceAffinityKind.MESSAGE, "m1"),
                    SourceAffinityRef("b", SourceAffinityKind.MESSAGE, "m1"),
                ),
                graphEdgeStyles = mapOf(graphEdgeKey("a", "b") to GraphEdgeStyle(weight = 0.5f)),
                embeddings = mapOf("a" to listOf(1.0, 0.0), "b" to listOf(1.0, 0.0)),
            )
        )
        val edge = graph.neighborsOf("a").single()
        assertEquals(0.6, edge.signals.relation, 1e-9)
        assertEquals(0.6, edge.signals.coRecall, 1e-9)
        assertEquals(0.5, edge.signals.source, 1e-9)
        assertEquals(0.5, edge.signals.embedding, 1e-9)
        assertEquals(2.2, edge.weight, 1e-9)
    }

    @Test
    fun ubiquitousPeopleNaturallyHaveZeroIdfWithoutNameBlacklist() {
        val atoms = listOf(
            atom("a", people = listOf("隐", "Aire", "稀有人物")),
            atom("b", people = listOf("隐", "Aire", "稀有人物")),
            atom("c", people = listOf("隐", "Aire")),
            atom("d", people = listOf("隐", "Aire")),
        )
        val graph = AffinityGraphBuilder.build(AffinityGraphInput(atoms = atoms))
        val rareEdge = graph.neighborsOf("a").first { it.atomId == "b" }
        assertTrue(rareEdge.signals.people > 0.0)
        assertTrue(graph.neighborsOf("c").none { it.atomId == "d" })
    }


    @Test
    fun inspectorCoRecallNeverContributesAffinity() {
        val graph =
            AffinityGraphBuilder.build(
                AffinityGraphInput(
                    atoms = listOf(atom("a"), atom("b")),
                    coRecall =
                        listOf(
                            RecallCoOccurrence(
                                atomA = "a",
                                atomB = "b",
                                count = 99,
                                destination = "RECALL_INSPECTOR",
                            )
                        ),
                )
            )
        assertTrue(graph.neighborsOf("a").isEmpty())
        assertTrue(graph.neighborsOf("b").isEmpty())
    }

    @Test
    fun timeProximityAddsNoAffinityAndSparseOrderIsDeterministic() {
        val sameDay = (0..14).map { index ->
            val id = "n%02d".format(index)
            atom(
                id = id,
                relations =
                    if (index == 0) {
                        (1..14).map { "n%02d".format(it) }
                    } else {
                        emptyList()
                    },
                occurredAt = 1_700_000_000_000L,
            )
        }
        val params = UniverseAnalyzerParams(maxNeighborsPerAtom = 12)
        val first = AffinityGraphBuilder.build(AffinityGraphInput(atoms = sameDay), params)
        val second = AffinityGraphBuilder.build(AffinityGraphInput(atoms = sameDay.reversed()), params)
        assertEquals(first, second)
        assertEquals(12, first.neighborsOf("n00").size)
        val ordered = first.neighborsOf("n00")
        assertEquals(ordered.sortedWith(compareByDescending<AffinityNeighbor> { it.weight }.thenBy { it.atomId }), ordered)

        val noSharedFacts = listOf(
            atom("x", occurredAt = 1_700_000_000_000L),
            atom("y", occurredAt = 1_700_000_000_000L),
        )
        assertTrue(
            AffinityGraphBuilder.build(AffinityGraphInput(atoms = noSharedFacts))
                .neighborsOf("x").isEmpty()
        )
    }

    private fun atom(
        id: String,
        relations: List<String> = emptyList(),
        people: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        occurredAt: Long? = null,
    ) = MemoryAtom(
        id = id,
        memoryId = "test:library",
        statement = "这是用于确定性星系分析器测试的记忆正文",
        occurredAt = occurredAt,
        people = people,
        tags = tags,
        relations = relations,
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_000_000L,
    )
}
