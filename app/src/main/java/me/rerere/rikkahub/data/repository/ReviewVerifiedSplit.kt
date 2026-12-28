package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.MemoryAtom

internal fun parseVerifiedSplitParts(raw: JsonElement?): List<AtomSplitPart>? {
    val rows = raw as? JsonArray ?: return null
    if (rows.size != 2) return null
    val parts = rows.map { row ->
        val obj = row as? JsonObject ?: return null
        if (obj.keys != setOf("quote", "interpretation")) return null
        fun text(key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.length in 4..240 && extractableMemory(it) }
        AtomSplitPart(text("quote") ?: return null, text("interpretation") ?: return null)
    }
    return parts.takeIf { it.map { p -> p.quote }.distinct().size == 2 }
}

internal data class ReviewedSplitReceipt(val receipt: String, val ids: List<String>,
    val priorProof: String, val currentProofs: Map<String, String>)

/** The user-confirmed candidate is the only write entry. Exact scoped proof is
 * re-read in the same transaction as parent CAS and child insertion. */
internal suspend fun ReviewProgress.commitVerifiedSplit(
    session: GalaxyReviews, proposal: StarReview, atoms: AtomicMemoryRepository,
    merge: AtomMergeService, service: MemoryGalaxyService, db: AppDatabase,
): ReviewedSplitReceipt = db.withTransaction {
    check(fullReview && session.read() == this@commitVerifiedSplit)
    val library = session.library
    val id = proposal.atom.id
    check(proposal.splitPieces.size == 2 && notes.singleOrNull { it.id == id } == proposal.note())
    val before = atoms.revision(library, id)
    check(before.atom == proposal.atom)
    val members = service.memberships(library, id).map { it.galaxyId }
    check(ownsReviewMember(id, members) &&
        stamps[id] == reviewIdentity(before.atom, source, members, before.sources).stamp)
    val original = requireNotNull(session.liveSources(listOf(before.atom), mapOf(id to before.sources))[id])
    check(original == originalStamps[id])
    val (receipt, ids) = merge.verifiedReviewSplit(library, before) { live ->
        check(session.liveSources(listOf(live.atom), mapOf(id to live.sources))[id] == original)
        session.liveSplitProof(live, proposal.splitPieces)
    }
    val revisions = ids.associateWith { atoms.revision(library, it) }
    val proof = session.liveSources(revisions.values.map { it.atom }, revisions.mapValues { it.value.sources },
        justMerged = ids.toSet())
    check(proof.keys == ids.toSet())
    ReviewedSplitReceipt(receipt, ids, original, proof)
}

internal suspend fun ReviewProgress.recordVerifiedSplit(
    result: ReviewedSplitReceipt, session: GalaxyReviews, atoms: AtomicMemoryRepository,
    service: MemoryGalaxyService,
): ReviewProgress {
    val target = result.ids.first()
    val library = session.library
    val revisions = result.ids.associateWith { atoms.revision(library, it) }
    val members = result.ids.associateWith { id -> service.memberships(library, id).map { it.galaxyId }.toSet() }
    val ledger = (ledgerIds + result.ids).distinct()
    return affectedBy(members.values.flatten()).copy(
        receipts = receipts + result.receipt,
        changes = listOf(ReviewChange(target, "已拆分", result.receipt, operation = "memory_atom_split",
            priorProofs = mapOf(target to result.priorProof), splitChildIds = result.ids.drop(1))) + changes,
        versions = versions + revisions.mapValues { it.value.atom.updatedAt },
        stamps = stamps + revisions.mapValues { (id, rev) ->
            reviewIdentity(rev.atom, source, members.getValue(id), rev.sources).stamp },
        originalStamps = originalStamps + result.currentProofs,
        frozenMembers = frozenMembers + members,
        provenOrigins = provenOrigins + revisions.mapValues { (id, rev) ->
            ReviewOriginReceipt(segmentEvidenceVersion(rev.atom, rev.sources, "library"), result.currentProofs.getValue(id)) },
        ledgerIds = ledger, ledgerCursor = if (done) ledger.size else 0,
        ledgerVerifiedCount = if (done) ledger.size else 0,
    )
}
