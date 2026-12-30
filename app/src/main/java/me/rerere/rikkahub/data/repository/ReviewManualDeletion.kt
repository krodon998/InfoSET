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

/** A direct user edit, not acceptance of the model's proposal. No worker or grant is created. */
internal suspend fun GalaxyReviews.deletePendingMemory(
    context: Context, displayed: ReviewProgress, note: ReviewNote, selected: MemoryAtom, expectedHomes: Set<String>,
    settings: SettingsStore, db: AppDatabase, atoms: AtomicMemoryRepository,
    archive: ConversationRepository, service: MemoryGalaxyService, editor: MemoryAtomEditService,
): PendingMemoryDeletion = GalaxyReviews.lock.withLock {
    fun stable(session: GalaxyReviews, report: ReviewProgress) =
        (report.done || report.paused) && !report.pauseRequested && report.uncertainWork == null &&
            report.scopedLedgerHold == null && GalaxyReviews.activity.value.keys.none { it.startsWith(session.name + "/") }
    currentCoroutineContext().ensureActive()
    withContext(NonCancellable) {
        val receipt = db.withTransaction {
            val live = requireNotNull(read())
            check(live == displayed && stable(this@deletePendingMemory, live) && note in live.notes)
            check(selected.id in note.allIds)
            val version = when (selected.id) {
                note.id -> note.version
                note.merge -> note.mergeVersion
                else -> note.extraDonors[selected.id]
            }
            check(version == selected.updatedAt)
            val current = settings.awaitLoaded()
            val owner = requireNotNull(current.getAssistantById(actor))
            check(owner.enableMemory && !owner.isSecretary && owner.memoryId == library)
            val fresh = requireNotNull(atoms.getAtom(library, selected.id))
            check(fresh.updatedAt == selected.updatedAt && fresh.reviewable() && !fresh.pinned &&
                fresh.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE)
            val excluded = current.assistants.filter { it.memoryId == library }.flatMap {
                archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() }
            }.toSet()
            val guard = RecallIntent("", excluded)
            check(fresh.id !in atoms.recallScopes(library) && fresh.id !in atoms.excludedSources(library, guard) &&
                !guard.maintenanceRestricted(fresh) && !guard.personal(fresh))
            val galaxies = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
            val homes = service.memberships(library, fresh.id).map { it.galaxyId }
            check(homes.toSet() == expectedHomes && live.ownsReviewMember(fresh.id, homes) && galaxies[source]?.let {
                it.status == "ACTIVE" && it.lockLevel != "FIXED"
            } == true && homes.all { id -> galaxies[id]?.let { it.status == "ACTIVE" && it.lockLevel != "FIXED" } == true })
            if (live.fullReview) check(note.id in authorizedFullReviewCandidates(
                this@deletePendingMemory, live, library, actor, settings, db, atoms, archive, setOf(note.id)).noteIds)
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
            check(touched.any { it.first.name == name } && touched.all { (session, report) -> stable(session, report) })
            val result = editor.delete(library, fresh.id, fresh.updatedAt, owner = actor.toString())
            check(result is MemoryAtomEditResult.Success)
            val receipt = result.operationId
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
