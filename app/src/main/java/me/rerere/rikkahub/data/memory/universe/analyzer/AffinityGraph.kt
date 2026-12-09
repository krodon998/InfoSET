package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.datastore.GraphEdgeStyle
import me.rerere.rikkahub.data.datastore.graphEdgeKey
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class ActiveGalaxyMembership(
    val atomId: String,
    val galaxyId: String,
    val role: String = "MEMBER",
)

data class RecallCoOccurrence(
    val atomA: String,
    val atomB: String,
    val count: Long,
    val destination: String? = null,
)

enum class SourceAffinityKind {
    MESSAGE,
    CONVERSATION,
    MARKDOWN,
}

data class SourceAffinityRef(
    val atomId: String,
    val kind: SourceAffinityKind,
    val sourceId: String,
)

data class AffinityGraphInput(
    val atoms: List<MemoryAtom>,
    val activeMemberships: List<ActiveGalaxyMembership> = emptyList(),
    val coRecall: List<RecallCoOccurrence> = emptyList(),
    val sources: List<SourceAffinityRef> = emptyList(),
    val graphEdgeStyles: Map<String, GraphEdgeStyle> = emptyMap(),
    val embeddings: Map<String, List<Double>> = emptyMap(),
)

data class AffinitySignals(
    val relation: Double = 0.0,
    val coRecall: Double = 0.0,
    val source: Double = 0.0,
    val tags: Double = 0.0,
    val people: Double = 0.0,
    val topic: Double = 0.0,
    val embedding: Double = 0.0,
) {
    val total: Double
        get() = relation + coRecall + source + tags + people + topic + embedding
}

data class AffinityNeighbor(
    val atomId: String,
    val weight: Double,
    val signals: AffinitySignals,
)

data class AffinityGraph(
    val atomIds: List<String>,
    val neighbors: Map<String, List<AffinityNeighbor>>,
) {
    fun neighborsOf(atomId: String): List<AffinityNeighbor> = neighbors[atomId].orEmpty()
}

object AffinityGraphBuilder {
    fun build(
        input: AffinityGraphInput,
        params: UniverseAnalyzerParams = UniverseAnalyzerParams(),
    ): AffinityGraph {
        val atoms = input.atoms
            .asSequence()
            .filter { it.state != MemoryAtomState.TOMBSTONED }
            .distinctBy { it.id }
            .sortedBy { it.id }
            .toList()
        val byId = atoms.associateBy { it.id }
        val coRecallCounts = linkedMapOf<Pair<String, String>, Long>()
        input.coRecall.forEach { occurrence ->
            if (occurrence.count <= 0L || occurrence.destination == "RECALL_INSPECTOR") return@forEach
            val key = pairKey(occurrence.atomA, occurrence.atomB)
            if (key.first !in byId || key.second !in byId || key.first == key.second) return@forEach
            coRecallCounts[key] = (coRecallCounts[key] ?: 0L) + occurrence.count
        }
        val sourceRefs = input.sources
            .filter { it.atomId in byId && it.sourceId.isNotBlank() }
            .groupBy { it.atomId }
        val tagIdf = idf(atoms.map { atom -> atom.tags.normalizedSet() })
        val peopleIdf = idf(atoms.map { atom -> atom.people.normalizedSet() })
        val topicIdf = idf(atoms.map { atom -> atom.topic.normalizedSet() })

        val full = mutableMapOf<String, MutableList<AffinityNeighbor>>()
        for (leftIndex in atoms.indices) {
            val left = atoms[leftIndex]
            for (rightIndex in leftIndex + 1 until atoms.size) {
                val right = atoms[rightIndex]
                val signals = AffinitySignals(
                    relation = relationAffinity(left, right, input.graphEdgeStyles),
                    coRecall = coRecallAffinity(coRecallCounts[pairKey(left.id, right.id)] ?: 0L),
                    source = sourceAffinity(sourceRefs[left.id].orEmpty(), sourceRefs[right.id].orEmpty()),
                    tags = sharedIdfAffinity(left.tags.normalizedSet(), right.tags.normalizedSet(), tagIdf, 0.4),
                    people =
                        sharedIdfAffinity(
                            left.people.normalizedSet(),
                            right.people.normalizedSet(),
                            peopleIdf,
                            0.4,
                        ),
                    topic =
                        sharedIdfAffinity(
                            left.topic.normalizedSet(),
                            right.topic.normalizedSet(),
                            topicIdf,
                            0.3,
                        ),
                    embedding =
                        if (params.embeddingEnabled) {
                            embeddingAffinity(input.embeddings[left.id], input.embeddings[right.id])
                        } else {
                            0.0
                        },
                )
                if (signals.total <= 0.0) continue
                full.getOrPut(left.id, ::mutableListOf).add(AffinityNeighbor(right.id, signals.total, signals))
                full.getOrPut(right.id, ::mutableListOf).add(AffinityNeighbor(left.id, signals.total, signals))
            }
        }

        val sparse = atoms.associate { atom ->
            atom.id to full[atom.id].orEmpty()
                .sortedWith(compareByDescending<AffinityNeighbor> { it.weight }.thenBy { it.atomId })
                .take(params.maxNeighborsPerAtom)
        }
        return AffinityGraph(atoms.map { it.id }, sparse)
    }

    private fun relationAffinity(
        left: MemoryAtom,
        right: MemoryAtom,
        styles: Map<String, GraphEdgeStyle>,
    ): Double {
        val forward = right.id in left.relations
        val backward = left.id in right.relations
        if (!forward && !backward) return 0.0
        val base = if (forward && backward) 1.2 else 1.0
        val styleMultiplier = styles[graphEdgeKey(left.id, right.id)]?.weight?.toDouble() ?: 1.0
        return base * styleMultiplier
    }

    private fun coRecallAffinity(count: Long): Double {
        if (count <= 0L) return 0.0
        val scaled = ln(1.0 + count.toDouble()) / ln(2.0) / 3.0
        return 0.6 * min(1.0, scaled)
    }

    private fun sourceAffinity(
        left: List<SourceAffinityRef>,
        right: List<SourceAffinityRef>,
    ): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        val rightKeys = right.mapTo(hashSetOf()) { it.kind to it.sourceId }
        return left.asSequence()
            .filter { (it.kind to it.sourceId) in rightKeys }
            .map {
                when (it.kind) {
                    SourceAffinityKind.MESSAGE -> 0.5
                    SourceAffinityKind.CONVERSATION -> 0.3
                    SourceAffinityKind.MARKDOWN -> 0.3
                }
            }
            .maxOrNull() ?: 0.0
    }

    private fun sharedIdfAffinity(
        left: Set<String>,
        right: Set<String>,
        idf: Map<String, Double>,
        weight: Double,
    ): Double = left.intersect(right).sumOf { value -> weight * (idf[value] ?: 0.0) }

    private fun idf(documents: List<Set<String>>): Map<String, Double> {
        val total = documents.size
        if (total <= 1) return emptyMap()
        val denominator = ln(total.toDouble() + 1.0)
        val frequency = mutableMapOf<String, Int>()
        documents.forEach { values -> values.forEach { frequency[it] = (frequency[it] ?: 0) + 1 } }
        return frequency.mapValues { (_, count) ->
            (ln((total.toDouble() + 1.0) / (count.toDouble() + 1.0)) / denominator).coerceAtLeast(0.0)
        }
    }

    private fun embeddingAffinity(left: List<Double>?, right: List<Double>?): Double {
        if (left == null || right == null || left.isEmpty() || left.size != right.size) return 0.0
        var dot = 0.0
        var leftNorm = 0.0
        var rightNorm = 0.0
        left.indices.forEach { index ->
            dot += left[index] * right[index]
            leftNorm += left[index] * left[index]
            rightNorm += right[index] * right[index]
        }
        if (leftNorm <= 0.0 || rightNorm <= 0.0) return 0.0
        val cosine = dot / (sqrt(leftNorm) * sqrt(rightNorm))
        return 0.5 * max(0.0, cosine - 0.7) / 0.3
    }

    private fun pairKey(left: String, right: String): Pair<String, String> =
        if (left <= right) left to right else right to left

    private fun Iterable<String>.normalizedSet(): Set<String> =
        asSequence().map(String::normalizedFeature).filter(String::isNotEmpty).toSet()

    private fun String?.normalizedSet(): Set<String> =
        this?.normalizedFeature()?.takeIf(String::isNotEmpty)?.let(::setOf).orEmpty()

    private fun String.normalizedFeature(): String = trim().lowercase()
}
