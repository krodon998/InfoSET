package me.rerere.rikkahub.ui.pages.memory.universe

import androidx.compose.runtime.Immutable
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyAliasEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyChangeEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyLineageEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.db.entity.MemoryUniverseEventEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.PRIMARY_MEMORY_GALAXIES
import java.util.Locale

@Immutable
data class UniverseGalaxy(
    val id: String,
    val memoryId: String,
    val name: String,
    val description: String?,
    val colorKey: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val seedKey: String?,
    val origin: String,
    val status: String,
    val redirectToId: String?,
    val formHint: String?,
    val revision: Int,
    val archivedAt: Long? = null,
    val lockLevel: String = "OPEN",
)

@Immutable
data class UniverseMembership(
    val galaxyId: String,
    val atomId: String,
    val role: String,
    val origin: String,
    val locked: Boolean,
    val confidence: Double?,
)

@Immutable
data class UniverseLineage(
    val parentId: String,
    val childId: String,
    val kind: String,
    val changeId: String,
    val createdAt: Long,
)

@Immutable
data class UniverseChange(
    val id: String,
    val kind: String,
    val actorKind: String,
    val actorId: String,
    val reason: String?,
    val basisJson: String?,
    val galaxyIdsJson: String,
    val affectedAtomCount: Int,
    val proposalId: String?,
    val undoOfChangeId: String?,
    val undoneByChangeId: String?,
    val createdAt: Long,
)

@Immutable
data class UniverseEvent(
    val id: String,
    val kind: String,
    val subjectKind: String,
    val subjectId: String,
    val relatedIdsJson: String,
    val occurredAt: Long,
    val sourceKind: String,
    val sourceId: String,
    val intensity: Double,
    val payloadJson: String,
    val seenAt: Long?,
)

@Immutable
data class UniverseProposal(
    val id: String,
    val fingerprint: String = id,
    val kind: String,
    val status: String,
    val payloadJson: String,
    val basisJson: String,
    val score: Double,
    val updatedAt: Long,
)

@Immutable
data class UniverseSnapshot(
    val memoryId: String,
    val atoms: List<MemoryAtom>,
    val activeGalaxies: List<UniverseGalaxy>,
    val reviewGalaxies: List<UniverseGalaxy>,
    val archivedGalaxies: List<UniverseGalaxy>,
    val mergedGalaxies: List<UniverseGalaxy>,
    val splitGalaxies: List<UniverseGalaxy>,
    val membersByGalaxy: Map<String, List<String>>,
    val activeMembershipsByAtom: Map<String, List<UniverseMembership>>,
    val anchorByAtom: Map<String, String>,
    val multiMembershipsByAtom: Map<String, List<String>>,
    val driftingAtoms: List<MemoryAtom>,
    val lineage: List<UniverseLineage> = emptyList(),
    val events: List<UniverseEvent>,
    val pendingProposals: List<UniverseProposal>,
    val searchTextByAtomId: Map<String, String>,
    val version: Long,
    val aliasesByGalaxy: Map<String, List<String>> = emptyMap(),
    val recentChanges: List<UniverseChange> = emptyList(),
    val sourceEdgeCounts: Map<String, Int> = emptyMap(),
    val recallCount30d: Map<String, Int> = emptyMap(),
) {
    // Include the fan-out of Coupling's cross-galaxy evidence, not just the number of stars.
    // This estimates temporary scene work only. The archive and its search retain the complete library.
    fun canBuildSky(headroom: Long): Boolean {
        var left = headroom - 24L * 1024 * 1024 - atoms.size * 2048L - activeGalaxies.size * 32768L
        if (left <= 0L) return false
        for (atom in atoms) {
            val n = activeMembershipsByAtom[atom.id].orEmpty().size.toLong()
            left -= n * (n - 1) / 2 * 640L
            if (left <= 0L) return false
            for (id in atom.relations) {
                left -= 192L + 480L * n * activeMembershipsByAtom[id].orEmpty().size
                if (left <= 0L) return false
            }
        }
        return true
    }

    companion object {
        fun empty(memoryId: String): UniverseSnapshot =
            UniverseSnapshot(
                memoryId = memoryId,
                atoms = emptyList(),
                activeGalaxies = emptyList(),
                reviewGalaxies = emptyList(),
                archivedGalaxies = emptyList(),
                mergedGalaxies = emptyList(),
                splitGalaxies = emptyList(),
                membersByGalaxy = emptyMap(),
                activeMembershipsByAtom = emptyMap(),
                anchorByAtom = emptyMap(),
                multiMembershipsByAtom = emptyMap(),
                driftingAtoms = emptyList(),
                lineage = emptyList(),
                events = emptyList(),
                pendingProposals = emptyList(),
                searchTextByAtomId = emptyMap(),
                version = 0L,
                aliasesByGalaxy = emptyMap(),
                recentChanges = emptyList(),
                sourceEdgeCounts = emptyMap(),
                recallCount30d = emptyMap(),
            )
    }
}

private val seedOrder =
    PRIMARY_MEMORY_GALAXIES.mapIndexed { index, spec -> spec.seedKey to index }.toMap()

internal fun buildUniverseSnapshot(
    memoryId: String,
    atoms: List<MemoryAtom>,
    galaxies: List<MemoryGalaxyEntity>,
    memberships: List<MemoryGalaxyMembershipEntity>,
    events: List<MemoryUniverseEventEntity>,
    proposals: List<MemoryGalaxyProposalEntity>,
    lineage: List<MemoryGalaxyLineageEntity> = emptyList(),
    aliases: List<MemoryGalaxyAliasEntity> = emptyList(),
    changes: List<MemoryGalaxyChangeEntity> = emptyList(),
    sourceEdgeCounts: Map<String, Int> = emptyMap(),
    recallCount30d: Map<String, Int> = emptyMap(),
): UniverseSnapshot {
    val visibleAtoms =
        atoms
            .asSequence()
            .filter { it.memoryId == memoryId && it.state != MemoryAtomState.TOMBSTONED }
            .sortedWith(compareBy<MemoryAtom>({ memoryVisualTime(it) }, { it.id }))
            .toList()
    val atomById = visibleAtoms.associateBy(MemoryAtom::id)
    val atomOrder = visibleAtoms.mapIndexed { index, atom -> atom.id to index }.toMap()

    val allGalaxies =
        galaxies
            .asSequence()
            .filter { it.memoryId == memoryId }
            .map(MemoryGalaxyEntity::toSnapshot)
            .sortedWith(compareBy<UniverseGalaxy>({ it.createdAt }, { it.id }))
            .toList()
    val galaxyById = allGalaxies.associateBy(UniverseGalaxy::id)

    val activeGalaxies =
        allGalaxies
            .filter { it.status == STATUS_ACTIVE }
            .sortedWith(
                compareBy<UniverseGalaxy>(
                    { if (it.seedKey in seedOrder) 0 else 1 },
                    { seedOrder[it.seedKey] ?: Int.MAX_VALUE },
                    { if (it.seedKey in seedOrder) 0L else it.createdAt },
                    { it.id },
                )
            )
    val activeIndex = activeGalaxies.mapIndexed { index, galaxy -> galaxy.id to index }.toMap()

    val stableMemberships =
        memberships
            .asSequence()
            .filter { it.atomId in atomById && it.galaxyId in galaxyById }
            .map(MemoryGalaxyMembershipEntity::toSnapshot)
            .sortedWith(
                compareBy<UniverseMembership>(
                    { galaxyById[it.galaxyId]?.createdAt ?: Long.MAX_VALUE },
                    { it.galaxyId },
                    { atomOrder[it.atomId] ?: Int.MAX_VALUE },
                    { it.atomId },
                )
            )
            .toList()

    // stableMemberships already follows atom order inside each galaxy.
    val members = linkedMapOf<String, MutableList<String>>()
    val active = linkedMapOf<String, MutableList<UniverseMembership>>()
    for (entry in stableMemberships) {
        val ids = members.getOrPut(entry.galaxyId) { mutableListOf() }
        if (ids.lastOrNull() != entry.atomId) ids.add(entry.atomId)
        if (entry.galaxyId in activeIndex) active.getOrPut(entry.atomId) { mutableListOf() }.add(entry)
    }
    val membersByGalaxy = allGalaxies.associate { it.id to members[it.id].orEmpty() }
    val byGalaxy = compareBy<UniverseMembership>({ activeIndex[it.galaxyId] ?: Int.MAX_VALUE }, { it.galaxyId })
    val activeMembershipsByAtom = visibleAtoms.associate { atom ->
        val entries = active[atom.id]
        if (entries != null && entries.size > 1) entries.sortWith(byGalaxy)
        atom.id to entries.orEmpty()
    }

    val anchorByAtom =
        activeMembershipsByAtom.mapNotNull { (atomId, membershipsForAtom) ->
            membershipsForAtom.firstOrNull { it.role == ROLE_ANCHOR }?.let { atomId to it.galaxyId }
        }.toMap()

    val multiMembershipsByAtom =
        activeMembershipsByAtom
            .filterValues { it.size > 1 }
            .mapValues { (_, value) -> value.map(UniverseMembership::galaxyId) }

    val driftingAtoms =
        visibleAtoms.filter { activeMembershipsByAtom[it.id].isNullOrEmpty() }

    val stableLineage =
        lineage
            .asSequence()
            .filter { it.memoryId == memoryId }
            .sortedWith(
                compareBy<MemoryGalaxyLineageEntity>(
                    { it.createdAt },
                    { it.parentId },
                    { it.childId },
                    { it.changeId },
                )
            )
            .map(MemoryGalaxyLineageEntity::toSnapshot)
            .toList()

    val aliasesByGalaxy =
        aliases
            .asSequence()
            .filter { it.memoryId == memoryId && it.galaxyId in galaxyById }
            .sortedWith(
                compareBy<MemoryGalaxyAliasEntity>(
                    { it.galaxyId },
                    { it.createdAt },
                    { it.aliasKey },
                )
            )
            .groupBy(MemoryGalaxyAliasEntity::galaxyId)
            .mapValues { (_, values) -> values.map { it.alias }.distinct() }

    val stableChanges =
        changes
            .asSequence()
            .filter { it.memoryId == memoryId }
            .sortedWith(compareByDescending<MemoryGalaxyChangeEntity> { it.createdAt }.thenByDescending { it.id })
            .map(MemoryGalaxyChangeEntity::toSnapshot)
            .toList()

    val stableEvents =
        events
            .asSequence()
            .filter { it.memoryId == memoryId }
            .sortedWith(compareBy<MemoryUniverseEventEntity>({ it.occurredAt }, { it.id }))
            .map(MemoryUniverseEventEntity::toSnapshot)
            .toList()

    val pendingProposals =
        proposals
            .asSequence()
            .filter { it.memoryId == memoryId && it.status == PROPOSAL_PENDING }
            .sortedWith(compareBy<MemoryGalaxyProposalEntity>({ it.updatedAt }, { it.id }))
            .map(MemoryGalaxyProposalEntity::toSnapshot)
            .toList()

    val searchTextByAtomId =
        visibleAtoms.associate { atom ->
            atom.id to
                buildList {
                    add(atom.statement)
                    atom.topic?.let(::add)
                    atom.place?.let(::add)
                    atom.event?.let(::add)
                    atom.change?.let(::add)
                    atom.reflection?.let(::add)
                    atom.sourceSummary?.let(::add)
                    addAll(atom.people)
                    addAll(atom.tags)
                }.joinToString(" ").lowercase(Locale.ROOT)
        }

    val visibleAtomIds = atomById.keys
    val stableSourceEdgeCounts =
        sourceEdgeCounts
            .filterKeys { it in visibleAtomIds }
            .mapValues { (_, count) -> count.coerceAtLeast(0) }
            .toSortedMap()
    val stableRecallCount30d =
        recallCount30d
            .filterKeys { it in visibleAtomIds }
            .mapValues { (_, count) -> count.coerceAtLeast(0) }
            .toSortedMap()

    return UniverseSnapshot(
        memoryId = memoryId,
        atoms = visibleAtoms,
        activeGalaxies = activeGalaxies,
        reviewGalaxies = allGalaxies.filter { it.status == STATUS_REVIEW },
        archivedGalaxies = allGalaxies.filter { it.status == STATUS_ARCHIVED },
        mergedGalaxies = allGalaxies.filter { it.status == STATUS_MERGED },
        splitGalaxies = allGalaxies.filter { it.status == STATUS_SPLIT },
        membersByGalaxy = membersByGalaxy,
        activeMembershipsByAtom = activeMembershipsByAtom,
        anchorByAtom = anchorByAtom,
        multiMembershipsByAtom = multiMembershipsByAtom,
        driftingAtoms = driftingAtoms,
        lineage = stableLineage,
        events = stableEvents,
        pendingProposals = pendingProposals,
        searchTextByAtomId = searchTextByAtomId,
        aliasesByGalaxy = aliasesByGalaxy,
        recentChanges = stableChanges,
        sourceEdgeCounts = stableSourceEdgeCounts,
        recallCount30d = stableRecallCount30d,
        version =
        stableVersion(
            visibleAtoms = visibleAtoms,
            galaxies = allGalaxies,
            memberships = stableMemberships,
            lineage = stableLineage,
            aliasesByGalaxy = aliasesByGalaxy,
            events = stableEvents,
            proposals = pendingProposals,
            changes = stableChanges,
            sourceEdgeCounts = stableSourceEdgeCounts,
            recallCount30d = stableRecallCount30d,
        ),
    )
}

private fun MemoryGalaxyEntity.toSnapshot() =
    UniverseGalaxy(
        id = id,
        memoryId = memoryId,
        name = name,
        description = description,
        colorKey = colorKey,
        createdAt = createdAt,
        updatedAt = updatedAt,
        seedKey = seedKey,
        origin = origin,
        status = status,
        redirectToId = redirectToId,
        formHint = formHint,
        revision = revision,
        archivedAt = archivedAt,
        lockLevel = lockLevel,
    )

private fun MemoryGalaxyMembershipEntity.toSnapshot() =
    UniverseMembership(
        galaxyId = galaxyId,
        atomId = atomId,
        role = role,
        origin = origin,
        locked = locked,
        confidence = confidence,
    )

private fun MemoryGalaxyLineageEntity.toSnapshot() =
    UniverseLineage(
        parentId = parentId,
        childId = childId,
        kind = kind,
        changeId = changeId,
        createdAt = createdAt,
    )

private fun MemoryGalaxyChangeEntity.toSnapshot() =
    UniverseChange(
        id = id,
        kind = kind,
        actorKind = actorKind,
        actorId = actorId,
        reason = reason,
        basisJson = basisJson,
        galaxyIdsJson = galaxyIdsJson,
        affectedAtomCount = affectedAtomCount,
        proposalId = proposalId,
        undoOfChangeId = undoOfChangeId,
        undoneByChangeId = undoneByChangeId,
        createdAt = createdAt,
    )

private fun MemoryUniverseEventEntity.toSnapshot() =
    UniverseEvent(
        id = id,
        kind = kind,
        subjectKind = subjectKind,
        subjectId = subjectId,
        relatedIdsJson = relatedIdsJson,
        occurredAt = occurredAt,
        sourceKind = sourceKind,
        sourceId = sourceId,
        intensity = intensity,
        payloadJson = payloadJson,
        seenAt = seenAt,
    )

private fun MemoryGalaxyProposalEntity.toSnapshot() =
    UniverseProposal(
        id = id,
        fingerprint = fingerprint,
        kind = kind,
        status = status,
        payloadJson = payloadJson,
        basisJson = basisJson,
        score = score,
        updatedAt = updatedAt,
    )

private fun stableVersion(
    visibleAtoms: List<MemoryAtom>,
    galaxies: List<UniverseGalaxy>,
    memberships: List<UniverseMembership>,
    lineage: List<UniverseLineage>,
    aliasesByGalaxy: Map<String, List<String>>,
    events: List<UniverseEvent>,
    proposals: List<UniverseProposal>,
    changes: List<UniverseChange>,
    sourceEdgeCounts: Map<String, Int>,
    recallCount30d: Map<String, Int>,
): Long {
    var hash = 1_125_899_906_842_597L

    fun mix(value: String?) {
        hash = hash * 31L + (value?.hashCode()?.toLong() ?: 0L)
    }

    fun mix(value: Long) {
        hash = hash * 31L + (value xor (value ushr 32))
    }

    visibleAtoms.forEach {
        mix(it.id)
        mix(it.updatedAt)
        mix(it.state.name)
    }
    galaxies.forEach {
        mix(it.id)
        mix(it.updatedAt)
        mix(it.status)
        mix(it.revision.toLong())
        mix(it.archivedAt ?: 0L)
        mix(it.lockLevel)
    }
    memberships.forEach {
        mix(it.galaxyId)
        mix(it.atomId)
        mix(it.role)
        mix(it.origin)
    }
    lineage.forEach {
        mix(it.parentId)
        mix(it.childId)
        mix(it.kind)
        mix(it.changeId)
        mix(it.createdAt)
    }
    aliasesByGalaxy.toSortedMap().forEach { (galaxyId, values) ->
        mix(galaxyId)
        values.sorted().forEach(::mix)
    }
    events.forEach {
        mix(it.id)
        mix(it.occurredAt)
        mix(it.seenAt ?: 0L)
    }
    proposals.forEach {
        mix(it.id)
        mix(it.fingerprint)
        mix(it.status)
        mix(it.updatedAt)
    }
    changes.forEach {
        mix(it.id)
        mix(it.kind)
        mix(it.createdAt)
        mix(it.undoneByChangeId)
    }
    sourceEdgeCounts.forEach { (atomId, count) ->
        mix(atomId)
        mix(count.toLong())
    }
    recallCount30d.forEach { (atomId, count) ->
        mix(atomId)
        mix(count.toLong())
    }
    return hash
}

internal fun memoryVisualTime(atom: MemoryAtom): Long =
    atom.occurredAt ?: atom.importedAt ?: atom.createdAt

private const val STATUS_ACTIVE = "ACTIVE"
private const val STATUS_REVIEW = "REVIEW"
private const val STATUS_ARCHIVED = "ARCHIVED"
private const val STATUS_MERGED = "MERGED"
private const val STATUS_SPLIT = "SPLIT"
private const val ROLE_ANCHOR = "ANCHOR"
private const val PROPOSAL_PENDING = "PENDING"
