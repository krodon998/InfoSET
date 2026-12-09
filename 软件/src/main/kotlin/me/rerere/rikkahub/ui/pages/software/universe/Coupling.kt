package me.rerere.rikkahub.ui.pages.software.universe

import kotlin.math.max
import kotlin.math.sqrt

data class CrossGalaxyRelationEvidence(
    val fromAtomId: String,
    val toAtomId: String,
)

data class CouplingEvidence(
    val galaxyA: String,
    val galaxyB: String,
    val sharedAtomIds: Set<String> = emptySet(),
    val crossRelations: List<CrossGalaxyRelationEvidence> = emptyList(),
)

data class TidalBridgeCandidate(
    val galaxyA: String,
    val galaxyB: String,
    val sharedAtomIds: List<String>,
    val relationEndpointAtomIds: List<String>,
    val crossRelationCount: Int,
    val strength: Double,
)

object Coupling {
    const val BRIDGE_THRESHOLD = 0.15
    const val MAX_BRIDGES = 8

    fun strength(
        sharedAtomCount: Int,
        crossRelationCount: Int,
        galaxyASize: Int,
        galaxyBSize: Int,
    ): Double {
        if (sharedAtomCount <= 0 && crossRelationCount <= 0) return 0.0
        val denominator =
            sqrt(
                max(1, galaxyASize).toDouble() *
                    max(1, galaxyBSize).toDouble(),
            )
        return ((sharedAtomCount + crossRelationCount) / denominator).coerceIn(0.0, 1.0)
    }

    fun bridgeCandidates(
        evidence: Collection<CouplingEvidence>,
        galaxySizes: Map<String, Int>,
        threshold: Double = BRIDGE_THRESHOLD,
        limit: Int = MAX_BRIDGES,
    ): List<TidalBridgeCandidate> {
        if (limit <= 0) return emptyList()

        val grouped = linkedMapOf<Pair<String, String>, MutableEvidence>()
        evidence.forEach { item ->
            if (item.galaxyA == item.galaxyB) return@forEach
            val key =
                if (item.galaxyA <= item.galaxyB) {
                    item.galaxyA to item.galaxyB
                } else {
                    item.galaxyB to item.galaxyA
                }
            val target = grouped.getOrPut(key) { MutableEvidence() }
            target.sharedAtomIds += item.sharedAtomIds
            item.crossRelations.forEach { relation ->
                target.crossRelations[relation.fromAtomId + "\u0000" + relation.toAtomId] = relation
            }
        }

        return grouped
            .mapNotNull { (pair, item) ->
                val relationEndpoints =
                    item.crossRelations.values
                        .flatMap { listOf(it.fromAtomId, it.toAtomId) }
                        .distinct()
                        .sorted()
                val shared = item.sharedAtomIds.sorted()
                val value =
                    strength(
                        sharedAtomCount = shared.size,
                        crossRelationCount = item.crossRelations.size,
                        galaxyASize = galaxySizes[pair.first] ?: 0,
                        galaxyBSize = galaxySizes[pair.second] ?: 0,
                    )
                value.takeIf { it > threshold }?.let {
                    TidalBridgeCandidate(
                        galaxyA = pair.first,
                        galaxyB = pair.second,
                        sharedAtomIds = shared,
                        relationEndpointAtomIds = relationEndpoints,
                        crossRelationCount = item.crossRelations.size,
                        strength = value,
                    )
                }
            }
            .sortedWith(
                compareByDescending<TidalBridgeCandidate> { it.strength }
                    .thenBy { it.galaxyA }
                    .thenBy { it.galaxyB },
            )
            .take(limit)
    }

    private class MutableEvidence {
        val sharedAtomIds = linkedSetOf<String>()
        val crossRelations = linkedMapOf<String, CrossGalaxyRelationEvidence>()
    }
}
