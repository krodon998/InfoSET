package me.rerere.rikkahub.ui.pages.software.universe

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseChange
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseGalaxy
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseProposal
import me.rerere.rikkahub.ui.pages.memory.universe.UniverseSnapshot
import me.rerere.rikkahub.ui.pages.memory.universe.memoryVisualTime

internal data class GalaxyCardFacts(
    val memberCount: Int,
    val nearbyDriftingCount: Int,
    val recallCount30d: Int,
    val dormantCount: Int,
    val dormantRatio: Double,
    val morphology: GalaxyMorphology,
    val recentChanges: List<UniverseChange>,
    val pendingProposals: List<UniverseProposal>,
)

internal fun galaxyCardFacts(
    snapshot: UniverseSnapshot,
    galaxy: UniverseGalaxy,
    nowMillis: Long,
): GalaxyCardFacts {
    val atomById = snapshot.atoms.associateBy(MemoryAtom::id)
    val members =
        snapshot.membersByGalaxy[galaxy.id]
            .orEmpty()
            .mapNotNull(atomById::get)
    val memberIds = members.mapTo(linkedSetOf(), MemoryAtom::id)
    val dormant = members.count { it.state == MemoryAtomState.DORMANT }
    val recallCount =
        members.sumOf { snapshot.recallCount30d[it.id] ?: 0 }
    val morphology =
        GalaxyMorphologyResolver.resolve(
            GalaxyMorphologyFacts(
                memberCount = members.size,
                galaxyCreatedAt = galaxy.createdAt,
                earliestMemberAt = members.minOfOrNull(::memoryVisualTime),
                latestMemberAt = members.maxOfOrNull(::memoryVisualTime),
                meanStability =
                    members.mapNotNull(MemoryAtom::stability).takeIf { it.isNotEmpty() }?.average(),
                cohesion = null,
                recentMergeAt =
                    snapshot.lineage
                        .asSequence()
                        .filter { it.childId == galaxy.id && it.kind == "MERGE" }
                        .maxOfOrNull { it.createdAt },
                formHint = galaxy.formHint,
            ),
            nowMillis,
        )
    val recentChanges =
        snapshot.recentChanges
            .asSequence()
            .filter { galaxy.id in it.galaxyIds() }
            .take(5)
            .toList()
    val pending =
        snapshot.pendingProposals.filter { proposal ->
            proposal.payloadJson.contains(galaxy.id) || proposal.basisJson.contains(galaxy.id)
        }

    return GalaxyCardFacts(
        memberCount = members.size,
        nearbyDriftingCount = nearbyDriftingCount(snapshot, galaxy.id, memberIds),
        recallCount30d = recallCount,
        dormantCount = dormant,
        dormantRatio =
            if (members.isEmpty()) 0.0 else dormant.toDouble() / members.size.toDouble(),
        morphology = morphology,
        recentChanges = recentChanges,
        pendingProposals = pending,
    )
}

internal fun changeSummary(change: UniverseChange): String =
    buildString {
        append(change.kind.replace('_', ' '))
        append(" · ")
        append(change.actorKind)
        if (change.affectedAtomCount > 0) {
            append(" · ")
            append(change.affectedAtomCount)
            append(" stars")
        }
        change.reason?.takeIf(String::isNotBlank)?.let {
            append(" · ")
            append(it)
        }
    }

private fun nearbyDriftingCount(
    snapshot: UniverseSnapshot,
    galaxyId: String,
    galaxyMemberIds: Set<String>,
): Int {
    if (galaxyMemberIds.isEmpty()) return 0
    val atomById = snapshot.atoms.associateBy(MemoryAtom::id)
    return snapshot.driftingAtoms.count { drifting ->
        val related =
            drifting.relations.count { it in galaxyMemberIds } +
                galaxyMemberIds.count { memberId ->
                    drifting.id in atomById[memberId].orEmptyRelations()
                }
        related > 0 &&
            snapshot.activeGalaxies.none { other ->
                if (other.id == galaxyId) return@none false
                val otherMembers = snapshot.membersByGalaxy[other.id].orEmpty().toSet()
                val otherRelated =
                    drifting.relations.count { it in otherMembers } +
                        otherMembers.count { memberId ->
                            drifting.id in atomById[memberId].orEmptyRelations()
                        }
                otherRelated > related
            }
    }
}

private fun MemoryAtom?.orEmptyRelations(): List<String> = this?.relations.orEmpty()

private fun UniverseChange.galaxyIds(): List<String> =
    runCatching {
        Json.decodeFromString<List<String>>(galaxyIdsJson)
    }.getOrElse { emptyList() }


internal data class DetailCoreContext(
    val galaxyId: String?,
    val result: CoreScoreResult?,
)

internal fun detailCoreContext(
    snapshot: UniverseSnapshot,
    atomId: String,
    preferredGalaxyId: String?,
    graphEdgeStyles: Map<String, me.rerere.rikkahub.data.datastore.GraphEdgeStyle>,
): DetailCoreContext {
    val memberships = snapshot.activeMembershipsByAtom[atomId].orEmpty()
    val galaxyId =
        preferredGalaxyId
            ?.takeIf { preferred -> memberships.any { it.galaxyId == preferred } }
            ?: snapshot.anchorByAtom[atomId]
            ?: memberships.firstOrNull()?.galaxyId
            ?: return DetailCoreContext(null, null)
    val atomById = snapshot.atoms.associateBy(MemoryAtom::id)
    val members =
        snapshot.membersByGalaxy[galaxyId]
            .orEmpty()
            .mapNotNull(atomById::get)
    val scores =
        calculateGalaxyCoreScores(
            galaxyMembers = members,
            allAtoms = snapshot.atoms,
            sourceEdgeCounts = snapshot.sourceEdgeCounts,
            graphEdgeStyles = graphEdgeStyles,
        )
    return DetailCoreContext(galaxyId, scores[atomId])
}
