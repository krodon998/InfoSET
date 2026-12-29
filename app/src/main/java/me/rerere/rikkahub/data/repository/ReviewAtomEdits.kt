package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditDraft
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.MemoryAtom

/** Keep the ordinary editor's CAS/field validation, and capture its actual
 * before/after revisions and memberships in the historical batch undo format.
 * Its own update/delete receipt cannot be passed off as a batch receipt. */
internal suspend fun AtomMergeService.reviewAtomEdit(
    library: String, before: MemoryAtom, editor: MemoryAtomEditService,
    rewrite: String? = null, tags: List<String>? = null, retire: Boolean = false,
    reviewActor: String? = null,
): String {
    require(listOf(rewrite != null, tags != null, retire).count { it } == 1)
    return editReviewSelection(library, listOf(before.id)) {
        val result = if (retire) editor.delete(library, before.id, before.updatedAt) else
            editor.update(library, before.id, before.updatedAt, MemoryAtomEditDraft.from(before).copy(
                statement = rewrite ?: before.statement, tags = tags ?: before.tags), reviewActor = reviewActor)
        check(result is MemoryAtomEditResult.Success)
    }
}

/** A validated edit and transfer commit together or roll back together. The
 * caller must check all action grants, original proof and the destination,
 * and must never pass an unverified model rewrite here. */
internal suspend fun AtomMergeService.reviewCompoundEdit(
    library: String, before: MemoryAtom, editor: MemoryAtomEditService,
    rewrite: String?, tags: List<String>?, transfer: (suspend () -> Unit)?,
    reviewActor: String? = null,
): String {
    require(listOf(rewrite != null, tags != null, transfer != null).count { it } >= 2)
    require(rewrite == null || rewrite.isNotBlank() && rewrite != before.statement)
    require(tags == null || tags.size in 1..12 && tags != before.tags)
    return editReviewSelection(library, listOf(before.id)) {
        if (rewrite != null || tags != null) {
            val result = editor.update(library, before.id, before.updatedAt,
                MemoryAtomEditDraft.from(before).copy(statement = rewrite ?: before.statement,
                    tags = tags ?: before.tags), reviewActor = reviewActor)
            check(result is MemoryAtomEditResult.Success)
        }
        transfer?.invoke()
    }
}

internal val ReviewNote.isCompoundEdit: Boolean get() =
    merge == null && retireReason == null &&
        listOf(rewrite != null, tags != null, destination != null).count { it } >= 2

internal fun ReviewProgress.recordReviewCompound(
    note: ReviewNote, receipt: String, originalProof: String?,
): ReviewProgress {
    require(note.isCompoundEdit && receipt.isNotBlank() && receipt !in receipts)
    val parts = buildList {
        if (note.rewrite != null) add("rewrite")
        if (note.tags != null) add("retag")
        if (note.destination != null) add("move")
    }.toSet()
    return copy(rewritten = rewritten + if ("rewrite" in parts) 1 else 0,
        tagged = tagged + if ("retag" in parts) 1 else 0,
        placed = placed + if ("move" in parts) 1 else 0,
        receipts = receipts + receipt,
        changes = listOf(ReviewChange(note.id, "已组合更新", receipt, operation = "memory_atom_batch",
            originalProof = originalProof, compoundActions = parts)) + changes)
}

internal suspend fun reviewAtomEditProof(
    session: GalaxyReviews, p: ReviewProgress, atom: MemoryAtom,
    atoms: AtomicMemoryRepository, library: String,
): String? = p.originalStamps[atom.id] ?: session.liveSources(listOf(atom),
    mapOf(atom.id to atoms.sourcesOf(library, atom.id).toSet()))[atom.id]

/** Record only a committed batch receipt. Keep counters and per-operation
 * history identical for automatic and explicitly confirmed edits. */
internal fun ReviewProgress.recordReviewAtomEdit(
    atomId: String, action: String, receipt: String, originalProof: String?,
): ReviewProgress {
    require(receipt.isNotBlank() && receipt !in receipts &&
        action in setOf("已改写", "已移除", "已更新标签"))
    return copy(
        rewritten = rewritten + if (action == "已改写") 1 else 0,
        retired = retired + if (action == "已移除") 1 else 0,
        tagged = tagged + if (action == "已更新标签") 1 else 0,
        receipts = receipts + receipt,
        changes = listOf(ReviewChange(atomId, action, receipt, operation = "memory_atom_batch",
            originalProof = originalProof)) + changes,
    )
}

/** The UI calls this only upon deliberate withdrawal from the settled or paused
 * history, under the session lock and a Room transaction. A restored atom must
 * not revive a hidden/edited original, stale revision or newly locked home. */
internal suspend fun ReviewProgress.undoReviewedAtomEdit(
    item: ReviewChange, session: GalaxyReviews, merge: AtomMergeService,
    atoms: AtomicMemoryRepository, service: MemoryGalaxyService, db: AppDatabase, library: String,
): ReviewProgress {
    check((done || paused) && item in changes && item.isAtomEdit && item.canUndo)
    suspend fun validate(revision: AtomRevision) {
        val atom = revision.atom
        check(atom.id == item.atomId && atom.memoryId == library && revision.scope == "library" &&
            !RecallIntent("").maintenanceRestricted(atom))
        val homes = service.memberships(library, atom.id).map { it.galaxyId }
        val rows = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
        check(homes.all { rows[it]?.let { g -> g.status == "ACTIVE" && g.lockLevel != "FIXED" } == true })
        if (atom.sourceKind in setOf("CHAT", "MANUAL") || revision.sources.any { it.first == "CHAT" || it.first == "MANUAL" }) {
            // The old excerpt may be a previously verified capped synthesis;
            // only the exact saved fingerprint, never the display, grants reuse.
            check(item.originalProof != null && session.liveSources(listOf(atom),
                mapOf(atom.id to revision.sources), justMerged = setOf(atom.id))[atom.id] == item.originalProof) {
                "原话或授权已经改变，不能撤回到旧记忆"
            }
        } else {
            // Do not restore foreign/imported provenance whose live proof is unknown.
            check(item.originalProof == null && revision.sources.all { (kind, ref) ->
                kind == "MANUAL" && atom.sourceKind == "MANUAL" && ref == atom.id
            })
            if (revision.sources.isNotEmpty()) check(db.daddyHomeDao().hasManualAtomCreation(
                library, atom.id, session.actor.toString()))
        }
    }
    val undo = merge.undoReviewAtomEdit(library, item.receipt, ::validate)
    val next = withUndo(item, undo)
    val id = item.atomId
    val restored = atoms.revision(library, id)
    check(restored.atom.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED)
    validate(restored)
    if (!fullReview) return next
    // Restoring a full-review atom (including a retired one) must re-authorize
    // exactly that restored fact, not certify edits made by another task.
    val proof = requireNotNull(item.originalProof)
    val members = service.memberships(library, id).map { it.galaxyId }.toSet()
    val ledger = (ledgerIds + id).distinct()
    return next.copy(
        versions = versions + (id to restored.atom.updatedAt),
        stamps = stamps + (id to reviewIdentity(restored.atom, source, members, restored.sources).stamp),
        frozenMembers = frozenMembers + (id to members),
        originalStamps = originalStamps + (id to proof),
        provenOrigins = provenOrigins + (id to ReviewOriginReceipt(
            segmentEvidenceVersion(restored.atom, restored.sources, "library"), proof)),
        ledgerIds = ledger,
        ledgerCursor = if (done) ledger.size else 0,
        ledgerVerifiedCount = if (done) (ledgerVerifiedCount + if (id !in ledgerIds) 1 else 0)
            .coerceAtMost(ledger.size) else 0,
    )
}
