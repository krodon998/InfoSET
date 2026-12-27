package me.rerere.rikkahub.service

import java.io.File
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.channels.Channel
import me.rerere.ai.provider.providers.openai.PromptCacheKeepAlivePolicy
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.providers.openai.OfficialCacheKeepAliveScheduler
import me.rerere.ai.provider.providers.openai.PendingOfficialCacheRequest
import me.rerere.ai.provider.providers.openai.PromptCacheRefreshCompletion
import me.rerere.ai.provider.providers.openai.ResponseAPI
import me.rerere.rikkahub.data.ai.UsageRecorder

data class CacheKeepWarmDisplay(
    val label: String,
    val expectedAt: Long? = null,
    val budgetMicros: Long? = null,
    val active: Boolean = false,
    val actualCached: Int? = null,
    val actualWrites: Int? = null,
    val estimateMicros: Long? = null,
    val nextCheck: Long? = null,
    val pendingMicros: Long = 0L,
)

internal data class WarmPreview(val binding: String, val label: String)

internal fun nextWarmCheck(readAt: Long, forecast: Long, expiry: Long): Long? =
    (readAt + PromptCacheKeepAlivePolicy.MIN_AGE_MS).takeIf {
        forecast <= expiry && forecast > readAt + PromptCacheKeepAlivePolicy.TTL_MS &&
            forecast <= it + PromptCacheKeepAlivePolicy.TTL_MS
    }

internal class ChatCacheKeepAlive(
    root: File,
    private val scope: CoroutineScope,
    val api: ResponseAPI,
    private val usageRecorder: UsageRecorder,
) {
    private val store = CacheKeepAliveConsentStore(root)
    private data class Active(val task: String, val owner: Uuid, val job: Job, val changes: Channel<Unit>?)
    private val jobs = java.util.concurrent.ConcurrentHashMap<Uuid, Active>()
    private val _display = MutableStateFlow<Map<Uuid, CacheKeepWarmDisplay>>(emptyMap())
    val display = _display.asStateFlow()
    private fun set(window: Uuid, display: CacheKeepWarmDisplay) {
        _display.update { it + (window to display) }
    }

    suspend fun abandon(owner: Uuid, task: String) = store.stop(owner, task)

    fun normalTurn(window: Uuid) {
        val active = jobs[window] ?: return
        if (active.changes == null) stop(window) else active.changes.trySend(Unit)
    }

    suspend fun inspect(owner: Uuid, window: Uuid): CacheKeepAliveConsent? {
        if (jobs.containsKey(window)) return null
        val prior = store.snapshot(owner)?.takeIf { it.window == window.toString() } ?: return null
        val now = System.currentTimeMillis()
        val history = prior.rolling(now)
        if (jobs.containsKey(window)) return null
        val label = when {
            prior.reservation != null || history.any { it.unknown } -> "上次结果未知，保留预算，不重发"
            prior.enabled && prior.expectedAt <= now -> "已到期"
            prior.enabled -> "实时前缀待核实，已暂停"
            prior.result == "confirmed" -> "上次已核实命中"
            else -> "上次保活已停止"
        }
        set(window, CacheKeepWarmDisplay(label, prior.expectedAt, prior.budgetMicros,
            estimateMicros = history.filterNot { it.unknown }.sumOf { it.amount },
            pendingMicros = history.filter { it.unknown }.sumOf { it.amount }))
        return prior.takeIf { it.enabled }
    }

    suspend fun start(
        owner: Uuid,
        window: Uuid,
        expectedMinutes: Int,
        budgetMicros: Long,
        duration: Int?,
        proof: String?,
        resume: CacheKeepAliveConsent?,
        // Captures only this foreground session and real configuration. Null is fail-closed.
        live: suspend (String, Long) -> PendingOfficialCacheRequest?,
        normalRequestInFlight: suspend () -> Boolean,
        awaitNormalTurn: suspend () -> Unit,
    ): Boolean {
        val continuous = duration != null
        if (duration != null && (duration !in expectedMinutes..1440 || proof.isNullOrBlank())) return false
        if (expectedMinutes !in 1..55 || budgetMicros !in 1L..1_000_000L) {
            set(window, CacheKeepWarmDisplay("请输入有效预计分钟数（1–55）与 USD 上限（0–1 美元）"))
            return false
        }
        if (jobs[window] != null) {
            set(window, CacheKeepWarmDisplay("已有保活授权，先停止再修改", active = true))
            return false
        }
        val start = System.currentTimeMillis()
        val due = resume?.expectedAt ?: (start + (duration ?: expectedMinutes) * 60_000L)
        val task = resume?.taskId ?: Uuid.random().toString()
        val request = live(task, due)
        if (resume != null && (request == null || !resume.restorable(start, window.toString(), request.binding))) {
            store.stop(owner, task)
            return false
        }
        if (request == null || (continuous && request.binding != proof)) {
            set(window, CacheKeepWarmDisplay("暂无可证实的同一官方 30m 完整命中；不会发额外请求"))
            return false
        }
        if (verifiedCacheKeepAliveRates(request.identity.actualModel, System.currentTimeMillis()) == null) {
            set(window, CacheKeepWarmDisplay("当前模型价格未核实或已过期；暂停保活"))
            return false
        }
        if (resume == null && !store.authorize(owner, request, window, budgetMicros, continuous, expectedMinutes, due)) {
            set(window, CacheKeepWarmDisplay("已有计划、额度不足或上次扣费待核实"))
            return false
        }
        val changes = if (continuous) Channel<Unit>(Channel.CONFLATED) else null
        set(window, CacheKeepWarmDisplay("等待成本与前缀核验", due, budgetMicros, true))
        var metered: PromptCacheRefreshCompletion? = null
        val gate = store.gate(owner, window, usageRecorder) { completion -> metered = completion }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val scheduler = OfficialCacheKeepAliveScheduler(api)
                suspend fun runPlan(): String {
                    var forecast = minOf(due, (resume?.armedAt ?: start) + expectedMinutes * 60_000L)
                    var lastRead = request.observedAt ?: return "missing_observed_prefix"
                    var paidRead = 0L
                    while (System.currentTimeMillis() < due) {
                        val stamp = System.currentTimeMillis()
                        val current = live(task, forecast) ?: return "route_or_prefix_changed"
                        if (current.binding != request.binding) return "route_or_prefix_changed"
                        val read = current.observedAt ?: return "missing_observed_prefix"
                        if (read > lastRead && read != paidRead) {
                            // Only an actual normal receipt can renew the user's usage forecast.
                            forecast = minOf(due, read + expectedMinutes * 60_000L)
                        }
                        lastRead = read
                        val check = nextWarmCheck(read, forecast, due)
                        val history = store.snapshot(owner)?.rolling(stamp).orEmpty()
                        val next = check ?: forecast
                        set(window, CacheKeepWarmDisplay(
                            if (check == null) "现有缓存已覆盖预计使用，等待正常聊天" else "已授权 · 优先使用正常聊天续期",
                            due, budgetMicros, true, estimateMicros = history.sumOf { it.amount }, nextCheck = next))
                        if (changes != null) {
                            val changed = withTimeoutOrNull((next - stamp).coerceAtLeast(1L)) { changes.receive(); true } == true
                            if (changed) {
                                // Yield to queue installation, then wait for its real receipt, without sending a probe.
                                if (withTimeoutOrNull(due - System.currentTimeMillis()) {
                                        delay(350)
                                        awaitNormalTurn()
                                        true
                                    } != true) return "expired"
                                if (normalRequestInFlight()) return "prefer_normal_request"
                                val newer = live(task, due) ?: return "route_or_prefix_changed"
                                if (newer.binding != request.binding || (newer.observedAt ?: 0L) <= read)
                                    return "missing_observed_prefix"
                                continue
                            }
                            if (System.currentTimeMillis() >= due) return "expired"
                            if (check == null) {
                                // No paid loop while idle. Wait for a real new chat or the fixed deadline.
                                if (withTimeoutOrNull(due - System.currentTimeMillis()) { changes.receive(); true } != true)
                                    return "expired"
                                if (withTimeoutOrNull(due - System.currentTimeMillis()) {
                                        delay(350)
                                        awaitNormalTurn()
                                        true
                                    } != true) return "expired"
                                if (normalRequestInFlight()) return "prefer_normal_request"
                                continue
                            }
                        }
                        val reason = scheduler.runOnce(
                            pending = { live(task, forecast)?.takeIf { it.binding == request.binding } },
                            normalRequestInFlight = normalRequestInFlight, gate = gate)
                        if (!continuous || reason != "confirmed") return reason
                        paidRead = current.observedAt ?: return "missing_observed_prefix"
                        if (paidRead <= read) return "missing_observed_prefix"
                    }
                    return "expired"
                }
                val reason = runPlan()
                val result = metered
                val usage = result?.receipt?.usage
                val label = when (reason) {
                    "expired" -> "已到期，自动停止"
                    "confirmed" -> "已核实完整缓存读取，30m 续期"
                    "not_economic" -> "预计省费不抵额外成本；未发送"
                    "budget_limit" -> "预计保守费用超过预算；未发送"
                    "no_incremental_coverage", "outside_refresh_window" -> "预计继续时间无需额外保活，或不在可验证窗口；未发送"
                    "prefer_normal_request", "changed_before_dispatch", "route_or_prefix_changed" -> "已变化或有正常请求；未新增保活"
                    "miss_or_unknown_receipt", "failed_unknown" -> "未能确认续期，已停止；未知费用保留预留"
                    else -> "条件不满足；未持续保活"
                }
                set(window, CacheKeepWarmDisplay(label, due, budgetMicros, false,
                    usage?.cachedTokens?.takeIf { usage.cacheReadReported == true },
                    usage?.cacheWriteTokens?.takeIf { usage.cacheWriteReported == true },
                    store.snapshot(owner)?.rolling(System.currentTimeMillis())?.filterNot { it.unknown }?.sumOf { it.amount },
                    pendingMicros = store.snapshot(owner)?.rolling(System.currentTimeMillis()).orEmpty()
                        .filter { it.unknown }.sumOf { it.amount }))
            } catch (cancelled: CancellationException) {
                val current = metered
                val charges = withContext(NonCancellable) { store.snapshot(owner)?.rolling(System.currentTimeMillis()).orEmpty() }
                set(window, CacheKeepWarmDisplay(
                    if (cancelled.message == "foreground_lost") "已离开前台，保活停止，需重新确认"
                    else if (current?.sent == true) "保活已取消；如已发出，未知费用保留预算" else "保活已取消；未继续发请求",
                    due, budgetMicros, false, estimateMicros = charges.filterNot { it.unknown }.sumOf { it.amount },
                    pendingMicros = charges.filter { it.unknown }.sumOf { it.amount }))
                throw cancelled
            } catch (_: Exception) {
                set(window, CacheKeepWarmDisplay("保活未完成；已停止，不自动重试", due, budgetMicros, false))
            } finally {
                try { withContext(NonCancellable) { store.stop(owner, task) } } catch (_: Exception) { }
                jobs.computeIfPresent(window) { _, active -> if (active.task == task) null else active }
            }
        }
        val active = Active(task, owner, job, changes)
        if (jobs.putIfAbsent(window, active) != null) {
            job.cancel()
            store.stop(owner, task)
            return false
        }
        job.start()
        return true
    }

    fun stop(window: Uuid, background: Boolean = false) {
        jobs[window]?.let { active ->
            active.job.cancel(CancellationException(if (background) "foreground_lost" else "closed"))
            scope.launch { store.stop(active.owner, active.task) }
        }
    }

    fun stopAll() { jobs.keys.toList().forEach { stop(it, background = true) } }
}
