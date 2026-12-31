package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

@Serializable
internal data class ReviewNote(
    val id: String,
    val version: Long,
    val destination: String? = null,
    val destinationVersion: Int? = null,
    val tags: List<String>? = null,
    val merge: String? = null,
    val mergeVersion: Long? = null,
    val rewrite: String? = null,
    val retireReason: String? = null,
    val mergeSummary: String? = null,
    val mergeKind: String? = null,
    val extraDonors: Map<String, Long> = emptyMap(),
    val moveFromId: String? = null,
    val moveFromRevision: Int? = null,
    val splitPieces: List<AtomSplitPart> = emptyList(),
    // A structurally valid suggestion that failed local semantic verification.
    // It is not an executable plan or a conclusion until explicitly rewritten.
    val unverifiedSynthesis: Boolean = false,
    val firstHome: Boolean = false,
) {
    val allIds: List<String> get() = listOfNotNull(id, merge) + extraDonors.keys
    fun retentionKey(): String = me.rerere.rikkahub.data.ai.memoryStamp(kotlinx.serialization.json.Json.encodeToString(serializer(), this))
}

@Serializable
internal data class ReviewOriginReceipt(val basis: String, val original: String)

@Serializable
internal data class ReviewOriginReceipts(val anchors: Map<String, ReviewOriginReceipt> = emptyMap())

@Serializable
internal data class ReviewChange(
    val atomId: String, val action: String, val receipt: String, val undo: String? = null,
    val operation: String? = null,
    // Per-operation contribution trail. Original rows, all original quotes and complete revisions
    // remain in the encrypted merge receipt. Never put excerpts in UI/WorkManager logs.
    val contributors: Map<String, Long?> = emptyMap(),
    val sourceCount: Int = 0,
    val sourceEvidence: Map<String, List<String>> = emptyMap(),
    // The actual original-message fingerprint before a single-atom edit. It
    // protects restoration against later hiding, source edits and revoked grants.
    val originalProof: String? = null,
    // Per-operation live originals, including every incoming relation changed by a merge.
    val priorProofs: Map<String, String> = emptyMap(),
    val splitChildIds: List<String> = emptyList(),
    val compoundActions: Set<String> = emptySet(),
) {
    val undoAction: String? get() = operation ?: if (action == "已合并") "memory_atom_merge" else null
    val canUndo: Boolean get() = undo == null && undoAction != null
    val isAtomEdit: Boolean get() = operation == "memory_atom_batch" &&
        action in setOf("已改写", "已移除", "已更新标签")
}

/** Observed completed preparation times only, never queue wait or an estimated provider charge. */
@Serializable
internal data class ReviewRunArchive(val runs: List<String> = emptyList())

@Serializable
internal data class ReviewBatchTiming(val batches: Int = 0, val totalMillis: Long = 0, val lastMillis: Long = 0) {
    fun record(millis: Long): ReviewBatchTiming {
        require(millis >= 0)
        return ReviewBatchTiming(batches + 1, totalMillis + millis, millis)
    }
    val averageMillis: Long get() = if (batches > 0) totalMillis / batches else 0
}

/** Stable ordered IDs plus a bounded carry in the encrypted resumable snapshot. */
@Serializable
internal data class ReviewProgress(
    val run: String,
    val source: String,
    val revision: Int,
    val ids: List<String>,
    val offset: Int,
    val portion: Int,
    val completed: Int = 0,
    val notes: List<ReviewNote> = emptyList(),
    val paused: Boolean = false,
    val failure: String = "",
    val skipped: Int = 0,
    val merged: Int = 0,
    val placed: Int = 0,
    val tagged: Int = 0,
    val receipts: List<String> = emptyList(),
    val prepared: List<ReviewNote>? = null,
    val versions: Map<String, Long> = emptyMap(),
    val nextIds: List<String> = emptyList(),
    val changes: List<ReviewChange> = emptyList(),
    val rewritten: Int = 0,
    val retired: Int = 0,
    val ledgerIds: List<String> = emptyList(),
    val ledgerCursor: Int = 0,
    val ledgerWrites: Int = 0,
    val pendingDecision: Boolean = false,
    val carryIds: List<String> = emptyList(),
    val allowDelete: Boolean = false,
    val decisionSteps: Int = 0,
    val generation: Int = 0,
    val mergeSkipped: Int = 0,
    val reviewPolicy: String = "",
    val stamps: Map<String, String> = emptyMap(),
    val verified: Set<String> = emptySet(),
    val reused: Int = 0,
    // Accepted notes may invalidate the evidence while a decision is returning.
    val editGeneration: Int = 0,
    val pauseRequested: Boolean = false,
    val followNewMembers: Boolean = false,
    val processedCursor: Int? = null,
    val observedStamps: Map<String, String> = emptyMap(),
    val tailAttempts: Map<String, Int> = emptyMap(),
    // null = a legacy in-flight review without a recorded scope; never guess its receipts.
    val affectedGalaxyIds: Set<String>? = null,
    // Only names of destinations disclosed when starting this run. Never a grant to inspect their contents.
    val transferCatalog: Map<String, String>? = null,
    val globalDecisionDeferred: Boolean = false,
    val ledgerVerifiedCount: Int = 0,
    val fullReview: Boolean = false,
    val unverifiableOriginals: Int = 0,
    val wholeLibrary: Boolean = false,
    val frozenMembers: Map<String, Set<String>> = emptyMap(),
    // Hashes of the actual authorized messages, not the cached excerpts on the atoms.
    val originalStamps: Map<String, String> = emptyMap(),
    val provenOrigins: Map<String, ReviewOriginReceipt> = emptyMap(),
    val pageEnds: List<Int> = emptyList(),
    val nextPassAnchors: Set<String> = emptySet(),
    val reviewPass: Int = 0,
    val stayedIndependent: Int = 0,
    // One local, bounded reason code per member; no raw model text, human quotes or new instructions.
    val retainedReasons: Map<String, String> = emptyMap(),
    val pendingPreparationMillis: Long? = null,
    val batchTiming: ReviewBatchTiming = ReviewBatchTiming(),
    // Promote only after the immutable page advances and its live gate still matches.
    val pendingNoChange: ReviewNoChangeDisposition? = null,
    val humanPages: List<ReviewHumanPage> = emptyList(),
    val userRetained: Set<String> = emptySet(),
    val retainedProposalKeys: Set<String> = emptySet(),
    val oversizedIds: Set<String> = emptySet(),
    val pendingNoChangeGate: String? = null,
    val pendingNoChangeReused: Boolean = false,
    val reuseMissReasons: Map<String, Int> = emptyMap(),
    // A failed output is not a verified fact or a successful independent disposition.
    val outputRecoveryAttempts: Int = 0,
    val outputDeferredIds: Set<String> = emptySet(),
    // The encrypted checkpoint crosses external effects. This is a conservative
    // uncertainty fence, not a provider idempotency or atomic database receipt.
    val uncertainWork: ReviewUncertainWork? = null,
    val scopedLedgerHold: me.rerere.rikkahub.data.ai.ScopedLedgerHold? = null,
    val uncertainRoomIds: Set<String> = emptySet(),
    // One bounded cross-page discovery after existing merge-driven regrouping.
    val bridgePlanned: Boolean = false,
    val bridgeCandidatePairs: Int = 0,
    val bridgeScheduledPairs: Int = 0,
    val bridgeExtraPages: Int = 0,
    val startBreakdown: ReviewStartBreakdown = ReviewStartBreakdown(),
    val noModelResult: Boolean = false,
    val legacyLocatorOnlyCount: Int = 0,
    val originalFailureReasons: Map<String, Int> = emptyMap(),
    // Observed local live library count at settled/pause checkpoint, never a quota or write instruction.
    val wholeLibraryLiveAfter: Int? = null,
    // Prior-run undo changed part of this frozen review; no stale receipt grants reuse.
    val historyInvalidatedIds: Set<String> = emptySet(),
) {
    /** Explicit whole-library consent does not follow new atoms or a later membership change. */
    fun allowsTransferTarget(id: String, currentName: String): Boolean =
        !fullReview || (transferCatalog?.let { it[id] == currentName } ?: (wholeLibrary && id in affectedGalaxyIds.orEmpty()))

    fun ownsReviewMember(id: String, live: Collection<String>): Boolean =
        if (fullReview) frozenMembers[id] == live.toSet() && (wholeLibrary || source in live)
        else source in live

    fun accepts(runId: String?, batch: Int, cursor: Int, step: Int, epoch: Int) =
        !done && !paused && runId == run && batch == completed && cursor == ledgerCursor &&
            step == decisionSteps && epoch == generation

    fun pauseWith(reason: String = "") = copy(paused = true, pauseRequested = false, failure = reason, generation = generation + 1)

    fun requiresDeleteApproval(note: ReviewNote) = note.retireReason != null && !allowDelete

    fun dismiss(ids: Set<String>): ReviewProgress {
        val remaining = notes.filterNot { it.id in ids }
        val held = notes.filter { it.id in ids && it.unverifiedSynthesis }.flatMapTo(hashSetOf()) { it.allIds }
        return copy(notes = remaining, retainedProposalKeys = retainedProposalKeys + notes.filter { it.id in ids }.map { it.retentionKey() },
            userRetained = userRetained + notes.filter { it.id in ids }.map { it.id }, skipped = skipped + notes.size - remaining.size,
            mergeSkipped = mergeSkipped + notes.count { it.id in ids && it.merge != null }, verified = verified - held,
            ledgerIds = ledgerIds.take(ledgerCursor) + ledgerIds.drop(ledgerCursor).filterNot { it in ids || it in held })
    }

    val processedStart: Int get() = (processedCursor ?: completed * 16).coerceAtMost(ids.size)
    // Snapshot queue entries may repeat a changed atom. This is work performed, not membership.
    val workCountLabel: String get() =
        (if (done) "上轮复核" else "本轮复核") + " · ${processedStart}/${ids.size} 项" +
            (if (fullReview && startBreakdown.requested > 0) " · 原范围 ${startBreakdown.requested} 颗" else "") +
            (if (bridgePlanned && bridgeCandidatePairs > 0)
                " · 跨页补审 $bridgeScheduledPairs 对（本机有界筛选 $bridgeCandidatePairs 对）" else "")
    val total: Int get() = if (fullReview) pageEnds.size else completed + (ids.size - processedStart + 15) / 16
    val readyForDecision: Boolean get() = completed >= total && ledgerCursor >= ledgerIds.size && pendingDecision
    val done: Boolean get() = completed >= total && ledgerCursor >= ledgerIds.size && !pendingDecision
    val bindingLedger: Boolean get() = completed >= total && ledgerCursor < ledgerIds.size
    val ledgerBatch: List<String> get() = ledgerIds.drop(ledgerCursor).take(16)
    val batch: List<String> get() = if (fullReview) ids.subList(processedStart, pageEnds.getOrNull(completed) ?: processedStart)
        else ids.drop(processedStart).take(16)
    val reuseReceiptLabel: String? get() = if (!fullReview || (reused == 0 && reuseMissReasons.isEmpty())) null
    else "本轮免请求复用 $reused 项" +
        (if (reuseMissReasons.isNotEmpty()) " · 未免请求：" + reuseMissReasons.entries.sortedBy { it.key }.joinToString("、") { (reason, count) ->
            val label = when (reason) {
                "missing" -> "无相同凭据"
                "changed" -> "本页输入或授权已变"
                "unreadable" -> "旧凭据不可读取"
                "route" -> "模型路线无法证明一致"
                "proof" -> "本页证明不完整"
                "scope" -> "存在操作或待审语境"
                "supplement" -> "新候选补审"
                "result" -> "输出或模型回执不具复用条件"
                else -> "未能证明一致"
            }
            "$label $count 页次"
        } else "")
    val summary: String get() = "合并 $merged · 归类 $placed · 补标签 $tagged" +
        (wholeLibraryLiveAfter?.takeIf { fullReview && wholeLibrary && startBreakdown.requested > 0 }?.let { after ->
            val reached = after.toLong() * 100 <= startBreakdown.requested.toLong() * 30
            val ratio = after.toLong() * 1000 / startBreakdown.requested
            " · 原库 ${startBreakdown.requested} 颗，当前 $after 颗（${ratio / 10}.${ratio % 10}%，目标30%以内" +
                if (done && !reached) "，未达到）" else if (done && reached) "，已达到）" else "，本轮未结束）"
        } ?: "") +
        (reuseReceiptLabel?.let { " · $it" } ?: if (reused > 0) " · 复用 $reused" else "") +
        (if (rewritten + retired == 0) "" else " · 改写 $rewritten · 移除 $retired") +
        " · 待确认 ${notes.size}" + (if (userRetained.isEmpty()) "" else " · 已选择保留 ${userRetained.size} 项") +
        (if (fullReview && unverifiableOriginals > 0) " · $unverifiableOriginals 颗缺少可核对的原话，保持原样" else "") +
        (if (fullReview && originalFailureReasons.isNotEmpty()) "（" + originalFailureReasons.entries.sortedBy { it.key }.joinToString("、") { "${it.key} ${it.value}" } + "）" else "") +
        (if (fullReview && legacyLocatorOnlyCount > 0) " · $legacyLocatorOnlyCount 颗来源可定位、旧摘录不足以证实正文，未进入模型" else "") +
        (if (fullReview && startBreakdown.excluded > 0) " · 初始不进入模型 ${startBreakdown.excluded} 颗（范围外 ${startBreakdown.outsideScope}、无权 ${startBreakdown.unauthorized}、保护 ${startBreakdown.protectedCount}、其他 ${startBreakdown.ineligible}；墓碑 ${startBreakdown.tombstoned}、Markdown投影 ${startBreakdown.markdownProjection}、未支持来源 ${startBreakdown.unsupportedSource}、文本过滤 ${startBreakdown.textFiltered}）" else "") +
        (if (fullReview && stayedIndependent > 0) " · 未提出可执行改动 ${stayedIndependent} 项次" else "") +
        (if (outputDeferredIds.isNotEmpty()) " · ${outputDeferredIds.size} 项待再次复核" else "") +
        (if (uncertainRoomIds.isNotEmpty()) " · ${uncertainRoomIds.size} 项可能已写入，回执待核对" else "") +
        (if (historyInvalidatedIds.isNotEmpty()) " · 旧记录撤回后 ${historyInvalidatedIds.size} 项待核" else "") +
        (if (bridgePlanned && bridgeCandidatePairs > 0)
            " · 一次跨页补审 $bridgeScheduledPairs 对、$bridgeExtraPages 页（有界筛选 $bridgeCandidatePairs 对，非全量语义证明）" else "") +
        (if (ledgerIds.isNotEmpty()) if (affectedGalaxyIds != null) " · 已核验 $ledgerVerifiedCount 颗" else " · 账本更新 $ledgerWrites" else "") +
        if (skipped == 0) "" else " · 跳过 $skipped"
    val stageIndex: Int get() = when {
        done -> 3
        readyForDecision -> 2
        bindingLedger -> 1
        else -> 0
    }
    /** Display the outcome of the stages, not just the worker position. A
     * finished scoped job may deliberately leave the global decision unissued. */
    val stageLabels: List<String> get() {
        val reviewUnresolved = notes.isNotEmpty() || outputDeferredIds.isNotEmpty() ||
            uncertainRoomIds.isNotEmpty() || historyInvalidatedIds.isNotEmpty() || unverifiableOriginals > 0 || legacyLocatorOnlyCount > 0 || startBreakdown.excluded > 0 || noModelResult
        val first = when {
            stageIndex < 1 -> "1  整理原子"
            notes.isNotEmpty() -> "原子待确认"
            reviewUnresolved -> "原子待核"
            else -> "✓ 整理原子"
        }
        val second = when {
            stageIndex < 2 -> "2  核对账本"
            outputDeferredIds.isNotEmpty() || uncertainRoomIds.isNotEmpty() || historyInvalidatedIds.isNotEmpty() -> "账本待核"
            affectedGalaxyIds != null && ledgerVerifiedCount < ledgerIds.size -> "账本尚待核对"
            fullReview && !done -> "✓ 核对账本"
            fullReview && ledgerIds.isEmpty() -> "无账本待核"
            else -> "✓ 核对账本"
        }
        val third = when {
            done && (globalDecisionDeferred || reviewUnresolved || decisionSteps == 0) -> "另行更新决策"
            done -> "✓ 更新决策"
            fullReview && readyForDecision -> "汇总星系账本"
            fullReview -> "另行更新决策"
            else -> "3  更新决策"
        }
        return listOf(first, second, third)
    }
    val label: String get() = when {
        historyInvalidatedIds.isNotEmpty() -> "旧记录已撤回 · ${historyInvalidatedIds.size} 项原子及结论待重新核对"
        noModelResult -> "没有可核对的授权原子 · 未发送模型、未改动任何记忆"
        done && outputDeferredIds.isNotEmpty() -> "部分复核完成 · ${outputDeferredIds.size} 项待复核 · 账本/总决策保留"
        done -> if (globalDecisionDeferred) (if (fullReview) "复核已完成 · 部分账本或总决策留待完整授权" else "星系账本已更新 · 总决策待其他星系整理") else "复核完成 · $total 批"
        readyForDecision -> (if (paused) "已暂停 · " else "") + "汇总星系账本 · 已处理 $decisionSteps 批"
        bindingLedger -> (if (paused) "已暂停 · " else "") + "核对原子 $ledgerCursor / ${ledgerIds.size} 颗"
        pauseRequested -> "本批完成后暂停 · $completed / $total 批"
        paused -> "已暂停 · 完成 $completed / $total 批"
        else -> "已完成 $completed / $total 批 · 第 ${completed + 1} 批"
    }
    fun affectedBy(ids: Collection<String>) = copy(affectedGalaxyIds = affectedGalaxyIds?.plus(ids))

    fun advanceLedger(cursor: Int, writes: Int, verified: Int = 0): ReviewProgress {
        check(!paused && bindingLedger && ledgerCursor == cursor && writes >= 0 && verified in 0..ledgerBatch.size)
        return copy(ledgerCursor = ledgerCursor + ledgerBatch.size, ledgerWrites = ledgerWrites + writes,
            ledgerVerifiedCount = ledgerVerifiedCount + verified)
    }

    fun advanceDecision(expected: Int, finished: Boolean, deferred: Boolean = false): ReviewProgress {
        check(!paused && readyForDecision && expected == decisionSteps)
        return copy(decisionSteps = decisionSteps + 1, pendingDecision = !finished, globalDecisionDeferred = finished && deferred)
    }

    fun withUndo(item: ReviewChange, receipt: String): ReviewProgress {
        check((done || paused) && item in changes && item.canUndo && receipt.isNotBlank())
        return copy(
            merged = if (item.action == "已合并") (merged - 1).coerceAtLeast(0) else merged,
            rewritten = if (item.action == "已改写" || "rewrite" in item.compoundActions) (rewritten - 1).coerceAtLeast(0) else rewritten,
            retired = if (item.action == "已移除") (retired - 1).coerceAtLeast(0) else retired,
            tagged = if (item.action == "已更新标签" || "retag" in item.compoundActions) (tagged - 1).coerceAtLeast(0) else tagged,
            placed = if (item.action.startsWith("移到「") || item.action.startsWith("归入「") || "move" in item.compoundActions) (placed - 1).coerceAtLeast(0) else placed,
            receipts = receipts + receipt,
            changes = changes.map { if (it == item) it.copy(undo = receipt) else it },
        )
    }

    fun advance(expected: Int, additions: List<ReviewNote>, missed: Int): ReviewProgress {
        check(!paused && completed < total && completed == expected)
        val current = batch
        val touched = additions.flatMap { it.allIds }
        require(missed in 0..current.size && touched.all { it in current } && touched.distinct().size == touched.size)
        return copy(completed = completed + 1, processedCursor = processedStart + current.size,
            prepared = null, notes = notes + additions, skipped = skipped + missed,
            pendingPreparationMillis = null,
            pendingNoChange = null, pendingNoChangeGate = null, pendingNoChangeReused = false,
            batchTiming = pendingPreparationMillis?.let(batchTiming::record) ?: batchTiming)
    }

    fun invalidatePendingNoChange(): ReviewProgress {
        val proof = pendingNoChange ?: return this
        val invalid = proof.retained.keys
        return copy(prepared = null, pendingNoChange = null, pendingNoChangeGate = null,
            pendingNoChangeReused = false, pendingPreparationMillis = null, carryIds = emptyList(),
            verified = verified - invalid, retainedReasons = retainedReasons - invalid,
            stayedIndependent = (stayedIndependent - invalid.size).coerceAtLeast(0),
            reused = (reused - if (pendingNoChangeReused) invalid.size else 0).coerceAtLeast(0))
    }
}

/** Only whole-galaxy runs follow new membership. Keep the processed prefix immutable.
 * A changed member that has not been processed just replaces its version; a previously
 * attempted member rejoins the tail at most twice, preventing ping-pong. */
internal fun ReviewProgress.followTail(
    rows: List<MemoryAtom>, keys: List<ReviewIdentity>, committed: Set<String>,
): ReviewProgress {
    if (!followNewMembers) return this
    val byId = rows.associateBy { it.id }
    val current = keys.associate { it.id to it.stamp }
    val observed = observedStamps.ifEmpty { stamps }
    val unprocessed = ids.drop(processedStart).toSet()
    val dirty = keys.filter { it.id !in committed && observed[it.id] != it.stamp }
    val pending = dirty.filter { it.id in unprocessed }
    val additions = dirty.filter { it.id !in unprocessed && (tailAttempts[it.id] ?: 0) < 2 }
    val attempts = tailAttempts.toMutableMap()
    additions.forEach { attempts[it.id] = (attempts[it.id] ?: 0) + 1 }
    val selected = pending + additions
    return copy(
        ids = ids + additions.map { it.id },
        processedCursor = processedStart,
        observedStamps = current,
        tailAttempts = attempts,
        versions = versions + selected.associate { it.id to requireNotNull(byId[it.id]).updatedAt },
        stamps = stamps + selected.associate { it.id to it.stamp },
        verified = verified - selected.map { it.id }.toSet(),
        pendingDecision = pendingDecision || selected.isNotEmpty(),
    )
}

/** Rank locally, then disclose at most eight short references. Caller supplies only the active library. */
internal fun memoryReferences(
    atoms: List<MemoryAtom>, scopes: Map<String, String>, permitted: Set<String>,
    query: String, exclude: Set<String> = emptySet(),
): String =
    memoryReferenceAtoms(atoms, scopes, permitted, query, exclude).joinToString("\n") { it.statement.take(160).trim() }

internal fun memoryReferenceAtoms(
    atoms: List<MemoryAtom>, scopes: Map<String, String>, permitted: Set<String>,
    query: String, exclude: Set<String> = emptySet(),
): List<MemoryAtom> {
    // A 5,000-star library should not allocate 800,000 substrings just to rank one request.
    val words = hashSetOf<Long>()
    memoryReferenceGrams(query.take(6000)) { words.add(it) }
    val guard = me.rerere.rikkahub.data.ai.RecallIntent("")
    val matched = hashSetOf<Long>()
    val eligible = atoms.asSequence().filter {
        it.id !in exclude && it.state == MemoryAtomState.ACTIVE &&
            scopes[it.id]?.let { scope -> scope in permitted } != false
    }.mapNotNull { atom ->
        val text = atom.statement.take(160).trim()
        if (text.isEmpty()) return@mapNotNull null
        matched.clear()
        memoryReferenceGrams(text) { if (it in words) matched.add(it) }
        val score = matched.size
        if ((!atom.pinned && score < 2) || !extractableMemory(atom.statement) || guard.personal(atom)) return@mapNotNull null
        Triple(atom, text, score)
    }.sortedWith(compareByDescending<Triple<MemoryAtom, String, Int>> { it.third }
        .thenByDescending { it.first.pinned }.thenBy { it.first.id }).toList()
    return selectMemoryReferences(eligible)
}

internal fun selectMemoryReferences(eligible: List<Triple<MemoryAtom, String, Int>>): List<MemoryAtom> {
    val pins = eligible.filter { it.first.pinned }
    val related = eligible.filter { !it.first.pinned }.take(4)
    return (pins.take(4) + related + pins.drop(4)).distinctBy { it.second }.take(8).map { it.first }
}

internal inline fun memoryReferenceGrams(input: String, emit: (Long) -> Unit) {
    val text = input.lowercase()
    for (i in 2 until text.length) {
        val a = text[i - 2]; val b = text[i - 1]; val c = text[i]
        if (a.isLetterOrDigit() && b.isLetterOrDigit() && c.isLetterOrDigit()) {
            emit((a.code.toLong() shl 32) or (b.code.toLong() shl 16) or c.code.toLong())
        }
    }
}

private val spaces = Regex("\\s+")
internal fun MemoryAtom.reviewText() = statement.trim().replace(spaces, " ")

/** Legacy single-source/single-owner stamps stay reusable. Other memberships or
 * supplementary evidence are extra version evidence, even when the atom row did not change. */
internal fun reviewIdentity(
    atom: MemoryAtom, source: String, memberships: Collection<String>,
    sourceEdges: Set<Pair<String, String>>,
): ReviewIdentity {
    val legacy = me.rerere.rikkahub.data.ai.memoryStamp(listOf(
        atom.id, atom.updatedAt, atom.statement, atom.sourceKind, atom.sourceRef, atom.sourceExcerpt,
        atom.occurredAt, atom.topic, atom.tags, MemoryAtomState.ACTIVE, atom.pinned, atom.relations, atom.negativeFeedbackCount
    ).joinToString("\u0000"))
    val primary = atom.sourceKind?.trim()?.takeIf(String::isNotEmpty)?.let { kind ->
        atom.sourceRef?.trim()?.takeIf(String::isNotEmpty)?.let { kind to it }
    }
    val otherSources = sourceEdges.filter { it != primary }.toSet()
    val otherMemberships = memberships.filter { it != source }.distinct().sorted()
    val stamp = if (otherSources.isEmpty() && otherMemberships.isEmpty()) legacy else
        me.rerere.rikkahub.data.ai.memoryStamp("review-material-v1/" + legacy + "/" +
            me.rerere.rikkahub.data.repository.segmentEvidenceVersion(atom,
                otherSources + listOfNotNull(primary), "library") + "/" +
            otherMemberships.joinToString("\u0000"))
    return ReviewIdentity(atom.id, stamp, buildList {
        add(reviewMatchKey(atom.statement))
        atom.topic?.trim()?.takeIf { it.length > 1 }?.let { add("topic/$it") }
        atom.event?.trim()?.takeIf { it.length > 1 }?.let { add("event/$it") }
    })
}

internal fun membershipIds(rows: List<MemoryGalaxy>): Map<String, List<String>> =
    rows.flatMap { row -> row.atomIds.map { it to row.id } }.groupBy({ it.first }, { it.second })

// A legacy ledger comparison stamped the quotation's message time into occurredAt.
// Only invite an individual review for this narrow case. Never bypass sameFact's date guard.
internal fun repeatedLedgerPreference(a: MemoryAtom, b: MemoryAtom): Boolean {
    if (a.occurredAt == b.occurredAt || a.sourceKind != "CHAT" || b.sourceKind != "CHAT") return false
    fun eligible(x: MemoryAtom) = x.change == "与长期账本对照后保留的聊天原话" &&
        "偏好" in x.tags && "助手" !in x.tags && !storyMaterial.containsMatchIn(x.tags.joinToString()) &&
        x.event == null && x.place == null && x.occurredAt != null
    return eligible(a) && eligible(b) && canCoalesce(a, b.copy(occurredAt = a.occurredAt)) &&
        a.reviewText() == b.reviewText()
}

/** Pack candidates before freezing a NEW run's IDs. A key is only a hint, never proof of identity.
 * All matched pairs occupy adjacent even/odd slots and therefore stay in the same 16-star batch.
 * Unmatched rows retain their original order. No search escapes the selected portion. */
internal fun reviewOrder(selected: List<MemoryAtom>): List<MemoryAtom> {
    val paired = hashSetOf<String>()
    val result = ArrayList<MemoryAtom>(selected.size)
    fun collect(key: (MemoryAtom) -> String, compatible: (MemoryAtom, MemoryAtom) -> Boolean) {
        val waiting = mutableMapOf<String, MemoryAtom>()
        for (atom in selected) {
            if (atom.id in paired || atom.pinned || atom.state != MemoryAtomState.ACTIVE ||
                atom.sourceKind == "MARKDOWN") continue
            val k = key(atom)
            if (k.isBlank()) continue
            val other = waiting.put(k, atom) ?: continue
            if (!compatible(other, atom)) continue
            waiting.remove(k)
            paired += other.id
            paired += atom.id
            result += other
            result += atom
        }
    }
    collect({ it.reviewText() }, ::sameFact)
    collect({ reviewMatchKey(it.statement) }) { a, b -> canCoalesce(a, b) || repeatedLedgerPreference(a, b) }
    // The review model must see complementary material, not only near-identical strings.
    // This stays inside the already selected changed rows and their bounded neighbours.
    collect({ it.reviewTopic()?.trim()?.lowercase().orEmpty() }, ::themeEligible)
    selected.filterTo(result) { it.id !in paired }
    return result
}

/** Even a confident model cannot override mismatching event metadata or a protected source. */
internal fun canCoalesce(a: MemoryAtom, b: MemoryAtom): Boolean =
    a.id != b.id && a.memoryId == b.memoryId && !a.pinned && !b.pinned &&
        a.state != MemoryAtomState.TOMBSTONED && b.state != MemoryAtomState.TOMBSTONED &&
        a.sourceKind == b.sourceKind && a.sourceKind != "MARKDOWN" &&
        storyMaterial.containsMatchIn(a.tags.joinToString()) == storyMaterial.containsMatchIn(b.tags.joinToString()) &&
        a.occurredAt == b.occurredAt && a.people.toSet() == b.people.toSet() &&
        a.place == b.place && a.event == b.event && a.topic == b.topic &&
        a.change == b.change && a.reflection == b.reflection &&
        a.reviewText().isNotEmpty() && b.reviewText().isNotEmpty()

internal fun sameFact(a: MemoryAtom, b: MemoryAtom): Boolean =
    canCoalesce(a, b) && a.reviewText() == b.reviewText()

/** Semantic merges keep both phrasings. Distinct time/amount/negation cues always need a human. */
internal fun mergeText(a: MemoryAtom, b: MemoryAtom): String? {
    if (!canCoalesce(a, b)) return null
    if (sameFact(a, b)) return a.statement
    if (a.statement.length > 800 || b.statement.length > 800) return null
    val cues = Regex("""\d+(?:[.:/-]\d+)*|不|没|无|未|否|别|禁|以前|现在|曾经|取消|停止|从未|never|not|no\b""")
    fun markers(s: String) = cues.findAll(s.lowercase()).map { it.value }.toList()
    if (markers(a.statement) != markers(b.statement)) return null
    fun grams(s: String) = s.filter { it.isLetterOrDigit() }.lowercase().windowed(2).toSet()
    val x = grams(a.statement)
    val y = grams(b.statement)
    if (x.size < 4 || y.size < 4 || (x intersect y).size * 10 < (x union y).size * 6) return null
    return a.statement.trim() + "\n" + b.statement.trim()
}

/** A thematic merge is not permission to combine unrelated historical events.
 * Different mention dates are permitted only for explicitly stable, eventless preferences,
 * and the worker requires individual confirmation for those and any evolution.
 */
internal fun MemoryAtom.reviewTopic(): String? {
    topic?.takeIf { it.isNotBlank() }?.let { return it }
    // Legacy extraction kept the exact primary quote but discarded the topic
    // field. Recover only a narrow literal, source-backed stable preference;
    // never infer from free-form tags or a stored interpretation alone.
    if (sourceKind != AtomicMemoryRepository.CHAT_SOURCE || sourceRef.isNullOrBlank() ||
        event != null || place != null) return null
    val literal = Regex("""^隐：「([^\r\n「」]+)」$""").matchEntire(sourceExcerpt.orEmpty())?.groupValues?.get(1) ?: return null
    if (statement.trim() != literal.trim()) return null
    return "偏好".takeIf { Regex("""^我(?:喜欢|偏爱|偏好|习惯)[^，。！？；\r\n]{2,80}$""").matches(literal.trim()) }
}

internal fun themeEligible(a: MemoryAtom, b: MemoryAtom): Boolean {
    if (a.sourceKind != "CHAT" || b.sourceKind != "CHAT" ||
        a.sourceRef.isNullOrBlank() || b.sourceRef.isNullOrBlank() ||
        a.sourceExcerpt.isNullOrBlank() || b.sourceExcerpt.isNullOrBlank() ||
        a.reviewTopic().isNullOrBlank() || a.reviewTopic() != b.reviewTopic()) return false
    if (canCoalesce(a, b)) return true
    val stable = listOf(a, b).all {
        it.event == null && it.place == null &&
            it.tags.any { tag -> tag in setOf("偏好", "长期偏好", "约定", "长期约定") } &&
            !storyMaterial.containsMatchIn(it.tags.joinToString())
    }
    return stable && a.occurredAt != b.occurredAt &&
        canCoalesce(a, b.copy(occurredAt = a.occurredAt))
}

private val synthesisNumbers = Regex("""\d+(?:[.:/-]\d+)*""")
private val synthesisChange = Regex("""不|没|无|未|否|别|禁|以前|现在|曾经|取消|停止|从未|never|not|no\b""", RegexOption.IGNORE_CASE)

/** Validate structure and concrete anchors locally. Models do not acquire authority from confidence. */
internal fun synthesisText(a: MemoryAtom, b: MemoryAtom, summary: String, kind: String?): String? {
    if (!themeEligible(a, b) || kind !in setOf("theme", "evolution")) return null
    val text = summary.trim()
    if (text.length !in 1..1200 || !extractableMemory(text)) return null
    if (stableSchemaSynthesis(listOf(a,b), text, kind)) return text
    fun words(s: String) = s.lowercase().filter(Char::isLetterOrDigit)
    val first = words(a.statement)
    val second = words(b.statement)
    if (words(text) in setOf(first, second, first + second, second + first)) return null
    // Prevent a nominal synthesis from just repeating a single atom or dropping all anchors
    // from its peer. Original evidence remains separate and independently addressable.
    fun grams(s: String) = s.lowercase().filter(Char::isLetterOrDigit).windowed(2).toSet()
    fun containsEvidence(s: String): Boolean {
        val keys = grams(s)
        return if (keys.size < 4) text.contains(s.trim()) else (keys intersect grams(text)).size * 5 >= keys.size
    }
    if (!containsEvidence(a.statement) || !containsEvidence(b.statement)) return null
    // The shared subject/location/date must not conceal a dropped unique predicate.
    // This remains a proposal screen, not authorization to automatically write.
    val proposed = grams(text)
    val aKeys = grams(a.statement)
    val bKeys = grams(b.statement)
    for (unique in listOf(aKeys - bKeys, bKeys - aKeys)) {
        if (unique.isNotEmpty() && (unique intersect proposed).size * 3 < unique.size) return null
    }
    val originalNumbers = (synthesisNumbers.findAll(a.statement) + synthesisNumbers.findAll(b.statement))
        .map { it.value }.toSet()
    if (synthesisNumbers.findAll(text).map { it.value }.toSet() != originalNumbers) return null
    return text
}

/** Temporal evolution or distinct mention dates must remain an explicit review proposal.
 * Different polarity may describe a real preference change rather than a contradiction.
 */
internal fun autoSynthesizable(a: MemoryAtom, b: MemoryAtom, summary: String, kind: String?,
    actual: Map<String, ReviewClaimAttribution>? = null): Boolean {
    if (!canCoalesce(a, b) || synthesisText(a, b, summary, kind) == null) return false
    if (stableSchemaSynthesis(listOf(a,b), summary, kind) &&
        (actual == null || sameVerifiedAuthor(listOf(a,b), actual) && listOf(a,b).all { actual[it.id]?.schemaGrounded == true })) return true
    if (kind != "theme") return false
    fun cues(s: String) = synthesisChange.findAll(s).map { it.value.lowercase() }.toSet()
    return cues(a.statement) == cues(b.statement) && cues(summary) == cues(a.statement) &&
        extractiveSynthesisVerified(listOf(a, b), summary)
}

/** Split beneath the normal material limit, but keep an eligible neighbouring pair together when possible. */
internal fun themeReviewPages(rows: List<MemoryAtom>): List<List<MemoryAtom>> = buildList {
    var page = mutableListOf<MemoryAtom>()
    var cost = 0
    fun weight(atom: MemoryAtom) = minOf(900, atom.statement.length) +
        minOf(me.rerere.rikkahub.data.ai.MAX_ATOM_EVIDENCE, atom.sourceExcerpt.orEmpty().length) + 640
    var index = 0
    while (index < rows.size) {
        val first = rows[index++]
        val group = if (index < rows.size && themeEligible(first, rows[index]) &&
            weight(first) + weight(rows[index]) <= 12500) listOf(first, rows[index++]) else listOf(first)
        val next = group.sumOf(::weight)
        if (page.isNotEmpty() && (page.size + group.size > 16 || cost + next > 12500)) {
            add(page)
            page = mutableListOf()
            cost = 0
        }
        page.addAll(group)
        cost += next
    }
    if (page.isNotEmpty()) add(page)
}

internal fun exactPairs(batch: List<MemoryAtom>, claims: Map<String, ReviewClaimAttribution> = emptyMap()): List<ReviewNote> {
    val used = hashSetOf<String>()
    return batch.mapNotNull { a ->
        if (a.id in used) return@mapNotNull null
        val b = batch.firstOrNull { it.id !in used && verifiedSameFact(a, it, claims) } ?: return@mapNotNull null
        used.add(a.id)
        used.add(b.id)
        ReviewNote(a.id, a.updatedAt, merge = b.id, mergeVersion = b.updatedAt)
    }
}
