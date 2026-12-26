package me.rerere.rikkahub.service

import java.io.File
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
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
)

internal class ChatCacheKeepAlive(
    root: File,
    private val scope: CoroutineScope,
    val api: ResponseAPI,
    private val usageRecorder: UsageRecorder,
) {
    private val store = CacheKeepAliveConsentStore(root)
    private data class Active(val task: String, val owner: Uuid, val job: Job)
    private val jobs = java.util.concurrent.ConcurrentHashMap<Uuid, Active>()
    private val _display = MutableStateFlow<Map<Uuid, CacheKeepWarmDisplay>>(emptyMap())
    val display = _display.asStateFlow()
    private fun set(window: Uuid, display: CacheKeepWarmDisplay) {
        _display.update { it + (window to display) }
    }

    suspend fun start(
        owner: Uuid,
        window: Uuid,
        expectedMinutes: Int,
        budgetMicros: Long,
        // Captures only this foreground session and real configuration. Null is fail-closed.
        live: suspend (String, Long) -> PendingOfficialCacheRequest?,
        normalRequestInFlight: suspend () -> Boolean,
    ): Boolean {
        if (expectedMinutes !in 1..55 || budgetMicros !in 1L..1_000_000L) {
            set(window, CacheKeepWarmDisplay("请输入有效预计分钟数（1–55）与 USD 上限（0–1 美元）"))
            return false
        }
        if (jobs[window] != null) {
            set(window, CacheKeepWarmDisplay("已有保活授权，先停止再修改", active = true))
            return false
        }
        val due = System.currentTimeMillis() + expectedMinutes * 60_000L
        val task = Uuid.random().toString()
        val request = live(task, due)
        if (request == null) {
            set(window, CacheKeepWarmDisplay("暂无可证实的同一官方 30m 完整命中；不会发额外请求"))
            return false
        }
        if (verifiedCacheKeepAliveRates(request.identity.actualModel, System.currentTimeMillis()) == null) {
            set(window, CacheKeepWarmDisplay("当前模型价格未核实或已过期；暂停保活"))
            return false
        }
        if (!store.authorize(owner, request, window, budgetMicros)) {
            set(window, CacheKeepWarmDisplay("24小时内已保活一次，或上次扣费尚未确认；不会重复请求"))
            return false
        }
        set(window, CacheKeepWarmDisplay("已授权一次非生成式预热；等待成本与前缀核验", due, budgetMicros, true))
        var metered: PromptCacheRefreshCompletion? = null
        val gate = store.gate(owner, window, usageRecorder) { completion -> metered = completion }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val reason = OfficialCacheKeepAliveScheduler(api).runOnce(
                    pending = { live(task, due) },
                    normalRequestInFlight = normalRequestInFlight,
                    gate = gate,
                )
                val result = metered
                val usage = result?.receipt?.usage
                val label = when (reason) {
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
                    result?.estimatedMicros))
            } catch (cancelled: CancellationException) {
                val current = metered
                set(window, CacheKeepWarmDisplay(
                    if (current?.sent == true) "保活已取消；如已发出，未知费用保留预算" else "保活已取消；未继续发请求",
                    due, budgetMicros, false))
                throw cancelled
            } catch (_: Exception) {
                set(window, CacheKeepWarmDisplay("保活未完成；已停止，不自动重试", due, budgetMicros, false))
            } finally {
                try { withContext(NonCancellable) { store.stop(owner, task) } } catch (_: Exception) { }
                jobs.computeIfPresent(window) { _, active -> if (active.task == task) null else active }
            }
        }
        val active = Active(task, owner, job)
        if (jobs.putIfAbsent(window, active) != null) {
            job.cancel()
            store.stop(owner, task)
            return false
        }
        job.start()
        return true
    }

    fun stop(window: Uuid) {
        jobs[window]?.let { active ->
            active.job.cancel()
            scope.launch { store.stop(active.owner, active.task) }
        }
    }

    fun stopAll() { jobs.keys.toList().forEach(::stop) }
}
