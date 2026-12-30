package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.ai.prompts.galaxyAuditText

import me.rerere.rikkahub.data.ai.prompts.TaskPrompt
import me.rerere.rikkahub.data.archive.sourceClock

import android.content.Context
import kotlinx.serialization.json.*
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.ai.memoryCacheSession
import me.rerere.rikkahub.data.ai.memoryPages
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.ai.reviewEvidence
import me.rerere.rikkahub.data.ai.requiresLiveOriginalProof
import me.rerere.rikkahub.data.ai.memoryTextGenerationParams
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import androidx.work.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import me.rerere.rikkahub.data.model.narrationMain
import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File
import java.util.UUID
import kotlin.uuid.Uuid

@Serializable
internal data class AtomCursor(
    val position: Int = 0,
    val paused: Boolean = false,
    val anchor: String? = null,
    val status: String = "未开始",
    val pending: List<AtomCandidate> = emptyList(),
    val receipts: List<String> = emptyList(),
    val failures: List<String> = emptyList(),
    val skipped: Int = 0,
    val writing: List<AtomCandidate> = emptyList(),
    val batchKey: String? = null,
    val windowLimit: Int = 300,
    val digest: String = "",
    val acceptedCount: Int = 0,
    val reviewCount: Int = 0,
    val interpretationReviewCount: Int = 0,
    val localPasses: Int = 0,
    val orbit: Int = 0,
    val idleBatch: IdleReviewBatch? = null,
    val batchNumber: Int = 0,
    val batchEnd: Int = 0,
    val offset: Int = 0,
    val partialStamp: String? = null,
    val idleReviewStamps: Map<String, String>? = null,
    // Explicit nightly drifting dispositions, independent of ordinary review baselines.
    val nightDriftStamps: Map<String, String>? = null,
    val pauseRequested: Boolean = false,
    val inputEpoch: String = "initial",
    val workHandoff: AtomWorkHandoff? = null,
    val suppressPrior: Boolean = false,
    val rollingContext: List<AtomCandidate> = emptyList(),
    val lastExtractionTrigger: String = "",
    val atomAutoClock: AutoMemoryClock = AutoMemoryClock(),
    val galaxyAutoClock: AutoMemoryClock = AutoMemoryClock(),
    val decisionAutoClock: AutoMemoryClock = AutoMemoryClock(),
    val decisionInputStamps: Map<String, String>? = null,
    val extractionDispatch: AtomDispatchFence? = null,
    val semanticReceipt: AtomSemanticReceipt? = null,
    val deferredExtractionPages: Int = 0,
    val deferredPages: List<AtomDeferredPage> = emptyList(),
    val deferredReplay: AtomDeferredReplay? = null,
    val confirmedResendBasis: String? = null,
)

/** Candidate approvals write their own receipts under the queue lock; they are
 * independent of the source page already sent to the extraction model. */
internal fun AtomCursor.sameExtractionInput(other: AtomCursor): Boolean =
    inputEpoch == other.inputEpoch && position == other.position && anchor == other.anchor &&
        offset == other.offset && partialStamp == other.partialStamp && batchEnd == other.batchEnd &&
        windowLimit == other.windowLimit && digest == other.digest && workHandoff == other.workHandoff &&
        suppressPrior == other.suppressPrior && rollingContext == other.rollingContext && idleBatch == other.idleBatch && deferredReplay == other.deferredReplay &&
        batchNumber == other.batchNumber && paused == other.paused

private val extractionPrivacy = me.rerere.rikkahub.data.ai.RecallIntent("")

private fun UIMessage.eligibleText(): String? {
    // An extraction source identity represents the whole selected message,
    // not a bubble range. Do not disclose any part of a partially hidden
    // message: later full-original verification uses the same fail-closed rule.
    if (isPermanentlyDeleted || isHiddenFromTimeline || hiddenSegments.isNotEmpty() || isContextCheckpoint ||
        role !in setOf(MessageRole.USER, MessageRole.ASSISTANT) || getTools().isNotEmpty()) return null
    return parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
        .takeIf { it.isNotBlank() && extractableMemory(it) && !extractionPrivacy.maintenanceRestricted(it) }
}

internal fun UIMessage.evidenceLine(window: String, actor: Assistant): EvidenceLine? {
    val text = eligibleText() ?: return null
    val ref = AtomicMemoryRepository.chatSourceRef(window, id.toString())
    val speaker = if (role == MessageRole.ASSISTANT) actor.name.ifBlank { "Aire" } else null
    return EvidenceLine(ref, text, speaker, atomDigest("$ref/$role/$text"))
}

private fun UIMessage.atomTurn(window: String, actor: Assistant) = AtomTurn(
    id.toString(), role.name, createdAt.toInstant(TimeZone.currentSystemDefault()).toEpochMilliseconds(),
    evidenceLine(window, actor), sourceClock().takeIf { it.precision == "exact" }?.epochMillis,
)

internal suspend fun ConversationRepository.readAtomExtractionBatch(window: Uuid, actor: Assistant,
    cursor: AtomCursor): AtomRead? = withAtomMessages(window) { header, keys, read ->
    if (header.assistantId != actor.id) null
    else readAtomBatch(keys, cursor) { read(it).atomTurn(window.toString(), actor) }
}

/** A visibility change before the provider call invalidates the whole prepared page. */
internal suspend fun ConversationRepository.atomDispatchSourceUnchanged(window: Uuid, actor: Assistant,
    snapshot: AtomRead, cursor: AtomCursor): Boolean =
    withAtomMessages(window) { header, keys, read ->
        header.assistantId == actor.id &&
            snapshot.unchanged(keys, cursor) { read(it).atomTurn(window.toString(), actor) }
    } == true

private suspend fun ConversationRepository.verifySources(
    window: String, actor: Assistant, rows: List<AtomCandidate>,
): (AtomCandidate) -> Boolean {
    if (rows.isEmpty()) return { false }
    val matches = requireNotNull(withAtomMessages(Uuid.parse(window)) { header, keys, read ->
        check(header.assistantId == actor.id)
        verifiedQuotes(window, rows, keys) { read(it).evidenceLine(window, actor) }
    })
    return { row -> row.evidence.all { it in matches } }
}

private suspend fun ConversationRepository.hasAtomWork(id: Uuid, state: AtomCursor): Boolean? =
    withAtomMessages(id) { _, keys, _ -> resumePosition(keys, state.position, state.anchor) < keys.size }

internal object AtomQueue {
    val revision = MutableStateFlow(0L)
    val lock = Mutex()
    // Only the process that durably claimed a dispatch can finish it. Manual
    // and nightly WorkManager chains may otherwise overlap the same window.
    val activeDispatches = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    val activeNightDriftTasks = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private fun folder(context: Context) = File(context.noBackupFilesDir, "atom-queue")
    private fun handle(actor: Assistant, window: String) =
        UUID.nameUUIDFromBytes("${actor.id}/${actor.memoryId}/$window".toByteArray())

    @Synchronized
    fun read(context: Context, actor: Assistant, window: String): AtomCursor {
        val id = handle(actor, window)
        val dir = folder(context)
        if (!File(dir, "$id.snapshot").exists() && !File(dir, "$id.snapshot.bak").exists()) return AtomCursor()
        return EncryptedSnapshotStore(dir, AtomCursor.serializer()).read(id)
    }

    @Synchronized
    fun save(context: Context, actor: Assistant, window: String, cursor: AtomCursor) {
        EncryptedSnapshotStore(folder(context), AtomCursor.serializer()).write(handle(actor, window), cursor)
        revision.value++
    }

    /** A snapshot is not a disclosure grant. Recheck the actual current owner,
     * original message/speaker/stamp and archive boundary before display or write. */
    suspend fun verifiedCandidateRows(store: SettingsStore, archive: ConversationRepository,
        actor: Assistant, window: String, rows: List<AtomCandidate>): List<AtomCandidate> {
        if (rows.isEmpty()) return emptyList()
        val current = store.awaitLoaded().getAssistantById(actor.id)?.takeIf {
            it.memoryId == actor.memoryId && it.enableMemory && it.atomizationEnabled && !it.isSecretary
        } ?: return emptyList()
        if (archive.observeBranchMetadata(current.id).first().any { it.join?.archiveId?.toString() == window }) return emptyList()
        return try {
            val verified = archive.verifySources(window, current, rows)
            rows.filter { it.stamp != null && it.evidence.all { e -> e.stamp != null } && verified(it) }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { emptyList() }
    }

    suspend fun invalidate(context: Context, actor: Assistant, window: String, removed: Set<String>? = null) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (removed == null) {
                    EncryptedSnapshotStore(folder(context), AtomCursor.serializer()).discard(handle(actor, window))
                    revision.value++
                    return@withLock
                }
                val current = read(context, actor, window)
                fun obsolete(row: AtomCandidate) = row.sources.any { it.substringAfter('#') in removed }
                val interrupted = current.writing.any(::obsolete)
                if (current.digest.isNotBlank() || current.rollingContext.any(::obsolete) || current.offset > 0 || current.batchEnd > 0 ||
                    interrupted || current.pending.any(::obsolete)) {
                    // Do not turn an interrupted automatic batch into unbounded manual review.
                    val recovered = if (interrupted) current.writing.filterNot(::obsolete) else emptyList()
                    val previouslyReviewed = current.batchKey?.startsWith("review/") == true
                    val accepted = if (interrupted && !previouslyReviewed) {
                        (current.acceptedCount - current.writing.size).coerceAtLeast(0)
                    } else current.acceptedCount
                    val offered = if (previouslyReviewed) recovered else {
                        recovered
                    }
                    val valid = current.pending.filterNot(::obsolete) + offered
                    save(context, actor, window, current.copy(
                        pending = valid,
                        acceptedCount = accepted,
                        reviewCount = current.reviewCount + if (previouslyReviewed) 0 else offered.size,
                        skipped = current.skipped + recovered.size - offered.size,
                        digest = "", workHandoff = null, suppressPrior = false,
                        rollingContext = current.rollingContext.filterNot(::obsolete),
                        offset = 0, batchEnd = 0, partialStamp = null,
                        writing = if (interrupted) emptyList() else current.writing,
                        batchKey = if (interrupted) null else current.batchKey,
                        status = if (valid.isEmpty()) "已处理" else "待审阅",
                    ))
                }
            }
        }
    }

    fun enqueue(context: Context, window: Uuid, force: Boolean = false, trigger: String = "", follow: Boolean = false, defer: Boolean = false) {
        enqueueTracked(context, window, force, trigger, follow, defer)
    }

    fun enqueueTracked(context: Context, window: Uuid, force: Boolean, trigger: String, follow: Boolean, defer: Boolean = false): Operation {
        val idle = trigger == "idle_main"
        val delayed = trigger == "daily" && !follow
        val work = OneTimeWorkRequestBuilder<MemoryAtomizationWorker>()
            .addTag("infoset.atom.progress")
            .addTag("atomize/$window")
            .setInputData(workDataOf("window" to window.toString(), "flush" to force, "trigger" to trigger))
            .apply {
                if (idle) {
                    val delay = NightDreamSchedule.delayMillis(context, window.toString(), defer)
                    setInitialDelay(maxOf(delay, if (!follow) 120_000L else 0L), java.util.concurrent.TimeUnit.MILLISECONDS)
                }
            }
            .apply { if (delayed) setInitialDelay(24L, java.util.concurrent.TimeUnit.HOURS) }
            .build()
        val key = if (idle) "idle-atoms/$window" else if (delayed) "daily-atoms/$window" else "atomize/$window"
        return WorkManager.getInstance(context).enqueueUniqueWork(key,
            when {
                idle && !follow -> ExistingWorkPolicy.KEEP
                delayed -> ExistingWorkPolicy.KEEP
                else -> ExistingWorkPolicy.APPEND_OR_REPLACE
            }, work)
    }

    fun sourceText(chat: Conversation, ref: String): String? {
        if (ref.substringBefore('#') != chat.id.toString()) return null
        return chat.currentMessages.firstOrNull {
            it.id.toString() == ref.substringAfter('#')
        }?.eligibleText()
    }

    suspend fun resolveUncertainExtraction(context: Context, actor: Assistant, window: String,
        expected: AtomCursor, retry: Boolean, archive: ConversationRepository) {
        lock.withLock {
            val live = read(context, actor, window)
            check(live == expected && live.extractionDispatch != null &&
                live.extractionDispatch.token !in activeDispatches)
            val fenced = if (live.paused) live else live.pauseUncertainExtraction()
            val id = Uuid.parse(window)
            check(archive.atomHeader(id)?.assistantId == actor.id)
            val next = if (!retry && fenced.deferredReplay != null && fenced.semanticReceipt == null) fenced.restoreDeferred(false)
            else requireNotNull(archive.withAtomMessages(id) { header, keys, read ->
                check(header.assistantId == actor.id)
                val snapshot = readAtomBatch(keys, fenced) { read(it).atomTurn(window, actor) }
                if (fenced.semanticReceipt != null && fenced.extractionDispatch?.basis != snapshot.dispatchBasis(fenced)) {
                    return@withAtomMessages fenced.copy(paused = true, semanticReceipt = null,
                        extractionDispatch = null, confirmedResendBasis = null,
                        status = "原话已变化，旧结果未写入；可重新核对当前原话")
                }
                check(fenced.extractionDispatch?.basis == snapshot.dispatchBasis(fenced)) {
                    "所确认的原话或权限已变化，没有重发。"
                }
                if (retry) fenced.confirmExtractionRetry()
                else fenced.skipUncertainExtraction(snapshot, keys.getOrNull(snapshot.page.end - 1))
            })
            save(context, actor, window, next)
            if (!next.paused) enqueue(context, id, true, next.deferredReplay?.let { "deferred/" + it.pageId }.orEmpty())
        }
    }

    suspend fun leaveDeferredPage(context: Context, actor: Assistant, window: String, expected: AtomCursor) =
        lock.withLock {
            val live = read(context, actor, window)
            check(live == expected && live.deferredReplay?.prepared == false && live.extractionDispatch == null &&
                live.writing.isEmpty() && live.batchKey == null)
            save(context, actor, window, live.restoreDeferred(false))
        }

    suspend fun reopenDeferredPage(context: Context, actor: Assistant, window: String, expected: AtomCursor,
        pageId: String, archive: ConversationRepository) = lock.withLock {
        val current = read(context, actor, window)
        check(current == expected)
        val next = current.beginDeferred(pageId)
        val page = next.deferredPages.single { it.id == pageId }
        val uuid = Uuid.parse(window)
        val read = archive.readAtomExtractionBatch(uuid, actor, next)
        check(read != null && read.dispatchBasis(next) == page.basis) { "原话、权限或分页已变化，未重新发送" }
        save(context, actor, window, next)
        enqueue(context, uuid, true, "deferred/" + pageId)
    }

    // Room's idempotent commit checks the durable batch receipt BEFORE invoking
    // its validation callback. Only this typed validation rejection means the
    // transaction definitively rolled back without a receipt. Other failures
    // retain the prepared page for reconciliation, not another model call.
    suspend fun closeDeferred(context: Context, actor: Assistant, window: String, state: AtomCursor,
        archive: ConversationRepository, service: AtomMergeService, store: SettingsStore) {
        val restored = try {
            finish(context, actor, window, state, archive, service, store).restoreDeferred(true)
        } catch (_: AtomPreparedSourceRevoked) { state.rollbackDeferredInputs() }
        save(context, actor, window, restored)
    }

    suspend fun finish(
        context: Context,
        actor: Assistant,
        window: String,
        state: AtomCursor,
        archive: ConversationRepository,
        service: AtomMergeService,
        store: SettingsStore,
    ): AtomCursor {
        val key = state.batchKey ?: return state
        var validate: Set<AtomCandidate>? = null
        service.prepareCategories(actor.memoryId)
        val receipt = service.commitCandidates(actor.memoryId, state.writing, key, actorId = actor.id, acceptLocalSemanticProof = true) { row ->
            check(!row.needsInterpretation) { "请先核对候选释义或明确保留原话" }
            val verified = validate ?: verifiedCandidateRows(store, archive, actor, window, state.writing).toSet().also { validate = it }
            if (row !in verified) throw AtomPreparedSourceRevoked()
        }
        return state.copy(
            writing = emptyList(),
            batchKey = null,
            receipts = state.receipts + receipt,
            status = if (state.pending.isEmpty()) "已提交" else "待审阅"
        ).also { save(context, actor, window, it) }
    }
}

class MemoryAtomizationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(
    context,
    params
), KoinComponent {
    private val archive by inject<ConversationRepository>()
    private val store by inject<SettingsStore>()
    private val atoms by inject<AtomicMemoryRepository>()
    private val service by inject<AtomMergeService>()

    private val runtime by inject<RuntimeModelExecutor>()
    private val extractionMeter by inject<me.rerere.rikkahub.data.runtime.MemoryMeter>()
    private val records by inject<MemoryRepository>()
    private val dreams by inject<MemoryConsolidationScheduler>()
    private val galaxies by inject<MemoryGalaxyRepository>()
    private val canonicalLedger by inject<CanonicalLedgerSync>()
    private val wakeRuntime by inject<me.rerere.rikkahub.service.AireNudgeRuntime>()

    private fun noticeKey(owner: Assistant, window: String) = "${owner.id}/${owner.memoryId}/$window"

    private fun nightResult(owner: Assistant, window: String, evening: java.time.LocalDate?, outcome: NightOutcome) {
        if (evening == null) return
        val live = store.settingsFlow.value
        val agent = live.getAssistantById(owner.id) ?: return
        if (live.assistantId != owner.id || agent.memoryId != owner.memoryId || !agent.enableMemory ||
            !agent.atomizationModelEnabled || !agent.autoConsolidateMemory || agent.atomizationWindow != window ||
            agent.atomizationTrigger != "idle_main") return
        NightOutcomeNotice.finish(applicationContext, noticeKey(owner, window), evening, outcome)
    }

    private suspend fun selectEvidence(
        chat: Conversation, lines: Map<Int, EvidenceLine>, previous: String, library: String,
        validateHandoff: suspend () -> Boolean,
        beforeDispatch: suspend () -> Unit,
    ): WindowDigest {
        if (lines.keys.none { it >= 0 }) return WindowDigest(previous, emptyMap())
        val settings = store.awaitLoaded()
        val assistant = requireNotNull(settings.getAssistantById(chat.assistantId))
        check(assistant.memoryId == library && assistant.enableMemory && assistant.atomizationEnabled && assistant.atomizationModelEnabled)
        val project = chat.config?.projectContext?.instructions.orEmpty().safePrefix(1000)
            .takeUnless { extractionPrivacy.maintenanceRestricted(it) }.orEmpty()
        val scopes = atoms.recallScopes(library)
        val permitted = setOf("assistant:" + assistant.id, "conversation:" + chat.id)
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archive.observeBranchMetadata(assistant.id).first()
            .mapNotNull { it.join?.archiveId?.toString() }.toSet())
        val instructions = me.rerere.rikkahub.data.ai.memoryStageContext(
            records, assistant, "原子提取", project, settings, atoms = atoms, archived = guard.excludedWindows, context = applicationContext)
        val hidden = atoms.excludedSources(library, guard)
        val rankedReferences = memoryReferenceAtoms(atoms.getAtoms(library).filterNot {
            it.id in hidden || guard.maintenanceRestricted(it)
        }, scopes, permitted, previous + lines.values.joinToString(" ", limit = 32) { it.text.safePrefix(320) })
        val proofGate = me.rerere.rikkahub.data.ai.DriftOriginals()
        suspend fun verifiedReferences(rows: List<me.rerere.rikkahub.data.model.MemoryAtom>): List<me.rerere.rikkahub.data.model.MemoryAtom> {
            if (rows.isEmpty()) return emptyList()
            val prefs = store.awaitLoaded()
            val current = requireNotNull(prefs.getAssistantById(assistant.id))
            val windows = prefs.assistants.filter { it.memoryId == library }.flatMap {
                archive.observeBranchMetadata(it.id).first().mapNotNull { branch -> branch.join?.archiveId?.toString() }
            }.toSet()
            val nowGuard = me.rerere.rikkahub.data.ai.RecallIntent("", windows)
            val scoped = atoms.recallScopes(library)
            val blocked = atoms.excludedSources(library, nowGuard) + scoped.filterValues { it !in permitted }.keys
            val live = atoms.visibleAtomsById(library, rows.mapTo(hashSetOf()) { it.id })
            val unchanged = me.rerere.rikkahub.data.ai.unchangedDisclosureRows(rows, live, library, blocked, nowGuard)
            return proofGate.filter(unchanged, atoms.ledgerSourceEdges(library)) { candidates, links ->
                liveReviewSourceFingerprints(archive, prefs, current, candidates, links,
                    scoped.filterValues { it !in permitted }, windows) +
                    GalaxyReviews(applicationContext, current.id, library, "atomize-manual-proof")
                        .liveSources(candidates.filter { it.sourceKind == "MANUAL" }, links)
            }
        }
        val verified = verifiedReferences(rankedReferences)
        val context = verified.joinToString("\n") { it.statement.take(160).trim() }
        val data = buildJsonArray {
            for ((i, line) in lines) {
                add(buildJsonObject {
                    put("n", i)
                    put("role", if (line.speaker == null) "USER" else "ASSISTANT")
                    put("text", line.text)
                })
            }
        }
        val task = "atomize/" + UUID.randomUUID()
        val level = settings.memoryModelReasoningLevel
        val answer = try {
            runtime.executeSingleStep(
                taskId = task, operation = ModelOperation.MEMORY_EXTRACT, checkpointRef = task,
                allowFallbackAfterRequestFailure = false,
                usageTag = UsageTag(UsageSource.MEMORY, chat.assistantId, chat.id, memoryTask = "atomize/${chat.id}", memoryStage = "原子提取"),
                request = { prepared ->
                    val model = prepared.model.copy(tools = emptySet())
                    // A missing RMB price is a definite local admission refusal,
                    // before constructing a dispatch fence or transport cap.
                    // The runtime still independently reserves the actual call.
                    val limits = extractionMeter.load().limits
                    val priceKey = "${prepared.providerSetting.id}/${model.id}/${model.modelId}"
                    if (limits.paused) throw me.rerere.rikkahub.data.runtime.MemoryBudgetStop("记忆模型请求已暂停")
                    if (limits.anyCeiling && limits.prices[priceKey]?.valid() != true)
                        throw me.rerere.rikkahub.data.runtime.MemoryBudgetStop("请先填写当前记忆模型的人民币单价")
                    val params = memoryTextGenerationParams(model,
                        memoryCacheSession(chat.assistantId, library, "atomize", chat.id.toString(), model.id.toString()),
                        if (level == ReasoningLevel.OFF && model.modelId.contains("gpt-6.3-astra", true)) ReasoningLevel.LOW else level)
                    runtime.annotateAttempt(prepared.attempt.id, params)
                    if (!validateHandoff()) throw AtomHandoffExpired()
                    check(verifiedReferences(verified).size == verified.size) { "本批参考来源已变化，未发送旧材料" }
                    val currentPrefs = store.awaitLoaded()
                    val currentActor = requireNotNull(currentPrefs.getAssistantById(chat.assistantId))
                    val currentProject = archive.getConversationById(chat.id)?.config?.projectContext?.instructions.orEmpty()
                        .safePrefix(1000).takeUnless { extractionPrivacy.maintenanceRestricted(it) }.orEmpty()
                    val currentWindows = archive.observeBranchMetadata(currentActor.id).first()
                        .mapNotNull { it.join?.archiveId?.toString() }.toSet()
                    check(currentActor == assistant && currentProject == project &&
                        me.rerere.rikkahub.data.ai.memoryStageContext(records, currentActor, "原子提取", currentProject,
                            currentPrefs, atoms = atoms, archived = currentWindows, context = applicationContext) == instructions
                    ) { "本批背景或授权已变化，未发送旧材料" }
                    beforeDispatch()
                    val result = prepared.provider.generateText(prepared.providerSetting, listOf(
                        UIMessage.system(TaskPrompt.WINDOW.resolve(assistant, atomExtractionPrompt) + "\n" + instructions),
                        UIMessage.user(atomExtractionInput(context, previous, data).toString())
                    ), params)
                    result to params.maxTokens
                }
            )
        } catch (failure: Throwable) {
            withContext(NonCancellable) { runCatching { runtime.abandonTask(task, "atom_extraction_interrupted") } }
            throw failure
        }
        // The HTTP request completed even if model output was incomplete: preserve its actual
        // usage/finish receipt, then quarantine rather than silently converting it to local success.
        val (response, outputLimit) = answer
        if (me.rerere.rikkahub.data.ai.compressionOutputInterrupted(response.finishReason, response.usage?.completionTokens, outputLimit) ||
            me.rerere.rikkahub.data.ai.compressionUnsuccessfulFinish(response.finishReason) ||
            response.finishReason?.lowercase() in setOf("aborted", "insufficient_system_resource"))
            throw AtomExtractionIncomplete("模型回复被截断或未完成，本页未完成。")
        return try {
            val digest = parseWindowDigest(response.message.toText(), lines.mapValues { it.value.text })
            val rolling = digest.summary.safePrefix(600).takeIf {
                it.isNotBlank() && extractableMemory(it) && !guard.maintenanceRestricted(it)
            } ?: previous
            WindowDigest(rolling, digest.quotes, digest.labels, bundles = digest.bundles, entries = digest.entries)
        } catch (_: RuntimeException) {
            throw AtomExtractionIncomplete("模型返回的格式无法完整解析，本页未完成。")
        }
    }

    private suspend fun verifySemanticPage(
        chat: Conversation, owner: Assistant, plan: AtomSemanticPlan,
        beforeDispatch: suspend () -> Unit,
    ): Set<String> {
        if (plan.entries.isEmpty()) return emptySet()
        val task = "atomize-verify/" + UUID.randomUUID()
        val settings = store.awaitLoaded()
        val input = plan.input()
        val answer = try {
            runtime.executeSingleStep(taskId = task, checkpointRef = task,
                operation = ModelOperation.MEMORY_EXTRACT, allowFallbackAfterRequestFailure = false,
                usageTag = UsageTag(UsageSource.MEMORY, chat.assistantId, chat.id,
                    memoryTask = "atomize/" + chat.id, memoryStage = "原子语义核对"),
                request = { prepared ->
                    val model = prepared.model.copy(tools = emptySet())
                    val params = memoryTextGenerationParams(model,
                        memoryCacheSession(chat.assistantId, owner.memoryId, "atomize-verify", chat.id.toString(),
                            model.id.toString()), settings.memoryModelReasoningLevel)
                    val demand = 128 + plan.entries.size * 76
                    if (params.maxTokens != null && params.maxTokens!! < demand) throw AtomExtractionIncomplete("核对输出额度不足，未发送")
                    runtime.annotateAttempt(prepared.attempt.id, params)
                    beforeDispatch()
                    val reply = prepared.provider.generateText(prepared.providerSetting,
                        listOf(UIMessage.system(atomSemanticVerifyPrompt), UIMessage.user(input.toString())),
                        params)
                    reply to params.maxTokens
                })
        } catch (failure: Throwable) {
            withContext(NonCancellable) { runCatching { runtime.abandonTask(task, "atom_semantic_verification_interrupted") } }
            throw failure
        }
        val (reply, cap) = answer
        if (me.rerere.rikkahub.data.ai.compressionOutputInterrupted(reply.finishReason, reply.usage?.completionTokens, cap) ||
            me.rerere.rikkahub.data.ai.compressionUnsuccessfulFinish(reply.finishReason))
            throw AtomExtractionIncomplete("语义核对未完整返回")
        return plan.accept(reply.message.toText())
    }

    /** Only the exact persisted auxiliary task is closed; no unrelated chat or
     * memory lane is changed. Its usage receipt is not reset or refunded. */
    private suspend fun abandonNightDriftTask(owner: Assistant, taskId: String?) {
        if (taskId == null || !nightDriftTaskOwnedBy(taskId, owner.memoryId, owner.id.toString()) ||
            taskId in AtomQueue.activeNightDriftTasks) return
        val task = runtime.state.value.tasks.singleOrNull { it.taskId == taskId && it.checkpointRef == taskId &&
            it.operation == ModelOperation.MEMORY_ORGANIZE } ?: return
        if (task.status !in setOf(me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.COMPLETED,
                me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.FAILED,
                me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.CANCELLED))
            runtime.abandonTask(taskId, "night_drift_unconfirmed")
    }

    private fun canStartNightStep(id: String): Boolean =
        NightDreamSchedule.openEvening(applicationContext, id) != null &&
            !androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) &&
            runtime.state.value.tasks.none {
                it.status !in setOf(me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.COMPLETED,
                    me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.FAILED,
                    me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus.CANCELLED)
            }

    private fun deferNight(id: String): Result {
        AtomQueue.enqueue(applicationContext, Uuid.parse(id), true, "idle_main", follow = true, defer = true)
        return Result.success()
    }

    override suspend fun doWork(): Result = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { doGuardedWork() }

    private suspend fun doGuardedWork(): Result = withContext(Dispatchers.IO) {
        val id = inputData.getString("window") ?: return@withContext Result.failure()
        val flush = inputData.getBoolean("flush", false)
        val trigger = inputData.getString("trigger").orEmpty()
        val idle = trigger == "idle_main"
        val replayId = trigger.takeIf { it.startsWith("deferred/") }?.substringAfter('/')
        val startedEvening = if (idle) NightDreamSchedule.openEvening(applicationContext, id) else null
        fun Assistant.allowed() = enableMemory && atomizationEnabled && atomizationModelEnabled && flush && (trigger.isEmpty() || replayId != null ||
            (idle && atomizationTrigger == trigger && atomizationWindow == id && autoConsolidateMemory))
        val initial = archive.atomHeader(Uuid.parse(id)) ?: return@withContext Result.success()
        val owner = store.awaitLoaded().getAssistantById(initial.assistantId) ?: return@withContext Result.success()
        if (!owner.allowed() || owner.isSecretary) {
            if (replayId != null) AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                if (saved.deferredReplay?.pageId == replayId && saved.deferredReplay.prepared == false &&
                    saved.extractionDispatch == null && saved.writing.isEmpty())
                    AtomQueue.save(applicationContext, owner, id, saved.restoreDeferred(false))
            }
            return@withContext Result.success()
        }
        if (idle) {
            val pinned = applicationContext.readStringPreference("infoset.primaryConversationIdV2.${owner.id}")
                ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
            val main = narrationMain(owner.id, pinned, archive.observeBranchMetadata(owner.id).first())
            if (main != initial.id) return@withContext Result.success()
            // Recover this page's orphan before the general runtime-idle gate:
            // process recovery can otherwise leave READY_TO_RESUME blocking
            // every future night before it ever sees our durable cursor.
            val orphan = AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                val pending = saved.idleBatch?.takeIf { it.driftInFlight &&
                    it.driftRuntimeTask?.let { task -> task !in AtomQueue.activeNightDriftTasks } != false }
                if (pending != null) {
                    AtomQueue.save(applicationContext, owner, id, saved.copy(paused = true,
                        status = "漂流归类上次请求未确认 · 点击继续"))
                }
                pending
            }
            if (orphan != null) {
                abandonNightDriftTask(owner, orphan.driftRuntimeTask)
                return@withContext Result.success()
            }
            if (!canStartNightStep(id)) return@withContext deferNight(id)
        }
        var ownedDispatch: String? = null
        try {
        var oldState = try {
            AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                val replay = saved.deferredReplay
                if (replay?.prepared == true) {
                    AtomQueue.closeDeferred(applicationContext, owner, id, saved, archive, service, store)
                    return@withContext Result.success()
                }
                if (replayId != replay?.pageId) return@withContext Result.success()
                saved.extractionDispatch?.let { fence ->
                    // An overlapping foreground/nightly chain must not pause
                    // or duplicate an actual live request. An orphan is paused.
                    if (fence.token in AtomQueue.activeDispatches) return@withContext Result.success()
                    val receipt = saved.semanticReceipt?.takeIf { it.token == fence.token && it.basis == fence.basis }
                    if (receipt != null && !saved.paused && !saved.pauseRequested) {
                        // The first model response had already completed. On restart
                        // never send it (or the possibly-paid verifier) again.
                        ownedDispatch = fence.token
                        AtomQueue.activeDispatches += fence.token
                        return@withLock saved.copy(semanticReceipt = receipt.copy(checking = false,
                            checkIncomplete = receipt.checkIncomplete || receipt.checking)).also {
                            AtomQueue.save(applicationContext, owner, id, it)
                        }
                    }
                    return@withLock saved.pauseUncertainExtraction().also {
                        if (it != saved) AtomQueue.save(applicationContext, owner, id, it)
                    }
                }
                if (saved.pauseRequested) {
                    // A previous worker stopped before its paid checkpoint. Preserve its
                    // evidence and require an explicit resume rather than blindly replay.
                    return@withLock saved.copy(paused = true, pauseRequested = false, status = "已暂停 · 保留断点")
                        .also { AtomQueue.save(applicationContext, owner, id, it) }
                }
                val active = if (idle && saved.paused && (saved.status == "已读完 · 已暂停" || saved.status == "等待自动启动条件")) {
                    saved.copy(paused = false, status = "等待开始").also { AtomQueue.save(applicationContext, owner, id, it) }
                } else saved
                // Reconcile any saved receipt before paying for the next provider call.
                if (active.paused || active.writing.isEmpty()) active
                else AtomQueue.finish(applicationContext, owner, id, active, archive, service, store)
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return@withContext if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
        if (oldState.paused) return@withContext Result.success()
        oldState.idleBatch?.let { batch ->
            if (idle) return@withContext reviewBatch(owner, id, batch)
            // The window's Continue button queues a manual worker. Resume in the same unique
            // idle chain so the main-window and live settings checks still apply.
            if (owner.atomizationTrigger == "idle_main" && owner.atomizationWindow == id &&
                owner.autoConsolidateMemory && owner.atomizationModelEnabled) {
                // This is the explicit Continue path. A previous process may have
                // paid for a page without a local receipt; only a manual resume
                // authorizes its still-unconfirmed rows to be sent again.
                if (batch.driftInFlight) {
                    if (batch.driftRuntimeTask?.let { it in AtomQueue.activeNightDriftTasks } == true) return@withContext Result.success()
                    abandonNightDriftTask(owner, batch.driftRuntimeTask)
                    AtomQueue.lock.withLock {
                        val saved = AtomQueue.read(applicationContext, owner, id)
                        if (saved.idleBatch == batch && !saved.paused)
                            AtomQueue.save(applicationContext, owner, id, saved.copy(
                                idleBatch = batch.copy(driftInFlight = false, driftRuntimeTask = null)))
                    }
                }
                AtomQueue.enqueue(applicationContext, initial.id, true, "idle_main", follow = true)
                return@withContext Result.success()
            }
        }
        val snapshot = archive.readAtomExtractionBatch(initial.id, owner, oldState)
        if (snapshot == null || oldState.confirmedResendBasis?.let { it != snapshot.dispatchBasis(oldState) } == true) {
            AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                if (saved == oldState && (saved.deferredReplay != null || saved.confirmedResendBasis != null || saved.semanticReceipt != null)) {
                    val restored = if (saved.deferredReplay != null) saved.restoreDeferred(false) else saved
                    AtomQueue.save(applicationContext, owner, id, restored.copy(paused = true, confirmedResendBasis = null,
                        extractionDispatch = if (saved.semanticReceipt != null) null else restored.extractionDispatch,
                        semanticReceipt = null, status = "原话或权限已变化，旧结果未写入、未重发"))
                }
            }
            return@withContext Result.success()
        }
        oldState.deferredReplay?.let { replay ->
            if (oldState.deferredPages.singleOrNull { it.id == replay.pageId }?.basis != snapshot.dispatchBasis(oldState)) {
                AtomQueue.lock.withLock {
                    val saved = AtomQueue.read(applicationContext, owner, id)
                    if (saved == oldState) AtomQueue.save(applicationContext, owner, id, saved.restoreDeferred(false))
                }
                return@withContext Result.failure()
            }
        }
        val from = snapshot.from
        val page = snapshot.page
        val useModel = owner.atomizationModelEnabled
        if (idle && oldState.writing.isEmpty()) {
            val count = (snapshot.total - from).coerceAtLeast(0)
            val gate = memoryTrigger(owner.atomAutoTrigger, oldState.atomAutoClock, count, System.currentTimeMillis())
            val inspectOnly = count == 0 || (!gate.ready && oldState.offset == 0 && oldState.batchEnd == 0)
            oldState = AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                if (saved.extractionDispatch != null && saved.extractionDispatch.token != ownedDispatch || !oldState.sameExtractionInput(saved)) return@withContext Result.success()
                saved.copy(atomAutoClock = gate.clock,
                    idleBatch = if (inspectOnly) IdleReviewBatch(UUID.randomUUID().toString(), emptySet(),
                        deferExtraction = count > 0) else saved.idleBatch)
                    .also { if (it != saved) AtomQueue.save(applicationContext, owner, id, it) }
            }
            oldState.idleBatch?.let { return@withContext reviewBatch(owner, id, it) }
        }
        if (from == page.examined && oldState.writing.isEmpty()) {
            AtomQueue.lock.withLock {
                if (AtomQueue.read(applicationContext, owner, id) == oldState) {
                    AtomQueue.save(applicationContext, owner, id, oldState.copy(position = from, paused = true,
                        status = "已读完 · 已暂停"))
                }
            }
            return@withContext Result.success()
        }
        if (!flush && oldState.writing.isEmpty() &&
            snapshot.total - from < owner.atomizationInterval.coerceIn(1, 100)) return@withContext Result.success()
        val lines = snapshot.lines
        val continuing = from == oldState.position &&
            (oldState.offset == 0 || snapshot.marks[from]?.stamp == oldState.partialStamp)
        // A generated rolling digest has no proof of all the inputs it may
        // summarize. Keep it local only. Its presence is not authority to disclose
        // old pages, even when the visible cursor and anchor are unchanged.
        val handoffEligible = oldState.digest.isNotBlank() && !oldState.suppressPrior &&
            continuing && (from > 0 || oldState.offset > 0)
        // The optional compact form contains only freshly resolved, model-selected excerpts
        // from the last completed page. Never fall back to possibly revoked prose on a miss.
        val handoff = oldState.workHandoff?.takeIf { it.selected }
        suspend fun checkedHandoff(): String? {
            if (handoff == null || !handoffEligible) return null
            val live = store.awaitLoaded()
            val actor = live.getAssistantById(owner.id) ?: return null
            if (live.assistantId != actor.id || actor.isSecretary || !actor.allowed() ||
                actor.memoryId != owner.memoryId) return null
            return archive.resolveAtomHandoff(actor, id, oldState, handoff)
        }
        val verifiedHandoff = checkedHandoff()
        if (handoff != null && verifiedHandoff == null) {
            AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                if (saved.semanticReceipt != null && saved.extractionDispatch?.token == ownedDispatch) {
                    AtomQueue.save(applicationContext, owner, id, saved.copy(paused = true, pauseRequested = false,
                        semanticReceipt = null, extractionDispatch = null, confirmedResendBasis = null,
                        status = "原有短交接已失效，已付费结果未写入；撤回交接后可重新核对"))
                } else if (saved.extractionDispatch == null && oldState.sameExtractionInput(saved)) AtomQueue.save(applicationContext, owner, id,
                    saved.copy(paused = true, pauseRequested = false, status = "短交接已失效，撤回后可继续"))
            }
            return@withContext Result.success()
        }
        // A cumulative work summary consists of the already verified, source-bound
        // semantic facts, never the opaque generated digest or another paid request.
        suspend fun checkedRolling(): List<AtomCandidate> {
            if (!continuing || oldState.suppressPrior || oldState.deferredReplay != null) return emptyList()
            return AtomQueue.verifiedCandidateRows(store, archive, owner, id, oldState.rollingContext)
                .filter(::rollingFactEligible)
        }
        val rolling = checkedRolling()
        val manualPrior = atomHandoffPrior(handoff, verifiedHandoff)
        val rollingPrior = renderRollingFacts(rolling)
        val prior = listOf(rollingPrior, manualPrior).filter(String::isNotBlank).joinToString("\n")
        suspend fun leaseValid() = (handoff == null || checkedHandoff() == manualPrior) &&
            checkedRolling() == rolling &&
            oldState.sameExtractionInput(AtomQueue.read(applicationContext, owner, id))
        setProgress(workDataOf("reading" to "第 " + (oldState.batchNumber + 1) + " 批 · " +
            (from + 1) + "–" + page.examined + " / " + snapshot.total +
            if (page.offset > 0) " · 长消息已读 " + page.offset + " 字" else ""))
        if (idle && !canStartNightStep(id)) return@withContext deferNight(id)
        if (idle && useModel && from < page.examined && lines.keys.any { it >= 0 }) {
            val evening = NightDreamSchedule.openEvening(applicationContext, id) ?: return@withContext deferNight(id)
            checkNightLedger(owner, evening)
            // Only an actual new eligible main-timeline batch may request the optional
            // shared wake. A real queued/running wake gets precedence over paid extraction.
            val waitingForWake = try { wakeRuntime.nudgeForDream(owner.id.toString(), evening) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { false }
            if (waitingForWake || !canStartNightStep(id)) return@withContext deferNight(id)
            NightOutcomeNotice.started(applicationContext, noticeKey(owner, id), evening)
        }
        val known = oldState.semanticReceipt?.takeIf { it.token == oldState.extractionDispatch?.token }
        if (known != null && known.basis != snapshot.dispatchBasis(oldState)) {
            AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                if (saved.semanticReceipt == known) AtomQueue.save(applicationContext, owner, id,
                    saved.copy(paused = true, pauseRequested = false, extractionDispatch = null, semanticReceipt = null,
                        confirmedResendBasis = null, status = "本页原话已变化，旧核对结果未写入；可重新核对当前原话"))
            }
            return@withContext Result.success()
        }
        val initialDigest = if (known != null) known.digest() else if (useModel && from < page.examined) {
            try {
                selectEvidence(initial, lines, prior, owner.memoryId, ::leaseValid) {
                    AtomQueue.lock.withLock {
                        val saved = AtomQueue.read(applicationContext, owner, id)
                        check(oldState.sameExtractionInput(saved) && saved.extractionDispatch == null)
                        val current = requireNotNull(store.awaitLoaded().getAssistantById(owner.id))
                        check(current.allowed() && current.memoryId == owner.memoryId)
                        check(archive.atomDispatchSourceUnchanged(initial.id, owner, snapshot, saved))
                        check(manualPrior.isBlank() || archive.hiddenArchive(owner.id, id).first().isEmpty())
                        val fence = AtomDispatchFence(UUID.randomUUID().toString(), snapshot.dispatchBasis(saved))
                        ownedDispatch = fence.token
                        AtomQueue.save(applicationContext, owner, id, saved.copy(extractionDispatch = fence))
                        AtomQueue.activeDispatches += fence.token
                    }
                }
            } catch (expired: AtomHandoffExpired) {
                // Not a model failure. Stop before sending rather than cycling fallback routes.
                AtomQueue.lock.withLock {
                    val saved = AtomQueue.read(applicationContext, owner, id)
                    if (saved.extractionDispatch == null && oldState.sameExtractionInput(saved)) AtomQueue.save(applicationContext, owner, id,
                        saved.copy(paused = true, pauseRequested = false, status = "短交接已失效，撤回后可继续"))
                }
                return@withContext Result.success()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                val quota = generateSequence(failure as Throwable?) { it.cause }.take(6).any {
                    it.message.orEmpty().contains("Subscription Sharing usage limit", ignoreCase = true)
                }
                // A dropped connection does not prove that the provider never billed the request.
                val message = if (quota) "订阅共享额度已用完，重置后继续"
                    else "模型回执未确认，已暂停；手动继续可能产生新费用"
                AtomQueue.lock.withLock {
                    val live = AtomQueue.read(applicationContext, owner, id)
                    val token = ownedDispatch
                    val owns = token != null && live.extractionDispatch?.token == token
                    val definitelyUnsent = failure is me.rerere.rikkahub.data.runtime.MemoryBudgetStop ||
                        failure is me.rerere.rikkahub.data.runtime.TaskProfileBoundaryException
                    if (owns || live.extractionDispatch == null && oldState.sameExtractionInput(live)) {
                        val paused = when {
                            owns && !definitelyUnsent -> {
                                val incomplete = generateSequence(failure as Throwable?) { it.cause }
                                    .filterIsInstance<AtomExtractionIncomplete>().firstOrNull()
                                if (incomplete == null) live.pauseUncertainExtraction()
                                else live.copy(extractionDispatch = requireNotNull(live.extractionDispatch).copy(reason = incomplete.detail))
                                    .pauseUncertainExtraction()
                            }
                            definitelyUnsent -> live.copy(extractionDispatch = null, paused = true,
                                pauseRequested = false, status = failure.message.orEmpty())
                            else -> live.copy(status = message, paused = true, pauseRequested = false)
                        }
                        AtomQueue.save(applicationContext, owner, id, paused)
                        if (idle && !live.pauseRequested) nightResult(owner, id, startedEvening, NightOutcome.FAILED)
                    }
                }
                return@withContext Result.success()
            }
        } else WindowDigest(prior, emptyMap())
        val digest = if (known != null || ownedDispatch == null) initialDigest else {
            // Preserve the parsed first response before any optional second call.
            // No ambiguous output can cause a restart to repay the extraction.
            val token = requireNotNull(ownedDispatch)
            val plan = initialDigest.semanticPlan(lines)
            val receipt = AtomQueue.lock.withLock {
                val live = AtomQueue.read(applicationContext, owner, id)
                val fence = requireNotNull(live.extractionDispatch)
                check(fence.token == token && oldState.sameExtractionInput(live))
                val stored = AtomSemanticReceipt(token, fence.basis, initialDigest.summary, initialDigest.entries)
                AtomQueue.save(applicationContext, owner, id, live.copy(semanticReceipt = stored))
                stored
            }
            if (plan.entries.isEmpty()) receipt.digest() else {
                val checks = try {
                    verifySemanticPage(initial, owner, plan) {
                        AtomQueue.lock.withLock {
                            val saved = AtomQueue.read(applicationContext, owner, id)
                            val current = requireNotNull(store.awaitLoaded().getAssistantById(owner.id))
                            check(saved.semanticReceipt == receipt && saved.extractionDispatch?.token == token &&
                                oldState.sameExtractionInput(saved) && !saved.pauseRequested &&
                                current.allowed() && current.memoryId == owner.memoryId && !current.isSecretary)
                            check(leaseValid() && archive.atomDispatchSourceUnchanged(initial.id, owner, snapshot, saved))
                            AtomQueue.save(applicationContext, owner, id,
                                saved.copy(semanticReceipt = receipt.copy(checking = true)))
                        }
                    } to false
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { emptySet<String>() to true }
                AtomQueue.lock.withLock {
                    val live = AtomQueue.read(applicationContext, owner, id)
                    val saved = requireNotNull(live.semanticReceipt)
                    check(saved.token == token && saved.basis == receipt.basis)
                    val finished = saved.copy(verified = checks.first, checking = false,
                        checkIncomplete = checks.second)
                    AtomQueue.save(applicationContext, owner, id, live.copy(semanticReceipt = finished))
                    finished.digest()
                }
            }
        }
        var pendingIdleReview: IdleReviewBatch? = null
        val completed = AtomQueue.lock.withLock {
            val chat = archive.atomHeader(Uuid.parse(id)) ?: return@withLock Result.success()
            val actor = store.awaitLoaded().getAssistantById(chat.assistantId)
                ?.takeIf { it.allowed() } ?: return@withLock Result.success()
            try {
                var state = AtomQueue.read(applicationContext, actor, id)
                if (state.paused) return@withLock Result.success()
                val token = ownedDispatch
                if (state.extractionDispatch?.token != token) return@withLock Result.success()
                if (!leaseValid()) {
                    if (token != null) AtomQueue.save(applicationContext, actor, id, state.pauseUncertainExtraction())
                    else if (oldState.sameExtractionInput(state)) AtomQueue.save(applicationContext, actor, id,
                        state.copy(paused = true, pauseRequested = false, status = "交接来源有变化，已暂停"))
                    return@withLock Result.success()
                }
                val checked = if (actor.id != owner.id || actor.memoryId != owner.memoryId ||
                    useModel != actor.atomizationModelEnabled || !oldState.sameExtractionInput(state)) null
                else archive.withAtomMessages(chat.id) { header, keys, read ->
                    if (header.assistantId != actor.id ||
                        !snapshot.unchanged(keys, state) { read(it).atomTurn(id, actor) }) return@withAtomMessages null
                    keys.size to keys.getOrNull(page.end - 1)
                }
                if (checked == null) {
                    if (token != null) AtomQueue.save(applicationContext, actor, id, state.pauseUncertainExtraction())
                    else AtomQueue.enqueue(applicationContext, chat.id, flush, trigger, true)
                    return@withLock Result.success()
                }
                state = AtomQueue.finish(applicationContext, actor, id, state, archive, service, store)
                val (total, anchor) = checked
                if (!flush && total - from < actor.atomizationInterval.coerceIn(1, 100)) {
                    return@withLock Result.success()
                }
                AtomQueue.save(applicationContext, actor, id, state.copy(status = "提取中"))
                val end = page.end
                val excluded = atoms.recallScopes(actor.memoryId)
                val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archive.observeBranchMetadata(actor.id).first()
                    .mapNotNull { it.join?.archiveId?.toString() }.toSet())
                val archived = atoms.excludedSources(actor.memoryId, guard)
                val index = AtomizationPlan(atoms.getAtoms(actor.memoryId).filterNot {
                    it.id in excluded || it.id in archived || guard.maintenanceRestricted(it)
                })
                val marksById = snapshot.marks.values.associateBy { it.id }
                val rows = pageCandidates(index, lines, digest, useModel, prior).map { row ->
                    row.copy(evidenceAt = marksById[row.source.substringAfter('#')]?.evidenceAt)
                }
                val verified = archive.verifySources(id, actor, state.pending + rows)
                val priorRows = state.pending.mapTo(hashSetOf()) { it.proposalKey() }
                val combined = identifyConflicts((state.pending + rows).distinctBy { it.proposalKey() })
                val fresh = combined.filter {
                    it.action != "skip" && it.reviewLane() != AtomLane.QUIET &&
                        !guard.maintenanceRestricted(it.fact) &&
                        it.proposalKey() !in priorRows &&
                        verified(it)
                }
                val auto = fresh.filter {
                    !it.needsInterpretation && !it.conflict &&
                        ((it.action == "create" && it.confidence >= .95 &&
                            (it.speaker == null || it.tags.any { tag -> tag in setOf("约定", "共同经历", "助手", "聊天上下文", "创作设定") }) &&
                            (it.reviewLane() == AtomLane.KEEP || it.speaker != null)) ||
                         (it.action == "merge" && service.canAutoAttachStableFact(actor.memoryId, actor.id, it)))
                }.take(200)
                val review = candidatesForReview(fresh, auto,
                    reviewRoom(state.acceptedCount + auto.size, (state.reviewCount - state.interpretationReviewCount).coerceAtLeast(0)))
                val pending = (state.pending + review).distinctBy { it.proposalKey() }
                    .filter(verified)
                val prepared = state.copy(
                    extractionDispatch = null, semanticReceipt = null, confirmedResendBasis = null,
                    position = end, lastExtractionTrigger = trigger,
                    offset = page.offset,
                    partialStamp = page.partialStamp,
                    batchEnd = if (page.finishedBatch) 0 else page.batchEnd,
                    batchNumber = state.batchNumber + if (page.finishedBatch) 1 else 0,
                    atomAutoClock = if (idle) state.atomAutoClock.success(System.currentTimeMillis()) else state.atomAutoClock,
                    idleBatch = if (idle) IdleReviewBatch(UUID.randomUUID().toString(),
                        (from until page.examined).mapTo(linkedSetOf()) {
                            AtomicMemoryRepository.chatSourceRef(id, snapshot.marks.getValue(it).id)
                        }
                    ) else state.idleBatch,
                    digest = digest.summary.takeIf { extractableMemory(it) }.orEmpty(),
                    rollingContext = if (state.deferredReplay != null) state.rollingContext else
                        compactRollingFacts(rolling, rows.filter(verified)),
                    anchor = anchor,
                    pending = pending,
                    status = if (pending.isEmpty()) "已处理" else if (state.semanticReceipt?.checkIncomplete == true) "待审阅 · 语义核对未完成" else "待审阅",
                    acceptedCount = state.acceptedCount + auto.size,
                    reviewCount = state.reviewCount + review.size,
                    interpretationReviewCount = state.interpretationReviewCount + review.count { it.explicitInterpretationCandidate() },
                    localPasses = state.localPasses + if (digest.localOnly) 1 else 0,
                    skipped = state.skipped + (rows.size - auto.size - review.size).coerceAtLeast(0),
                    writing = auto,
                    batchKey = if (auto.isEmpty()) null else UUID.randomUUID().toString()
                )
                val keepRaw = (handoff != null || oldState.suppressPrior) &&
                    (digest.localOnly || digest.summary == prior || digest.summary.isBlank())
                val stable = if (state.deferredReplay != null) prepared.copy(digest = state.digest, workHandoff = null,
                    suppressPrior = true, deferredReplay = state.deferredReplay?.copy(prepared = true,
                        newPendingKeys = (prepared.pending - state.pending.toSet()).mapTo(hashSetOf()) { it.deferredKey() },
                        countAuto = auto.size, countReview = review.size,
                        countInterpretation = prepared.interpretationReviewCount - state.interpretationReviewCount,
                        countSkipped = prepared.skipped - state.skipped))
                else if (keepRaw) prepared.copy(digest = oldState.digest,
                    workHandoff = null, suppressPrior = true)
                else prepared.copy(workHandoff = buildAtomHandoff(actor, id, prepared, from, lines, digest),
                    suppressPrior = false)
                AtomQueue.save(applicationContext, actor, id, stable)
                if (stable.deferredReplay?.prepared == true) {
                    AtomQueue.closeDeferred(applicationContext, actor, id, stable, archive, service, store)
                    return@withLock Result.success()
                }
                val committed = AtomQueue.finish(applicationContext, actor, id, stable, archive, service, store)
                if (committed.pauseRequested) {
                    AtomQueue.save(applicationContext, actor, id, committed.copy(paused = true,
                        pauseRequested = false, status = "已暂停 · 保留断点"))
                    return@withLock Result.success()
                }
                if (idle) {
                    pendingIdleReview = requireNotNull(committed.idleBatch)
                } else if (end < total) {
                    AtomQueue.enqueue(applicationContext, chat.id, true, trigger, true)
                } else {
                    AtomQueue.save(applicationContext, actor, id, committed.copy(paused = true, status = "已读完 · 已暂停"))
                }
                Result.success()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (stop: me.rerere.rikkahub.data.runtime.MemoryBudgetStop) {
                val old = AtomQueue.read(applicationContext, actor, id)
                AtomQueue.save(applicationContext, actor, id, if (old.extractionDispatch != null)
                    old.pauseUncertainExtraction() else old.copy(paused = true, status = stop.message.orEmpty()))
                Result.success()
            } catch (error: Exception) {
                val old = AtomQueue.read(applicationContext, actor, id)
                if (old.extractionDispatch != null) {
                    if (old.extractionDispatch.token == ownedDispatch)
                        AtomQueue.save(applicationContext, actor, id, old.pauseUncertainExtraction())
                    return@withLock Result.success()
                }
                AtomQueue.save(applicationContext, actor, id, old.copy(
                    status = "处理失败",
                    failures = (old.failures + "${System.currentTimeMillis()} · ${error.javaClass.simpleName}").takeLast(
                        20
                    )
                ))
                if (runAttemptCount < 2) Result.retry() else {
                    if (idle && !old.pauseRequested) nightResult(actor, id, startedEvening, NightOutcome.FAILED)
                    Result.failure()
                }
            }
        }
        pendingIdleReview?.let { reviewBatch(owner, id, it) } ?: completed
        } finally {
            ownedDispatch?.let { AtomQueue.activeDispatches.remove(it) }
        }
    }

    private suspend fun decisionInputs(owner: Assistant): Map<String, String> {
        val library = owner.memoryId
        val settings = store.awaitLoaded()
        val archived = settings.assistants.filter { it.memoryId == library }.flatMap {
            archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() }
        }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archived)
        val scopes = atoms.recallScopes(library).keys + atoms.excludedSources(library, guard)
        val active = galaxies.observe(library).first().filter { it.status == "ACTIVE" && !guard.sensitive(it.name) }
        val membership = membershipIds(active)
        val edges = atoms.ledgerSourceEdges(library)
        val rows = atoms.getAtoms(library).filter { it.id !in scopes && !guard.personal(it) &&
            (it.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE || it.sourceRef == AIRE_LEDGER_LOCAL) &&
            (it.id in membership || it.sourceRef == AIRE_LEDGER_LOCAL) }
        val stamps = rows.mapNotNull { atom ->
            val fact = atom.ledgerFact(edges[atom.id].orEmpty()) ?: return@mapNotNull null
            atom.id to atomDigest(fact.ref + fact.context + membership[atom.id].orEmpty().distinct().sorted().joinToString("/"))
        }.toMap()
        return stamps + active.associate { "galaxy/" + it.id to atomDigest(it.name) }
    }

    /** Check only the authorized canonical revision, before the optional wake and paid extraction. */
    private suspend fun checkNightLedger(owner: Assistant, evening: java.time.LocalDate) {
        if (store.awaitLoaded().memorySync[owner.memoryId]?.canonicalWriteEnabled == true) {
            val prefs = applicationContext.getSharedPreferences("github_memory_sync_checkpoints", Context.MODE_PRIVATE)
            val checkKey = "evening-check/" + owner.memoryId
            if (prefs.getString(checkKey, null) != evening.toString()) {
                val result = try { canonicalLedger.checkRevision(owner.memoryId) }
                catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
                catch (_: Exception) { "本轮远端账本核对未完成，继续保留本机证据" }
                prefs.edit().putString(checkKey, evening.toString())
                    .putString("status/" + owner.memoryId, result ?: "尚未接入账本").apply()
            }
        }
    }

    private data class NightDriftView(
        val basis: Map<String, String>,
        val drifters: Map<String, String>,
        val assignedStamps: Map<String, String>,
    )

    /** Exact live selection only: unassigned input proof + current permitted galaxy
     * catalog identity. Adding/removing memberships of unrelated atoms is not a
     * change to a kept disposition. A new destination or edited evidence is. */
    private suspend fun nightDriftView(owner: Assistant, ids: Set<String>? = null): NightDriftView {
        if (ids?.isEmpty() == true) return NightDriftView(emptyMap(), emptyMap(), emptyMap())
        val library = owner.memoryId
        val active = galaxies.observe(library).first()
        val membership = membershipIds(active)
        val settings = store.awaitLoaded()
        val windows = settings.assistants.filter { it.enableMemory && it.memoryId == library }.flatMap {
            archive.observeBranchMetadata(it.id).first().mapNotNull { row -> row.join?.archiveId?.toString() }
        }.toSet()
        val guard = me.rerere.rikkahub.data.ai.RecallIntent("", windows)
        val blocked = atoms.recallScopes(library).keys + atoms.excludedSources(library, guard)
        val rows = (if (ids == null) atoms.getAtoms(library) else atoms.visibleAtomsById(library, ids)).filter {
            it.id !in blocked && it.state != MemoryAtomState.TOMBSTONED && !guard.maintenanceRestricted(it)
        }
        val edges = if (ids == null) atoms.ledgerSourceEdges(library) else atoms.ledgerSourceEdges(library, ids)
        val candidates = rows.filter { ids != null || it.id !in membership }
        val complete = candidates.associate { row -> row.id to (edges[row.id].orEmpty() +
            listOfNotNull(row.sourceKind?.let { kind -> row.sourceRef?.let { kind to it } })) }
        val guarded = candidates.filter { it.requiresLiveOriginalProof(complete.getValue(it.id)) }
        val proofs = if (guarded.isEmpty()) emptyMap() else
            liveReviewSourceFingerprints(archive, settings, owner, guarded, complete, atoms.recallScopes(library), windows) +
                GalaxyReviews(applicationContext, owner.id, library, "night-drift-proof")
                    .liveSources(guarded.filter { it.sourceKind == "MANUAL" }, complete)
        val catalog = atomDigest(active.filter { it.lockLevel != "FIXED" && !guard.sensitive(it.name) &&
            !guard.sensitive(it.description.orEmpty()) }.sortedBy { it.id }.joinToString("\n") {
            listOf(it.id, it.name, it.description, it.lockLevel).joinToString("\u0000")
        })
        val basis = candidates.filter { !it.requiresLiveOriginalProof(complete.getValue(it.id)) || it.id in proofs }
            .associate { row ->
                row.id to atomDigest(reviewIdentity(row, "", emptyList(), edges[row.id].orEmpty()).stamp +
                    "/" + catalog + "/" + proofs[row.id].orEmpty())
            }
        return NightDriftView(basis, basis.filterKeys { it !in membership }, rows.filter { it.id in membership }
            .associate { it.id to reviewIdentity(it, "", membership[it.id].orEmpty(), edges[it.id].orEmpty()).stamp })
    }

    /** The dedicated drifting phase uses the real drift planner and journals exact
     * completed pages. No independent timer, no additional permission and no retry
     * of an unknown/refused request. An unchanged keep is as final as an assignment. */
    private suspend fun reviewNightDrifters(
        owner: Assistant, id: String, batch: IdleReviewBatch,
        planned: Map<String, String>, clock: AutoMemoryClock, baseline: Map<String, String>,
        evening: java.time.LocalDate,
    ): Result {
        val key = batch.key
        val prepared = batch.copy(driftPending = planned, driftInFlight = false, driftRuntimeTask = null)
        AtomQueue.lock.withLock {
            val current = AtomQueue.read(applicationContext, owner, id)
            if (current.paused || current.idleBatch != batch) return Result.success()
            AtomQueue.save(applicationContext, owner, id, current.copy(idleBatch = prepared,
                idleReviewStamps = baseline, galaxyAutoClock = clock,
                status = "做梦中 · 漂流归类 · 剩余 ${planned.size} 颗"))
        }
        if (planned.isEmpty()) {
            AtomQueue.enqueue(applicationContext, Uuid.parse(id), true, "idle_main", follow = true)
            return Result.success()
        }
        var windowDeferred = false
        var planChanged = false
        var activeNightTask: String? = null
        setProgress(workDataOf("reading" to "做梦中 · 漂流归类 ${planned.size} 颗星"))
        val hooks = me.rerere.rikkahub.data.ai.NightDriftHooks(
            beforePage = { page, taskId ->
                if (!canStartNightStep(id)) {
                    windowDeferred = true
                    error("夜梦时间已结束或前台有任务，保留漂流断点")
                }
                val latest = store.awaitLoaded().getAssistantById(owner.id)
                check(latest != null && latest.memoryId == owner.memoryId && latest.enableMemory &&
                    latest.atomizationEnabled && latest.atomizationModelEnabled && latest.autoConsolidateMemory &&
                    latest.atomizationTrigger == "idle_main" && latest.atomizationWindow == id)
                val live = nightDriftView(owner, page).drifters
                AtomQueue.lock.withLock {
                    val saved = AtomQueue.read(applicationContext, owner, id)
                    val current = requireNotNull(saved.idleBatch)
                    check(!saved.paused && !saved.pauseRequested && current.key == key && !current.driftInFlight)
                    if (page.any { live[it] == null || live[it] != current.driftPending?.get(it) }) {
                        planChanged = true
                        error("漂流原话或归属已变化，保留其余断点")
                    }
                    AtomQueue.save(applicationContext, owner, id, saved.copy(
                        idleBatch = current.copy(driftInFlight = true, driftRuntimeTask = taskId)))
                    activeNightTask = taskId
                    AtomQueue.activeNightDriftTasks += taskId
                }
            },
            pageConfirmed = { confirmed, placed ->
                val view = nightDriftView(owner, confirmed)
                AtomQueue.lock.withLock {
                    val saved = AtomQueue.read(applicationContext, owner, id)
                    val current = requireNotNull(saved.idleBatch)
                    check(!saved.paused && current.key == key && current.driftInFlight)
                    val unchanged = confirmed.filterTo(hashSetOf()) { atom ->
                        current.driftPending?.get(atom) == view.basis[atom] && view.basis[atom] != null
                    }
                    val retained = current.driftPending.orEmpty().filterKeys { it in unchanged && it in view.drifters }
                    val assigned = view.assignedStamps.filterKeys { it in unchanged && it in placed }
                    val next = saved.confirmNightDriftPage(key, confirmed, retained, assigned)
                    AtomQueue.save(applicationContext, owner, id, next.copy(
                        status = "做梦中 · 漂流归类 · 剩余 ${next.idleBatch?.driftPending.orEmpty().size} 颗"))
                    activeNightTask?.let { AtomQueue.activeNightDriftTasks.remove(it) }
                    activeNightTask = null
                }
            })
        try {
        NightOutcomeNotice.started(applicationContext, noticeKey(owner, id), evening)
        val outcome = dreams.afterNightDrifters(owner.memoryId, planned.keys, owner.id, hooks)
        // A concurrent real edit/assignment is not a reason to replay stale material.
        val live = nightDriftView(owner, planned.keys).drifters
        val paused = AtomQueue.lock.withLock {
            val saved = AtomQueue.read(applicationContext, owner, id)
            val current = saved.idleBatch
            if (saved.paused || current?.key != key) return Result.success()
            val remaining = current.liveNightDrifters(live)
            val completed = current.copy(driftPending = remaining, driftInFlight = false, driftRuntimeTask = null)
            val stop = saved.pauseRequested || (!windowDeferred && !planChanged &&
                (outcome == null || outcome.error != null || remaining.isNotEmpty()))
            AtomQueue.save(applicationContext, owner, id, saved.copy(idleBatch = completed, paused = stop,
                pauseRequested = false, status = when {
                    saved.pauseRequested -> "已暂停 · 保留漂流断点"
                    stop -> "原文已读 · 漂流归类未完成，点击继续 · " +
                        (outcome?.error ?: "仍有未确认的漂流星")
                    remaining.isNotEmpty() -> "等待夜梦窗口 · 保留漂流断点"
                    else -> "漂流归类完成 · 准备复核"
                }))
            stop to saved.pauseRequested
        }
        if (paused.first) {
            if (!paused.second) nightResult(owner, id, evening, NightOutcome.FAILED)
            return if (paused.second) Result.success() else Result.failure()
        }
        if (windowDeferred) return deferNight(id)
        AtomQueue.enqueue(applicationContext, Uuid.parse(id), true, "idle_main", follow = true)
        return Result.success()
        } finally { activeNightTask?.let { AtomQueue.activeNightDriftTasks.remove(it) } }
    }

    /** Finish an interrupted idempotent commit before selecting atoms or reading newer messages. */
    private suspend fun reviewBatch(owner: Assistant, id: String, batch: IdleReviewBatch): Result {
        val chat = archive.atomHeader(Uuid.parse(id)) ?: return Result.success()
        val latest = store.awaitLoaded().getAssistantById(chat.assistantId)
        if (latest == null || latest.id != owner.id || latest.memoryId != owner.memoryId || !latest.enableMemory ||
            !latest.atomizationEnabled || !latest.atomizationModelEnabled || !latest.autoConsolidateMemory ||
            latest.atomizationTrigger != "idle_main" || latest.atomizationWindow != id) return Result.success()
        if (!canStartNightStep(id)) return deferNight(id)
        val evening = NightDreamSchedule.openEvening(applicationContext, id) ?: return deferNight(id)
        checkNightLedger(owner, evening)
        try {
            val committed = AtomQueue.lock.withLock {
                val state = AtomQueue.read(applicationContext, owner, id)
                if (state.paused || state.idleBatch != batch) return Result.success()
                if (batch.driftInFlight) {
                    AtomQueue.save(applicationContext, owner, id, state.copy(paused = true,
                        status = "漂流归类上次请求未确认 · 点击继续"))
                    return Result.success()
                }
                AtomQueue.finish(applicationContext, owner, id, state, archive, service, store)
            }
            // Establish the same actual directory before freezing the versioned drift scope.
            galaxies.ensurePrimaryGalaxies(owner.memoryId)
            val active = galaxies.observe(owner.memoryId).first().filter { it.status == "ACTIVE" }
            val assigned = active.flatMapTo(hashSetOf()) { it.atomIds }
            val fixed = active.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
            val scoped = atoms.recallScopes(owner.memoryId)
            val guard = me.rerere.rikkahub.data.ai.RecallIntent("", archive.observeBranchMetadata(owner.id).first()
                .mapNotNull { it.join?.archiveId?.toString() }.toSet())
            val hidden = atoms.excludedSources(owner.memoryId, guard)
            val rows = atoms.getAtoms(owner.memoryId).filterNot {
                it.id in scoped || it.id in hidden || guard.maintenanceRestricted(it)
            }
            val edges = atoms.ledgerSourceEdges(owner.memoryId)
            val membership = membershipIds(active)
            val identities = rows.map { reviewIdentity(it, "", membership[it.id].orEmpty(), edges[it.id].orEmpty()) }
            val reviewRows = rows.filter { it.id in assigned }
            val delta = if (batch.selected == null) idleMemoryDelta(reviewRows, assigned, fixed, batch.sources,
                identities, committed.idleReviewStamps, edges) else null
            val driftView = nightDriftView(owner, batch.driftPending?.keys)
            val dirtyDrift = pendingNightDrifters(driftView.drifters, committed.nightDriftStamps)
            val galaxyGate = memoryTrigger(latest.galaxyAutoTrigger, committed.galaxyAutoClock,
                (delta?.dirtyCount ?: batch.selected.orEmpty().size) +
                    (batch.driftPending?.size ?: dirtyDrift.size), System.currentTimeMillis())
            val authorized = batch.selected != null || batch.driftPending != null || galaxyGate.ready
            val baseline = delta?.baseline ?: committed.idleReviewStamps.orEmpty()
            // An authorized night examines *all* pending/newly changed drifters first,
            // in the real drift planner. A frozen pending set survives pause and restart.
            if (authorized && (batch.driftPending?.isNotEmpty() == true ||
                    batch.driftPending == null && dirtyDrift.isNotEmpty())) {
                val plan = if (batch.driftPending == null) dirtyDrift else batch.liveNightDrifters(driftView.drifters)
                return reviewNightDrifters(owner, id, batch, plan, galaxyGate.clock, baseline, evening)
            }
            // The former general-review path could silently treat unassigned rows as
            // reviewed. It now applies only to categorized facts, with the same delta.
            val pendingIds = if (authorized)
                delta?.selected ?: batch.remaining(reviewRows, assigned, fixed, committed.orbit)
                else emptySet()
            // One model group per durable checkpoint. A later failure cannot replay an earlier group.
            val selection = pendingIds.take(16).toSet()
            val prepared = batch.copy(selected = pendingIds)
            AtomQueue.lock.withLock {
                val current = AtomQueue.read(applicationContext, owner, id)
                if (current.paused || current.idleBatch != batch) return Result.success()
                AtomQueue.save(applicationContext, owner, id, current.copy(idleBatch = prepared, idleReviewStamps = baseline,
                    galaxyAutoClock = galaxyGate.clock, status = "整理中"))
            }
            // Never hold the queue lock while a model is running.
            setProgress(workDataOf("reading" to "做梦中 · 复核与整理 " + selection.size + " 颗星"))
            if (!canStartNightStep(id)) return deferNight(id)
            if (selection.isNotEmpty()) NightOutcomeNotice.started(applicationContext, noticeKey(owner, id), evening)
            val result = if (selection.isEmpty()) null else dreams.afterAtomBatch(owner.memoryId, selection, owner.id)
            val ok = selection.isEmpty() || result != null && result.error == null
            val retry = !ok && runAttemptCount < 2 && result?.error?.let(::retryIdleFailure) == true
            val completedStamps = if (!ok || selection.isEmpty()) emptyMap() else {
                val afterEdges = atoms.ledgerSourceEdges(owner.memoryId)
                val afterMembership = membershipIds(galaxies.observe(owner.memoryId).first().filter { it.status == "ACTIVE" })
                val beforeStamps = identities.associate { it.id to it.stamp }
                atoms.getAtoms(owner.memoryId).filter { it.id in selection && it.state != MemoryAtomState.TOMBSTONED }
                    .map { reviewIdentity(it, "", afterMembership[it.id].orEmpty(), afterEdges[it.id].orEmpty()) }
                    .filter { beforeStamps[it.id] == it.stamp || it.id in result?.changedAtomIds.orEmpty() }
                    .associate { it.id to it.stamp }
            }
            val more = if (batch.deferExtraction) false else archive.hasAtomWork(chat.id, committed) ?: return Result.success()
            // An empty selection is an explicit checkpoint: reopening it runs only the final decision.
            val finalize = ok && !more && pendingIds.size == selection.size
            val expected = if (finalize) prepared.copy(selected = emptySet()) else prepared
            var decisionWaiting = false
            var decisionPending = false
            if (finalize) {
                AtomQueue.lock.withLock {
                    val saved = AtomQueue.read(applicationContext, owner, id)
                    if (saved.paused || saved.idleBatch != prepared) return Result.success()
                    if (saved.pauseRequested) {
                        AtomQueue.save(applicationContext, owner, id, saved.copy(idleBatch = expected, paused = true,
                            pauseRequested = false, idleReviewStamps = saved.idleReviewStamps.orEmpty() + completedStamps,
                            status = "已暂停 · 保留统合断点"))
                        return Result.success()
                    }
                    AtomQueue.save(applicationContext, owner, id, saved.copy(idleBatch = expected, status = "统合记忆中",
                        idleReviewStamps = saved.idleReviewStamps.orEmpty() + completedStamps))
                }
                setProgress(workDataOf("reading" to "做梦中 · 统合长期记忆"))
                if (!canStartNightStep(id)) return deferNight(id)
                val currentInputs = decisionInputs(owner)
                val decisionGate = memoryTrigger(latest.decisionAutoTrigger, committed.decisionAutoClock,
                    changedDecisionInputs(committed.decisionInputStamps, currentInputs), System.currentTimeMillis())
                decisionWaiting = decisionGate.timePending
                decisionPending = !decisionGate.ready && decisionGate.clock.pendingSince != null
                AtomQueue.lock.withLock {
                    val saved = AtomQueue.read(applicationContext, owner, id)
                    if (saved.paused || saved.idleBatch != expected) return Result.success()
                    AtomQueue.save(applicationContext, owner, id, saved.copy(decisionAutoClock = decisionGate.clock))
                }
                if (decisionGate.ready) {
                    NightOutcomeNotice.started(applicationContext, noticeKey(owner, id), evening)
                    dreams.completeMemoryCycle(owner.memoryId, owner.id)
                    AtomQueue.lock.withLock {
                        val saved = AtomQueue.read(applicationContext, owner, id)
                        if (saved.paused || saved.idleBatch != expected) return Result.success()
                        // Retain the exact inputs processed rather than blessing a concurrent edit.
                        AtomQueue.save(applicationContext, owner, id, saved.copy(decisionInputStamps = currentInputs,
                            decisionAutoClock = saved.decisionAutoClock.success(System.currentTimeMillis())))
                    }
                }
            }
            AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                if (saved.paused || saved.idleBatch != expected) return Result.success()
                val resume = if (batch.deferExtraction) false
                    else if (!finalize && saved.position == committed.position && saved.anchor == committed.anchor) more
                    else archive.hasAtomWork(chat.id, saved) ?: return Result.success()
                val next = saved.finishIdle(expected, ok, resume, selection, retry).let { cursor ->
                    val stamped = if (!ok) cursor else cursor.copy(
                        idleReviewStamps = saved.idleReviewStamps.orEmpty() + completedStamps,
                        galaxyAutoClock = if ((selection.isNotEmpty() || batch.driftPending != null) &&
                            pendingIds.size == selection.size)
                            saved.galaxyAutoClock.success(System.currentTimeMillis()) else saved.galaxyAutoClock)
                    if (saved.pauseRequested) stamped.copy(paused = true, pauseRequested = false, status = "已暂停 · 保留断点")
                    else if (ok && finalize && (batch.deferExtraction || (!galaxyGate.ready && galaxyGate.clock.pendingSince != null) || decisionPending))
                        stamped.copy(status = "等待自动启动条件")
                    else stamped
                }
                AtomQueue.save(applicationContext, owner, id, next)
                if (saved.pauseRequested) return Result.success()
                if (retry && !next.paused) return Result.retry()
                if (!ok && next.paused && !retry) {
                    nightResult(owner, id, evening, NightOutcome.FAILED)
                    return Result.failure()
                }
                if (next.paused && ok && finalize) {
                    val timedAtom = batch.deferExtraction && (latest.atomAutoTrigger.cooldownMinutes?.let { it > 0 } == true ||
                        latest.atomAutoTrigger.maxWaitMinutes?.let { it > 0 } == true)
                    val timed = timedAtom || galaxyGate.timePending || decisionWaiting
                    if (timed) {
                        // Local-only check while the work window remains open. No new provider
                        // request until an OR threshold is actually reached with changed evidence.
                        AtomQueue.enqueue(applicationContext, chat.id, true, "idle_main", follow = true, defer = true)
                        return Result.success()
                    }
                    NightDreamSchedule.close(applicationContext, id, evening)
                    if (!batch.deferExtraction && !decisionPending && (galaxyGate.ready || galaxyGate.clock.pendingSince == null))
                        nightResult(owner, id, evening, NightOutcome.COMPLETED)
                    // Catch a new turn that was enqueued just as this worker completed.
                    // This next-night check is free if there is no new source material.
                    AtomQueue.enqueue(applicationContext, chat.id, true, "idle_main", follow = true)
                } else if (!next.paused) AtomQueue.enqueue(applicationContext, chat.id, true, "idle_main", follow = true)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AtomQueue.lock.withLock {
                val saved = AtomQueue.read(applicationContext, owner, id)
                val current = saved.idleBatch
                if (current?.key == batch.key && !saved.paused) {
                    AtomQueue.save(applicationContext, owner, id, saved.finishIdle(current, success = false, more = false))
                    if (!saved.pauseRequested) {
                        nightResult(owner, id, evening, NightOutcome.FAILED)
                        return Result.failure()
                    }
                }
            }
        }
        return Result.success()
    }
}

internal data class StarReview(
    val atom: me.rerere.rikkahub.data.model.MemoryAtom,
    val move: MemoryGalaxy? = null,
    val tags: List<String>? = null,
    val merge: me.rerere.rikkahub.data.model.MemoryAtom? = null,
    val rewrite: String? = null,
    val retireReason: String? = null,
    val mergeSummary: String? = null,
    val mergeKind: String? = null,
    val donors: List<me.rerere.rikkahub.data.model.MemoryAtom> = emptyList(),
    val moveFrom: MemoryGalaxy? = null,
    val splitPieces: List<AtomSplitPart> = emptyList(),
    val unverifiedSynthesis: Boolean = false,
    val firstHome: Boolean = false,
)

/** Emit the stable, authorised destination catalogue ahead of per-page material.
 * Prefix reuse is opportunistic; only provider usage can prove a billed cache hit. */
internal fun galaxyAuditInput(source: MemoryGalaxy, editable: List<MemoryGalaxy>,
    batch: List<me.rerere.rikkahub.data.model.MemoryAtom>, reference: String,
    recoveredEvidence: Map<String, String> = emptyMap(), evidenceClocks: Map<String, JsonArray> = emptyMap()): JsonObject =
    buildJsonObject {
        put("source", source.name.take(80))
        put("destinations", buildJsonArray {
            editable.forEachIndexed { index, dest -> add(buildJsonObject {
                put("i", index); put("name", dest.name.take(80))
            }) }
        })
        put("stars", buildJsonArray {
            batch.forEachIndexed { index, atom -> add(buildJsonObject {
                // The full statement is evidence too. Cutting at 800 could remove a
                // trailing negation while still reporting the atom as fully reviewed.
                put("n", index); put("text", atom.statement)
                put("temperature", atom.state.name)
                if (atom.sourceKind == "MANUAL") put("source_kind", "local_authored_note")
                put("in_source", atom.id in source.atomIds)
                put("homes", buildJsonArray { editable.forEachIndexed { i, g -> if (atom.id in g.atomIds) add(i) } })
                // Recovered legacy evidence is the current complete authorised
                // source, not the old clipped display. Planning uses this same
                // full string; an oversized source is refused, never truncated.
                put("quotes", recoveredEvidence[atom.id] ?: atom.reviewEvidence())
                put("topic", atom.topic?.take(60)); put("tags", atom.tags.joinToString().take(160))
                put("occurred_at", atom.occurredAt)
                evidenceClocks[atom.id]?.let { put("evidence_clocks", it) }
                put("event", atom.event?.take(80))
                put("people", atom.people.joinToString("、").take(160))
                put("place", atom.place?.take(80))
            }) }
        })
        put("reference", reference)
    }

internal class ReviewPageOutputFailure(message: String, val sent: Boolean = true,
    val maySplit: Boolean = !sent) : IllegalStateException(message)

internal fun galaxyAuditSystem(actor: Assistant, full: Boolean, injection: String = ""): String =
    TaskPrompt.AUDIT.resolve(actor, galaxyAuditText) + "\n" +
        "evidence_clocks 是已核验原话的发送时间及精度（可有多个来源），不是所述事件的发生日期。occurred_at 若为空表示事件日期未知；不能把提及日期当作经历日期，也不能因同一稳定偏好隔日重复提及就视为不同事实。\n" +
                            """结构化输出补充：主动寻找同一具体主题的互补事实和重复表达，可用 {"n":0,"synthesize":{"members":[1,2,3],"text":"根据全部证据重写为一条完整、简洁、独立可读的事实","kind":"theme"}}。n 是保留项，members 仅列其余待合并星的本页序号，不得包含 n、重复或跨页引用；每颗星（保留项或成员）只能出现于一个建议。若同一颗需要改写、打标、转移中的两种或三种，一次给出 {"n":0,"edit":{"rewrite":"证据支持的新正文","tags":["阅读"],"move":1}}；edit 内只列实际需要变更的项，move 同样支持 from/to。不要把合并或删除混入 edit。旧版单成员 peer 仍可用。保留全部来源、独有信息、限定词、数字和否定含义。稳定偏好跨提及日期或发生演变时分清过去与现在，kind=evolution 用于演变；不会因历史提及再次合并而抹去时间。不同事件、不同人物、地点或矛盾事实不能统合。不要只拼接、遗漏或重复某条；使用实际证据，不设想合并数量目标。reference 只供理解，不是事实证据。local_authored_note 是实际由隐手写的独立本地原子；其正文是原始事实，没有聊天引用，不要把它与别的原子合并或拆分。可提议标记、移系或请隐核对的改写。单星系只从当前星系迁出；整库复核（可见 homes 序号）允许 {"n":0,"move":{"from":原归属序号,"to":目的序号}}，仅移除这一条归属，其他归属不变。没有确定原归属不移。整库复核中若 homes=[]，只有证据明确时可用 {"n":0,"assign":1} 首次归入已有星系，不能用任意 from 冒充已有归属；不确定保留。其余结构仍按原任务。在全量复核中，仅当同一条原话本身是两个独立完整句子，可建议人审核对拆分：{"n":0,"split":[{"quote":"逐字第一句（不含结尾标点）","interpretation":"明确真实说话人的第一事实"},{"quote":"逐字第二句（不含结尾标点）","interpretation":"明确真实说话人的第二事实"}]}。不能增加原话没有的事实或拆多来源材料。""" + (if (!full) "" else "\n全量核对需逐项说明。温度是检索频度，不是内容正确性，COOLING、DORMANT 的原话同样可复核，不需要激活。先通读本页找可以实际减少重复的事实、重复提及和已经明确被新事实取代的旧表述；完全同一事实优先用 merge，互补或演变用 synthesize，保留仍有历史价值的变化过程。若确有错误提取、无意义碎片或无独立信息的过时重复，明确给 retire_reason 让用户核对，说明具体证据与理由，而不是仅填 no_change。不要因自动删除未获授权而省略建议；应用负责权限和确认。不同经历、具体数字、否定、人物和独有事实必须保留。整库整理以最终数量尽量不超过原来的30%为积极目标；用真实同事实/共享具体主题的证据统合、删去确实错误或冗余来达成，不能凭空制造重复或为了凑比例抹掉独有信息；不能达到时如实保留并说明。拆分只建议 ACTIVE 的独立原话。在 changes 之外另给 kept 数组，每个未采取动作的 n 写一次 {\"n\":序号,\"reason\":原因码}。原因码仅用 independent（独立事件）、different_subject（主题不同）、insufficient_evidence（证据不足）、conflict（存在分歧）或 no_change（无须修改）。每一颗星必须且仅能归入一个建议或一个保留说明；组合 edit 整体算一个建议。") + "\n" + injection

/** Revalidation can keep or narrow the frozen grant, never expand it. The
 * model saw only these names/IDs, not every destination currently in the DB. */
internal fun reviewOutboundCatalogIntact(source: MemoryGalaxy, sent: List<MemoryGalaxy>,
    current: List<MemoryGalaxy>): Boolean {
    val byId = current.associateBy { it.id }
    return (sent + source).all { given -> byId[given.id]?.let { now ->
        now.memoryId == source.memoryId && now.status == "ACTIVE" && now.lockLevel != "FIXED" &&
            now.name == given.name && extractableMemory(now.name)
    } == true }
}

internal fun reviewEditableCatalog(source: MemoryGalaxy, galaxies: List<MemoryGalaxy>, wholeLibrary: Boolean, disclosedTransfers: Boolean): List<MemoryGalaxy> =
    galaxies.sortedBy { it.id }.filter { it.memoryId == source.memoryId &&
        (it.id != source.id || disclosedTransfers && wholeLibrary) && it.status == "ACTIVE" &&
        it.lockLevel != "FIXED" && extractableMemory(it.name) }.let { if (disclosedTransfers) it else it.take(80) }

internal suspend fun auditGalaxy(
    runtime: RuntimeModelExecutor, store: SettingsStore, actorId: Uuid, source: MemoryGalaxy,
    galaxies: List<MemoryGalaxy>, atoms: List<me.rerere.rikkahub.data.model.MemoryAtom>,
    reference: String,
    ledger: MutableSet<String> = linkedSetOf(),
    injection: String = "",
    wholeLibrary: Boolean = false,
    keptReasons: MutableMap<String, String>? = null,
    modelEvidence: MutableList<Pair<String, String?>>? = null,
    disclosedTransfers: Boolean = false,
    recoveredEvidence: Map<String, String> = emptyMap(),
    evidenceClocks: Map<String, JsonArray> = emptyMap(),
    beforeDispatch: (suspend () -> Unit)? = null,
    firstHomeIds: Set<String> = emptySet(),
): List<StarReview> {
    require(source.status == "ACTIVE" && source.lockLevel != "FIXED")
    val editable = reviewEditableCatalog(source, galaxies, wholeLibrary, disclosedTransfers)
    val protected = galaxies.filter { it.lockLevel == "FIXED" }.flatMapTo(hashSetOf()) { it.atomIds }
    val selected = atoms.filter { it.memoryId == source.memoryId && (wholeLibrary || it.id in source.atomIds) && it.id !in protected &&
        it.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED &&
        extractableMemory(it.statement + it.tags.joinToString() + it.topic.orEmpty()) }
    require(extractableMemory(source.name) && selected.isNotEmpty())
    val suggestions = mutableListOf<StarReview>()
    // Full review: the caller persists this precise authorized page. No hidden subrequests
    // can charge a successful first half and then lose it on a later half's failure.
    val batches = if (keptReasons != null) listOf(selected) else themeReviewPages(selected)
    for (batch in batches) {
        currentCoroutineContext().ensureActive()
        val settings = store.awaitLoaded()
        val actor = requireNotNull(settings.getAssistantById(actorId))
        check(actor.memoryId == source.memoryId && actor.enableMemory && actor.atomizationModelEnabled)
        val input = galaxyAuditInput(source, editable, batch, reference, recoveredEvidence, evidenceClocks)
        val task = "galaxy-review/" + UUID.randomUUID()
        val answer = try {
            runtime.executeSingleStep(
                taskId = task, checkpointRef = task, operation = ModelOperation.MEMORY_ORGANIZE,
                usageTag = UsageTag(UsageSource.MEMORY, actorId, null, memoryStage = "星系复核", memoryTask = "galaxy-review/" + source.id),
                allowFallbackAfterRequestFailure = keptReasons == null && beforeDispatch == null,
                request = { prepared ->
                    val model = prepared.model.copy(tools = emptySet())
                    val level = settings.memoryModelReasoningLevel
                    val params = memoryTextGenerationParams(model,
                        memoryCacheSession(actorId, source.memoryId, "galaxy", source.id, model.id.toString()),
                        if (level == ReasoningLevel.OFF && model.modelId.contains("gpt-6.3-astra", true)) ReasoningLevel.LOW else level)
                    val actual = if (keptReasons != null) reviewRouteBudget(settings, actorId, source,
                        editable, model) else null
                    val outbound = listOf(UIMessage.system(galaxyAuditSystem(actor, keptReasons != null, injection)),
                        UIMessage.user(input.toString()))
                    if (actual != null) {
                        try {
                            actual.requireOutboundFits(me.rerere.rikkahub.data.ai.ContextComposer.estimateTokens(outbound) +
                                reviewExtraInstructionTokens(settings, actorId), reviewPageDemand(batch, recoveredEvidence, evidenceClocks))
                        } catch (_: ReviewPagePlanningException) {
                            throw ReviewPageOutputFailure("复核页超出当前模型容量，尚未发出请求", sent = false)
                        }
                    }
                    val effective = if (actual == null) params else params.copy(maxTokens = actual.outputTokens)
                    runtime.annotateAttempt(prepared.attempt.id, effective)
                    beforeDispatch?.invoke()
                    val response = prepared.provider.generateText(prepared.providerSetting, outbound, effective)
                    if (keptReasons != null) {
                        if (me.rerere.rikkahub.data.ai.compressionOutputInterrupted(response.finishReason,
                            response.usage?.completionTokens, effective.maxTokens)) {
                            throw ReviewPageOutputFailure("复核输出被模型截断",
                                maySplit = reviewLengthMaySplit(response.finishReason, response.usage?.completionTokens))
                        }
                        if (me.rerere.rikkahub.data.ai.compressionUnsuccessfulFinish(response.finishReason) ||
                            response.finishReason?.lowercase() in setOf("aborted", "insufficient_system_resource"))
                            throw ReviewPageOutputFailure("模型拒绝或未正常完成复核，未自动重发")
                        modelEvidence?.add(response.model to response.modelEvidenceSource)
                    }
                    response.message.toText()
                })
        } catch (failure: Throwable) {
            withContext(NonCancellable) { runCatching { runtime.abandonTask(task, "review_interrupted") } }
            throw failure
        }
        val choices = try {
            val parsed = parseGalaxyReview(answer, batch.size, editable.size)
            val kept = if (keptReasons == null) emptyMap() else fullReviewKeeps(answer, batch.size, parsed)
            val picked = reviewLedgerOrdinals(answer, batch.size)
            if (modelEvidence != null && picked.isEmpty()) {
                val raw = Json.parseToJsonElement(answer.trim().removePrefix("```json").removeSuffix("```").trim()).jsonObject
                if ((raw["ledger"] as? JsonArray)?.isEmpty() != true) modelEvidence.clear()
            }
            ledger += picked.map { batch[it].id }
            kept.forEach { (n, reason) -> keptReasons?.set(batch[n].id, reason) }
            parsed
        } catch (failure: RuntimeException) {
            if (failure is CancellationException || keptReasons == null) throw failure
            throw ReviewPageOutputFailure("复核回执格式或逐项覆盖不完整")
        }
        for (choice in choices) {
            val atom = batch[choice.index]
            if (choice.splitPieces.isNotEmpty()) {
                if (keptReasons != null && atom.sourceKind == AtomicMemoryRepository.CHAT_SOURCE &&
                    !atom.pinned && atom.state == me.rerere.rikkahub.data.model.MemoryAtomState.ACTIVE && choice.splitPieces.size == 2)
                    suggestions += StarReview(atom, splitPieces = choice.splitPieces)
                continue
            }
            val other = choice.duplicate?.let { batch[it] }
            val donors = choice.donors.map { batch[it] }
            val hasNoHome = atom.id in firstHomeIds && galaxies.none { atom.id in it.atomIds }
            val firstHome = choice.firstHome || (choice.destination != null && choice.moveFrom == null && hasNoHome &&
                choice.rewrite == null && choice.tags == null && wholeLibrary && disclosedTransfers && keptReasons != null)
            if (firstHome && (!wholeLibrary || !disclosedTransfers || keptReasons == null || !hasNoHome || choice.destination == null)) continue
            val moveOrigin = if (choice.destination == null || firstHome) null else {
                val from = choice.moveFrom?.let(editable::get) ?: when {
                    atom.id in source.atomIds -> source
                    disclosedTransfers && wholeLibrary -> editable.singleOrNull { atom.id in it.atomIds }
                    else -> null
                }
                if (from == null || atom.id !in from.atomIds ||
                    (!wholeLibrary || !disclosedTransfers) && from.id != source.id ||
                    editable[choice.destination].id == from.id) continue
                from
            }
            // The worker validates both live rows (including dates and protected sources)
            // in the transaction and counts blocked merge proposals in the progress report.
            val rewrite = choice.rewrite?.takeUnless { it == atom.statement }
            val tags = choice.tags?.takeUnless { it == atom.tags }
            if (rewrite == null && tags == null && choice.destination == null && other == null && choice.retireReason == null) continue
            if ((choice.rewrite != null || choice.retireReason != null) &&
                atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE) continue
            if (choice.mergeSummary != null && other == null) continue
            val unverifiedSynthesis = choice.mergeSummary != null && other != null &&
                groupSynthesisText(atom, listOf(other) + donors, choice.mergeSummary, choice.mergeKind) == null
            if (unverifiedSynthesis && keptReasons == null) continue
            if (unverifiedSynthesis) ledger.removeAll((listOfNotNull(atom, other) + donors).map { it.id }.toSet())
            suggestions += StarReview(atom, choice.destination?.let { editable[it] }, tags, other,
                rewrite, choice.retireReason, choice.mergeSummary, choice.mergeKind, donors, moveOrigin,
                unverifiedSynthesis = unverifiedSynthesis, firstHome = firstHome)
        }
    }
    // A well-formed model proposal can still fail local attribution/evidence guards.
    if (keptReasons != null) {
        val proposed = suggestions.flatMapTo(hashSetOf()) { listOfNotNull(it.atom.id, it.merge?.id) + it.donors.map { donor -> donor.id } }
        selected.filter { it.id !in proposed }.forEach { keptReasons.putIfAbsent(it.id, "local_guard") }
    }
    return suggestions
}
