package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.datastore.GraphEdgeStyle
import me.rerere.rikkahub.data.datastore.graphEdgeKey
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import java.util.PriorityQueue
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

// Keep the provider's List<Double> contract, without one boxed Double per dimension.
// Compute the norm once per atom; the pairwise loop only reads primitive components.
internal class AnalyzerVector(private val values: DoubleArray) : AbstractList<Double>(), RandomAccess {
    override val size: Int get() = values.size
    override fun get(index: Int): Double = values[index]
    private val norm = sqrt(values.sumOf { it * it })

    fun affinity(other: AnalyzerVector): Double {
        if (size != other.size || norm <= 0.0 || other.norm <= 0.0) return 0.0
        var dot = 0.0
        for (i in values.indices) dot += values[i] * other.values[i]
        val cosine = dot / (norm * other.norm)
        return 0.5 * max(0.0, cosine - 0.7) / 0.3
    }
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
        val coRecallCounts = mutableMapOf<String, MutableMap<String, Long>>()
        input.coRecall.forEach { occurrence ->
            if (occurrence.count <= 0L || occurrence.destination == "RECALL_INSPECTOR") return@forEach
            val key = pairKey(occurrence.atomA, occurrence.atomB)
            if (key.first !in byId || key.second !in byId || key.first == key.second) return@forEach
            val counts = coRecallCounts.getOrPut(key.first) { mutableMapOf() }
            counts[key.second] = (counts[key.second] ?: 0L) + occurrence.count
        }
        val sourceRefs = input.sources.asSequence()
            .filter { it.atomId in byId && it.sourceId.isNotBlank() }
            .groupBy({ it.atomId }, { it.kind to it.sourceId })
            .mapValues { (_, refs) -> refs.toSet() }
        val tags = atoms.map { it.tags.normalizedSet() }
        val people = atoms.map { it.people.normalizedSet() }
        val topics = atoms.map { it.topic.normalizedSet() }
        val vectors = atoms.map { atom ->
            if (!params.embeddingEnabled) null else input.embeddings[atom.id]?.let {
                it as? AnalyzerVector ?: AnalyzerVector(it.toDoubleArray())
            }
        }
        val tagIdf = idf(tags)
        val peopleIdf = idf(people)
        val topicIdf = idf(topics)

        // Each endpoint ranks independently. The heap root is the first edge to evict.
        // Do not materialize the dense graph for thousands of atoms sharing one source.
        val limit = params.maxNeighborsPerAtom
        val bestFirst = compareByDescending<AffinityNeighbor> { it.weight }.thenBy { it.atomId }
        val worstFirst = bestFirst.reversed()
        val heaps = List(atoms.size) { PriorityQueue(min(limit, 12), worstFirst) }
        for (i in atoms.indices) {
            val left = atoms[i]
            val recalls = coRecallCounts[left.id]
            val leftRefs = sourceRefs[left.id].orEmpty()
            for (j in i + 1 until atoms.size) {
                val right = atoms[j]
                val relation = relationAffinity(left, right, input.graphEdgeStyles)
                val recall = coRecallAffinity(recalls?.get(right.id) ?: 0L)
                val source = sourceAffinity(leftRefs, sourceRefs[right.id].orEmpty())
                val tag = sharedIdfAffinity(tags[i], tags[j], tagIdf, 0.4)
                val person = sharedIdfAffinity(people[i], people[j], peopleIdf, 0.4)
                val topic = sharedIdfAffinity(topics[i], topics[j], topicIdf, 0.3)
                val first = vectors[i]
                val second = vectors[j]
                val embedding = if (first == null || second == null) 0.0 else first.affinity(second)
                val weight = relation + recall + source + tag + person + topic + embedding
                if (weight <= 0.0) continue
                val keepLeft = heaps[i].accepts(limit, right.id, weight)
                val keepRight = heaps[j].accepts(limit, left.id, weight)
                if (!keepLeft && !keepRight) continue
                val signals = AffinitySignals(relation, recall, source, tag, person, topic, embedding)
                if (keepLeft) heaps[i].retain(limit, AffinityNeighbor(right.id, weight, signals))
                if (keepRight) heaps[j].retain(limit, AffinityNeighbor(left.id, weight, signals))
            }
        }
        val ids = atoms.map { it.id }
        return AffinityGraph(ids, ids.indices.associate { ids[it] to heaps[it].sortedWith(bestFirst) })
    }

    private fun PriorityQueue<AffinityNeighbor>.accepts(limit: Int, id: String, weight: Double): Boolean {
        if (size < limit) return true
        val worst = peek()
        val order = weight.compareTo(worst.weight)
        return order > 0 || (order == 0 && id < worst.atomId)
    }

    private fun PriorityQueue<AffinityNeighbor>.retain(limit: Int, edge: AffinityNeighbor) {
        if (size == limit) remove()
        add(edge)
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
        left: Set<Pair<SourceAffinityKind, String>>,
        right: Set<Pair<SourceAffinityKind, String>>,
    ): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        var score = 0.0
        for (ref in left) {
            if (ref !in right) continue
            if (ref.first == SourceAffinityKind.MESSAGE) return 0.5
            score = 0.3
        }
        return score
    }

    private fun sharedIdfAffinity(
        left: Set<String>,
        right: Set<String>,
        idf: Map<String, Double>,
        weight: Double,
    ): Double {
        if (left.isEmpty() || right.isEmpty()) return 0.0
        var score = 0.0
        for (value in left) if (value in right) score += weight * (idf[value] ?: 0.0)
        return score
    }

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

    private fun pairKey(left: String, right: String): Pair<String, String> =
        if (left <= right) left to right else right to left

    private fun Iterable<String>.normalizedSet(): Set<String> =
        asSequence().map { it.normalizedFeature() }.filter(String::isNotEmpty).toSet()

    private fun String?.normalizedSet(): Set<String> =
        this?.normalizedFeature()?.takeIf(String::isNotEmpty)?.let(::setOf).orEmpty()

    private fun String.normalizedFeature(): String = trim().lowercase()
}
