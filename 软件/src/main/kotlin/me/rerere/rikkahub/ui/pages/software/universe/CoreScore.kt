package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.data.datastore.GraphEdgeStyle
import me.rerere.rikkahub.data.datastore.graphEdgeKey
import me.rerere.rikkahub.data.model.MemoryAtom
import kotlin.math.ln
import kotlin.math.min

internal object CoreScoreWeights {
    const val PINNED = 0.30
    const val IMPORTANCE = 0.22
    const val STABILITY = 0.15
    const val CENTRALITY = 0.23
    const val EVIDENCE = 0.10

    const val DEFAULT_IMPORTANCE = 0.30
    const val DEFAULT_STABILITY = 0.30

    /**
     * MemoryStarMap treats an uncustomized relation as the default GraphEdgeStyle weight (0.5).
     * Keeping the same neutral visual weight here makes customized edge weights continuous with
     * the existing graph controls.
     */
    const val DEFAULT_GRAPH_EDGE_WEIGHT = 0.50
}

internal data class CoreScoreFactors(
    val pinned: Double,
    val importance: Double,
    val stability: Double,
    val centrality: Double,
    val evidence: Double,
    val weightedDegree: Double,
    val maxWeightedDegreeInGalaxy: Double,
    val relationNeighborCount: Int,
    val sourceEdgeCount: Int,
    val incomingRelationCount: Int,
)

internal data class CoreScoreResult(
    val score: Double,
    val factors: CoreScoreFactors,
    val explanationFacts: List<String>,
)

/**
 * Computes P9 coreScore for every member in one pass over the Galaxy relation graph.
 *
 * [allAtoms] can be wider than [galaxyMembers] so evidence can count incoming relations from the
 * whole visible memory library while centrality remains strictly Galaxy-local.
 */
internal fun calculateGalaxyCoreScores(
    galaxyMembers: List<MemoryAtom>,
    allAtoms: List<MemoryAtom> = galaxyMembers,
    sourceEdgeCounts: Map<String, Int> = emptyMap(),
    graphEdgeStyles: Map<String, GraphEdgeStyle> = emptyMap(),
): Map<String, CoreScoreResult> {
    val members =
        galaxyMembers
            .distinctBy(MemoryAtom::id)
            .sortedBy(MemoryAtom::id)
    if (members.isEmpty()) return emptyMap()

    val memberIds = members.mapTo(linkedSetOf(), MemoryAtom::id)
    val relationsById =
        members.associate { atom ->
            atom.id to
                atom.relations
                    .asSequence()
                    .filter { it != atom.id && it in memberIds }
                    .toSet()
        }

    val weightedDegree = members.associate { it.id to 0.0 }.toMutableMap()
    val relationNeighbors = members.associate { it.id to linkedSetOf<String>() }.toMutableMap()

    for (leftIndex in 0 until members.lastIndex) {
        val left = members[leftIndex]
        for (rightIndex in leftIndex + 1 until members.size) {
            val right = members[rightIndex]
            val leftToRight = right.id in relationsById.getValue(left.id)
            val rightToLeft = left.id in relationsById.getValue(right.id)
            if (!leftToRight && !rightToLeft) continue

            val style = graphEdgeStyles[graphEdgeKey(left.id, right.id)]
            val edgeWeight =
                (style?.weight?.toDouble() ?: CoreScoreWeights.DEFAULT_GRAPH_EDGE_WEIGHT)
                    .coerceIn(0.0, 1.0)
            val directionMultiplier = if (leftToRight && rightToLeft) 1.2 else 1.0
            val pinnedBonus = if (style?.pinned == true) 0.5 else 0.0
            val contribution = directionMultiplier * edgeWeight + pinnedBonus

            weightedDegree[left.id] = weightedDegree.getValue(left.id) + contribution
            weightedDegree[right.id] = weightedDegree.getValue(right.id) + contribution
            relationNeighbors.getValue(left.id) += right.id
            relationNeighbors.getValue(right.id) += left.id
        }
    }

    val maxWeightedDegree = weightedDegree.values.maxOrNull() ?: 0.0
    val incomingCounts =
        members.associate { target ->
            target.id to
                allAtoms
                    .asSequence()
                    .filter { it.id != target.id && target.id in it.relations }
                    .map(MemoryAtom::id)
                    .distinct()
                    .count()
        }

    return buildMap {
        members.forEach { atom ->
            val pinned = if (atom.pinned) 1.0 else 0.0
            val importance =
                (atom.importance ?: CoreScoreWeights.DEFAULT_IMPORTANCE).coerceIn(0.0, 1.0)
            val stability =
                (atom.stability ?: CoreScoreWeights.DEFAULT_STABILITY).coerceIn(0.0, 1.0)
            val degree = weightedDegree.getValue(atom.id)
            val centrality =
                if (maxWeightedDegree <= 0.0) {
                    0.0
                } else {
                    log2(1.0 + degree) / log2(1.0 + maxWeightedDegree)
                }.coerceIn(0.0, 1.0)
            val sourceEdges = (sourceEdgeCounts[atom.id] ?: 0).coerceAtLeast(0)
            val incoming = incomingCounts.getValue(atom.id).coerceAtLeast(0)
            val evidence =
                min(
                    1.0,
                    log2(1.0 + sourceEdges.toDouble() + incoming.toDouble()) / 3.0,
                ).coerceIn(0.0, 1.0)

            val score =
                (
                    CoreScoreWeights.PINNED * pinned +
                        CoreScoreWeights.IMPORTANCE * importance +
                        CoreScoreWeights.STABILITY * stability +
                        CoreScoreWeights.CENTRALITY * centrality +
                        CoreScoreWeights.EVIDENCE * evidence
                ).coerceIn(0.0, 1.0)

            val neighbors = relationNeighbors.getValue(atom.id).size
            val explanation =
                buildList {
                    if (atom.pinned) add("已置顶")
                    if (importance >= 0.60) add("重要性较高")
                    if (stability >= 0.60) add("稳定性较高")
                    if (neighbors > 0) add("与本 Galaxy ${neighbors} 条记忆相关")
                    if (sourceEdges > 0) add("有 ${sourceEdges} 条来源证据")
                    if (incoming > 0) add("有 ${incoming} 条入向关联")
                }

            put(
                atom.id,
                CoreScoreResult(
                    score = score,
                    factors =
                    CoreScoreFactors(
                        pinned = pinned,
                        importance = importance,
                        stability = stability,
                        centrality = centrality,
                        evidence = evidence,
                        weightedDegree = degree,
                        maxWeightedDegreeInGalaxy = maxWeightedDegree,
                        relationNeighborCount = neighbors,
                        sourceEdgeCount = sourceEdges,
                        incomingRelationCount = incoming,
                    ),
                    explanationFacts = explanation,
                ),
            )
        }
    }
}

private fun log2(value: Double): Double = ln(value) / LN_2

private val LN_2 = ln(2.0)
