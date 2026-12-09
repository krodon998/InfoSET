package me.rerere.rikkahub.ui.pages.software.universe

import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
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

    fun bridgeCandidates(snapshot: UniverseSnapshot): List<TidalBridgeCandidate> {
        val memberships =
            snapshot.activeMembershipsByAtom.mapValues { (_, values) ->
                values.map { it.galaxyId }.distinct().sorted()
            }
        val evidence = linkedMapOf<Pair<String, String>, MutableEvidence>()

        for ((atomId, galaxyIds) in memberships) {
            for (left in 0 until galaxyIds.lastIndex) {
                for (right in left + 1 until galaxyIds.size) {
                    val key = canonicalPair(galaxyIds[left], galaxyIds[right])
                    evidence.getOrPut(key) { MutableEvidence() }.sharedAtomIds += atomId
                }
            }
        }

        val atomsById = snapshot.atoms.associateBy { it.id }
        val relationPairs = hashSetOf<String>()
        for (atom in snapshot.atoms) {
            for (relatedId in atom.relations) {
                if (relatedId == atom.id || relatedId !in atomsById) continue
                val lowAtom = minOf(atom.id, relatedId)
                val highAtom = maxOf(atom.id, relatedId)
                val relationKey = lowAtom + "\u0000" + highAtom
                if (!relationPairs.add(relationKey)) continue

                val leftGalaxies = memberships[lowAtom].orEmpty()
                val rightGalaxies = memberships[highAtom].orEmpty()
                for (leftGalaxy in leftGalaxies) {
                    for (rightGalaxy in rightGalaxies) {
                        if (leftGalaxy == rightGalaxy) continue
                        val key = canonicalPair(leftGalaxy, rightGalaxy)
                        evidence
                            .getOrPut(key) { MutableEvidence() }
                            .crossRelations[relationKey] =
                            CrossGalaxyRelationEvidence(lowAtom, highAtom)
                    }
                }
            }
        }

        return bridgeCandidates(
            evidence =
                evidence.map { (pair, item) ->
                    CouplingEvidence(
                        galaxyA = pair.first,
                        galaxyB = pair.second,
                        sharedAtomIds = item.sharedAtomIds,
                        crossRelations = item.crossRelations.values.toList(),
                    )
                },
            galaxySizes =
                snapshot.activeGalaxies.associate { galaxy ->
                    galaxy.id to snapshot.membersByGalaxy[galaxy.id].orEmpty().size
                },
        )
    }

    fun revision(candidates: Collection<TidalBridgeCandidate>): Long {
        var hash = 1_125_899_906_842_597L
        candidates
            .sortedWith(compareBy<TidalBridgeCandidate>({ it.galaxyA }, { it.galaxyB }))
            .forEach { bridge ->
                hash = hash * 31L + bridge.galaxyA.hashCode()
                hash = hash * 31L + bridge.galaxyB.hashCode()
                hash = hash * 31L + bridge.strength.toBits()
                bridge.sharedAtomIds.forEach { hash = hash * 31L + it.hashCode() }
                bridge.relationEndpointAtomIds.forEach { hash = hash * 31L + it.hashCode() }
            }
        return hash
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
            val key = canonicalPair(item.galaxyA, item.galaxyB)
            val target = grouped.getOrPut(key) { MutableEvidence() }
            target.sharedAtomIds += item.sharedAtomIds
            item.crossRelations.forEach { relation ->
                val low = minOf(relation.fromAtomId, relation.toAtomId)
                val high = maxOf(relation.fromAtomId, relation.toAtomId)
                target.crossRelations[low + "\u0000" + high] =
                    CrossGalaxyRelationEvidence(low, high)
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

    private fun canonicalPair(
        left: String,
        right: String,
    ): Pair<String, String> =
        if (left <= right) left to right else right to left

    private class MutableEvidence {
        val sharedAtomIds = linkedSetOf<String>()
        val crossRelations = linkedMapOf<String, CrossGalaxyRelationEvidence>()
    }
}
