package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

internal class ReviewHistoryUndoUnavailable(message: String) : IllegalStateException(message)

/** Capture actual authorized originals immediately before the reversible transaction;
 * an old progress stamp alone is not proof for every row affected by a merge. */
internal suspend fun reviewHistoryProofs(
    session: GalaxyReviews, atoms: AtomicMemoryRepository, library: String, selected: List<MemoryAtom>,
): Map<String, String> {
    require(session.library == library)
    val rows = selected.distinctBy { it.id }.map { requireNotNull(atoms.getAtom(library, it.id)) }
    val edges = rows.associate { it.id to atoms.sourcesOf(library, it.id).toSet() }
    val verified = session.liveSources(rows, edges)
    // Do not imply a partial set can authorize complete snapshot restoration.
    return verified.takeIf { it.keys == rows.map { row -> row.id }.toSet() }.orEmpty()
}

internal fun ReviewProgress.bindHistoryProofs(receipt: String, proofs: Map<String, String>) =
    copy(changes = changes.map { if (it.receipt == receipt) it.copy(priorProofs = proofs) else it })

/** The authenticated, freshly read history identifies the receipt; the actual
 * encrypted snapshot identifies affected rows. Every prior source and both sets
 * of memberships must still be valid inside the Room restore transaction. */
internal suspend fun ReviewProgress.undoReviewedMergeOrMove(
    item: ReviewChange, session: GalaxyReviews, merge: AtomMergeService,
    atoms: AtomicMemoryRepository, service: MemoryGalaxyService, db: AppDatabase, library: String,
): ReviewProgress = db.withTransaction {
    check((done || paused) && session.library == library && session.source == source && session.readRun(run) == this@undoReviewedMergeOrMove && session.read()?.let { it.done || it.paused } == true &&
        item in changes && item.canUndo && !item.isAtomEdit)
    val action = when {
        item.action == "已拆分" && item.undoAction == "memory_atom_split" -> "memory_atom_split"
        item.action == "已合并" && item.undoAction == "memory_atom_merge" -> "memory_atom_merge"
        (item.action.startsWith("移到「") || item.action == "已组合更新") && item.undoAction == "memory_atom_batch" -> "memory_atom_batch"
        else -> throw ReviewHistoryUndoUnavailable("此历史操作没有可核对的恢复回执，未改动记忆。")
    }
    val split = action == "memory_atom_split"
    if (split && (item.splitChildIds.size != 1 || item.atomId in item.splitChildIds))
        throw ReviewHistoryUndoUnavailable("拆分回执缺少子原子范围，未恢复旧记忆。")
    if (item.priorProofs.isEmpty() || item.atomId !in item.priorProofs)
        throw ReviewHistoryUndoUnavailable("旧回执缺少完整原话证明，未恢复旧记忆。")
    val receipt = db.daddyHomeDao().atomOperationReceipt(library, DADDY_ACTOR_ID, item.receipt)
    if (receipt == null || receipt.targetRef != item.atomId || receipt.action != action || receipt.result != "SUCCEEDED")
        throw ReviewHistoryUndoUnavailable("回执或记忆库已变化，未恢复旧记忆。")
    suspend fun validate(revision: AtomRevision, previous: List<me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity>,
        expectedProof: String? = item.priorProofs[revision.atom.id]) {
        val atom = revision.atom
        if (atom.memoryId != library || revision.scope != "library" || atom.state == MemoryAtomState.TOMBSTONED ||
            RecallIntent("").maintenanceRestricted(atom))
            throw ReviewHistoryUndoUnavailable("记忆范围或状态已变化，未恢复旧记忆。")
        val homes = previous + db.memoryGalaxyDao().getMembershipsForAtom(atom.id)
        for (home in homes) {
            val galaxy = db.memoryGalaxyDao().getGalaxy(home.galaxyId)
            if (home.locked || galaxy?.let { it.memoryId == library && it.status == "ACTIVE" && it.lockLevel != "FIXED" } != true)
                throw ReviewHistoryUndoUnavailable("原归属已归档、固定或锁定，未恢复旧记忆。")
        }
        val expected = expectedProof
        val actual = session.liveSources(listOf(atom), mapOf(atom.id to revision.sources),
            justMerged = setOf(atom.id))[atom.id]
        if (expected == null || expected != actual)
            throw ReviewHistoryUndoUnavailable("原话或授权已变化，未恢复旧记忆。")
    }
    val validatedIds = linkedSetOf<String>()
    val undo = try {
        val validateSaved: suspend (MergeAtomState) -> Unit = { saved ->
            validate(saved.revision, saved.memberships)
            validatedIds += saved.revision.atom.id
        }
        if (split) merge.undoReviewSplit(library, item.receipt, validateSaved) { saved ->
            val id = saved.revision.atom.id
            check(id == item.atomId || id in item.splitChildIds)
            validate(saved.revision, saved.memberships, originalStamps[id])
        } else merge.undoReviewMergeOrMove(library, item.receipt, action, validateSaved)
    } catch (e: CancellationException) { throw e }
    catch (e: ReviewHistoryUndoUnavailable) { throw e }
    catch (_: IllegalStateException) {
        throw ReviewHistoryUndoUnavailable("本轮回执上的记忆、来源或归属已变化，未恢复旧记忆。")
    } catch (_: IllegalArgumentException) {
        throw ReviewHistoryUndoUnavailable("回执快照已不完整，未恢复旧记忆。")
    }
    // An already committed undo can be replayed by the history checkpoint, never
    // by writing its old snapshot again. The live originals are still verified.
    if (validatedIds.isNotEmpty() && validatedIds != item.priorProofs.keys)
        throw ReviewHistoryUndoUnavailable("回执中的原子范围不完整，未恢复旧记忆。")
    val restored = item.priorProofs.keys.associateWith { id ->
        atoms.revision(library, id).also { validate(it, emptyList()) }
    }
    val next = withUndo(item, undo)
    if (!fullReview) return@withTransaction next
    val members = restored.keys.associateWith { id -> service.memberships(library, id).map { it.galaxyId }.toSet() }
    val ledger = (ledgerIds.filterNot { it in item.splitChildIds } + restored.keys).distinct()
    next.affectedBy(members.values.flatten()).copy(
        versions = (versions - item.splitChildIds) + restored.mapValues { it.value.atom.updatedAt },
        stamps = (stamps - item.splitChildIds) + restored.mapValues { (id, revision) ->
            reviewIdentity(revision.atom, source, members.getValue(id), revision.sources).stamp
        },
        frozenMembers = (frozenMembers - item.splitChildIds) + members,
        originalStamps = (originalStamps - item.splitChildIds) + item.priorProofs,
        provenOrigins = (provenOrigins - item.splitChildIds) + restored.mapValues { (id, revision) -> ReviewOriginReceipt(
            segmentEvidenceVersion(revision.atom, revision.sources, "library"), item.priorProofs.getValue(id)) },
        ledgerIds = ledger,
        ledgerCursor = if (done) ledger.size else 0,
        ledgerVerifiedCount = if (done) ledger.size else 0,
        nextPassAnchors = nextPassAnchors - restored.keys - item.splitChildIds,
    )
}
