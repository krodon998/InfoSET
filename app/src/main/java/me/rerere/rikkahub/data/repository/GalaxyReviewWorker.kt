package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.withTransaction
import androidx.work.*
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditDraft
import me.rerere.rikkahub.data.memory.MemoryAtomEditResult
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.data.runtime.RuntimeExecutionWaitingException
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

internal class GalaxyReviews(context: Context, val actor: Uuid, val library: String, val source: String) {
    private val app = context.applicationContext
    private val id = UUID.nameUUIDFromBytes("$actor/$library/$source".toByteArray())
    private val dir = File(app.noBackupFilesDir, "galaxy-reviews")
    private val cache get() = EncryptedSnapshotStore(dir, ReviewProgress.serializer(), compress = true)
    val name = "galaxy-review/$id"
    private val index get() = EncryptedSnapshotStore(File(dir, "completed"), ReviewIndex.serializer(), compress = true)
    private fun previous() = try { index.read(id) } catch (_: java.io.FileNotFoundException) { ReviewIndex() }



    companion object {
        private val revisions = MutableStateFlow<Map<String, Long>>(emptyMap())
        val activity = MutableStateFlow<Map<String, String>>(emptyMap())
        // The lock only covers state transitions and local writes, never inference.
        val lock = Mutex()
    }

    val updates = revisions.map { it[name] ?: 0L }.distinctUntilChanged()
    private fun changed() {
        revisions.update { it + (name to ((it[name] ?: 0L) + 1L)) }
    }

    fun read(): ReviewProgress? = synchronized(revisions) {
        if (File(dir, "$id.snapshot").exists() || File(dir, "$id.snapshot.bak").exists())
            cache.read(id).also { check(it.source == source) } else null
    }

    fun save(value: ReviewProgress) = synchronized(revisions) {
        cache.write(id, value)
        changed()
    }

    fun tag(p: ReviewProgress) = "$name/${p.run}/${p.completed}/${p.ledgerCursor}/${p.decisionSteps}/${p.generation}"

    fun matches(tag: String, info: WorkInfo): Boolean = !info.state.isFinished && name in info.tags &&
        (tag in info.tags || (tag.endsWith("/0/0") && info.tags.none { it.startsWith("$name/") }))

    private val manager get() = WorkManager.getInstance(app)

    suspend fun enqueue(p: ReviewProgress, replace: Boolean = false) {
        check(!p.done && !p.paused)
        val request = OneTimeWorkRequestBuilder<GalaxyReviewWorker>().addTag(name).addTag(tag(p))
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .setInputData(workDataOf("actor" to actor.toString(), "library" to library, "source" to source,
                "run" to p.run, "completed" to p.completed, "ledger" to p.ledgerCursor,
                "decision" to p.decisionSteps, "generation" to p.generation)).build()
        // Wait for the database commit before the UI can try to repair an orphan.
        val policy = if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE
        manager.enqueueUniqueWork(name, policy, request).await()
    }

    suspend fun recoverIfIdle(p: ReviewProgress) = lock.withLock {
        if (p.done || p.paused || read() != p) return@withLock
        val key = tag(p)
        if (manager.getWorkInfosByTagFlow(name).first().none { matches(key, it) }) enqueue(p)
    }

    suspend fun start(row: MemoryGalaxy, page: List<MemoryAtom>, offset: Int, portion: Int,
        remaining: List<String>, scopes: Set<String>, home: DaddyHomeRepository, allowDelete: Boolean = false,
        full: Boolean = false, catalog: List<MemoryGalaxy> = listOf(row), promptVersion: String = "",
        evidence: Map<String, Set<Pair<String, String>>> = emptyMap()) = lock.withLock {
        check(read() == null && row.id == source && row.memoryId == library)
        val eligible = page.filter { it.id !in scopes && it.id in row.atomIds && it.memoryId == library }
        require(eligible.isNotEmpty())
        val policy = me.rerere.rikkahub.data.ai.memoryStamp("v1/$allowDelete/$promptVersion/" +
            catalog.filter { it.memoryId == library }.sortedBy { it.id }.joinToString("\n") {
                listOf(it.id, it.name, it.description, it.status, it.lockLevel).joinToString("\u0000")
            })
        val memberships = membershipIds(catalog)
        val keys = eligible.map { atom ->
            reviewIdentity(atom, source, memberships[atom.id].orEmpty(), evidence[atom.id].orEmpty())
        }
        val selected = incrementalReview(keys, if (full) ReviewIndex() else previous(), policy)
        val ready = reviewOrder(eligible.filter { it.id in selected })
        val initial = ReviewProgress(UUID.randomUUID().toString(), source, row.revision,
            ready.map { it.id }, offset, portion, versions = ready.associate { it.id to it.updatedAt },
            nextIds = remaining, skipped = page.size - eligible.size, pendingDecision = true, allowDelete = allowDelete,
            reviewPolicy = policy, reused = eligible.size - ready.size,
            stamps = keys.filter { it.id in selected }.associate { it.id to it.stamp },
            followNewMembers = portion == Int.MAX_VALUE && offset == 0 && remaining.isEmpty(),
            observedStamps = keys.associate { it.id to it.stamp }, affectedGalaxyIds = setOf(source))
        // An empty batch may still have removals to propagate. Ledger publication checks its own basis.
        // Starting the disclosed review authorizes only this immutable selection, never the global tools.
        home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", initial.run,
            expiresAt = System.currentTimeMillis() + 86_400_000L)
        save(initial)
        enqueue(initial)
    }

    suspend fun pause(run: String, pause: Boolean, home: DaddyHomeRepository) = lock.withLock {
        val old = requireNotNull(read())
        check(old.run == run && !old.done)
        if (pause && !old.paused) {
            // The current request owns its existing generation until the commit boundary.
            // Pausing an active step must not discard an already-paid response.
            if (tag(old) in activity.value) {
                save(old.copy(pauseRequested = true))
            } else {
                save(old.pauseWith())
                manager.cancelUniqueWork(name).await()
            }
            return@withLock
        }
        if (!pause && old.pauseRequested) {
            save(old.copy(pauseRequested = false))
            return@withLock
        }
        if (old.paused == pause) {
            if (!pause && manager.getWorkInfosByTagFlow(name).first().none { matches(tag(old), it) }) enqueue(old)
            return@withLock
        }
        val p = old.copy(paused = false, pauseRequested = false, failure = "", generation = old.generation + 1)
        home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run,
            expiresAt = System.currentTimeMillis() + 86_400_000L)
        save(p)
        enqueue(p, replace = true)
    }

    // Called under the review lock after a confirmed edit or undo. A paused review stays paused.
    suspend fun saveAfterEdit(value: ReviewProgress, home: DaddyHomeRepository) {
        if (!value.done) {
            val old = requireNotNull(read())
            check(old.run == value.run)
            save(value.copy(editGeneration = old.editGeneration + 1))
            return
        }
        val updated = value.copy(pendingDecision = true, paused = false, failure = "",
            decisionSteps = 0, generation = value.generation + 1, globalDecisionDeferred = false)
        home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", value.run,
            expiresAt = System.currentTimeMillis() + 86_400_000L)
        save(updated)
        enqueue(updated)
    }

    fun clear(run: String, liveMembers: Set<String>? = null) = synchronized(revisions) {
        val old = requireNotNull(read())
        check(old.run == run && (old.done || old.paused))
        if (old.done && old.reviewPolicy.isNotEmpty()) {
            val excluded = old.notes.flatMapTo(hashSetOf()) { listOfNotNull(it.id, it.merge) }
            excluded += old.changes.map { it.atomId }
            val cache = previous()
            val members = liveMembers ?: (cache.stamps.keys + old.ids)
            index.write(id, cache.committed(old.reviewPolicy, members, old.ids,
                old.stamps.filterKeys { it in old.verified }, excluded))
        }
        cache.discard(id)
        changed()
    }
}

internal fun MemoryAtom.reviewable() = state != MemoryAtomState.TOMBSTONED &&
    extractableMemory(statement + tags.joinToString() + topic.orEmpty())

internal fun StarReview.note() = ReviewNote(atom.id, atom.updatedAt, move?.id, move?.revision,
    tags, merge?.id, merge?.updatedAt, rewrite, retireReason, mergeSummary, mergeKind)

internal fun ReviewNote.restore(atoms: Map<String, MemoryAtom>, rows: Map<String, MemoryGalaxy>): StarReview? {
    val a = atoms[id]?.takeIf { it.updatedAt == version && it.reviewable() } ?: return null
    val dest = destination?.let { rows[it]?.takeIf { g -> g.revision == destinationVersion &&
        g.status == "ACTIVE" && g.lockLevel != "FIXED" } ?: return null }
    val other = merge?.let { atoms[it]?.takeIf { b -> b.updatedAt == mergeVersion && b.reviewable() } ?: return null }
    if (mergeSummary != null && (other == null || synthesisText(a, other, mergeSummary, mergeKind) == null)) return null
    return StarReview(a, dest, tags, other, rewrite, retireReason, mergeSummary, mergeKind)
}

internal class GalaxyReviewWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params), KoinComponent {
    private val store by inject<SettingsStore>()
    private val db by inject<AppDatabase>()
    private val runtime by inject<RuntimeModelExecutor>()
    private val records by inject<MemoryRepository>()
    private val atoms by inject<AtomicMemoryRepository>()
    private val galaxies by inject<MemoryGalaxyRepository>()
    private val service by inject<MemoryGalaxyService>()
    private val home by inject<DaddyHomeRepository>()
    private val edit by inject<MemoryAtomEditService>()
    private val merge by inject<AtomMergeService>()
    private val maintenance by inject<DreamMaintenance>()
    private val archive by inject<ConversationRepository>()
    private val dreams by inject<MemoryConsolidationScheduler>()
    private val owner get() = Uuid.parse(requireNotNull(inputData.getString("actor")))
    private val library get() = requireNotNull(inputData.getString("library"))
    private val source get() = requireNotNull(inputData.getString("source"))
    private val session by lazy { GalaxyReviews(applicationContext, owner, library, source) }
    private fun current() = session.read()?.takeIf {
        it.accepts(inputData.getString("run"), inputData.getInt("completed", -1),
            inputData.getInt("ledger", 0), inputData.getInt("decision", 0), inputData.getInt("generation", 0))
    }

    private fun activity(p: ReviewProgress, label: String) {
        GalaxyReviews.activity.update { it + (session.tag(p) to label) }
    }

    private class ReviewExpired : Exception()

    private suspend fun checkAccess() {
        if (db.daddyHomeDao().findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
                "GALAXY_REVIEW", requireNotNull(inputData.getString("run")), System.currentTimeMillis()) == null)
            throw ReviewExpired()
        val actor = requireNotNull(store.awaitLoaded().getAssistantById(owner))
        check(actor.enableMemory && actor.atomizationModelEnabled && actor.memoryId == library)
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO +
        me.rerere.rikkahub.data.runtime.MemoryWork("review/" + inputData.getString("run"))) {
        var key: String? = null
        var decisionStart: ReviewProgress? = null
        try {
            val p = current() ?: return@withContext Result.success()
            key = session.tag(p)
            checkAccess()
            if (p.readyForDecision) {
                decisionStart = p
                activity(p, "等待同库任务")
                val outcome = dreams.publishScopedReviewStep(library, owner, source, p.affectedGalaxyIds) {
                    check(current()?.readyForDecision == true)
                    checkAccess()
                    activity(p, "正在汇总")
                }
                GalaxyReviews.lock.withLock {
                    val live = current() ?: return@withLock
                    checkAccess()
                    checkpoint(live.advanceDecision(p.decisionSteps, outcome.complete && live.editGeneration == p.editGeneration,
                        outcome.globalDeferred))
                }
                return@withContext Result.success()
            }
            if (p.bindingLedger) {
                finishLedger(p)
                return@withContext Result.success()
            }
            if (p.prepared == null) {
                activity(p, "正在复核")
                prepare(p)
            }
            activity(p, "正在保存")
            GalaxyReviews.lock.withLock {
                val live = current() ?: return@withLock
                if (live.prepared == null) return@withLock
                checkAccess()
                val next = applyPrepared(live)
                checkpoint(next)
            }
            Result.success()
        } catch (_: MemoryConsolidationScheduler.ReviewQueueBusy) {
            if (current() != null) Result.retry() else Result.success()
        } catch (stop: me.rerere.rikkahub.data.runtime.MemoryBudgetStop) {
            pauseAfterError(stop.message.orEmpty())
        } catch (_: ReviewExpired) {
            pauseAfterError("本轮整理授权已过期，点继续仅授权本轮。")
        } catch (_: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            pauseAfterError("本步处理超时，已保留进度。点继续从最近的进度重试。")
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            pauseAfterError("后台任务已中断，已保留进度。可继续重试。")
        } catch (e: RuntimeExecutionWaitingException) {
            pauseAfterError(e.guidance ?: reviewFailureReasons(e.failedAttempts.mapNotNull { it.failureReason },
                e.execution.waitingReason))
        } catch (e: Exception) {
            val previous = decisionStart
            if (previous != null && e is IllegalStateException) {
                val restarted = GalaxyReviews.lock.withLock {
                    val live = current()
                    if (live != null && live.readyForDecision && live.editGeneration != previous.editGeneration) {
                        checkAccess()
                        checkpoint(live.advanceDecision(previous.decisionSteps, false))
                        true
                    } else false
                }
                if (restarted) return@withContext Result.success()
            }
            pauseAfterError(reviewFailureReasons(emptyList(), when (e) {
                is java.net.UnknownHostException -> "network_dns"
                is java.net.SocketTimeoutException -> "network_timeout"
                is java.io.IOException -> "io_error"
                is IllegalStateException, is IllegalArgumentException, is NoSuchElementException -> "state_changed"
                else -> null
            }))
        } finally {
            key?.let { tag -> GalaxyReviews.activity.update { it - tag } }
        }
    }

    private suspend fun pauseAfterError(reason: String): Result {
        GalaxyReviews.lock.withLock {
            current()?.let { session.save(it.pauseWith(reason)) }
        }
        return Result.success()
    }

    private suspend fun checkpoint(next: ReviewProgress) {
        val old = current()
        var saved = next
        if (next.followNewMembers) {
            val rows = galaxies.observeAll(library).first()
            val row = rows.firstOrNull { it.id == source && it.status == "ACTIVE" }
            if (row != null) {
                val memberships = membershipIds(rows)
                val fixed = rows.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
                val scopes = atoms.recallScopes(library)
                val archived = store.awaitLoaded().assistants.filter { it.memoryId == library }
                    .flatMap { archive.observeBranchMetadata(it.id).first().mapNotNull { meta -> meta.join?.archiveId?.toString() } }.toSet()
                val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archived)
                val blocked = atoms.excludedSources(library, guard)
                val eligible = atoms.getAtoms(library).filter { it.id in row.atomIds && it.id !in fixed &&
                    it.id !in scopes && it.id !in blocked && it.reviewable() && !guard.maintenanceRestricted(it) }
                val edges = atoms.ledgerSourceEdges(library)
                val keys = eligible.map { reviewIdentity(it, source, memberships[it.id].orEmpty(), edges[it.id].orEmpty()) }
                val justCommitted = if (old != null && next.completed > old.completed) old.batch.filter {
                    it in next.verified || next.changes.any { change -> change.atomId == it }
                }.toSet() else emptySet()
                saved = saved.followTail(eligible, keys, justCommitted)
            }
        }
        if (saved.pauseRequested && !saved.done) saved = saved.pauseWith()
        session.save(saved)
        if (!saved.done) {
            if (!saved.paused) session.enqueue(saved)
            return
        }
        home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", saved.run)
        val sync = store.awaitLoaded().memorySync[library]
        if (!saved.globalDecisionDeferred && saved.changes.isNotEmpty() && sync?.canonicalWriteEnabled == true) {
            me.rerere.rikkahub.service.enqueueDreamSync(applicationContext, library)
        }
    }

    private suspend fun finishLedger(p: ReviewProgress) {
        activity(p, "等待同库任务")
        if (p.affectedGalaxyIds != null) {
            val verified = dreams.verifyReviewLedgerSelection(library) {
                val live = requireNotNull(current())
                checkAccess()
                activity(p, "核验原子来源")
                ledgerSelection(live)
            }
            GalaxyReviews.lock.withLock {
                val live = current() ?: return@withLock
                checkAccess()
                checkpoint(live.advanceLedger(p.ledgerCursor, writes = 0, verified = verified))
            }
            return
        }
        // A legacy in-flight run can finish its already-declared generic batches.
        var before = emptyMap<String, List<String>>()
        val result = dreams.afterGalaxyReviewRun(library, owner) {
            val live = requireNotNull(current())
            checkAccess()
            activity(p, "正在处理本批")
            before = membershipIds(galaxies.observeAll(library).first())
            ledgerSelection(live)
        }
        val after = membershipIds(galaxies.observeAll(library).first())
        val affected = result?.changedAtomIds.orEmpty().flatMap { before[it].orEmpty() + after[it].orEmpty() }.toSet()
        GalaxyReviews.lock.withLock {
            val live = current() ?: return@withLock
            checkAccess()
            checkpoint(live.affectedBy(affected).advanceLedger(p.ledgerCursor, result?.changedPaths?.size ?: 0))
        }
    }

    private suspend fun ledgerSelection(p: ReviewProgress): Set<String> {
        // Re-read after all moves/deletions. Never use a generated claim, stale source, or a pending correction.
        val rows = galaxies.observeAll(library).first()
        val row = rows.first { it.id == source && it.status == "ACTIVE" && it.lockLevel != "FIXED" }
        val excluded = rows.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
        excluded += atoms.recallScopes(library).keys
        excluded += p.notes.flatMap { listOfNotNull(it.id, it.merge) }
        val archived = store.awaitLoaded().assistants.filter { it.memoryId == library }
            .flatMap { archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() } }.toSet()
        val privacy = me.rerere.rikkahub.data.ai.RecallIntent("", archived)
        excluded += atoms.excludedSources(library, privacy)
        val memberships = membershipIds(rows)
        val proof = atoms.ledgerSourceEdges(library)
        return p.ledgerBatch.filterTo(linkedSetOf()) { id ->
            if (id !in row.atomIds || id in excluded) return@filterTo false
            val atom = atoms.getAtom(library, id) ?: return@filterTo false
            atom.state == MemoryAtomState.ACTIVE && atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE &&
                atom.negativeFeedbackCount == 0 && atom.reviewable() && !privacy.personal(atom) &&
                (p.changes.any { it.atomId == id && it.undo == null } ||
                    (atom.updatedAt == p.versions[id] && p.stamps[id]?.let { stamp ->
                        stamp == reviewIdentity(atom, source, memberships[id].orEmpty(), proof[id].orEmpty()).stamp
                    } != false))
        }
    }

    private suspend fun prepare(p: ReviewProgress) {
        val rows = galaxies.observeAll(library).first()
        val row = rows.first { it.id == source && it.status == "ACTIVE" && it.lockLevel != "FIXED" }
        val fixed = rows.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
        val scopes = atoms.recallScopes(library)
        val archivedWindows = store.awaitLoaded().assistants.filter { it.memoryId == library }
            .flatMap { archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() } }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archivedWindows)
        val archived = atoms.excludedSources(library, guard)
        val all = atoms.getAtoms(library).filterNot { it.id in archived || guard.maintenanceRestricted(it) }
        val byId = all.associateBy { it.id }
        val evidence = atoms.ledgerSourceEdges(library)
        val memberships = membershipIds(rows)
        val batch = p.batch.mapNotNull { byId[it] }.filter { atom ->
            atom.id in row.atomIds && atom.id !in fixed && atom.id !in scopes && atom.reviewable() &&
                atom.updatedAt == p.versions[atom.id] &&
                p.stamps[atom.id]?.let { stamp ->
                    stamp == reviewIdentity(atom, source, memberships[atom.id].orEmpty(), evidence[atom.id].orEmpty()).stamp
                } != false
        }
        val pairs = exactPairs(batch)
        val used = pairs.flatMapTo(hashSetOf()) { listOfNotNull(it.id, it.merge) }
        val remaining = batch.filter { it.id !in used }
        // Local duplicates can be resolved even when the provider has reached its limit.
        if (pairs.isNotEmpty()) GalaxyReviews.lock.withLock {
            val live = current()?.takeUnless { it.paused } ?: return
            checkAccess()
            val pendingIds = live.notes.flatMapTo(hashSetOf()) { listOfNotNull(it.id, it.merge) }
            val after = execute(live, pairs.filter { it.id !in pendingIds && (it.merge == null || it.merge !in pendingIds) })
            session.save(after)
        }
        if (current()?.paused != false) return
        val ledger = linkedSetOf<String>()
        val notes = if (remaining.isEmpty()) emptyList() else {
            val background = memoryReferences(all, scopes, emptySet(),
                remaining.joinToString(" ") { it.statement.take(320) }, p.batch.toSet() + fixed)
            val settings = store.awaitLoaded()
            val injection = me.rerere.rikkahub.data.ai.memoryStageContext(records,
                requireNotNull(settings.getAssistantById(owner)), "星系复核", settings = settings, atoms = atoms,
                archived = guard.excludedWindows, rows = if (pairs.isEmpty()) all else null)
            val unresolved = p.notes.flatMapTo(hashSetOf()) { listOfNotNull(it.id, it.merge) }
            val carry = p.carryIds.mapNotNull { byId[it] }.filter {
                it.id in row.atomIds && it.id !in fixed && it.id !in scopes && it.id !in unresolved && it.id !in used &&
                    it.state == MemoryAtomState.ACTIVE
            }.joinToString("\n") { it.statement.safePrefix(120) }
            withTimeout(240_000L) {
                auditGalaxy(runtime, store, owner, row, rows, remaining, (carry + "\n" + background).trim(),
                    ledger, injection).map { it.note() }
            }
        }
        GalaxyReviews.lock.withLock {
            val live = current() ?: return@withLock
            session.save(live.copy(prepared = notes, verified = live.verified + remaining.map { it.id }, skipped = live.skipped + p.batch.size - batch.size,
                carryIds = (ledger.toList().ifEmpty { remaining.map { it.id } }).takeLast(6),
                ledgerIds = (live.ledgerIds + ledger).distinct()))
        }
    }

    private suspend fun applyPrepared(p: ReviewProgress): ReviewProgress {
        val applied = execute(p, requireNotNull(p.prepared))
        return applied.advance(p.completed, emptyList(), 0)
    }

    private suspend fun execute(p: ReviewProgress, plans: List<ReviewNote>): ReviewProgress {
        var result = p
        for (note in plans) {
            currentCoroutineContext().ensureActive()
            result = try {
                db.withTransaction { act(result, note) }
            } catch (e: CancellationException) { throw e }
            catch (_: IllegalStateException) { result.copy(notes = result.notes + note) }
            catch (_: IllegalArgumentException) { result.copy(notes = result.notes + note) }
        }
        return result
    }

    private suspend fun act(p: ReviewProgress, note: ReviewNote): ReviewProgress {
        val rows = db.memoryGalaxyDao().getGalaxies(library).associateBy { it.id }
        val row = rows.getValue(source)
        check(row.status == "ACTIVE" && row.lockLevel != "FIXED")
        val scopes = atoms.recallScopes(library)
        val archivedWindows = store.awaitLoaded().assistants.filter { it.memoryId == library }
            .flatMap { archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() } }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archivedWindows)
        val archived = atoms.excludedSources(library, guard)
        val affected = listOfNotNull(note.id, note.merge)
        val members = affected.associateWith { id -> service.memberships(library, id).map { it.galaxyId } }
        fun skip() = p.copy(skipped = p.skipped + 1, mergeSkipped = p.mergeSkipped + if (note.merge == null) 0 else 1)
        fun ask() = p.copy(notes = p.notes + note)
        if (affected.any { id -> id !in p.batch || id in scopes || id in archived || source !in members.getValue(id) ||
                members.getValue(id).any { rows[it]?.lockLevel == "FIXED" } }) return skip()
        val a = atoms.getAtom(library, note.id)?.takeIf { it.updatedAt == note.version && it.reviewable() }
            ?: return skip()
        suspend fun proofMatches(atom: MemoryAtom): Boolean {
            if (guard.maintenanceRestricted(atom)) return false
            val stamp = p.stamps[atom.id] ?: return note.mergeSummary == null
            return stamp == reviewIdentity(atom, source, members.getValue(atom.id),
                atoms.sourcesOf(library, atom.id).toSet()).stamp
        }
        if (!proofMatches(a)) return skip()
        if (db.daddyHomeDao().findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
                "GALAXY_REVIEW", p.run, System.currentTimeMillis()) == null) throw ReviewExpired()
        val peer = note.merge?.let { id ->
            val b = atoms.getAtom(library, id)?.takeIf { it.updatedAt == note.mergeVersion && it.reviewable() }
                ?: return skip()
            if (!proofMatches(b)) return skip()
            if (a.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE ||
                b.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE) return skip()
            if (note.mergeSummary != null) {
                if (synthesisText(a, b, note.mergeSummary, note.mergeKind) == null) return skip()
                if (!autoSynthesizable(a, b, note.mergeSummary, note.mergeKind)) return ask()
            } else {
                if (a.occurredAt != b.occurredAt && !repeatedLedgerPreference(a, b)) return skip()
                if (a.occurredAt != b.occurredAt) return ask()
                if (!sameFact(a, b) && (a.statement.length > 800 || b.statement.length > 800)) return skip()
            }
            b
        }
        if (a.pinned || a.state != MemoryAtomState.ACTIVE || p.requiresDeleteApproval(note)) return ask()
        val operation = when {
            note.retireReason != null -> "retire"
            note.rewrite != null -> "rewrite"
            note.merge != null -> "merge"
            note.destination != null -> "move"
            note.tags != null -> "retag"
            else -> null
        }
        if (operation != null && !maintenance.operationEnabled(library, operation)) return ask()
        if (note.retireReason != null && members.getValue(a.id).size > 1) return ask()
        if (note.retireReason != null || note.rewrite != null) {
            val receipt = maintenance.review(library, owner, a, p.run, note) ?: return ask()
            val retire = note.retireReason != null
            return p.affectedBy(members.values.flatten()).copy(
                rewritten = p.rewritten + if (retire) 0 else 1,
                retired = p.retired + if (retire) 1 else 0,
                receipts = p.receipts + receipt,
                changes = listOf(ReviewChange(a.id, if (retire) "已移除" else "已改写", receipt,
                    operation = "memory_atom_batch")) + p.changes,
            )
        }
        val actor = UniverseActor.Aire(DADDY_ACTOR_ID)
        fun logged(next: ReviewProgress, action: String, vararg ids: String) = next.affectedBy(members.values.flatten()).copy(
            receipts = next.receipts + ids,
            changes = listOf(ReviewChange(a.id, action, ids.last())) + next.changes)
        return when {
            peer != null -> {
                val b = peer
                val text = if (note.mergeSummary != null)
                    synthesisText(a, b, note.mergeSummary, note.mergeKind) ?: return ask()
                else mergeText(a, b) ?: return ask()
                val linked = atoms.getAtoms(library).filter { it.id != a.id && it.id != b.id &&
                    it.state != MemoryAtomState.TOMBSTONED && b.id in it.relations }
                if (linked.any { it.pinned || it.id in scopes || service.memberships(library, it.id)
                        .any { m -> rows[m.galaxyId]?.lockLevel == "FIXED" } }) return ask()
                val receipt = merge.merge(library, a.id, listOf(b.id), text)
                val ledger = if (b.id in p.ledgerIds) (p.ledgerIds - b.id + a.id).distinct() else p.ledgerIds
                logged(p.copy(merged = p.merged + 1, ledgerIds = ledger), "已合并", receipt)
            }
            note.destination != null -> {
                val dest = rows[note.destination]?.takeIf { it.status == "ACTIVE" && it.lockLevel != "FIXED" &&
                    it.revision == note.destinationVersion } ?: return skip()
                // Reuse the review history's existing atom snapshot undo, so the
                // visible "撤回" action restores both memberships in one operation.
                val receipt = merge.editSelection(library, listOf(a.id)) {
                    service.transferMemberships(library, actor, listOf(a.id), source, dest.id,
                        row.revision, dest.revision, "星系复核归类")
                }
                p.affectedBy(members.values.flatten() + dest.id).copy(placed = p.placed + 1, receipts = p.receipts + receipt,
                    changes = listOf(ReviewChange(a.id, "移到「" + dest.name.take(18) + "」",
                        receipt, operation = "memory_atom_batch")) + p.changes)
            }
            note.tags != null -> {
                val tags = note.tags.distinct()
                if (tags == a.tags || tags.size > 12) return ask()
                val updated = edit.update(library, a.id, a.updatedAt, MemoryAtomEditDraft.from(a).copy(tags = tags),
                    reviewActor = DADDY_ACTOR_ID) as? MemoryAtomEditResult.Success ?: return skip()
                logged(p.copy(tagged = p.tagged + 1), "已更新标签", updated.operationId)
            }
            else -> ask()
        }
    }
}
