package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

/**
 * Refresh only the row changed by the current authorized Room transaction.
 * The pre-edit source fingerprint is rechecked against live original messages,
 * not against the new summary, so a revoked or edited source rolls the mutation
 * back. Source links may not be silently added or replaced by a rewrite/retag/move.
 * Caller must have checked operation grants and frozen membership before editing.
 */
internal suspend fun ReviewProgress.afterOwnMutation(
    before: MemoryAtom, beforeSources: Set<Pair<String, String>>,
    atoms: AtomicMemoryRepository, service: MemoryGalaxyService, library: String,
    session: GalaxyReviews, retired: Boolean = false,
): ReviewProgress {
    if (!fullReview) return this
    val id = before.id
    val original = requireNotNull(originalStamps[id]) { "整理来源缺失" }
    check(session.liveSources(listOf(before), mapOf(id to beforeSources))[id] == original) {
        "整理原话或授权已变化"
    }
    val current = requireNotNull(atoms.getAtom(library, id))
    if (retired) {
        check(current.state == MemoryAtomState.TOMBSTONED)
        return copy(
            ledgerIds = ledgerIds.filterNot { it == id },
            versions = versions - id, stamps = stamps - id, frozenMembers = frozenMembers - id,
            originalStamps = originalStamps - id, provenOrigins = provenOrigins - id,
            nextPassAnchors = nextPassAnchors - id, ledgerCursor = 0, ledgerVerifiedCount = 0,
        )
    }
    val liveSources = atoms.sourcesOf(library, id).toSet()
    check(current.state == before.state && current.state != MemoryAtomState.TOMBSTONED && current.sourceKind == before.sourceKind &&
        current.sourceRef == before.sourceRef && current.sourceExcerpt == before.sourceExcerpt &&
        liveSources == beforeSources) { "整理来源链接已变化" }
    // An earlier verified merge can have a capped display excerpt; allow only that
    // already-verified lineage to survive a change to this same row.
    val rebound = requireNotNull(session.liveSources(listOf(current), mapOf(id to liveSources),
        justMerged = setOf(id))[id]) { "整理原话核对失败" }
    val members = service.memberships(library, id).map { it.galaxyId }.toSet()
    check(frozenMembers[id].isNullOrEmpty() || members.isNotEmpty()) { "整理不得让已有归属的原子成为漂流星" }
    val stamp = reviewIdentity(current, source, members, liveSources).stamp
    return copy(
        versions = versions + (id to current.updatedAt),
        stamps = stamps + (id to stamp),
        frozenMembers = frozenMembers + (id to members),
        originalStamps = originalStamps + (id to rebound),
        provenOrigins = provenOrigins + (id to ReviewOriginReceipt(
            segmentEvidenceVersion(current, liveSources, "library"), rebound)),
        ledgerIds = (ledgerIds + id).distinct(),
        ledgerCursor = 0, ledgerVerifiedCount = 0,
    )
}
