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

internal class NoReviewableOriginals : IllegalStateException("没有可核对的原话，原记忆未改动")

internal class GalaxyReviews(context: Context, val actor: Uuid, val library: String, val source: String) : KoinComponent {
    private val ledgerCoordinator by inject<MemoryConsolidationScheduler>()
    private val settingsStore by inject<SettingsStore>()
    private val archiveRepo by inject<ConversationRepository>()
    private val atomRepo by inject<AtomicMemoryRepository>()
    private val manualEditor by inject<MemoryAtomEditService>()
    private val app = context.applicationContext
    private val id = UUID.nameUUIDFromBytes("$actor/$library/$source".toByteArray())
    private val dir = File(app.noBackupFilesDir, "galaxy-reviews")
    private val cache get() = EncryptedSnapshotStore(dir, ReviewProgress.serializer(), compress = true)
    val name = "galaxy-review/$id"
    // A long merged excerpt is a 4,800-char *display* preview. A verified source
    // union may outlive this run; never use presence of a "merged" tag as evidence.
    private val originKey = UUID.nameUUIDFromBytes("v85/source/$actor/$library".toByteArray())
    private val originStore get() = EncryptedSnapshotStore(File(dir,"origins"), ReviewOriginReceipts.serializer(), compress = true)
    private fun origins() = try { originStore.read(originKey) } catch (_: java.io.FileNotFoundException) { ReviewOriginReceipts() }
    private val index get() = EncryptedSnapshotStore(File(dir, "completed"), ReviewIndex.serializer(), compress = true)
    private val pastRuns get() = EncryptedSnapshotStore(File(dir, "history-index"), ReviewRunArchive.serializer(), compress = true)
    private val past get() = EncryptedSnapshotStore(File(File(dir, "history"), id.toString()), ReviewProgress.serializer(), compress = true)
    fun priorRuns(): List<String> = try { pastRuns.read(id).runs } catch (_: java.io.FileNotFoundException) { emptyList() }
    fun readRun(run: String): ReviewProgress? {
        read()?.takeIf { it.run == run }?.let { return it }
        if (run !in priorRuns()) return null
        return past.read(UUID.fromString(run)).takeIf { it.run == run && it.source == source }
    }
    fun storePast(value: ReviewProgress) {
        require(value.done && value.source == source)
        past.write(UUID.fromString(value.run), value)
        val previousRuns = priorRuns()
        if (value.run !in previousRuns) pastRuns.write(id, ReviewRunArchive(listOf(value.run) + previousRuns))
        changed()
    }
    private fun previous() = try { index.read(id) } catch (_: java.io.FileNotFoundException) { ReviewIndex() }
    private val noChangeDispositions get() = ReviewDispositionStore(File(dir, "dispositions"), "$actor/$library/$source")
    fun reusableDisposition(basis: String, ids: List<String>) = noChangeDispositions.read(basis, ids)
    fun commitDisposition(ids: List<String>, proof: ReviewNoChangeDisposition) = noChangeDispositions.write(ids, proof)
    /** Explicit keep requires no destructive operation, database permission, or model call. */
    fun retainProposals(old: ReviewProgress, ids: Set<String>): ReviewProgress {
        check(old == read() && ids.isNotEmpty() && ids.all { id -> old.notes.any { it.id == id } })
        check(allowsLocalPendingAction(old, old.notes.filter { it.id in ids }.flatMap { it.allIds }.toSet())) {
            "这条建议关联尚未核对的请求，请先核对本批"
        }
        val kept = old.dismiss(ids)
        save(kept)
        for (page in kept.humanPages) page.retainedBy(kept.retainedProposalKeys)?.let { commitDisposition(page.ids, it) }
        return kept
    }
    fun discardDisposition(ids: List<String>) = noChangeDispositions.discard(ids)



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
        if (value.provenOrigins.isNotEmpty()) {
            val old = origins()
            if (value.provenOrigins.any { (id, proof) -> old.anchors[id] != proof })
                originStore.write(originKey, ReviewOriginReceipts(old.anchors + value.provenOrigins))
        }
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
        if (manager.getWorkInfosByTagFlow(name).first().none { matches(key, it) }) {
            if (p.uncertainWork != null) save(p.pauseForUncertain()) else enqueue(p)
        }
    }

    /** A ledger selects facts, not retrieval recency. Never reuse this signature as a mutation grant. */
    suspend fun liveLedgerSources(rows: List<MemoryAtom>, edges: Map<String, Set<Pair<String, String>>>,
        requireModelEnabled: Boolean, legacyStates: MutableMap<String,Set<String>>? = null): Map<String, String> {
        val proofs = mutableMapOf<String, String>()
        liveSources(rows.filterNot { it.state == MemoryAtomState.TOMBSTONED }, edges,
            requireModelEnabled = requireModelEnabled, ledgerProofs = proofs, ledgerLegacyStates = legacyStates)
        return proofs
    }

    suspend fun liveSources(rows: List<MemoryAtom>, edges: Map<String, Set<Pair<String, String>>>,
        justMerged: Set<String> = emptySet(), claimAuthors: MutableMap<String, ReviewClaimAttribution>? = null,
        requireModelEnabled: Boolean = true, legacyLocators: MutableMap<String, String>? = null,
        recoveredEvidence: MutableMap<String, String>? = null,
        evidenceClocks: MutableMap<String, kotlinx.serialization.json.JsonArray>? = null,
        ledgerProofs: MutableMap<String, String>? = null,
        ledgerLegacyStates: MutableMap<String,Set<String>>? = null,
        failureReasons: MutableMap<String, String>? = null): Map<String, String> {
        if (rows.isEmpty()) return emptyMap()
        val prefs = settingsStore.awaitLoaded()
        val assistant = prefs.getAssistantById(actor) ?: return emptyMap()
        if (assistant.memoryId != library || assistant.isSecretary || !assistant.enableMemory ||
            requireModelEnabled && !assistant.atomizationModelEnabled) return emptyMap()
        val windows = prefs.assistants.filter { it.memoryId == library }.flatMap { a ->
            archiveRepo.observeBranchMetadata(a.id).first().mapNotNull { it.join?.archiveId?.toString() }
        }.toSet()
        // Some older valid single-source rows predate explicit supplementary edges.
        val complete = rows.associate { atom ->
            val primary = atom.sourceKind?.let { kind -> atom.sourceRef?.let { kind to it } }
            atom.id to (edges[atom.id].orEmpty() + listOfNotNull(primary))
        }
        val byId = rows.associateBy { it.id }
        val cached = synchronized(revisions) { origins() }.anchors
        val backed = rows.mapNotNull { atom -> cached[atom.id]?.takeIf {
            it.basis == segmentEvidenceVersion(atom, complete.getValue(atom.id), "library")
        }?.let { atom.id to it.original } }.toMap()
        val verifiedAuthors = if (claimAuthors == null) null else mutableMapOf<String, ReviewClaimAttribution>()
        val recovered = if (recoveredEvidence == null) null else mutableMapOf<String, String>()
        val clocks = if (evidenceClocks == null) null else mutableMapOf<String, kotlinx.serialization.json.JsonArray>()
        val scopes = atomRepo.recallScopes(library, byId.keys)
        val chat = liveReviewSourceFingerprints(archiveRepo, prefs, assistant, rows, complete,
            scopes, windows, backed.keys + justMerged, verifiedAuthors, requireModelEnabled, legacyLocators, recovered, clocks, failureReasons)
        val manual = buildMap<String, String> {
            for (atom in rows) {
                if (atom.sourceKind != "MANUAL") continue
                val stamp = verifiedManualReviewOriginal(manualEditor, prefs, assistant, atom,
                    complete.getValue(atom.id), scopes, requireModelEnabled)
                if (stamp == null) { failureReasons?.set(atom.id, "手写来源凭据缺失或无效"); continue }
                put(atom.id, stamp)
            }
        }
        val temperatureCompatible = mutableSetOf<String>()
        val found = (chat + manual).mapValues { (id, raw) ->
            val row = byId.getValue(id)
            val base = raw + "/" + segmentEvidenceVersion(row, complete.getValue(id), "library") + "/"
            fun stamp(state: MemoryAtomState) = me.rerere.rikkahub.data.ai.memoryStamp(base +
                listOf(state, row.pinned, row.importance, row.negativeFeedbackCount, row.tags, row.relations))
            val actual = stamp(row.state)
            if (row.state != MemoryAtomState.TOMBSTONED && backed[id] != null &&
                listOf(MemoryAtomState.ACTIVE, MemoryAtomState.COOLING, MemoryAtomState.DORMANT)
                    .any { backed[id] == stamp(it) }) temperatureCompatible += id
            // Verify the saved lineage before producing any ledger signature. An existing anchor
            // may have been made at a different live temperature. Accept ONLY an exact historical
            // stamp with that temperature; source permissions, content, and all other inputs must match.
            if (ledgerProofs != null && row.state != MemoryAtomState.TOMBSTONED) {
                val original = backed[id]
                if (original == null || original == actual ||
                    listOf(MemoryAtomState.ACTIVE, MemoryAtomState.COOLING, MemoryAtomState.DORMANT)
                        .any { it != row.state && original == stamp(it) }) {
                    // Reuse prior ACTIVE page signatures without invalidating the whole library at upgrade.
                    ledgerProofs[id] = if (row.state == MemoryAtomState.ACTIVE) actual else stamp(MemoryAtomState.ACTIVE)
                    // Only requested for a legacy page with a matching completed local input index.
                    ledgerLegacyStates?.set(id,listOf(MemoryAtomState.ACTIVE,MemoryAtomState.COOLING,MemoryAtomState.DORMANT)
                        .mapTo(linkedSetOf()) { if (it == row.state) actual else stamp(it) })
                }
            }
            actual
        }
        // Previously truncated originals cannot be silently re-approved on a later sweep
        // after their source text, actor, or permission changed.
        return found.filter { (id, stamp) -> id in justMerged || id !in backed || backed[id] == stamp ||
            // Temperature is not a source permission. A previous exact lineage proof may
            // differ only in live temperature; retain the current temperature-specific stamp.
            (id in temperatureCompatible) }.also { valid ->
            (found.keys - valid.keys).forEach { failureReasons?.set(it, "已保存来源版本与现存来源不同") }
            claimAuthors?.putAll(verifiedAuthors.orEmpty().filterKeys(valid::containsKey))
            recoveredEvidence?.putAll(recovered.orEmpty().filterKeys(valid::containsKey))
            evidenceClocks?.putAll(clocks.orEmpty().filterKeys(valid::containsKey))
        }
    }

    internal suspend fun liveSplitProof(parent: AtomRevision, parts: List<AtomSplitPart>): VerifiedAtomSplit? {
        val atom = parent.atom
        if (atom.memoryId != library || atom.id !in liveSources(listOf(atom), mapOf(atom.id to parent.sources))) return null
        val ref = reviewChatReference(atom.sourceRef ?: return null) ?: return null
        val windowId = runCatching { Uuid.parse(ref.first) }.getOrNull() ?: return null
        val prefs = settingsStore.awaitLoaded()
        val header = archiveRepo.atomHeader(windowId) ?: return null
        val author = prefs.getAssistantById(header.assistantId)?.takeIf {
            it.memoryId == library && it.enableMemory && it.atomizationModelEnabled && !it.isSecretary
        } ?: return null
        val line = archiveRepo.withAtomMessages(windowId) { actual, keys, read ->
            if (actual.assistantId != author.id || keys.count { it == ref.second } != 1) null
            else read(keys.indexOf(ref.second)).evidenceLine(ref.first, author)
        } ?: return null
        return verifiedSplitCandidates(parent, line, parts)
    }

    suspend fun start(row: MemoryGalaxy, page: List<MemoryAtom>, offset: Int, portion: Int,
        remaining: List<String>, scopes: Set<String>, home: DaddyHomeRepository, allowDelete: Boolean = false,
        full: Boolean = false, catalog: List<MemoryGalaxy> = listOf(row), promptVersion: String = "",
        evidence: Map<String, Set<Pair<String, String>>> = emptyMap(), wholeLibrary: Boolean = false,
        replaceCompleted: ReviewProgress? = null, priorLiveMembers: Set<String>? = null) = lock.withLock {
        check(read() == replaceCompleted && (replaceCompleted == null || replaceCompleted.done) && row.id == source && row.memoryId == library && row.status == "ACTIVE" && row.lockLevel != "FIXED")
        require(!wholeLibrary || (full && offset == 0 && portion == Int.MAX_VALUE && remaining.isEmpty()))
        val members = membershipIds(catalog)
        val open = catalog.filter { it.memoryId == library && it.status == "ACTIVE" && it.lockLevel != "FIXED" }
            .mapTo(hashSetOf()) { it.id }
        val settings = settingsStore.awaitLoaded()
        val archiveIds = settings.assistants.filter { it.memoryId == library }
            .flatMap { archiveRepo.observeBranchMetadata(it.id).first().mapNotNull { b -> b.join?.archiveId?.toString() } }.toSet()
        val privacy = me.rerere.rikkahub.data.ai.RecallIntent("", archiveIds)
        val archived = atomRepo.excludedSources(library, privacy)
        val fullStart = if (full) fullReviewStartSelection(page, library, row.id, wholeLibrary, members, open,
            scopes + atomRepo.recallScopes(library).keys, archived, privacy) else null
        val candidates = fullStart?.candidates ?: page.distinctBy { it.id }.filter { atom -> atom.id !in scopes && atom.id !in archived &&
            atom.memoryId == library && (wholeLibrary || atom.id in row.atomIds) &&
            members[atom.id].orEmpty().all { it in open } && atom.reviewable() &&
            !privacy.maintenanceRestricted(atom) }
        // The UI may be showing a slightly older catalog; freeze actual local provenance
        // as well as member versions. Missing old/imported source material is never an automatic grant.
        val actualEvidence = if (full) atomRepo.ledgerSourceEdges(library, candidates.mapTo(hashSetOf()) { it.id }) else evidence
        val legacyLocators = mutableMapOf<String, String>()
        val recoveredEvidence = mutableMapOf<String, String>()
        val evidenceClocks = mutableMapOf<String, kotlinx.serialization.json.JsonArray>()
        val originalFailures = mutableMapOf<String, String>()
        val original = if (full) liveSources(candidates, actualEvidence, legacyLocators = legacyLocators,
            recoveredEvidence = recoveredEvidence, evidenceClocks = evidenceClocks, failureReasons = originalFailures) else emptyMap()
        val failureCounts = if (full) candidates.filter { it.id !in original && it.id !in legacyLocators }
            .groupingBy { originalFailures[it.id] ?: "来源不可核验或无权访问" }.eachCount() else emptyMap()
        val eligible = if (full) candidates.filter { it.id in original } else candidates
        val legacyLocatorCount = if (full) legacyLocators.keys.count { it !in original } else 0
        if (full && eligible.isEmpty()) {
            // A no-model receipt is locally completed, not a successful paid
            // review. It must not replace the old disposition index or grant
            // any excluded source access. Preserve the previous run's history.
            val breakdown = requireNotNull(fullStart).breakdown
            require(breakdown.requested > 0) { "所选范围没有原子，未创建新一轮复核。" }
            val local = ReviewProgress(UUID.randomUUID().toString(), source, row.revision, emptyList(), offset, portion,
                skipped = breakdown.requested, fullReview = true,
                wholeLibrary = wholeLibrary, unverifiableOriginals = candidates.size - legacyLocatorCount,
                legacyLocatorOnlyCount = legacyLocatorCount, originalFailureReasons = failureCounts,
                startBreakdown = breakdown, noModelResult = true, globalDecisionDeferred = true, bridgePlanned = true)
            if (replaceCompleted != null) {
                storePast(replaceCompleted)
                index.write(id, completionIndex(replaceCompleted, priorLiveMembers))
            }
            save(local)
            return@withLock
        }
        require(eligible.isNotEmpty())
        val policy = me.rerere.rikkahub.data.ai.memoryStamp("v3-complete-review-temperature/$allowDelete/$promptVersion/" +
            catalog.filter { it.memoryId == library }.sortedBy { it.id }.joinToString("\n") {
                listOf(it.id, it.name, it.description, it.status, it.lockLevel).joinToString("\u0000")
            })
        val memberships = membershipIds(catalog)
        val keys = eligible.map { atom ->
            reviewIdentity(atom, source, memberships[atom.id].orEmpty(), actualEvidence[atom.id].orEmpty())
        }
        val nextIndex = replaceCompleted?.let { completionIndex(it, priorLiveMembers) } ?: previous()
        val selected = incrementalReview(keys, if (full) ReviewIndex() else nextIndex, policy)
        val input = eligible.filter { it.id in selected }
        val destinations = catalog.filter { it.id in open && !privacy.sensitive(it.name) && extractableMemory(it.name) }
        val budget = if (full) reviewRouteBudget(settings, actor, row, destinations) else null
        val oversize = budget?.let { b -> input.filterNot { b.fits(reviewPageDemand(it, recoveredEvidence[it.id], evidenceClocks[it.id])) }.mapTo(mutableSetOf()) { it.id } }.orEmpty()
        val fitting = input.filterNot { it.id in oversize }
        if (full && input.isNotEmpty() && fitting.isEmpty()) throw IllegalStateException(
            "本轮 " + oversize.size + " 颗均超出当前复核上下文或输出预算，未发送请求。请到记忆模型设置提高输出上限或换用更大上下文。条目：" +
                oversize.take(8).joinToString { it.takeLast(8) })
        val pages = if (full) {
            val proofs = fitting.associate { it.id to semanticEvidence(it, actualEvidence[it.id].orEmpty(), null) }
            reviewCandidatePages(fitting, MemorySemanticIndex(app).reviewNeighbours(library, proofs), requireNotNull(budget), recoveredEvidence, evidenceClocks)
        } else emptyList()
        val ready = if (full) pages.flatten() else reviewOrder(input).map { it.id }
        val initial = ReviewProgress(UUID.randomUUID().toString(), source, row.revision,
            ready, offset, portion, versions = input.associate { it.id to it.updatedAt },
            nextIds = remaining, skipped = (fullStart?.breakdown?.requested ?: page.size) - eligible.size,
            pendingDecision = true, allowDelete = allowDelete,
            reviewPolicy = policy, reused = eligible.size - ready.size - oversize.size,
            oversizedIds = oversize, outputDeferredIds = oversize,
            stamps = keys.filter { it.id in selected }.associate { it.id to it.stamp },
            fullReview = full, wholeLibrary = wholeLibrary, originalStamps = original,
            transferCatalog = if (full) destinations.associate { it.id to it.name } else null,
            unverifiableOriginals = if (full) candidates.size - eligible.size - legacyLocatorCount else 0,
            legacyLocatorOnlyCount = legacyLocatorCount, originalFailureReasons = failureCounts,
            startBreakdown = fullStart?.breakdown ?: ReviewStartBreakdown(),
            frozenMembers = if (full) input.associate { it.id to memberships[it.id].orEmpty().toSet() } else emptyMap(),
            pageEnds = pages.runningFold(0) { sum, pageIds -> sum + pageIds.size }.drop(1),
            followNewMembers = !full && portion == Int.MAX_VALUE && offset == 0 && remaining.isEmpty(),
            observedStamps = keys.associate { it.id to it.stamp },
            affectedGalaxyIds = if (wholeLibrary) input.flatMapTo(mutableSetOf(source)) { memberships[it.id].orEmpty() } else setOf(source))
        // An empty batch may still have removals to propagate. Ledger publication checks its own basis.
        // Starting the disclosed review authorizes only this immutable selection, never the global tools.
        home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", initial.run,
            expiresAt = System.currentTimeMillis() + 86_400_000L)
        // A failed preflight must never erase the accessible previous round or its undo receipts.
        if (replaceCompleted != null) {
            storePast(replaceCompleted)
            index.write(id, nextIndex)
        }
        save(initial)
        enqueue(initial)
    }

    /** Explicitly continue only the completed run's deferred decision. No
     * candidate selection, paid audit page, or historical receipt is recreated. */
    suspend fun resumeDeferredDecision(shown: ReviewProgress, home: DaddyHomeRepository) = lock.withLock {
        val old = requireNotNull(read())
        check(old == shown && old.done && old.globalDecisionDeferred && !old.noModelResult &&
            old.outputDeferredIds.isEmpty() && old.uncertainRoomIds.isEmpty() &&
            old.historyInvalidatedIds.isEmpty() && old.nextPassAnchors.isEmpty() &&
            old.uncertainWork == null && old.scopedLedgerHold == null)
        val owner = requireNotNull(settingsStore.awaitLoaded().getAssistantById(actor))
        check(owner.enableMemory && owner.atomizationModelEnabled && !owner.isSecretary && owner.memoryId == library)
        val next = old.copy(pendingDecision = true, paused = false, pauseRequested = false,
            failure = "", globalDecisionDeferred = false, bridgePlanned = true, generation = old.generation + 1)
        home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", old.run,
            expiresAt = System.currentTimeMillis() + 86_400_000L)
        save(next)
        enqueue(next, replace = true)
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
            if (!pause && old.uncertainWork != null && tag(old) !in activity.value) {
                save(old.pauseForUncertain())
                return@withLock
            }
            if (!pause && manager.getWorkInfosByTagFlow(name).first().none { matches(tag(old), it) }) enqueue(old)
            return@withLock
        }
        check(old.scopedLedgerHold == null) { "先核对上次账本请求" }
        check(old.uncertainWork == null) { "上次请求或写入的结果需单独确认" }
        val p = old.copy(paused = false, pauseRequested = false, failure = "", generation = old.generation + 1)
        home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run,
            expiresAt = System.currentTimeMillis() + 86_400_000L)
        save(p)
        enqueue(p, replace = true)
    }

    /** Lock order matches ledger publication. Store consent before clearing the exact attempt:
     * a crash between the two encrypted files cannot clear a newer identical-looking request. */
    suspend fun resolveLedgerHold(run: String, displayed: me.rerere.rikkahub.data.ai.ScopedLedgerHold,
        home: DaddyHomeRepository) = ledgerCoordinator.withLedgerConfirmation(library) {
        lock.withLock {
            val p = requireNotNull(read())
            val held = requireNotNull(p.scopedLedgerHold)
            check(p.run == run && p.paused && p.readyForDecision &&
                held.key == displayed.key && held.receipt == displayed.receipt) { "账本状态已变化，请重新打开" }
            val store = me.rerere.rikkahub.data.ai.LedgerSnapshots(File(app.noBackupFilesDir, "memory-ledger-cursors"))
            val live = store.loadDispatch(held.key)
            check(live == held.receipt || (held.confirmed && live == null)) { "待核请求已变化；没有清除任何账单回执" }
            save(p.copy(scopedLedgerHold = held.copy(confirmed = true)))
            if (live != null) me.rerere.rikkahub.data.ai.LedgerDispatchUnconfirmed(store, held.key, held.receipt).clearAfterConfirmation()
            home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run,
                expiresAt = System.currentTimeMillis() + 86_400_000L)
            val next = p.copy(scopedLedgerHold = null, paused = false, pauseRequested = false,
                generation = p.generation + 1, failure = "")
            save(next)
            enqueue(next, replace = true)
        }
    }

    /** Never clear a crash fence using the ordinary resume button. */
    suspend fun resolveUncertain(run: String, retryModel: Boolean, home: DaddyHomeRepository) = lock.withLock {
        val old = requireNotNull(read())
        check(old.run == run && old.paused && old.uncertainWork != null)
        val next = if (retryModel) old.confirmUncertainModelRetry() else old.deferUncertainPage()
        if (next.done) {
            save(next)
            home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run)
        } else {
            home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run,
                expiresAt = System.currentTimeMillis() + 86_400_000L)
            save(next)
            enqueue(next, replace = true)
        }
    }

    // Called under the review lock after an explicitly confirmed edit. A paused review stays paused.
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

    /** Undo restores a local receipt. It is not consent to buy a new ledger or
     * decision request. Keep the changed scope resumable at the same cursor;
     * the normal explicit Continue action rechecks permission and budget. */
    fun saveAfterUndo(value: ReviewProgress) {
        val old = requireNotNull(read())
        check(old.run == value.run && (old.done || old.paused))
        val updated = if (old.done) value.copy(
            paused = true, pauseRequested = false, failure = "", pendingDecision = true,
            decisionSteps = 0, globalDecisionDeferred = false,
            generation = old.generation + 1, editGeneration = old.editGeneration + 1,
        ) else value.copy(paused = true, pauseRequested = false, editGeneration = old.editGeneration + 1)
        save(updated)
    }

    /** Caller holds GalaxyReviews.lock; do not enqueue or grant any paid work
     * after a historical local undo. Invalidate only reports whose frozen
     * selection or existing ledger actually includes the restored atoms. */
    internal suspend fun undoPastRun(shown: ReviewProgress, item: ReviewChange, merge: AtomMergeService,
        atoms: AtomicMemoryRepository, service: MemoryGalaxyService, db: AppDatabase): ReviewProgress {
        val current = requireNotNull(read())
        check(current.run != shown.run && shown.done && readRun(shown.run) == shown &&
            item in shown.changes && item.canUndo)
        val currentOwner = requireNotNull(settingsStore.awaitLoaded().getAssistantById(actor))
        check(currentOwner.memoryId == library && currentOwner.enableMemory && !currentOwner.isSecretary)
        fun stable(session: GalaxyReviews, report: ReviewProgress) =
            (report.done || report.paused) && !report.pauseRequested && report.uncertainWork == null &&
                report.scopedLedgerHold == null && activity.value.keys.none { it.startsWith(session.name + "/") }
        check(stable(this, current)) { "请先暂停当前复核并等待本批结束" }
        val affected = item.historyAffectedAtomIds()
        val sessions = db.memoryGalaxyDao().getGalaxies(library).map { g ->
            if (g.id == source) this else GalaxyReviews(app, actor, library, g.id)
        }.distinctBy { it.source }
        val touched = sessions.mapNotNull { session ->
            val report = session.read() ?: return@mapNotNull null
            if (report.historyOverlap(affected).isEmpty()) null else session to report
        }
        check(touched.all { (session, report) -> stable(session, report) }) {
            "关联星系仍在复核，请暂停并等待本批结束后撤回"
        }
        val restored = db.withTransaction {
            val result = if (item.isAtomEdit) shown.undoReviewedAtomEdit(item, this, merge, atoms, service, db, library)
                else shown.undoReviewedMergeOrMove(item, this, merge, atoms, service, db, library)
            // Checkpoint stale related conclusions before the outer Room commit.
            // A process interruption or snapshot failure can conservatively leave
            // a related report awaiting recheck, never a restored atom with a
            // still certified old report. The historical receipt is consumed
            // only below, after actual Room commit.
            for ((session, report) in touched) {
                check(session.read() == report)
                val invalidated = report.invalidateFromPastUndo(affected)
                if (invalidated != report) session.save(invalidated)
            }
            result
        }
        // The origin store is shared across this actor/library. Never copy
        // unrelated historical origin proofs over newer ones.
        val oldOrigins = origins()
        val restoredOrigins = restored.provenOrigins.filterKeys { it in affected }
        originStore.write(originKey, ReviewOriginReceipts((oldOrigins.anchors - affected) + restoredOrigins))
        storePast(restored)
        return restored
    }

    private fun completionIndex(old: ReviewProgress, liveMembers: Set<String>?): ReviewIndex {
        if (!old.done || old.reviewPolicy.isEmpty()) return previous()
        val excluded = old.notes.flatMapTo(hashSetOf()) { it.allIds } + old.changes.map { it.atomId } + old.outputDeferredIds + old.historyInvalidatedIds
        val base = previous()
        return base.committed(old.reviewPolicy, liveMembers ?: (base.stamps.keys + old.ids), old.ids,
            old.stamps.filterKeys { it in old.verified }, excluded.toSet())
    }

    fun clear(run: String, liveMembers: Set<String>? = null) = synchronized(revisions) {
        val old = requireNotNull(read())
        check(old.run == run && (old.done || old.paused))
        if (old.done) { storePast(old); index.write(id, completionIndex(old, liveMembers)) }
        cache.discard(id)
        changed()
    }
}

internal fun MemoryAtom.reviewable() = state != MemoryAtomState.TOMBSTONED &&
    extractableMemory(statement + tags.joinToString() + topic.orEmpty())

internal fun StarReview.note() = ReviewNote(atom.id, atom.updatedAt, move?.id, move?.revision,
    tags, merge?.id, merge?.updatedAt, rewrite, retireReason, mergeSummary, mergeKind, donors.associate { it.id to it.updatedAt }, moveFrom?.id, moveFrom?.revision, splitPieces = splitPieces, unverifiedSynthesis = unverifiedSynthesis, firstHome = firstHome)

internal fun ReviewNote.restore(atoms: Map<String, MemoryAtom>, rows: Map<String, MemoryGalaxy>): StarReview? {
    val a = atoms[id]?.takeIf { it.updatedAt == version && it.reviewable() } ?: return null
    val dest = destination?.let { rows[it]?.takeIf { g -> g.revision == destinationVersion &&
        g.status == "ACTIVE" && g.lockLevel != "FIXED" } ?: return null }
    val other = merge?.let { atoms[it]?.takeIf { b -> b.updatedAt == mergeVersion && b.reviewable() } ?: return null }
    if (other != null && (a.sourceKind == "MANUAL" || other.sourceKind == "MANUAL")) return null
    val extras = extraDonors.map { (id, expected) ->
        atoms[id]?.takeIf { it.updatedAt == expected && it.reviewable() } ?: return null
    }
    if (extras.any { it.sourceKind == "MANUAL" } || allIds.distinct() != allIds || (extras.isNotEmpty() && (other == null || mergeSummary == null))) return null
    if (unverifiedSynthesis && (other == null || mergeSummary.isNullOrBlank() || mergeSummary.length > 1200 ||
            !extractableMemory(mergeSummary) || mergeKind !in setOf("theme", "evolution") ||
            dest != null || tags != null || rewrite != null || retireReason != null || splitPieces.isNotEmpty())) return null
    if (!unverifiedSynthesis && mergeSummary != null && (other == null || groupSynthesisText(a, listOf(other) + extras, mergeSummary, mergeKind) == null)) return null
    if (firstHome && (dest == null || moveFromId != null || merge != null || tags != null || rewrite != null || retireReason != null || splitPieces.isNotEmpty())) return null
    val from = moveFromId?.let { rows[it]?.takeIf { g -> g.revision == moveFromRevision && a.id in g.atomIds &&
        g.status == "ACTIVE" && g.lockLevel != "FIXED" } ?: return null }
    return StarReview(a, dest, tags, other, rewrite, retireReason, mergeSummary, mergeKind, extras, from, splitPieces = splitPieces, unverifiedSynthesis = unverifiedSynthesis, firstHome = firstHome)
}

/** Called in the same Room transaction as merge(), from automatic and explicit-human
 * paths. Preserve exact, locally verifiable source identities and contributor chronology;
 * refresh only rows that this authorized transaction itself changed. */
internal suspend fun ReviewProgress.afterSynthesis(
    anchor: MemoryAtom, donors: List<MemoryAtom>, linkedIds: Collection<String>,
    atoms: AtomicMemoryRepository, service: MemoryGalaxyService, library: String, session: GalaxyReviews,
): ReviewProgress {
    if (!fullReview) return this
    val newVersions = versions.toMutableMap()
    val newStamps = stamps.toMutableMap()
    val newMembers = frozenMembers.toMutableMap()
    val sources = atoms.sourcesOf(library, anchor.id).toSet()
    val mergedAnchor = requireNotNull(atoms.getAtom(library, anchor.id))
    check(mergedAnchor.state == anchor.state) { "统合不得改变记忆温度" }
    val expectedHomes = (listOf(anchor) + donors).flatMapTo(hashSetOf()) { frozenMembers[it.id].orEmpty() }
    val actualHomes = service.memberships(library, anchor.id).mapTo(hashSetOf()) { it.galaxyId }
    check(actualHomes.containsAll(expectedHomes)) { "统合须保留所有原归属" }
    val rebound = session.liveSources(listOf(mergedAnchor), mapOf(anchor.id to sources), justMerged = setOf(anchor.id))
    check(rebound[anchor.id] != null) { "统合来源已变化" }
    for (id in (listOf(anchor.id) + linkedIds).distinct()) {
        val current = requireNotNull(atoms.getAtom(library, id))
        val m = service.memberships(library, id).map { it.galaxyId }.toSet()
        newVersions[id] = current.updatedAt
        newStamps[id] = reviewIdentity(current, source, m, if (id == anchor.id) sources else atoms.sourcesOf(library,id).toSet()).stamp
        newMembers[id] = m
    }
    val affected = (listOf(anchor) + donors).mapTo(hashSetOf()) { it.id }
    val ancestry = changes.asSequence().filter { it.atomId in affected && it.undo == null }
        .flatMap { it.contributors.asSequence() }.associate { it.key to it.value }
    val detail = changes.first { it.atomId == anchor.id && it.undo == null && it.undoAction == "memory_atom_merge" }
    val changed = detail.copy(contributors = (listOf(anchor) + donors).associate { it.id to it.occurredAt } + ancestry,
        sourceCount = sources.size, sourceEvidence = sources.groupBy({ it.first }, { it.second }))
    val donorIds = donors.mapTo(hashSetOf()) { it.id }
    return copy(versions = newVersions, stamps = newStamps, frozenMembers = newMembers, originalStamps = originalStamps + rebound,
        provenOrigins = (provenOrigins - donorIds) + (anchor.id to ReviewOriginReceipt(
            segmentEvidenceVersion(mergedAnchor, sources, "library"), rebound.getValue(anchor.id))),
        ledgerIds = (ledgerIds.filterNot { it in donorIds } + anchor.id).distinct(),
        ledgerCursor = 0, ledgerVerifiedCount = 0, // evidence was rebound: reverify ledger references
        nextPassAnchors = (nextPassAnchors - donorIds) + anchor.id,
        changes = changes.map { if (it == detail) changed else it })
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

    override suspend fun doWork(): Result = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { doGuardedWork() }

    private suspend fun doGuardedWork(): Result = withContext(Dispatchers.IO +
        me.rerere.rikkahub.data.runtime.MemoryWork("review/" + inputData.getString("run"))) {
        var key: String? = null
        var decisionStart: ReviewProgress? = null
        try {
            var p = current() ?: return@withContext Result.success()
            key = session.tag(p)
            if (p.uncertainWork != null) {
                GalaxyReviews.lock.withLock {
                    current()?.takeIf { it.uncertainWork != null }?.let { session.save(it.pauseForUncertain()) }
                }
                return@withContext Result.success()
            }
            checkAccess()
            // A separately confirmed proposal may have published a new synthesis after
            // the original pass finished. Resume that same frozen selection first.
            if (p.fullReview && p.processedStart == p.ids.size &&
                (p.nextPassAnchors.isNotEmpty() || !p.bridgePlanned)) {
                p = GalaxyReviews.lock.withLock {
                    val live = current() ?: return@withContext Result.success()
                    checkAccess()
                    regroupSurvivors(live).also(session::save)
                }
            }
            if (p.readyForDecision) {
                // A singleton with malformed/truncated output has no verified
                // disposition. Keep completed atom writes, but do not publish
                // ledger/decision files as if the whole requested scope proved true.
                if (p.outputDeferredIds.isNotEmpty()) {
                    GalaxyReviews.lock.withLock {
                        val live = current() ?: return@withLock
                        checkAccess()
                        checkpoint(live.advanceDecision(live.decisionSteps, finished = true, deferred = true))
                    }
                    return@withContext Result.success()
                }
                decisionStart = p
                activity(p, "等待同库任务")
                val validate: suspend () -> Unit = {
                    check(current()?.readyForDecision == true)
                    checkAccess()
                    activity(p, "正在汇总")
                }
                val outcome = if (p.fullReview) dreams.publishScopedReviewStep(library, owner, source,
                    p.affectedGalaxyIds, authorizedAtomIds = {
                        val live = requireNotNull(current())
                        check(live.readyForDecision)
                        checkAccess()
                        ledgerSelection(live, live.frozenMembers.keys)
                    }, checkLive = validate)
                    else dreams.publishScopedReviewStep(library, owner, source, p.affectedGalaxyIds, validate)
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
            // Separate galaxies have separate durable work chains. Serialize only
            // their actual batches through the same library lane as ledger and
            // consolidation; a queued worker waits without making a model call.
            activity(p, "等待同库任务")
            // FULL only: prepare() writes a private checkpoint, never mutates atoms. Incremental
            // prepare applies local pairs, so it MUST remain on the exclusive lane. Never
            // overlap analyses for two galaxies whose frozen source memberships intersect.
            if (p.fullReview && !p.wholeLibrary && p.prepared == null && p.frozenMembers.isNotEmpty()) {
                dreams.withDisjointGalaxyAnalysis(library, owner, p.frozenMembers.keys) {
                    val live = GalaxyReviews.lock.withLock {
                        val active = current() ?: return@withLock null
                        checkAccess()
                        if (active.pauseRequested && active.prepared == null) {
                            session.save(active.pauseWith())
                            return@withLock null
                        }
                        active
                    }
                    if (live != null && live.prepared == null) {
                        activity(live, "正在复核")
                        prepare(live)
                    }
                }
            }
            dreams.withGalaxyReviewLane(library) {
                val batch = GalaxyReviews.lock.withLock {
                    val live = current() ?: return@withLock null
                    checkAccess()
                    if (live.pauseRequested && live.prepared == null) {
                        session.save(live.pauseWith())
                        return@withLock null
                    }
                    live
                } ?: return@withGalaxyReviewLane
                if (batch.prepared == null) {
                    activity(batch, "正在复核")
                    prepare(batch)
                }
                activity(batch, "正在保存")
                GalaxyReviews.lock.withLock {
                    val live = current() ?: return@withLock
                    if (live.prepared == null) return@withLock
                    checkAccess()
                    val marked = if (live.prepared.isNotEmpty())
                        live.markUncertain(ReviewUncertainWork.ROOM_APPLY).also(session::save) else live
                    val next = applyPrepared(marked).copy(uncertainWork = null)
                    checkpoint(next)
                }
            }
            Result.success()
        } catch (failure: ReviewPageOutputFailure) {
            // Only a classified output failure (or known pre-send capacity
            // rejection) may trigger a new, smaller request. Do not repeat
            // ambiguous network failures, timeouts, or prepared/applied pages.
            try {
                GalaxyReviews.lock.withLock {
                    val live = current() ?: return@withLock Result.success()
                    checkAccess()
                    val known = live.takeIf { it.uncertainWork != ReviewUncertainWork.ROOM_APPLY }
                        ?.copy(uncertainWork = null)
                    val recovered = if (failure.maySplit) known?.recoverOutputPage() else null
                    if (recovered == null) session.save(known?.pauseWith((failure.message ?: "本批输出不完整") + "，未自动重发，已保留原进度。")
                        ?: live.pauseForUncertain())
                    else checkpoint(recovered)
                    Result.success()
                }
            } catch (_: ReviewExpired) {
                pauseAfterError("本轮整理授权已过期，点继续仅授权本轮。")
            }
        } catch (_: MemoryConsolidationScheduler.ReviewQueueBusy) {
            GalaxyReviews.lock.withLock {
                val live = current() ?: return@withLock Result.success()
                // The queue timeout has not made a model call. Honor an
                // intervening pause instead of waking this worker again.
                if (live.pauseRequested) {
                    session.save(live.pauseWith())
                    Result.success()
                } else Result.retry()
            }
        } catch (pending: me.rerere.rikkahub.data.ai.LedgerDispatchUnconfirmed) {
            GalaxyReviews.lock.withLock {
                current()?.let { session.save(it.pauseWith("本星系账本留有一笔未确认的请求，未自动重发").copy(scopedLedgerHold = pending.hold)) }
            }
            Result.success()
        } catch (stop: me.rerere.rikkahub.data.runtime.MemoryBudgetStop) {
            pauseAfterError(stop.message.orEmpty(), definitelyUnsent = true)
        } catch (stop: me.rerere.rikkahub.data.runtime.TaskProfileBoundaryException) {
            pauseAfterError(stop.message.orEmpty(), definitelyUnsent = true)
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

    private suspend fun pauseAfterError(reason: String, definitelyUnsent: Boolean = false): Result {
        GalaxyReviews.lock.withLock {
            current()?.let { session.save(it.pauseAfterDispatchFailure(reason, definitelyUnsent)) }
        }
        return Result.success()
    }

    private suspend fun checkpoint(next: ReviewProgress) {
        val old = current()
        val disposition = old?.let { prior -> prior.pendingNoChange?.takeIf {
            next.completed > prior.completed && prior.prepared?.isEmpty() == true
        } }
        if (disposition != null) {
            val prior = requireNotNull(old)
            if (prior.pendingNoChangeGate == null || currentNoChangeGate(prior) != prior.pendingNoChangeGate) {
                session.discardDisposition(prior.batch)
                session.save(prior.invalidatePendingNoChange())
                throw ReviewExpired()
            }
        }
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
        if (saved.fullReview && saved.processedStart == saved.ids.size &&
            (saved.nextPassAnchors.isNotEmpty() || !saved.bridgePlanned))
            saved = regroupSurvivors(saved)
        if (saved.pauseRequested && !saved.done) saved = saved.pauseWith()
        if (saved.fullReview && saved.wholeLibrary && (saved.done || saved.paused)) {
            saved = saved.copy(wholeLibraryLiveAfter = atoms.getAtoms(library).count { it.state != MemoryAtomState.TOMBSTONED })
        }
        session.save(saved)
        if (disposition != null && old != null) session.commitDisposition(old.batch, disposition)
        else if (old != null && old.fullReview && next.completed > old.completed) session.discardDisposition(old.batch)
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

    /** A new round is allowed only after a real merge strictly reduced the authorized
     * survivors. Candidate retrieval is local; never revive a changed/rejected member.
     * Full group and per-operation source edges stay in Room + encrypted receipts. */
    private suspend fun regroupSurvivors(p: ReviewProgress): ReviewProgress {
        val reset = p.copy(nextPassAnchors = emptySet())
        val rows = galaxies.observeAll(library).first()
        val memberships = membershipIds(rows)
        val open = rows.filter { it.status == "ACTIVE" && it.lockLevel != "FIXED" }.mapTo(hashSetOf()) { it.id }
        val archived = store.awaitLoaded().assistants.filter { it.memoryId == library }.flatMap {
            archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() }
        }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archived)
        val blocked = atoms.recallScopes(library).keys + atoms.excludedSources(library, guard) + p.notes.flatMap { it.allIds } + p.outputDeferredIds
        val proof = atoms.ledgerSourceEdges(library)
        val currentRows = atoms.visibleAtomsById(library, p.frozenMembers.keys).filter { atom ->
            val m = memberships[atom.id].orEmpty()
            atom.id !in blocked && atom.state != MemoryAtomState.TOMBSTONED && !atom.pinned &&
                atom.reviewable() && !guard.personal(atom) && p.ownsReviewMember(atom.id, m) && m.all { it in open } &&
                atom.updatedAt == p.versions[atom.id] &&
                p.stamps[atom.id] == reviewIdentity(atom, source, m, proof[atom.id].orEmpty()).stamp
        }
        if (currentRows.none { it.id in p.nextPassAnchors } && (p.bridgePlanned || currentRows.count {
                it.id in p.verified && it.id in p.originalStamps &&
                    p.retainedReasons[it.id] in setOf("independent", "no_change", "different_subject")
            } < 2)) return reset.copy(bridgePlanned = true)
        val recoveredEvidence = mutableMapOf<String, String>()
        val evidenceClocks = mutableMapOf<String, kotlinx.serialization.json.JsonArray>()
        val originals = session.liveSources(currentRows, proof, recoveredEvidence = recoveredEvidence, evidenceClocks = evidenceClocks)
        val live = currentRows.filter { atom -> originals[atom.id] != null && originals[atom.id] == p.originalStamps[atom.id] }
        val anchors = live.filter { it.id in p.nextPassAnchors }
        val bridgeMembers = if (p.bridgePlanned) emptyList() else live.filter {
            it.id in p.verified && it.id in p.originalStamps &&
                p.retainedReasons[it.id] in setOf("independent", "no_change", "different_subject")
        }
        if (anchors.isEmpty() && bridgeMembers.size < 2)
            return reset.copy(bridgePlanned = true)
        val keys = anchors.flatMapTo(hashSetOf()) { candidateRetrievalKeys(it) }
        val semantic = MemorySemanticIndex(applicationContext).reviewNeighbours(library,
            live.associate { it.id to semanticEvidence(it, proof[it.id].orEmpty(), null) })
        val neighbours = anchors.flatMapTo(hashSetOf()) { semantic[it.id].orEmpty() }
        val related = live.filter { it.id in neighbours || candidateRetrievalKeys(it).any(keys::contains) }
        val ordered = (anchors + related).distinctBy { it.id }
        val pageBudget = reviewRouteBudget(store.awaitLoaded(), owner, rows.first { it.id == source },
            rows.filter { (it.id == source || p.allowsTransferTarget(it.id, it.name)) && !guard.sensitive(it.name) })
        fun planBridge(): ReviewProgress {
            if (p.bridgePlanned) return reset
            var start = 0
            val priorPages = p.pageEnds.map { end ->
                p.ids.subList(start, end).also { start = end }
            }
            val bridge = reviewBridgePlan(bridgeMembers, priorPages, semantic, pageBudget, recoveredEvidence, evidenceClocks)
            val marked = reset.copy(bridgePlanned = true,
                bridgeCandidatePairs = bridge.candidatePairs, bridgeScheduledPairs = bridge.scheduledPairs,
                bridgeExtraPages = bridge.pages.size)
            return if (bridge.pages.isEmpty()) marked else marked.copy(
                ids = p.ids + bridge.pages.flatten(), reviewPass = p.reviewPass + 1,
                pageEnds = p.pageEnds + bridge.pages.runningFold(p.ids.size) { n, page -> n + page.size }.drop(1))
        }
        if (anchors.isEmpty()) return planBridge()
        val planned = reviewCandidatePages(ordered, semantic, pageBudget, recoveredEvidence, evidenceClocks)
        val byId = ordered.associateBy { it.id }
        val anchorHints = anchors.associate { it.id to candidateRetrievalKeys(it) }
        val pages = buildList<List<String>> {
            for (chunk in planned) {
                if (chunk.any(p.nextPassAnchors::contains)) {
                    if (chunk.size > 1) add(chunk)
                    continue
                }
                val chunkKeys = chunk.flatMapTo(hashSetOf()) { candidateRetrievalKeys(byId.getValue(it)) }
                val anchor = anchors.asSequence().map { a -> a.id to
                    (anchorHints.getValue(a.id).count(chunkKeys::contains) +
                        if (semantic[a.id].orEmpty().any(chunk::contains)) 4 else 0) }
                    .filter { it.second > 0 }.maxByOrNull { it.second }?.first ?: continue
                // Bridge every remaining shard to its best live conclusion. Budgets are
                // material limits, never a quota on which original candidates may be read.
                val seed = byId.getValue(anchor)
                var page = mutableListOf(anchor)
                var demand = reviewPageDemand(seed, recoveredEvidence[seed.id], evidenceClocks[seed.id])
                for (candidate in chunk) {
                    val next = reviewPageDemand(byId.getValue(candidate), recoveredEvidence[candidate], evidenceClocks[candidate])
                    if (!pageBudget.fits(demand + next)) {
                        if (page.size > 1) add(page)
                        page = mutableListOf(anchor)
                        demand = reviewPageDemand(seed, recoveredEvidence[seed.id], evidenceClocks[seed.id])
                    }
                    // Both items were individually reviewed already: never smuggle an
                    // over-budget bridge or reprocess a singleton as a "merge" page.
                    if (pageBudget.fits(demand + next)) {
                        page.add(candidate)
                        demand += next
                    }
                }
                if (page.size > 1) add(page)
            }
        }
        if (pages.isEmpty()) return planBridge()
        return reset.copy(ids = p.ids + pages.flatten(), reviewPass = p.reviewPass + 1,
            pageEnds = p.pageEnds + pages.runningFold(p.ids.size) { n, page -> n + page.size }.drop(1))
    }

    private suspend fun finishLedger(p: ReviewProgress) {
        activity(p, "等待同库任务")
        // A legacy snapshot may have a null affected-galaxy catalogue, but
        // its atom audit pages and ledger IDs are already durable. Reverify
        // that exact selection, never reinterpret it through the generic
        // Markdown write tools: those create independent projected atoms
        // without membership or verified provenance from the audited atom.
        // The ordinary readyForDecision path still publishes the scoped
        // canonical ledger (and legacy null scope still means legacy scope).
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
    }

    private suspend fun ledgerSelection(p: ReviewProgress, ids: Collection<String> = p.ledgerBatch): Set<String> {
        // Re-read after all moves/deletions. Never use a generated claim, stale source, or a pending correction.
        val rows = galaxies.observeAll(library).first()
        val row = rows.first { it.id == source && it.status == "ACTIVE" && it.lockLevel != "FIXED" }
        val excluded = rows.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
        excluded += atoms.recallScopes(library).keys
        excluded += p.notes.flatMap { it.allIds }
        excluded += p.outputDeferredIds
        val archived = store.awaitLoaded().assistants.filter { it.memoryId == library }
            .flatMap { archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() } }.toSet()
        val privacy = me.rerere.rikkahub.data.ai.RecallIntent("", archived)
        excluded += atoms.excludedSources(library, privacy)
        val memberships = membershipIds(rows)
        val proof = atoms.ledgerSourceEdges(library, ids.toSet())
        val ledgerAtoms = atoms.visibleAtomsById(library, ids.toSet()).associateBy { it.id }
        val originals = if (p.fullReview) session.liveSources(ledgerAtoms.values.toList(), proof) else emptyMap()
        return ids.filterTo(linkedSetOf()) { id ->
            if (!p.ownsReviewMember(id, memberships[id].orEmpty()) || id in excluded) return@filterTo false
            val atom = ledgerAtoms[id] ?: return@filterTo false
            if (p.fullReview && (originals[id] == null || originals[id] != p.originalStamps[id])) return@filterTo false
            atom.state != MemoryAtomState.TOMBSTONED && atom.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE &&
                atom.negativeFeedbackCount == 0 && atom.reviewable() && !privacy.personal(atom) &&
                ((!p.fullReview && p.changes.any { it.atomId == id && it.undo == null }) ||
                    (atom.updatedAt == p.versions[id] && p.stamps[id]?.let { stamp ->
                        stamp == reviewIdentity(atom, source, memberships[id].orEmpty(), proof[id].orEmpty()).stamp
                    } != false))
        }
    }

    private data class VerifiedPage(val catalogue: List<MemoryGalaxy>, val permission: String,
        val members: List<ReviewDispositionMember>, val recoveredEvidence: Map<String, String>,
        val evidenceClocks: Map<String, kotlinx.serialization.json.JsonArray>)

    private suspend fun currentNoChangeGate(p: ReviewProgress): String? {
        checkAccess()
        if (!reviewDispositionPageContextIntact(p)) return null
        val route = reviewDispositionRoute(store.awaitLoaded(), owner) ?: return null
        val verified = verifiedPage(p, p.batch) ?: return null
        return reviewDispositionGate(route, reviewDispositionCatalogue(verified.catalogue, p.batch.toSet()), verified.permission, verified.members)
    }

    // Recheck live original messages, member scope, row version and permissions at
    // the last application dispatch boundary, not just when a page was assembled.
    private suspend fun verifiedPage(p: ReviewProgress, ids: List<String>): VerifiedPage? {
        val rows = galaxies.observeAll(library).first()
        val memberships = membershipIds(rows)
        val scopes = atoms.recallScopes(library)
        val windows = store.awaitLoaded().assistants.filter { it.memoryId == library }
            .flatMap { archive.observeBranchMetadata(it.id).first().mapNotNull { it.join?.archiveId?.toString() } }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", windows)
        val hidden = atoms.excludedSources(library, guard)
        val live = atoms.visibleAtomsById(library, ids.toSet()).associateBy { it.id }
        val evidence = atoms.ledgerSourceEdges(library, ids.toSet())
        val recoveredEvidence = mutableMapOf<String, String>()
        val evidenceClocks = mutableMapOf<String, kotlinx.serialization.json.JsonArray>()
        val originals = session.liveSources(live.values.toList(), evidence, recoveredEvidence = recoveredEvidence, evidenceClocks = evidenceClocks)
        val members = ids.map { id ->
            val atom = live[id] ?: return null
            val member = memberships[id].orEmpty().toSet()
            val original = originals[id] ?: return null
            val stamp = reviewIdentity(atom, source, member, evidence[id].orEmpty()).stamp
            if (id in scopes || id in hidden || guard.maintenanceRestricted(atom) || guard.personal(atom) ||
                !atom.reviewable() || atom.updatedAt != p.versions[id] || stamp != p.stamps[id] ||
                original != p.originalStamps[id] || !p.ownsReviewMember(id, member) ||
                member.any { galaxy -> rows.none { it.id == galaxy && it.status == "ACTIVE" && it.lockLevel != "FIXED" } }) return null
            ReviewDispositionMember(id, atom.updatedAt, stamp, original, member)
        }
        return VerifiedPage(rows, dispositionStamp(reviewDispositionPermission(scopes, windows, hidden),
            evidenceClocks.toSortedMap().toString()), members, recoveredEvidence, evidenceClocks)
    }

    private suspend fun prepare(p: ReviewProgress) {
        val started = android.os.SystemClock.elapsedRealtime()
        val rows = galaxies.observeAll(library).first()
        val row = rows.first { it.id == source && it.status == "ACTIVE" && it.lockLevel != "FIXED" }
        val fixed = rows.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
        val scopes = atoms.recallScopes(library)
        val archivedWindows = store.awaitLoaded().assistants.filter { it.memoryId == library }
            .flatMap { archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() } }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archivedWindows)
        val archived = atoms.excludedSources(library, guard)
        if (p.fullReview && guard.sensitive(row.name)) throw ReviewExpired()
        val all = (if (p.fullReview) atoms.visibleAtomsById(library, p.batch.toSet()) else atoms.getAtoms(library))
            .filterNot { it.id in archived || guard.maintenanceRestricted(it) }
        val byId = all.associateBy { it.id }
        val evidence = atoms.ledgerSourceEdges(library)
        val memberships = membershipIds(rows)
        val pageRows = p.batch.mapNotNull { byId[it] }
        val claimAuthors = mutableMapOf<String, ReviewClaimAttribution>()
        val recoveredEvidence = mutableMapOf<String, String>()
        val evidenceClocks = mutableMapOf<String, kotlinx.serialization.json.JsonArray>()
        val verifiedSources = session.liveSources(pageRows, evidence, claimAuthors = claimAuthors,
            recoveredEvidence = recoveredEvidence.takeIf { p.fullReview }, evidenceClocks = evidenceClocks.takeIf { p.fullReview })
        val original = if (p.fullReview) verifiedSources else emptyMap()
        val batch = pageRows.filter { atom ->
            atom.id !in p.outputDeferredIds &&
            (!p.fullReview || original[atom.id] != null && original[atom.id] == p.originalStamps[atom.id]) &&
            p.ownsReviewMember(atom.id, memberships[atom.id].orEmpty()) &&
                (!p.fullReview || memberships[atom.id].orEmpty().all { id -> rows.any { it.id == id && it.status == "ACTIVE" && it.lockLevel != "FIXED" } }) &&
                atom.id !in fixed && atom.id !in scopes && atom.reviewable() &&
                (!p.fullReview || !guard.personal(atom)) && atom.updatedAt == p.versions[atom.id] &&
                p.stamps[atom.id]?.let { stamp ->
                    stamp == reviewIdentity(atom, source, memberships[atom.id].orEmpty(), evidence[atom.id].orEmpty()).stamp
                } != false
        }
        val pairs = exactPairs(batch.filter { !p.fullReview || ((it.importance ?: 0.0) < 0.8 && it.negativeFeedbackCount == 0) }, claimAuthors)
        val used = pairs.flatMapTo(hashSetOf()) { it.allIds }
        val pendingBefore = p.notes.flatMapTo(hashSetOf()) { it.allIds }
        val remaining = batch.filter { it.id !in used && it.id !in pendingBefore }
        // Local duplicates can be resolved even when the provider has reached its limit.
        if (pairs.isNotEmpty() && !p.fullReview) GalaxyReviews.lock.withLock {
            val live = current()?.takeUnless { it.paused } ?: return
            checkAccess()
            val pendingIds = live.notes.flatMapTo(hashSetOf()) { it.allIds }
            val plans = pairs.filter { it.allIds.none(pendingIds::contains) }
            if (plans.isNotEmpty()) {
                val marked = live.markUncertain(ReviewUncertainWork.ROOM_APPLY).also(session::save)
                val after = execute(marked, plans)
                session.save(after.copy(uncertainWork = null))
            }
        }
        if (current()?.paused != false) return
        val ledger = linkedSetOf<String>()
        val kept = linkedMapOf<String, String>()
        var humanPage: ReviewHumanPage? = null
        var pendingDisposition: ReviewNoChangeDisposition? = null
        var pendingGate: String? = null
        var reusedCount = 0
        var reuseMissReason: String? = null
        val notes = if (remaining.isEmpty()) emptyList() else {
            val permittedBackground = if (p.fullReview) batch else all
            val background = memoryReferences(permittedBackground, scopes, emptySet(),
                remaining.joinToString(" ") { it.statement.take(320) }, p.batch.toSet() + fixed)
            val settings = store.awaitLoaded()
            // A manual frozen review grants access to its chosen evidence, not the profile,
            // prior global decision, shared diary or other optional background files.
            // The configured per-task AUDIT prompt still applies inside auditGalaxy.
            val injection = if (p.fullReview) "" else me.rerere.rikkahub.data.ai.memoryStageContext(records,
                requireNotNull(settings.getAssistantById(owner)), "星系复核", settings = settings, atoms = atoms,
                archived = guard.excludedWindows, rows = if (p.fullReview) batch else if (pairs.isEmpty()) all else null,
                context = applicationContext)
            val unresolved = p.notes.flatMapTo(hashSetOf()) { it.allIds }
            val carry = p.carryIds.mapNotNull { byId[it] }.filter {
                p.ownsReviewMember(it.id, memberships[it.id].orEmpty()) && (!p.fullReview || it.id in batch.map { a -> a.id }) &&
                    it.id !in fixed && it.id !in scopes && it.id !in unresolved && it.id !in used &&
                    it.state == MemoryAtomState.ACTIVE
            }.joinToString("\n") { it.statement.safePrefix(120) }
            val lineage = remaining.mapNotNull { atom ->
                p.changes.firstOrNull { it.atomId == atom.id && it.undo == null && it.contributors.isNotEmpty() }?.let {
                    "候选结论（${atom.statement.safePrefix(58)}）保留 ${it.sourceCount} 个可追溯来源。原贡献日期(ms)：" +
                        it.contributors.values.filterNotNull().distinct().sorted().take(8).joinToString()
                }
            }.joinToString("\n")
            checkAccess()
            val disclosed = if (p.fullReview) rows.filter { (it.id == source || p.allowsTransferTarget(it.id, it.name)) &&
                !guard.sensitive(it.name) && it.status == "ACTIVE" && it.lockLevel != "FIXED" } else rows
            val reference = listOf(carry, background, lineage).filter(String::isNotBlank).joinToString("\n")
            val pageIds = remaining.map { it.id }
            val wireEvidence = recoveredEvidence.filterKeys { it in pageIds }
            val wireClocks = evidenceClocks.filterKeys { it in pageIds }
            val unchangedPage = reviewDispositionPageContextIntact(p) && pageIds == p.batch && pairs.isEmpty()
            val route = if (unchangedPage) reviewDispositionRoute(settings, owner) else null
            val range = route?.let { reviewDispositionRange(p) }
            val catalogue = route?.let { reviewDispositionCatalogue(rows, pageIds.toSet()) }
            val permission = route?.let { dispositionStamp(reviewDispositionPermission(scopes, archivedWindows, archived),
                wireClocks.toSortedMap().toString()) }
            val basis = if (range != null && route != null && catalogue != null && permission != null) {
                val scope = reviewDispositionScope(p)
                pendingGate = reviewDispositionGate(route, catalogue, permission, range.filter { it.id in pageIds })
                reviewDispositionBasis(owner.toString(), library, source, scope, route.stamp, p.reviewPolicy,
                    range, pageIds, catalogue, permission, reference)
            } else null
            val lookup = basis?.let { session.reusableDisposition(it, pageIds) }
            val hit = lookup?.proof
            if (p.fullReview && hit == null) reuseMissReason = when {
                p.reviewPass > 0 -> "supplement"
                !unchangedPage -> "scope"
                route == null -> "route"
                basis == null -> "proof"
                else -> lookup?.reason ?: "missing"
            }
            if (hit != null) {
                pendingDisposition = hit
                kept.putAll(hit.retained)
                ledger.addAll(hit.ledger)
                reusedCount = pageIds.size
                emptyList()
            } else {
                val modelEvidence = mutableListOf<Pair<String, String?>>()
                val evaluated = withTimeout(240_000L) {
                    auditGalaxy(runtime, store, owner, row, disclosed, remaining, reference,
                        ledger, injection, wholeLibrary = p.wholeLibrary, keptReasons = kept.takeIf { p.fullReview }, disclosedTransfers = p.transferCatalog != null,
                        modelEvidence = modelEvidence.takeIf { route != null }, recoveredEvidence = wireEvidence, evidenceClocks = wireClocks,
                        firstHomeIds = if (p.fullReview && p.wholeLibrary) remaining.filter { p.frozenMembers[it.id] == emptySet<String>() && memberships[it.id].orEmpty().isEmpty() }.mapTo(hashSetOf()) { it.id } else emptySet(),
                        beforeDispatch = {
                            if (p.fullReview) {
                                // FULL context/lineage is derived from this authorized batch alone.
                                // No DB transaction is held across the model request.
                                val verified = db.withTransaction { verifiedPage(p, batch.map { it.id }) }
                                    ?: throw ReviewExpired()
                                if (!reviewOutboundCatalogIntact(row, disclosed, verified.catalogue)) throw ReviewExpired()
                                if (verified.recoveredEvidence.filterKeys { it in pageIds } != wireEvidence) throw ReviewExpired()
                                if (verified.evidenceClocks.filterKeys { it in pageIds } != wireClocks) throw ReviewExpired()
                            }
                            GalaxyReviews.lock.withLock {
                                val live = requireNotNull(current())
                                checkAccess()
                                // Sequential incremental subrequests may share
                                // this invocation; only the complete prepared
                                // checkpoint clears the uncertainty fence.
                                if (live.uncertainWork == null)
                                    session.save(live.markUncertain(ReviewUncertainWork.MODEL_DISPATCH))
                                else check(live.uncertainWork == ReviewUncertainWork.MODEL_DISPATCH)
                            }
                        }).map { it.note() }
                }
                if (route != null && reviewDispositionRoute(store.awaitLoaded(), owner) == route) {
                    if (basis != null && evaluated.isNotEmpty() &&
                        modelEvidence.singleOrNull()?.let { it.first == route.model && it.second == "response.model" } == true) {
                        val pending = evaluated.associate { it.retentionKey() to it.allIds.toSet() }
                        val claims = kept.keys + pending.values.flatten()
                        if (claims == pageIds.toSet()) humanPage = ReviewHumanPage(basis, pageIds, pending, kept.toMap(), ledger.toSet())
                    }
                    pendingDisposition = reusableReviewDisposition(basis, pageIds, kept, evaluated.isNotEmpty(),
                        ledger.isNotEmpty(), route.model, modelEvidence, expectedCalls = 1)
                    if (basis != null && pendingDisposition == null) reuseMissReason = "result"
                }
                evaluated
            }
        }
        GalaxyReviews.lock.withLock {
            val live = current() ?: return@withLock
            checkAccess()
            session.save(live.copy(prepared = if (p.fullReview) pairs.filter { n -> n.allIds.none(pendingBefore::contains) } + notes else notes, verified = live.verified + remaining.map { it.id }, skipped = live.skipped + p.batch.size - batch.size,
                uncertainWork = null,
                pendingPreparationMillis = (android.os.SystemClock.elapsedRealtime() - started).coerceAtLeast(0),
                humanPages = (live.humanPages + listOfNotNull(humanPage)).distinctBy { it.basis },
                pendingNoChange = pendingDisposition, pendingNoChangeGate = pendingGate.takeIf { pendingDisposition != null },
                pendingNoChangeReused = reusedCount > 0,
                reused = live.reused + reusedCount,
                reuseMissReasons = reuseMissReason?.let { reason ->
                    live.reuseMissReasons + (reason to ((live.reuseMissReasons[reason] ?: 0) + 1))
                } ?: live.reuseMissReasons,
                carryIds = (ledger.toList().ifEmpty { remaining.map { it.id } }).takeLast(6),
                ledgerIds = (live.ledgerIds + ledger).distinct(),
                retainedReasons = (live.retainedReasons - (pairs + notes).flatMap { it.allIds }.toSet()) + kept,
                stayedIndependent = live.stayedIndependent + kept.size))
        }
    }

    private suspend fun applyPrepared(p: ReviewProgress): ReviewProgress {
        val applied = execute(p, requireNotNull(p.prepared))
        return applied.advance(p.completed, emptyList(), 0)
    }

    private suspend fun execute(p: ReviewProgress, plans: List<ReviewNote>): ReviewProgress {
        var result = p
        // Every action is independently reversible; only this page's own successfully
        // committed membership writes may advance a frozen origin/destination version.
        val revisions = ReviewTransferRevisions()
        for (frozen in plans) {
            currentCoroutineContext().ensureActive()
            val note = revisions.rebase(frozen)
            result = try {
                val (after, increments) = db.withTransaction {
                    // A merge changes its donors'/anchor's galaxy revisions too.
                    // Only rebase versions from our own committed mutation, not
                    // external writers or a change that merely became a proposal.
                    val dao = db.memoryGalaxyDao()
                    val ids = (note.allIds.flatMap { atom -> dao.getMembershipsForAtom(atom).map { it.galaxyId } } +
                        listOfNotNull(note.destination, note.moveFromId, source)).distinct()
                    val before = ids.associateWith { requireNotNull(dao.getGalaxy(it)).revision }
                    val applied = act(result, note)
                    applied to if (applied.receipts.size == result.receipts.size) emptyList() else ids.mapNotNull { id ->
                        val prior = before.getValue(id)
                        val current = requireNotNull(dao.getGalaxy(id)).revision
                        if (current > prior) Triple(id, prior, current) else null
                    }
                }
                for ((id, from, to) in increments) revisions.afterCommit(id, from, to)
                // Already queued proposals also refer to this run's own galaxy
                // revisions. Rebase only the exact committed chain and notes
                // whose own atoms remain unchanged, never an external CAS gap.
                // Changed donor/anchor or relation versions remain stale.
                if (increments.isEmpty()) after else after.copy(notes = after.notes.map { pending ->
                    if (pending.allIds.any { it in note.allIds }) pending
                    else {
                        val exact = pending.allIds.all { id ->
                            val version = when (id) {
                                pending.id -> pending.version
                                pending.merge -> pending.mergeVersion
                                else -> pending.extraDonors[id]
                            }
                            val current = atoms.getAtom(library, id)
                            current != null && current.updatedAt == version && current.state != MemoryAtomState.TOMBSTONED
                        }
                        if (exact) revisions.rebase(pending) else pending
                    }
                })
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
        val affected = note.allIds
        val members = affected.associateWith { id -> service.memberships(library, id).map { it.galaxyId } }
        fun skip() = p.copy(skipped = p.skipped + 1, mergeSkipped = p.mergeSkipped + if (note.merge == null) 0 else 1,
            verified = if (note.unverifiedSynthesis) p.verified - affected.toSet() else p.verified,
            ledgerIds = if (note.unverifiedSynthesis) p.ledgerIds.filterNot(affected::contains) else p.ledgerIds)
        fun ask() = p.copy(notes = p.notes + note)
        if (affected.any { id -> id !in p.batch || id in scopes || id in archived || !p.ownsReviewMember(id, members.getValue(id)) ||
                members.getValue(id).any { rows[it]?.lockLevel == "FIXED" || p.fullReview && rows[it]?.status != "ACTIVE" } }) return skip()
        val a = atoms.getAtom(library, note.id)?.takeIf { it.updatedAt == note.version && it.reviewable() }
            ?: return skip()
        suspend fun proofMatches(atom: MemoryAtom): Boolean {
            if (guard.maintenanceRestricted(atom) || (p.fullReview && guard.personal(atom))) return false
            val sources = atoms.sourcesOf(library, atom.id).toSet()
            if (p.fullReview) {
                val original = session.liveSources(listOf(atom), mapOf(atom.id to sources))[atom.id] ?: return false
                if (original != p.originalStamps[atom.id]) return false
            }
            val stamp = p.stamps[atom.id] ?: return !p.fullReview && note.mergeSummary == null
            return stamp == reviewIdentity(atom, source, members.getValue(atom.id), sources).stamp
        }
        if (!proofMatches(a)) return skip()
        if (note.splitPieces.isNotEmpty()) {
            if (!p.fullReview || note.allIds != listOf(a.id) || note.merge != null ||
                note.destination != null || note.rewrite != null || note.tags != null || note.retireReason != null ||
                session.liveSplitProof(atoms.revision(library, a.id), note.splitPieces) == null) return skip()
            return ask()
        }
        val originalEdges = if (p.fullReview) atoms.sourcesOf(library, a.id).toSet() else emptySet()
        if (db.daddyHomeDao().findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
                "GALAXY_REVIEW", p.run, System.currentTimeMillis()) == null) throw ReviewExpired()
        if (affected.distinct() != affected || (note.extraDonors.isNotEmpty() &&
                (note.merge == null || note.mergeSummary == null))) return skip()
        val peers = mutableListOf<MemoryAtom>()
        val expected = listOfNotNull(note.merge?.let { it to note.mergeVersion }).toMap() + note.extraDonors
        for ((id, version) in expected) {
            val b = atoms.getAtom(library, id)?.takeIf { it.updatedAt == version && it.reviewable() } ?: return skip()
            if (!proofMatches(b) || a.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE ||
                b.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE) return skip()
            peers += b
        }
        if (peers.isNotEmpty()) {
            // A MANUAL atom is an authored source in itself. Until multi-source
            // manual provenance has an independent representation, do not fold
            // it into another atom (or add other source edges to it).
            if ((listOf(a) + peers).any { it.sourceKind == "MANUAL" }) return skip()
            val b = peers.first()
            val mergeRows = listOf(a) + peers
            val claimAuthors = mutableMapOf<String, ReviewClaimAttribution>()
            val sourceEdges = mergeRows.associate { it.id to atoms.sourcesOf(library, it.id).toSet() }
            session.liveSources(mergeRows, sourceEdges, claimAuthors = claimAuthors)
            if (claimAuthors.values.map { it.authorKey }.distinct().size > 1) return skip()
            if (!sameVerifiedAuthor(mergeRows, claimAuthors)) return if (note.unverifiedSynthesis) skip() else ask()
            if (note.unverifiedSynthesis) {
                // Scope, provenance, actual authors and versions were checked above.
                // This unresolved suggestion never authorizes an automatic write.
                if (!p.fullReview || note.mergeSummary.isNullOrBlank() || note.mergeKind !in setOf("theme", "evolution") ||
                    mergeRows.any { it.pinned || it.state == MemoryAtomState.TOMBSTONED }) return skip()
                return ask().copy(ledgerIds = p.ledgerIds.filterNot(affected::contains), verified = p.verified - affected.toSet())
            }
            if (note.mergeSummary != null) {
                if (groupSynthesisText(a, peers, note.mergeSummary, note.mergeKind) == null) return skip()
                if (!autoGroupSynthesis(a, peers, note.mergeSummary, note.mergeKind, claimAuthors)) return ask()
            } else {
                if (peers.size != 1) return skip()
                val timelessDuplicate = verifiedTimelessDuplicate(a, b, claimAuthors)
                if (a.occurredAt != b.occurredAt && !timelessDuplicate && !repeatedLedgerPreference(a, b)) {
                    // A bare cross-date merge is not authorized for eventful records.
                    // Stable eventless repeated claims may be shown for explicit review.
                    if (p.fullReview && reviewStableDuplicateCandidate(a, b)) return ask()
                    return skip()
                }
                if (a.occurredAt != b.occurredAt && !timelessDuplicate) return ask()
                if (!sameFact(a, b) && (a.statement.length > 800 || b.statement.length > 800)) return skip()
                if (!verifiedSameFact(a, b, claimAuthors)) return ask()
            }
        }
        if ((listOf(a) + peers).any { it.pinned || it.state == MemoryAtomState.TOMBSTONED ||
                ((p.fullReview || peers.size > 1) && ((it.importance ?: 0.0) >= 0.8 || it.negativeFeedbackCount > 0)) } ||
            p.requiresDeleteApproval(note)) return ask()
        if (note.isCompoundEdit) {
            val rewrite = note.rewrite?.let { requested ->
                maintenance.reviewVerifiedRewrite(library, owner, a, p.run, requested) ?: return ask()
            }
            val tags = note.tags?.let { proposed ->
                if (!maintenance.operationEnabled(library, "retag")) return ask()
                proposed.takeIf { it.size in 1..12 && it.distinct().size == it.size && it != a.tags && it.all { tag ->
                    tag.length in 1..24 && tag.isNotBlank() && tag == tag.trim() && extractableMemory(tag) && tag.none(Char::isISOControl)
                } } ?: return ask()
            }
            val dest = note.destination?.let { id ->
                if (!maintenance.operationEnabled(library, "move")) return ask()
                rows[id]?.takeIf { it.status == "ACTIVE" && it.lockLevel != "FIXED" &&
                    it.revision == note.destinationVersion && !guard.sensitive(it.name) && p.allowsTransferTarget(it.id, it.name) } ?: return ask()
            }
            val from = dest?.let { target -> rows[note.moveFromId ?: source]?.takeIf { g ->
                g.id in members.getValue(a.id) && g.id != target.id &&
                    (g.id == source || p.wholeLibrary && p.transferCatalog?.get(g.id) == g.name) &&
                    (note.moveFromRevision == null || note.moveFromRevision == g.revision) && g.status == "ACTIVE" &&
                    g.lockLevel != "FIXED" && !guard.sensitive(g.name)
            } ?: return ask() }
            val proofs = reviewHistoryProofs(session, atoms, library, listOf(a))
            if (a.id !in proofs) return ask()
            val transfer: (suspend () -> Unit)? = if (from != null && dest != null) suspend {
                service.transferMemberships(library, UniverseActor.Aire(DADDY_ACTOR_ID), listOf(a.id),
                    from.id, dest.id, from.revision, dest.revision, "星系复核组合归类")
                Unit
            } else null
            val receipt = merge.reviewCompoundEdit(library, a, edit, rewrite, tags, transfer, reviewActor = DADDY_ACTOR_ID)
            return p.affectedBy(members.values.flatten() + listOfNotNull(dest?.id))
                .recordReviewCompound(note, receipt, proofs[a.id]).bindHistoryProofs(receipt, proofs)
                .afterOwnMutation(a, originalEdges, atoms, service, library, session)
        }
        val operation = when {
            note.retireReason != null -> "retire"
            note.rewrite != null -> "rewrite"
            note.merge != null -> "merge"
            note.destination != null -> if (note.firstHome) "assign" else "move"
            note.tags != null -> "retag"
            else -> null
        }
        if (operation != null && !maintenance.operationEnabled(library, operation)) return ask()
        if (note.retireReason != null && members.getValue(a.id).size > 1) return ask()
        if (note.retireReason != null || note.rewrite != null) {
            val beforeProof = reviewAtomEditProof(session, p, a, atoms, library)
            val receipt = maintenance.review(library, owner, a, p.run, note) ?: return ask()
            val retire = note.retireReason != null
            return p.affectedBy(members.values.flatten())
                .recordReviewAtomEdit(a.id, if (retire) "已移除" else "已改写", receipt, beforeProof)
                .afterOwnMutation(a, originalEdges, atoms, service, library, session, retired = retire)
        }
        val actor = UniverseActor.Aire(DADDY_ACTOR_ID)
        fun logged(next: ReviewProgress, action: String, vararg ids: String) = next.affectedBy(members.values.flatten()).copy(
            receipts = next.receipts + ids,
            changes = listOf(ReviewChange(a.id, action, ids.last())) + next.changes)
        return when {
            peers.isNotEmpty() -> {
                val donorIds = peers.map { it.id }.toSet()
                val text = if (note.mergeSummary != null)
                    groupSynthesisText(a, peers, note.mergeSummary, note.mergeKind) ?: return ask()
                // This branch already verified the full same-fact proof above;
                // keep an existing wording even when observation times differ.
                else mergeText(a, peers.single()) ?: a.statement
                val linked = atoms.getAtoms(library).filter { it.id !in affected && it.state != MemoryAtomState.TOMBSTONED &&
                    it.relations.any(donorIds::contains) }
                // A merge may rewrite other atoms' incoming edges. The projection isn't
                // harmless merely because the donor is visible: check every affected row.
                for (other in linked) {
                    val owned = service.memberships(library, other.id).map { it.galaxyId }
                    if (p.fullReview) {
                        val edges = atoms.sourcesOf(library, other.id).toSet()
                        val original = session.liveSources(listOf(other), mapOf(other.id to edges))[other.id] ?: return ask()
                        if (original != p.originalStamps[other.id]) return ask()
                    }
                    if (other.pinned || other.id in scopes || other.id in archived || guard.maintenanceRestricted(other) ||
                        owned.any { rows[it]?.lockLevel == "FIXED" } ||
                        ((p.fullReview || peers.size > 1) && (guard.personal(other) || (other.importance ?: 0.0) >= 0.8 ||
                            !p.ownsReviewMember(other.id, owned) || other.updatedAt != p.versions[other.id] ||
                            p.stamps[other.id] != reviewIdentity(other, source, owned,
                                atoms.sourcesOf(library, other.id).toSet()).stamp))) return ask()
                }
                // Both model and local duplicate paths end at the same reversible Room transaction.
                val undoProofs = reviewHistoryProofs(session, atoms, library, listOf(a) + peers + linked)
                val receipt = merge.merge(library, a.id, peers.map { it.id }, text, preserveReviewLocks = true)
                val ledger = if (p.fullReview || donorIds.any { it in p.ledgerIds })
                    (p.ledgerIds.filterNot { it in donorIds } + a.id).distinct() else p.ledgerIds
                val updated = logged(p.copy(merged = p.merged + 1, ledgerIds = ledger), "已合并", receipt)
                updated.bindHistoryProofs(receipt, undoProofs).afterSynthesis(a, peers, linked.map { it.id }, atoms, service, library, session)
            }
            note.destination != null -> {
                val dest = rows[note.destination]?.takeIf { it.status == "ACTIVE" && it.lockLevel != "FIXED" &&
                    it.revision == note.destinationVersion && !guard.sensitive(it.name) && p.allowsTransferTarget(it.id, it.name) } ?: return skip()
                if (note.firstHome) {
                    if (!p.fullReview || !p.wholeLibrary || p.frozenMembers[a.id] != emptySet<String>() ||
                        members.getValue(a.id).isNotEmpty() || note.moveFromId != null ||
                        (dest.manualHoldUntil ?: 0L) > System.currentTimeMillis()) return ask()
                    val undoProofs = reviewHistoryProofs(session, atoms, library, listOf(a))
                    check(a.id in undoProofs)
                    val receipt = merge.editReviewSelection(library, listOf(a.id)) {
                        // Reuse native automatic assignment, including its manual-removal safeguard.
                        service.assign(library, UniverseActor.Auto(DADDY_ACTOR_ID, "consolidation"), listOf(a.id), dest.id,
                            expectedRevision = dest.revision, reason = "整库复核首次归类")
                        check(service.memberships(library, a.id).any { it.galaxyId == dest.id })
                    }
                    return p.affectedBy(listOf(dest.id)).copy(placed = p.placed + 1, receipts = p.receipts + receipt,
                        changes = listOf(ReviewChange(a.id, "归入「" + dest.name.take(18) + "」", receipt,
                            operation = "memory_atom_batch", priorProofs = undoProofs)) + p.changes)
                        .afterOwnMutation(a, originalEdges, atoms, service, library, session)
                }
                val from = rows[note.moveFromId ?: source]?.takeIf { g -> g.id in members.getValue(a.id) && g.id != dest.id &&
                    (g.id == source || p.wholeLibrary && p.transferCatalog?.get(g.id) == g.name) &&
                    (note.moveFromRevision == null || note.moveFromRevision == g.revision) && g.status == "ACTIVE" &&
                    g.lockLevel != "FIXED" && !guard.sensitive(g.name) } ?: return skip()
                // Reuse the review history's existing atom snapshot undo, so the
                // visible "撤回" action restores both memberships in one operation.
                val undoProofs = reviewHistoryProofs(session, atoms, library, listOf(a))
                val receipt = merge.editReviewSelection(library, listOf(a.id)) {
                    service.transferMemberships(library, actor, listOf(a.id), from.id, dest.id,
                        from.revision, dest.revision, "星系复核归类")
                }
                p.affectedBy(members.values.flatten() + dest.id).copy(placed = p.placed + 1, receipts = p.receipts + receipt,
                    changes = listOf(ReviewChange(a.id, "移到「" + dest.name.take(18) + "」",
                        receipt, operation = "memory_atom_batch", priorProofs = undoProofs)) + p.changes)
                    .afterOwnMutation(a, originalEdges, atoms, service, library, session)
            }
            note.tags != null -> {
                val tags = note.tags.distinct()
                if (tags == a.tags || tags.size > 12) return ask()
                val beforeProof = reviewAtomEditProof(session, p, a, atoms, library)
                val receipt = merge.reviewAtomEdit(library, a, edit, tags = tags, reviewActor = DADDY_ACTOR_ID)
                p.affectedBy(members.values.flatten())
                    .recordReviewAtomEdit(a.id, "已更新标签", receipt, beforeProof)
                    .afterOwnMutation(a, originalEdges, atoms, service, library, session)
            }
            else -> ask()
        }
    }
}
