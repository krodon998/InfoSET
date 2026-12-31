package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.MemoryAtom

internal data class PendingMemoryDeletion(val receipt: String, val historySaved: Boolean)

private inline fun pendingDeleteCheck(value: Boolean, reason: () -> String) {
    if (!value) throw ReviewHistoryUndoUnavailable(reason())
}

/** A direct user edit, not acceptance of the model's proposal. No worker or grant is created. */
internal suspend fun GalaxyReviews.deletePendingMemory(
    context: Context, displayed: ReviewProgress, note: ReviewNote, selected: MemoryAtom, expectedHomes: Set<String>,
    settings: SettingsStore, db: AppDatabase, atoms: AtomicMemoryRepository,
    archive: ConversationRepository, service: MemoryGalaxyService, editor: MemoryAtomEditService,
): PendingMemoryDeletion = GalaxyReviews.lock.withLock {
    currentCoroutineContext().ensureActive()
    withContext(NonCancellable) {
        val receipt = db.withTransaction {
            val live = requireNotNull(read())
            pendingDeleteCheck(live.run == displayed.run && note in displayed.notes && note in live.notes) { "这条建议已变化，请重新选择。" }
            pendingDeleteCheck(allowsLocalPendingAction(live, note.allIds.toSet())) { "这条记忆与尚未核对的批次有关，请先核对该批。" }
            check(selected.id in note.allIds)
            val version = when (selected.id) {
                note.id -> note.version
                note.merge -> note.mergeVersion
                else -> note.extraDonors[selected.id]
            }
            pendingDeleteCheck(version == selected.updatedAt) { "记忆版本已变化，请重新选择。" }
            val current = settings.awaitLoaded()
            val owner = requireNotNull(current.getAssistantById(actor))
            check(owner.enableMemory && !owner.isSecretary && owner.memoryId == library)
            val fresh = requireNotNull(atoms.getAtom(library, selected.id))
            pendingDeleteCheck(fresh.updatedAt == selected.updatedAt && fresh.reviewable() && !fresh.pinned &&
                fresh.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) { "这条记忆已变化或受保护，未删除。" }
            val excluded = current.assistants.filter { it.memoryId == library }.flatMap {
                archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() }
            }.toSet()
            val guard = RecallIntent("", excluded)
            pendingDeleteCheck(fresh.id !in atoms.recallScopes(library) && fresh.id !in atoms.excludedSources(library, guard) &&
                !guard.maintenanceRestricted(fresh) && !guard.personal(fresh)) { "这条记忆或原话的授权范围不允许在此删除。" }
            val galaxies = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
            val homes = service.memberships(library, fresh.id).map { it.galaxyId }
            pendingDeleteCheck(homes.toSet() == expectedHomes && live.ownsReviewMember(fresh.id, homes) && galaxies[source]?.let {
                it.status == "ACTIVE" && it.lockLevel != "FIXED"
            } == true && homes.all { id -> galaxies[id]?.let { it.status == "ACTIVE" && it.lockLevel != "FIXED" } == true }) { "星系归属已变化或受保护，请重新核对。" }
            // A native user delete does not execute the model's rewrite/move/merge.
            // Only the confirmed atom and its currently authorized originals are relevant;
            // stale destination revisions and other donor proposals cannot authorize or block it.
            // The native recycle transaction below verifies every selected source and owner.
            val affected = setOf(fresh.id)
            // Every current review sharing the physical library must release this exact stale atom.
            // Never touch a running overlapping report or mark its rejected proposal as retained.
            val sessions = current.assistants.filter { it.memoryId == library }.flatMap { assistant ->
                galaxies.keys.map { galaxy ->
                    if (assistant.id == actor && galaxy == source) this@deletePendingMemory
                    else GalaxyReviews(context, assistant.id, library, galaxy)
                }
            }.distinctBy { it.name }
            val touched = sessions.mapNotNull { session ->
                val report = session.read() ?: return@mapNotNull null
                if (report.historyOverlap(affected).isEmpty()) null else session to report
            }
            pendingDeleteCheck(touched.any { it.first.name == name } && touched.all { (session, report) -> session.allowsLocalPendingAction(report, affected, completedOnly = false) }) { "另一轮整理仍在处理这条记忆，请先暂停并核对关联批次。" }
            val result = try { editor.delete(library, fresh.id, fresh.updatedAt, owner = actor.toString()) }
            catch (e: IllegalArgumentException) { throw ReviewHistoryUndoUnavailable("原话或拥有者无法核对，未删除记忆；已完成的批次保留。") }
            pendingDeleteCheck(result is MemoryAtomEditResult.Success) { "原子版本已变化，未删除。" }
            val receipt = (result as MemoryAtomEditResult.Success).operationId
            // The native recycle receipt is the sole undo path; do not manufacture a second
            // batch receipt. Persist a conservative invalidation before the outer Room commit.
            for ((session, report) in touched) {
                check(session.read() == report)
                val updated = report.invalidateFromPastUndo(affected).let { invalidated ->
                    invalidated.copy(notes = invalidated.notes.filterNot { fresh.id in it.allIds },
                        prepared = invalidated.prepared?.filterNot { fresh.id in it.allIds })
                }
                session.save(updated)
                session.discardDisposition(listOf(fresh.id))
            }
            receipt
        }
        // Only an actual committed Room/audit/recycle receipt may enter history. A snapshot
        // failure after commit leaves deletion recoverable from native Recently Deleted.
        val historySaved = runCatching {
            val updated = requireNotNull(read())
            check(updated.run == displayed.run && updated.notes.none { selected.id in it.allIds })
            save(updated.copy(retired = updated.retired + 1, receipts = updated.receipts + receipt,
                changes = listOf(ReviewChange(selected.id, "已手动删除 · 可在最近删除恢复", receipt)) + updated.changes))
        }.isSuccess
        PendingMemoryDeletion(receipt, historySaved)
    }
}
