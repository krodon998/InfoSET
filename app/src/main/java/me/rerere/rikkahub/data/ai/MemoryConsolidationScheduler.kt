package me.rerere.rikkahub.data.ai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.runtime.RuntimeExecutionWaitingException
import me.rerere.rikkahub.service.AppDiagnosticCenter
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlin.uuid.Uuid

/** 一个对话里还没整理进记忆库 [memoryId] 的轮数 */
data class PendingMemoryConversation(
    val conversationId: Uuid,
    val memoryId: String,
    val turns: Int,
    /**
     * 助手是否开着自动整理；关着时只记下待整理的轮数，等用户手动整理。
     * 是记下时的设置，改了开关要等下次查到这个对话才更新
     */
    val automatic: Boolean = true,
)

/** 一次整理的结果 */
data class MemoryConsolidationRun(
    val memoryId: String,
    val finishedAt: Long,
    /** 是否顺带清理了整个记忆库 */
    val fullReview: Boolean,
    val changedPaths: List<String> = emptyList(),
    val deletedPaths: List<String> = emptyList(),
    /** [changedPaths] 里各个文件在界面上显示的标题 */
    val titles: Map<String, String> = emptyMap(),
    /** 本次写入、更新或收到星系变更回执的 MemoryAtom。 */
    val changedAtomIds: List<String> = emptyList(),
    /** 整理进度推进了的对话；为空说明这次没有推进任何对话 */
    val advancedConversations: Set<Uuid> = emptySet(),
    /** 这次整理花了多久，由调度器填 */
    val duration: Duration = Duration.ZERO,
    val error: String? = null,
    val reviewedDrifters: Int = 0,
    val placedDrifters: Int = 0,
    val driftOnly: Boolean = false,
) {
    val hasChanges: Boolean
        get() = changedAtomIds.isNotEmpty() || changedPaths.isNotEmpty() || deletedPaths.isNotEmpty()
}

/** 手动整理分了几批时合成一次结果：后一批的改动覆盖前一批，失败时保留失败信息 */
internal operator fun MemoryConsolidationRun.plus(next: MemoryConsolidationRun): MemoryConsolidationRun {
    val deleted = (deletedPaths - next.changedPaths.toSet() + next.deletedPaths).distinct()
    return next.copy(
        fullReview = fullReview || next.fullReview,
        changedPaths = (changedPaths + next.changedPaths).distinct() - next.deletedPaths.toSet(),
        deletedPaths = deleted,
        titles = (titles + next.titles) - deleted.toSet(),
        changedAtomIds = (changedAtomIds + next.changedAtomIds).distinct(),
        advancedConversations = advancedConversations + next.advancedConversations,
        duration = duration + next.duration,
        reviewedDrifters = reviewedDrifters + next.reviewedDrifters,
        placedDrifters = placedDrifters + next.placedDrifters,
    )
}

enum class MemoryWorkLane(val label: String) {
    DRIFT("漂流归类"), DREAM("做梦"), REVIEW("星系复核"), LEDGER("更新账本"), DECISION("记忆决策"), SYNC("整理账本增量"), GENERAL("记忆整理")
}

/** Only in-process coordination metadata, never prompt contents or permission. */
data class MemoryLaneProgress(
    val lane: MemoryWorkLane, val phase: String = "准备中", val owner: String? = null,
    val taskKey: String? = null, val completed: Int = 0, val total: Int = 0,
    val atoms: Int = 0,
    val stopReason: String? = null,
) {
    fun label() = buildString {
        append(lane.label).append(" · ").append(phase)
        if (total > 0) append(" · 已处理 ").append(completed).append('/').append(total).append(" 批（共 ").append(atoms).append(" 颗）")
        stopReason?.let { append("\n").append(it) }
    }
}

internal class MemoryLaneReporter(val update: (MemoryLaneProgress) -> Unit) :
    kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<MemoryLaneReporter>
}

data class MemoryConsolidationStatus(
    val pendingTurns: Int = 0,
    val lastRun: MemoryConsolidationRun? = null,
    val active: MemoryLaneProgress? = null,
    // The manual request may still be scanning or waiting on another lock holder.
    val requested: MemoryLaneProgress? = null,
    val lastDrift: MemoryLaneProgress? = null,
) {
    val running get() = active != null || requested != null
    fun progress(lane: MemoryWorkLane) = active?.takeIf { it.lane == lane } ?: requested?.takeIf { it.lane == lane }
}

/** A source galaxy can finish while the distinct global decision waits for unrelated stale pages. */
data class ReviewLedgerOutcome(val complete: Boolean, val globalDeferred: Boolean = false)

/** 调度器依赖的整理能力，由 [MemoryConsolidator] 实现 */
/** The night worker checkpoints each dispatched page and its exact local dispositions.
 * No prompt contents or source permissions are carried through these callbacks. */
class NightDriftHooks(
    val beforePage: suspend (Set<String>, String) -> Unit,
    val pageConfirmed: suspend (Set<String>, Set<String>) -> Unit,
)

interface MemoryConsolidationWorker {
    suspend fun publishReviewStep(memoryId: String, actor: Uuid, galaxyId: String): Boolean =
        error("未配置星系上交")

    suspend fun publishScopedReviewStep(memoryId: String, actor: Uuid, galaxyId: String,
        affectedGalaxies: Set<String>?): ReviewLedgerOutcome = ReviewLedgerOutcome(publishReviewStep(memoryId, actor, galaxyId))

    // A disclosed atom-scoped review must never fall through to the legacy broad path.
    suspend fun publishScopedReviewStep(memoryId: String, actor: Uuid, galaxyId: String,
        affectedGalaxies: Set<String>?, authorizedAtomIds: suspend () -> Set<String>): ReviewLedgerOutcome =
        ReviewLedgerOutcome(complete = true, globalDeferred = true)

    suspend fun publishLedger(memoryId: String, actor: Uuid, galaxyId: String?, decide: Boolean): Int =
        error("未配置记忆决策")

    suspend fun organizeReviewed(memoryId: String, selected: Set<String>, owner: Uuid): MemoryConsolidationRun? =
        error("未配置星系账本整理")

    suspend fun organizeCycle(memoryId: String, selected: Set<String>, owner: Uuid): MemoryConsolidationRun? =
        organizeSelection(memoryId, selected, owner)

    suspend fun organizeSelection(memoryId: String, selected: Set<String>, requestedBy: Uuid? = null): MemoryConsolidationRun? =
        error("未配置选择整理")
    suspend fun organizeLedgerDelta(memoryId: String, selected: Set<String>, owner: Uuid): MemoryConsolidationRun? =
        organizeSelection(memoryId, selected, owner)
    suspend fun organizeDrifters(memoryId: String, requestedBy: Uuid? = null): MemoryConsolidationRun? = error("未配置星系整理")
    suspend fun organizeNightDrifters(memoryId: String, selected: Set<String>, owner: Uuid,
        hooks: NightDriftHooks): MemoryConsolidationRun? = error("未配置夜梦漂流整理")

    /** [conversation] 里还没整理的轮次；助手没开记忆或没有新的轮次时返回 null，没开自动整理也照样返回 */
    suspend fun pendingOf(conversation: Conversation): PendingMemoryConversation?

    /** 可能有对话没整理完的记忆库。只按更新时间粗筛，不保证真有新的轮次 */
    suspend fun memoryIdsWithUpdates(): List<String>

    /**
     * 从数据库里找出记忆库 [memoryId] 下还有轮次没整理的对话。
     * 开着和关了自动整理的助手各自最多返回一次整理能处理的数量
     */
    suspend fun findPending(memoryId: String): List<PendingMemoryConversation>

    /** 把 [conversation] 现有的内容都算作整理过，只有之后新增的轮次才会被整理 */
    suspend fun markConsolidated(conversation: Conversation)

    /**
     * 整理 [conversationIds] 里新增的轮次，[fullReview] 时再把整个记忆库清理一遍。
     * 没有可做的事时返回 null，失败时抛出。
     */
    suspend fun consolidate(
        memoryId: String,
        conversationIds: Set<Uuid>,
        fullReview: Boolean,
        requestedBy: Uuid? = null,
    ): MemoryConsolidationRun?
}

/** 整理期间让进程不被系统冻结或回收；拿不到时返回的句柄什么都不做，整理照常进行 */
fun interface MemoryDreamKeepAlive {
    fun acquire(): AutoCloseable
}

/**
 * 决定什么时候整理记忆：对话空闲一段时间后、攒够轮数时、用户离开对话或切走应用时，或者用户手动触发。
 * 助手关了自动整理时，它的对话只在用户手动触发时整理。
 *
 * 整理以记忆库为单位，一次覆盖这个记忆库下所有有新内容的对话；同一个记忆库同一时间只跑一次。
 */
class MemoryConsolidationScheduler(
    private val scope: CoroutineScope,
    private val worker: MemoryConsolidationWorker,
    private val keepAlive: MemoryDreamKeepAlive = MemoryDreamKeepAlive { AutoCloseable {} },
    // 应用是否有界面在前台
    private val isAppVisible: () -> Boolean = { true },
    private val idleDelay: Duration = 2.minutes,
    private val maxPendingTurns: Int = 6,
    private val diagnosticCenter: AppDiagnosticCenter? = null,
) {
    private val lock = Any()

    // memoryId -> (conversationId -> 待整理的对话)
    private val pending = mutableMapOf<String, Map<Uuid, PendingMemoryConversation>>()
    private val timers = mutableMapOf<String, Job>()
    private val runLocks = mutableMapOf<String, Mutex>()

    // Sole release path for a possibly billed ledger dispatch. The UI has obtained
    // explicit confirmation and the receipt object rechecks the exact saved request.
    internal suspend fun reconcileLedgerDispatch(memoryId: String, pending: LedgerDispatchUnconfirmed) {
        synchronized(lock) { runLocks.getOrPut(memoryId) { Mutex() } }.withLock {
            pending.clearAfterConfirmation()
        }
    }
    internal suspend fun <T> withLedgerConfirmation(memoryId: String, block: suspend () -> T): T =
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { synchronized(lock) { runLocks.getOrPut(memoryId) { Mutex() } }.withLock { block() } }

    private val fullReadGroups = mutableMapOf<String, MemoryReviewReadCohort>()

    // 上次整理失败、之后还没有新轮次的记忆库
    private val failed = mutableSetOf<String>()

    private val status = MutableStateFlow<Map<String, MemoryConsolidationStatus>>(emptyMap())

    internal suspend fun refreshLedger(memoryId: String, actor: Uuid, galaxyId: String? = null): Int =
        publish(memoryId, actor, galaxyId, false)

    internal suspend fun decideMemory(memoryId: String, actor: Uuid): Int = publish(memoryId, actor, null, true)

    internal suspend fun completeMemoryCycle(memoryId: String, actor: Uuid) {
        decideMemory(memoryId, actor)
    }

    private suspend fun publish(memoryId: String, actor: Uuid, galaxyId: String?, decide: Boolean): Int =
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { synchronized(lock) { runLocks.getOrPut(memoryId) { Mutex() } }.withLock {
            updateStatus(memoryId) { it.copy(active = MemoryLaneProgress(if (decide) MemoryWorkLane.DECISION else MemoryWorkLane.LEDGER, "处理中", actor.toString())) }
            try {
                keepAlive.acquire().use { worker.publishLedger(memoryId, actor, galaxyId, decide) }
            } finally {
                updateStatus(memoryId) { it.copy(active = null) }
            }
        } }

    internal suspend fun afterNightDrifters(memoryId: String, selection: Set<String>, owner: Uuid,
        hooks: NightDriftHooks): MemoryConsolidationRun? {
        if (selection.isEmpty()) return null
        return run(memoryId, manual = false, driftOnly = true, selection = selection, owner = owner,
            nightDrift = hooks)
    }

    internal suspend fun afterAtomBatch(memoryId: String, selection: Set<String>, owner: Uuid): MemoryConsolidationRun? {
        if (selection.isEmpty()) return null
        return run(memoryId, manual = false, selection = selection, owner = owner)
    }

    /** A manual canonical pull authorizes only its delta, not a whole-library review.
     * Imported entries already placed by the canonical importer only need new ledger pages. */
    internal suspend fun afterLedgerPull(memoryId: String, selection: Set<String>, owner: Uuid): Unit =
        synchronized(lock) { runLocks.getOrPut(memoryId) { Mutex() } }.withLock {
            updateStatus(memoryId) { it.copy(active = MemoryLaneProgress(MemoryWorkLane.SYNC, "处理中", owner.toString())) }
            try {
                keepAlive.acquire().use {
                    for (batch in selection.chunked(16)) {
                        val result = requireNotNull(worker.organizeLedgerDelta(memoryId, batch.toSet(), owner))
                        check(result.error == null) { "白日梦整理未完成" }
                    }
                    worker.publishLedger(memoryId, owner, null, true)
                }
            } finally { updateStatus(memoryId) { it.copy(active = null) } }
        }

    // A queue timeout has made no model call and is safe to reschedule. A timed-out
    // model call must be surfaced to the owner, never blindly replayed.
    internal class ReviewQueueBusy : Exception()

    // Per-galaxy workers may coexist, but each page takes the same library write lane.
    // A model timeout remains a genuine result; only pre-dispatch queue timeouts are replayable.
    internal suspend fun <T> withGalaxyReviewLane(memoryId: String, step: suspend () -> T): T =
        reviewTurn(memoryId, limitStep = false, step = step)

    // Only read-only plans for two distinct frozen galaxy selections of the same actor
    // may share the outer library mutex. All mutations, whole reviews and ledgers stay exclusive.
    internal suspend fun <T> withDisjointGalaxyAnalysis(memoryId: String, actor: Uuid, ids: Set<String>,
        step: suspend () -> T): T = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
        val gate = synchronized(lock) {
            fullReadGroups.getOrPut(memoryId) {
                MemoryReviewReadCohort(runLocks.getOrPut(memoryId) { Mutex() }, onBusy = { busy ->
                    updateStatus(memoryId) { it.copy(active = if (busy) MemoryLaneProgress(
                        MemoryWorkLane.REVIEW, "正在核对本星系") else null) }
                })
            }
        }
        gate.read(actor.toString(), ids) { keepAlive.acquire().use { step() } }
    }

    private suspend fun <T> reviewTurn(memoryId: String, limitStep: Boolean = true, step: suspend () -> T): T = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
        val mutex = synchronized(lock) { runLocks.getOrPut(memoryId) { Mutex() } }
        var acquired = false
        try {
            // Track ownership even if cancellation races with the timeout boundary.
            withTimeoutOrNull(3.minutes) {
                mutex.lock()
                acquired = true
            } ?: throw ReviewQueueBusy()
            updateStatus(memoryId) { it.copy(active = MemoryLaneProgress(MemoryWorkLane.REVIEW, "处理中")) }
            return keepAlive.acquire().use { if (limitStep) withTimeout(4.minutes) { step() } else step() }
        } finally {
            if (acquired) {
                updateStatus(memoryId) { it.copy(active = null) }
                mutex.unlock()
            }
        }
    }

    internal suspend fun afterGalaxyReview(
        memoryId: String, owner: Uuid, selectLive: suspend () -> Set<String>,
    ): Int = afterGalaxyReviewRun(memoryId, owner, selectLive)?.changedPaths?.size ?: 0

    internal suspend fun afterGalaxyReviewRun(
        memoryId: String, owner: Uuid, selectLive: suspend () -> Set<String>,
    ): MemoryConsolidationRun? = reviewTurn(memoryId) {
        val selection = selectLive()
        if (selection.isEmpty()) return@reviewTurn null
        val result = requireNotNull(worker.organizeReviewed(memoryId, selection, owner))
        updateStatus(memoryId) { it.copy(lastRun = result) }
        check(result.error == null)
        result
    }

    /** New scoped review already performed model audit. Verify current evidence
     * under the same work lane without another generic Markdown model pass. */
    internal suspend fun verifyReviewLedgerSelection(
        memoryId: String, selectLive: suspend () -> Set<String>,
    ): Int = reviewTurn(memoryId) { selectLive().size }

    internal suspend fun publishReviewStep(
        memoryId: String, actor: Uuid, galaxyId: String, checkLive: suspend () -> Unit,
    ): Boolean = reviewTurn(memoryId) {
        checkLive()
        worker.publishReviewStep(memoryId, actor, galaxyId)
    }

    internal suspend fun publishScopedReviewStep(
        memoryId: String, actor: Uuid, galaxyId: String, affectedGalaxies: Set<String>?,
        checkLive: suspend () -> Unit,
    ): ReviewLedgerOutcome = reviewTurn(memoryId) {
        checkLive()
        worker.publishScopedReviewStep(memoryId, actor, galaxyId, affectedGalaxies)
    }

    internal suspend fun publishScopedReviewStep(
        memoryId: String, actor: Uuid, galaxyId: String, affectedGalaxies: Set<String>?,
        authorizedAtomIds: suspend () -> Set<String>, checkLive: suspend () -> Unit,
    ): ReviewLedgerOutcome = reviewTurn(memoryId) {
        checkLive()
        worker.publishScopedReviewStep(memoryId, actor, galaxyId, affectedGalaxies) {
            checkLive()
            authorizedAtomIds()
        }
    }

    fun statusOf(memoryId: String): Flow<MemoryConsolidationStatus> =
        status.map { it[memoryId] ?: MemoryConsolidationStatus() }.distinctUntilChanged()

    /** 一轮对话结束：空闲一段时间后整理，攒够轮数就不再等 */
    fun onTurnFinished(conversation: Conversation) {
        // 应用不在前台时，聊天生成的前台服务一释放进程就可能被冻结，空闲计时走不完。
        // 所以趁它还在先把保活占住，一直占到这次整理结束
        val hold = if (isAppVisible()) null else keepAlive.acquire()
        scope.launch {
            var handedOver = false
            try {
                val item = worker.pendingOf(conversation) ?: return@launch
                markPending(item)
                if (!item.automatic) return@launch
                if (item.turns >= maxPendingTurns) {
                    runAutomatically(item.memoryId)
                } else {
                    restartTimer(item.memoryId, hold)
                    handedOver = true
                }
            } finally {
                if (!handedOver) hold?.close()
            }
        }
    }

    /** [fork] 是从另一个对话分叉出来的：复制过来的轮次由原对话负责整理，这里不再整理一遍 */
    suspend fun onConversationForked(fork: Conversation) {
        worker.markConsolidated(fork)
    }

    /** 应用被切到后台：之后空闲计时不一定还能走完，有待整理的就现在开始 */
    fun onAppHidden() {
        synchronized(lock) { pending.filterValues { it.hasAutomatic() }.keys.toList() }.forEach(::launchRun)
    }

    /** 用户离开了对话，不会马上再有新消息，不用等到空闲 */
    fun onConversationLeft(conversationId: Uuid) {
        val memoryId = synchronized(lock) {
            pending.entries.firstOrNull { it.value[conversationId]?.automatic == true }?.key
        } ?: return
        launchRun(memoryId)
    }

    /** 应用启动时补上进程被杀前没来得及整理的对话 */
    suspend fun resumePending() {
        // 每个记忆库各查各的：一起查再截断的话，对话少的记忆库会被对话多的挤掉
        worker.memoryIdsWithUpdates().forEach { memoryId ->
            if (mergePending(memoryId, worker.findPending(memoryId))) restartTimer(memoryId)
        }
    }

    /** 用户手动整理整个记忆库：先处理所有待整理的对话，再把记忆库清理一遍 */
    fun organize(
        memoryId: String, driftOnly: Boolean = false, selectedAtoms: Set<String>? = null, requestedBy: Uuid? = null,
    ) {
        require(selectedAtoms == null || (driftOnly && selectedAtoms.isNotEmpty()))
        val selection = selectedAtoms?.toSet()
        // 查数据库要一会儿，先标成进行中，免得这期间连点几下排上好几次整理
        val reservation = MemoryLaneProgress(if (driftOnly) MemoryWorkLane.DRIFT else MemoryWorkLane.GENERAL,
            "等候处理", requestedBy?.toString())
        synchronized(lock) {
            if (status.value[memoryId]?.running == true) return
            updateStatus(memoryId) { it.copy(requested = reservation) }
        }
        if (!driftOnly) cancelTimer(memoryId)
        scope.launch {
            try {
                // 进程重启后内存里的待整理列表可能是空的，把数据库里的也算上
                if (!driftOnly) mergePending(memoryId, worker.findPending(memoryId))
                run(memoryId, manual = true, driftOnly = driftOnly, selection = selection, owner = requestedBy)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                // Scanning the archive can fail before runOnce has a chance to publish an error.
                synchronized(lock) { failed += memoryId }
                updateStatus(memoryId) { current ->
                    current.copy(lastRun = MemoryConsolidationRun(
                        memoryId, System.currentTimeMillis(), fullReview = true,
                        error = "读取待整理内容失败，请重试",
                    ))
                }
                diagnosticCenter?.report(failure, title = "记忆整理失败")
            } finally {
                // Never clear another worker's active lane if scanning/waiting was cancelled.
                updateStatus(memoryId) { if (it.requested === reservation) it.copy(requested = null) else it }
            }
        }
    }

    private fun launchRun(memoryId: String) {
        scope.launch { runAutomatically(memoryId) }
    }

    private suspend fun runAutomatically(memoryId: String) {
        cancelTimer(memoryId)
        run(memoryId, manual = false)
    }

    /**
     * 整理这个记忆库下所有待整理的对话。
     *
     * [manual] 时先顺带清理整个记忆库，关了自动整理的助手的对话也算上；一次处理不完就接着整理，直到处理完。
     * 自动整理一次只处理一批，剩下的交给定时器。
     */
    private suspend fun run(
        memoryId: String,
        manual: Boolean,
        driftOnly: Boolean = false,
        selection: Set<String>? = null,
        owner: Uuid? = null,
        nightDrift: NightDriftHooks? = null,
    ): MemoryConsolidationRun? = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { synchronized(lock) { runLocks.getOrPut(memoryId) { Mutex() } }.withLock {
        // 失败后不自动重试，免得模型一直出错时每次切走应用、离开对话都再调用一遍；
        // 待整理的内容留着，等下一轮对话结束或用户手动触发
        if (!manual && selection == null && synchronized(lock) { memoryId in failed }) return null
        if (!manual && selection == null && pendingOf(memoryId, manual).isEmpty()) return null

        val lane = when {
            driftOnly -> MemoryWorkLane.DRIFT
            !manual -> MemoryWorkLane.DREAM
            else -> MemoryWorkLane.GENERAL
        }
        updateStatus(memoryId) { it.copy(active = MemoryLaneProgress(lane, "读取范围", owner?.toString()),
            requested = if (manual) null else it.requested) }
        var run: MemoryConsolidationRun? = null
        var hold: AutoCloseable? = null
        var reviewed = false
        try {
            hold = keepAlive.acquire()
            var fullReview = manual
            while (true) {
                val pass = withContext(MemoryLaneReporter { progress ->
                    // A stage may refine GENERAL into DREAM, but never reclassify explicit drift/review work.
                    updateStatus(memoryId) { state -> state.copy(active = progress) }
                }) { runOnce(memoryId, if (driftOnly || selection != null) emptySet() else pendingOf(memoryId, manual).keys,
                    fullReview, driftOnly, selection, owner, nightDrift) }
                reviewed = true
                if (pass != null) run = run?.let { it + pass } ?: pass
                if (selection != null || driftOnly || pass?.error != null) break
                // 有对话可能因为超出长度预算被留到下一次，从数据库里再找一遍
                val automaticLeft = mergePending(memoryId, worker.findPending(memoryId))
                // 一批没推进任何对话（进度写不进数据库）就停下，否则同一批会一直被交给模型
                val advanced = pass?.advancedConversations.orEmpty().isNotEmpty()
                if (!manual || !advanced || pendingOf(memoryId, manual).isEmpty()) {
                    if (automaticLeft) restartTimer(memoryId)
                    break
                }
                fullReview = false
            }
        } finally {
            try { hold?.close() } finally { updateStatus(memoryId) {
                val last = it.active?.takeIf { tick -> tick.lane == MemoryWorkLane.DRIFT }?.copy(
                    phase = when { !reviewed -> "已中断"; run?.error != null -> "未完成，可重试"; run == null -> "没有待处理内容"; else -> "已结束" }, taskKey = null, stopReason = run?.error)
                it.copy(active = null, lastDrift = last ?: it.lastDrift, lastRun = run ?: it.lastRun?.takeUnless { previous ->
                    manual && reviewed && previous.error != null
                })
            } }
        }
        run
    } }

    // 整理一批，失败时记下来并返回带 error 的结果；整理完的对话从待整理列表里拿掉，有剩下的由调用方重新找
    private suspend fun runOnce(
        memoryId: String,
        ids: Set<Uuid>,
        fullReview: Boolean,
        driftOnly: Boolean,
        selection: Set<String>?,
        owner: Uuid?,
        nightDrift: NightDriftHooks?,
    ): MemoryConsolidationRun? {
        val started = TimeSource.Monotonic.markNow()
        val result = try {
            when {
                nightDrift != null -> worker.organizeNightDrifters(memoryId, requireNotNull(selection), requireNotNull(owner), nightDrift)
                selection != null && !driftOnly -> worker.organizeCycle(memoryId, selection, requireNotNull(owner))
                selection != null -> worker.organizeSelection(memoryId, selection, owner)
                driftOnly -> worker.organizeDrifters(memoryId, owner)
                else -> worker.consolidate(memoryId, ids, fullReview, owner)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeExecutionWaitingException) {
            if (e.execution.waitingReason != "all_candidates_exhausted") {
                diagnosticCenter?.report(e, title = e.guidance ?: "记忆整理失败")
            }
            val providerFailure = e.failureSummary
            MemoryConsolidationRun(
                memoryId = memoryId,
                finishedAt = System.currentTimeMillis(),
                fullReview = fullReview,
                error = if (driftOnly) driftFailureMessage(e) else e.guidance ?: if (e.execution.waitingReason == "all_candidates_exhausted") {
                    providerFailure?.let { "模型候选均失败 · $it" } ?: "模型候选均失败"
                } else {
                    e.message ?: e.toString()
                },
            )
        } catch (e: Exception) {
            diagnosticCenter?.report(e, title = "记忆整理失败")
            MemoryConsolidationRun(
                memoryId = memoryId,
                finishedAt = System.currentTimeMillis(),
                fullReview = fullReview,
                error = if (driftOnly) driftFailureMessage(e) else e.message ?: e.toString(),
            )
        }?.copy(duration = started.elapsedNow(), driftOnly = driftOnly)
        if (driftOnly || selection != null) return result
        synchronized(lock) {
            if (result?.error != null) {
                failed += memoryId
            } else {
                failed -= memoryId
                pending[memoryId] = pending[memoryId].orEmpty() - ids
            }
        }
        return result
    }

    private fun pendingOf(memoryId: String, manual: Boolean): Map<Uuid, PendingMemoryConversation> =
        synchronized(lock) { pending[memoryId].orEmpty().filterValues { manual || it.automatic } }

    // [hold] 交给定时器管：占到整理结束，定时器被取消或被新的顶掉时放开
    private fun restartTimer(memoryId: String, hold: AutoCloseable? = null) {
        val timer = scope.launch(start = CoroutineStart.LAZY) {
            delay(idleDelay)
            // 整理开始时会取消还在等的定时器，先把自己摘出来，免得被自己取消
            val self = currentCoroutineContext().job
            synchronized(lock) { if (timers[memoryId] === self) timers.remove(memoryId) }
            runAutomatically(memoryId)
        }
        if (hold != null) timer.invokeOnCompletion { hold.close() }
        synchronized(lock) { timers.put(memoryId, timer) }?.cancel()
        timer.start()
    }

    private fun cancelTimer(memoryId: String) {
        synchronized(lock) { timers.remove(memoryId) }?.cancel()
    }

    private fun markPending(item: PendingMemoryConversation) {
        synchronized(lock) { failed -= item.memoryId }
        mergePending(item.memoryId, listOf(item))
    }

    /**
     * 把 [items] 并进待整理列表，返回这个记忆库现在是否有要自动整理的对话。
     *
     * 不能整个换掉：[items] 是从数据库查出来的，查询期间结束的轮次不在里面，换掉会把它们刚记下的待整理弄丢。
     */
    private fun mergePending(memoryId: String, items: List<PendingMemoryConversation>): Boolean {
        val conversations = synchronized(lock) {
            (pending[memoryId].orEmpty() + items.associateBy { it.conversationId })
                .also { pending[memoryId] = it }
        }
        updateStatus(memoryId) { it.copy(pendingTurns = conversations.values.sumOf { it.turns }) }
        return conversations.hasAutomatic()
    }

    private fun Map<Uuid, PendingMemoryConversation>.hasAutomatic() = values.any { it.automatic }

    private fun updateStatus(memoryId: String, transform: (MemoryConsolidationStatus) -> MemoryConsolidationStatus) {
        status.update { it + (memoryId to transform(it[memoryId] ?: MemoryConsolidationStatus())) }
    }
}
