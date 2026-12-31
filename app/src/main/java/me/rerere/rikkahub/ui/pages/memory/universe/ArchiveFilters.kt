package me.rerere.rikkahub.ui.pages.memory.universe

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import java.util.Locale

enum class ArchiveFilter {
    ALL,
    BY_GALAXY,
    DRIFTING,
    DORMANT,
    RECENT,
    HAS_PROPOSAL,
    HISTORY,
    REVIEW_GALAXIES,
    ARCHIVED_GALAXIES,
    IMPORTANT,
}

data class ArchiveControls(
    val searchQuery: String = "",
    val currentFilter: ArchiveFilter = ArchiveFilter.ALL,
    val selectedAtomIds: Set<String> = emptySet(),
    val highlightedAtomId: String? = null,
    val currentGalaxyGroupContext: String? = null,
    val scopeGalaxyId: String? = null,
)

data class ArchiveMembershipDot(
    val galaxyId: String,
    val colorKey: String?,
    val anchor: Boolean,
)

data class ArchiveAtomRow(
    val atom: MemoryAtom,
    val groupGalaxyId: String?,
    val anchorInGroup: Boolean,
    val membershipDots: List<ArchiveMembershipDot>,
    val reviewOnly: Boolean,
    val hasProposal: Boolean,
    val isNew: Boolean,
    val recentActivityAt: Long,
)

data class ArchiveGalaxyOverlap(
    val galaxyId: String,
    val galaxyName: String,
    val overlap: Double,
)

data class ArchiveGalaxyGroup(
    val galaxy: UniverseGalaxy,
    val memberCount: Int,
    val rows: List<ArchiveAtomRow>,
    val nearestActiveGalaxyId: String? = null,
    val nearestActiveGalaxyName: String? = null,
    val nearestActiveOverlap: Double = 0.0,
    val activeOverlaps: List<ArchiveGalaxyOverlap> = emptyList(),
)

data class ArchivePreparedGroups(
    val active: List<ArchiveGalaxyGroup> = emptyList(),
    val review: List<ArchiveGalaxyGroup> = emptyList(),
    val archived: List<ArchiveGalaxyGroup> = emptyList(),
    val drifting: List<ArchiveAtomRow> = emptyList(),
)

data class ArchiveUiState(
    val memoryId: String,
    val searchQuery: String,
    val currentFilter: ArchiveFilter,
    val selectedAtomIds: Set<String>,
    val preparedGroups: ArchivePreparedGroups,
    val activeGalaxyTargets: List<UniverseGalaxy>,
    val searchResultIds: List<String>,
    val searchRows: List<ArchiveAtomRow>,
    val highlightedAtomId: String?,
    val currentGalaxyGroupContext: String?,
    val visibleAtomIds: List<String>,
    val scopeGalaxyId: String? = null,
) {
    companion object {
        fun empty(memoryId: String) =
            ArchiveUiState(
                memoryId = memoryId,
                searchQuery = "",
                currentFilter = ArchiveFilter.ALL,
                selectedAtomIds = emptySet(),
                preparedGroups = ArchivePreparedGroups(),
                activeGalaxyTargets = emptyList(),
                searchResultIds = emptyList(),
                searchRows = emptyList(),
                highlightedAtomId = null,
                currentGalaxyGroupContext = null,
                visibleAtomIds = emptyList(),
            )
    }
}

internal fun buildArchiveUiState(
    snapshot: UniverseSnapshot,
    controls: ArchiveControls,
    nowMillis: Long = System.currentTimeMillis(),
): ArchiveUiState {
    val atomById = snapshot.atoms.associateBy(MemoryAtom::id)
    val allGalaxies =
        (
            snapshot.activeGalaxies +
                snapshot.reviewGalaxies +
                snapshot.archivedGalaxies +
                snapshot.mergedGalaxies +
                snapshot.splitGalaxies
            ).distinctBy(UniverseGalaxy::id)
    val galaxyById = allGalaxies.associateBy(UniverseGalaxy::id)
    val galaxyIdsByAtom = linkedMapOf<String, MutableList<String>>()
    allGalaxies.forEach { galaxy ->
        snapshot.membersByGalaxy[galaxy.id].orEmpty().forEach { atomId ->
            galaxyIdsByAtom.getOrPut(atomId) { mutableListOf() } += galaxy.id
        }
    }

    val reviewIds = snapshot.reviewGalaxies.mapTo(hashSetOf(), UniverseGalaxy::id)
    val archivedIds = snapshot.archivedGalaxies.mapTo(hashSetOf(), UniverseGalaxy::id)
    val proposalRefs = pendingProposalReferences(snapshot.pendingProposals)
    val recentFloor = nowMillis - RECENT_WINDOW_MILLIS

    fun recentActivity(atom: MemoryAtom): Long =
        listOfNotNull(
            atom.createdAt,
            atom.occurredAt,
            atom.lastRecalledAt,
            atom.lastSurfacedAt,
        ).maxOrNull() ?: atom.createdAt

    fun hasProposal(atomId: String): Boolean =
        atomId in proposalRefs.atomIds ||
            galaxyIdsByAtom[atomId].orEmpty().any { it in proposalRefs.galaxyIds }

    fun row(
        atom: MemoryAtom,
        groupGalaxyId: String?,
    ): ArchiveAtomRow {
        val activeMemberships = snapshot.activeMembershipsByAtom[atom.id].orEmpty()
        return ArchiveAtomRow(
            atom = atom,
            groupGalaxyId = groupGalaxyId,
            anchorInGroup =
            groupGalaxyId != null &&
                snapshot.anchorByAtom[atom.id] == groupGalaxyId,
            membershipDots =
            activeMemberships.take(MAX_MEMBERSHIP_DOTS).map { membership ->
                ArchiveMembershipDot(
                    galaxyId = membership.galaxyId,
                    colorKey = galaxyById[membership.galaxyId]?.colorKey,
                    anchor = snapshot.anchorByAtom[atom.id] == membership.galaxyId,
                )
            },
            reviewOnly =
            activeMemberships.isEmpty() &&
                galaxyIdsByAtom[atom.id].orEmpty().any { it in reviewIds },
            hasProposal = hasProposal(atom.id),
            isNew = atom.createdAt >= nowMillis - NEW_WINDOW_MILLIS,
            recentActivityAt = recentActivity(atom),
        )
    }

    // Scope is a reading constraint, separate from the group of a multi-selection.
    // Intersect it before the search limit, including secondary memberships.
    val scopeId = controls.scopeGalaxyId
    val scopedIds = scopeId?.let { snapshot.membersByGalaxy[it].orEmpty().toHashSet() }
    val normalizedQuery = controls.searchQuery.trim().lowercase(Locale.ROOT)

    fun matchesAtomFilter(atom: MemoryAtom): Boolean =
        when (controls.currentFilter) {
            ArchiveFilter.ALL -> true
            ArchiveFilter.BY_GALAXY ->
                snapshot.activeMembershipsByAtom[atom.id].orEmpty().isNotEmpty()
            ArchiveFilter.DRIFTING ->
                snapshot.activeMembershipsByAtom[atom.id].isNullOrEmpty()
            ArchiveFilter.DORMANT -> atom.state == MemoryAtomState.DORMANT
            ArchiveFilter.IMPORTANT -> (atom.importance ?: 0.0) >= .7
            ArchiveFilter.RECENT -> recentActivity(atom) >= recentFloor
            ArchiveFilter.HAS_PROPOSAL -> hasProposal(atom.id)
            ArchiveFilter.HISTORY -> recentActivity(atom) < recentFloor
            ArchiveFilter.REVIEW_GALAXIES ->
                galaxyIdsByAtom[atom.id].orEmpty().any { it in reviewIds }
            ArchiveFilter.ARCHIVED_GALAXIES ->
                galaxyIdsByAtom[atom.id].orEmpty().any { it in archivedIds }
        }

    val searchMatches =
        if (normalizedQuery.isBlank()) {
            emptyList()
        } else {
            snapshot.atoms
                .mapIndexedNotNull { index, atom ->
                    if (scopedIds != null && atom.id !in scopedIds) return@mapIndexedNotNull null
                    val score =
                        archiveSearchScore(
                            snapshot = snapshot,
                            atom = atom,
                            galaxyIds = if (scopeId == null) galaxyIdsByAtom[atom.id].orEmpty() else listOf(scopeId),
                            galaxyById = galaxyById,
                            query = normalizedQuery,
                        )
                    if (score <= 0) null else SearchMatch(atom, score, index)
                }
                .filter { matchesAtomFilter(it.atom) }
                .sortedWith(
                    compareByDescending<SearchMatch> { it.score }
                        .thenBy { it.stableIndex },
                )
                .take(ARCHIVE_SEARCH_RESULT_LIMIT)
        }
    val searchIdSet = searchMatches.mapTo(hashSetOf()) { it.atom.id }

    fun matchesQuery(atomId: String): Boolean =
        normalizedQuery.isBlank() || atomId in searchIdSet

    fun matchesFilter(
        atom: MemoryAtom,
        groupGalaxy: UniverseGalaxy?,
    ): Boolean {
        if (!matchesQuery(atom.id)) return false
        return when (controls.currentFilter) {
            ArchiveFilter.BY_GALAXY -> groupGalaxy?.status == STATUS_ACTIVE
            ArchiveFilter.REVIEW_GALAXIES -> groupGalaxy?.status == STATUS_REVIEW
            ArchiveFilter.ARCHIVED_GALAXIES -> groupGalaxy?.status == STATUS_ARCHIVED
            else -> matchesAtomFilter(atom)
        }
    }

    fun groupRows(galaxy: UniverseGalaxy): List<ArchiveAtomRow> =
        snapshot.membersByGalaxy[galaxy.id].orEmpty()
            .mapNotNull(atomById::get)
            .filter { matchesFilter(it, galaxy) }
            .map { row(it, galaxy.id) }

    val activeSegmentVisible =
        controls.currentFilter !in
            setOf(
                ArchiveFilter.DRIFTING,
                ArchiveFilter.REVIEW_GALAXIES,
                ArchiveFilter.ARCHIVED_GALAXIES,
            )
    val activeGroups =
        if (!activeSegmentVisible) {
            emptyList()
        } else {
            snapshot.activeGalaxies.mapNotNull { galaxy ->
                if (scopeId != null && galaxy.id != scopeId) return@mapNotNull null
                val rows = groupRows(galaxy)
                val keepEmpty =
                    normalizedQuery.isBlank() &&
                        controls.currentFilter in
                        setOf(ArchiveFilter.ALL, ArchiveFilter.BY_GALAXY)
                if (rows.isEmpty() && !keepEmpty) {
                    null
                } else {
                    ArchiveGalaxyGroup(
                        galaxy = galaxy,
                        memberCount = snapshot.membersByGalaxy[galaxy.id].orEmpty().distinct().size,
                        rows = rows,
                    )
                }
            }
        }

    val reviewSegmentVisible =
        controls.currentFilter !in
            setOf(
                ArchiveFilter.BY_GALAXY,
                ArchiveFilter.DRIFTING,
                ArchiveFilter.ARCHIVED_GALAXIES,
            )
    val reviewGroups =
        if (scopeId != null || !reviewSegmentVisible) {
            emptyList()
        } else {
            snapshot.reviewGalaxies.mapNotNull { galaxy ->
                val rows = groupRows(galaxy)
                val keepEmpty =
                    normalizedQuery.isBlank() &&
                        controls.currentFilter in
                        setOf(ArchiveFilter.ALL, ArchiveFilter.REVIEW_GALAXIES)
                if (rows.isEmpty() && !keepEmpty) {
                    null
                } else {
                    val overlaps = activeOverlaps(snapshot, galaxy.id)
                    val nearest = overlaps.maxByOrNull { it.overlap }
                    ArchiveGalaxyGroup(
                        galaxy = galaxy,
                        memberCount = snapshot.membersByGalaxy[galaxy.id].orEmpty().distinct().size,
                        rows = rows,
                        nearestActiveGalaxyId = nearest?.galaxyId,
                        nearestActiveGalaxyName = nearest?.galaxyName,
                        nearestActiveOverlap = nearest?.overlap ?: 0.0,
                        activeOverlaps = overlaps,
                    )
                }
            }
        }

    val archivedSegmentVisible =
        controls.currentFilter !in
            setOf(
                ArchiveFilter.BY_GALAXY,
                ArchiveFilter.DRIFTING,
                ArchiveFilter.REVIEW_GALAXIES,
            )
    val archivedGroups =
        if (scopeId != null || !archivedSegmentVisible) {
            emptyList()
        } else {
            snapshot.archivedGalaxies.mapNotNull { galaxy ->
                val rows = groupRows(galaxy)
                val keepEmpty =
                    normalizedQuery.isBlank() &&
                        controls.currentFilter in
                        setOf(ArchiveFilter.ALL, ArchiveFilter.ARCHIVED_GALAXIES)
                if (rows.isEmpty() && !keepEmpty) {
                    null
                } else {
                    ArchiveGalaxyGroup(
                        galaxy = galaxy,
                        memberCount = snapshot.membersByGalaxy[galaxy.id].orEmpty().distinct().size,
                        rows = rows,
                    )
                }
            }
        }

    val driftingSegmentVisible =
        controls.currentFilter !in
            setOf(
                ArchiveFilter.BY_GALAXY,
                ArchiveFilter.REVIEW_GALAXIES,
                ArchiveFilter.ARCHIVED_GALAXIES,
            )
    val driftingRows =
        if (scopeId != null || !driftingSegmentVisible) {
            emptyList()
        } else {
            snapshot.driftingAtoms
                .filter { matchesFilter(it, null) }
                .map { row(it, null) }
        }

    val searchResultIds = searchMatches.map { it.atom.id }
    val searchRows =
        searchMatches.map { match ->
            val groupGalaxyId =
                scopeId ?: snapshot.anchorByAtom[match.atom.id]
                    ?: snapshot.activeMembershipsByAtom[match.atom.id].orEmpty().firstOrNull()?.galaxyId
                    ?: galaxyIdsByAtom[match.atom.id].orEmpty().firstOrNull()
            row(match.atom, groupGalaxyId)
        }

    val visibleAtomIds =
        buildList {
            activeGroups.forEach { group -> group.rows.forEach { add(it.atom.id) } }
            reviewGroups.forEach { group -> group.rows.forEach { add(it.atom.id) } }
            archivedGroups.forEach { group -> group.rows.forEach { add(it.atom.id) } }
            driftingRows.forEach { add(it.atom.id) }
        }.distinct()

    return ArchiveUiState(
        memoryId = snapshot.memoryId,
        searchQuery = controls.searchQuery,
        currentFilter = controls.currentFilter,
        selectedAtomIds =
        controls.selectedAtomIds
            .filterTo(linkedSetOf()) { it in atomById && (scopedIds == null || it in scopedIds) },
        preparedGroups =
        ArchivePreparedGroups(
            active = activeGroups,
            review = reviewGroups,
            archived = archivedGroups,
            drifting = driftingRows,
        ),
        activeGalaxyTargets = snapshot.activeGalaxies,
        searchResultIds = searchResultIds,
        searchRows = searchRows,
        highlightedAtomId = controls.highlightedAtomId?.takeIf { it in atomById },
        currentGalaxyGroupContext =
        controls.currentGalaxyGroupContext?.takeIf { it in galaxyById },
        visibleAtomIds = visibleAtomIds,
        scopeGalaxyId = scopeId,
    )
}

private data class SearchMatch(
    val atom: MemoryAtom,
    val score: Int,
    val stableIndex: Int,
)

private data class ProposalReferences(
    val atomIds: Set<String>,
    val galaxyIds: Set<String>,
)

private fun archiveSearchScore(
    snapshot: UniverseSnapshot,
    atom: MemoryAtom,
    galaxyIds: List<String>,
    galaxyById: Map<String, UniverseGalaxy>,
    query: String,
): Int {
    val atomText = snapshot.searchTextByAtomId[atom.id].orEmpty()
    var score = matchScore(atomText, query, 700)
    galaxyIds.forEach { galaxyId ->
        val galaxy = galaxyById[galaxyId] ?: return@forEach
        score = maxOf(
            score,
            matchScore(galaxy.name.lowercase(Locale.ROOT), query, 620),
            snapshot.aliasesByGalaxy[galaxyId].orEmpty()
                .maxOfOrNull { alias ->
                    matchScore(alias.lowercase(Locale.ROOT), query, 600)
                } ?: 0,
        )
    }
    if (atom.pinned && score > 0) score += 10
    return score
}

private fun matchScore(
    text: String,
    query: String,
    base: Int,
): Int =
    when {
        text.isBlank() -> 0
        text == query -> base + 80
        text.startsWith(query) -> base + 50
        text.contains(query) -> base
        else -> 0
    }

private fun activeOverlaps(
    snapshot: UniverseSnapshot,
    reviewGalaxyId: String,
): List<ArchiveGalaxyOverlap> {
    val reviewMembers = snapshot.membersByGalaxy[reviewGalaxyId].orEmpty().toSet()
    return snapshot.activeGalaxies.map { galaxy ->
        ArchiveGalaxyOverlap(
            galaxyId = galaxy.id,
            galaxyName = galaxy.name,
            overlap =
            jaccard(
                reviewMembers,
                snapshot.membersByGalaxy[galaxy.id].orEmpty().toSet(),
            ),
        )
    }.sortedWith(compareByDescending<ArchiveGalaxyOverlap> { it.overlap }.thenBy { it.galaxyName })
}

private fun nearestActiveOverlap(
    snapshot: UniverseSnapshot,
    reviewGalaxyId: String,
): Pair<UniverseGalaxy, Double>? {
    val reviewMembers = snapshot.membersByGalaxy[reviewGalaxyId].orEmpty().toSet()
    var best: Pair<UniverseGalaxy, Double>? = null
    snapshot.activeGalaxies.forEach { galaxy ->
        val overlap =
            jaccard(
                reviewMembers,
                snapshot.membersByGalaxy[galaxy.id].orEmpty().toSet(),
            )
        if (best == null || overlap > best!!.second) {
            best = galaxy to overlap
        }
    }
    return best
}

private fun jaccard(
    left: Set<String>,
    right: Set<String>,
): Double {
    if (left.isEmpty() && right.isEmpty()) return 0.0
    val union = left + right
    if (union.isEmpty()) return 0.0
    return left.intersect(right).size.toDouble() / union.size.toDouble()
}

private fun pendingProposalReferences(
    proposals: List<UniverseProposal>,
): ProposalReferences {
    val atomIds = linkedSetOf<String>()
    val galaxyIds = linkedSetOf<String>()

    proposals.forEach { proposal ->
        val payload =
            runCatching { Json.parseToJsonElement(proposal.payloadJson) as? JsonObject }
                .getOrNull()
        val basis =
            runCatching { Json.parseToJsonElement(proposal.basisJson) as? JsonObject }
                .getOrNull()

        payload?.stringArray("atomIds")?.let(atomIds::addAll)
        payload?.stringValue("oldAtomId")?.let(atomIds::add)
        payload?.stringValue("newAtomId")?.let(atomIds::add)
        (payload?.get("groups") as? JsonArray)?.forEach { element ->
            (element as? JsonObject)?.stringArray("atomIds")?.let(atomIds::addAll)
        }
        basis?.stringArray("memberIds")?.let(atomIds::addAll)

        payload?.stringArray("sourceIds")?.let(galaxyIds::addAll)
        payload?.stringValue("targetId")?.let(galaxyIds::add)
        (payload?.get("expectedRevisions") as? JsonObject)?.keys?.let(galaxyIds::addAll)
    }
    return ProposalReferences(atomIds = atomIds, galaxyIds = galaxyIds)
}

private fun JsonObject.stringValue(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

private fun JsonObject.stringArray(key: String): List<String> =
    (this[key] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }
        .orEmpty()

private const val MAX_MEMBERSHIP_DOTS = 3
private const val ARCHIVE_SEARCH_RESULT_LIMIT = 20
private const val RECENT_WINDOW_MILLIS = 30L * 24L * 60L * 60L * 1000L
private const val NEW_WINDOW_MILLIS = 7L * 24L * 60L * 60L * 1000L
private const val STATUS_ACTIVE = "ACTIVE"
private const val STATUS_REVIEW = "REVIEW"
private const val STATUS_ARCHIVED = "ARCHIVED"
