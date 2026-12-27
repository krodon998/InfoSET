package me.rerere.rikkahub.service

import java.io.File
import java.io.FileNotFoundException
import java.time.Instant
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.rerere.ai.provider.providers.openai.CacheRefreshGate
import me.rerere.ai.provider.providers.openai.PendingOfficialCacheRequest
import me.rerere.ai.provider.providers.openai.PromptCacheKeepAlivePolicy
import me.rerere.ai.provider.providers.openai.PromptCacheRefreshCompletion
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class CacheKeepAliveConsent(
    val taskId: String,
    val window: String,
    val providerId: String,
    val model: String,
    val expectedAt: Long,
    val budgetMicros: Long,
    val enabled: Boolean = true,
    val attemptAt: Long? = null,
    val reservation: String? = null,
    val reservedOrSpentMicros: Long = 0,
    val result: String = "waiting",
    val binding: String = "",
    val continuous: Boolean = false,
    val intervalMinutes: Int = 45,
    val ledger: List<WarmCharge> = emptyList(),
    val attempts: Int = 0,
    val armedAt: Long = 0L,
)

@Serializable
internal data class WarmCharge(val at: Long, val amount: Long, val unknown: Boolean = false)

internal fun CacheKeepAliveConsent.rolling(now: Long): List<WarmCharge> =
    (ledger.ifEmpty { attemptAt?.let { listOf(WarmCharge(it, reservedOrSpentMicros, reservation != null)) }.orEmpty() })
        .filter { now - it.at < CacheKeepAliveConsentStore.DAY_MS }

internal fun CacheKeepAliveConsent.canReserve(now: Long, worst: Long): Boolean {
    val history = rolling(now)
    return enabled && now >= armedAt && now < expectedAt && reservation == null &&
        attempts < (if (continuous) 48 else 1) && history.size < (if (continuous) 48 else 1) &&
        history.none { it.unknown || now - it.at < 25 * 60_000L } &&
        worst in 1L..(budgetMicros - history.sumOf { it.amount })
}

internal fun CacheKeepAliveConsent.restorable(now: Long, windowId: String, proof: String): Boolean =
    enabled && continuous && binding.isNotEmpty() && binding == proof && window == windowId &&
        reservation == null && attempts == 0 && attemptAt == null && now in armedAt until expectedAt

// AtomicFile under a single process lock. Prior v1 single-attempt receipts remain chargeable.
internal class CacheKeepAliveConsentStore(root: File) {
    private val store = EncryptedSnapshotStore(File(root, "cache-keepalive-consent-v1"), CacheKeepAliveConsent.serializer())
    companion object { private val lock = Any(); const val DAY_MS = 86_400_000L }
    private fun key(owner: Uuid) = UUID.fromString(owner.toString())
    private fun load(owner: Uuid): CacheKeepAliveConsent? =
        try { store.read(key(owner)) } catch (_: FileNotFoundException) { null }
    private fun write(owner: Uuid, value: CacheKeepAliveConsent) {
        store.write(key(owner), value)
        check(load(owner) == value) { "缓存保活授权未能安全保存" }
    }
    suspend fun snapshot(owner: Uuid): CacheKeepAliveConsent? =
        withContext(Dispatchers.IO) { synchronized(lock) { load(owner) } }

    suspend fun authorize(owner: Uuid, request: PendingOfficialCacheRequest, window: Uuid, budget: Long,
                          continuous: Boolean, minutes: Int, expires: Long): Boolean =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val previous = load(owner)
                val now = System.currentTimeMillis()
                val history = previous?.rolling(now).orEmpty()
                if (previous?.reservation != null || history.any { it.unknown } ||
                    (!continuous && history.isNotEmpty()) || history.sumOf { it.amount } >= budget ||
                    previous?.let { it.enabled && it.expectedAt > now } == true ||
                    budget !in 1L..1_000_000L || request.dueAtMs <= now || request.dueAtMs > expires ||
                    expires > now + (if (continuous) DAY_MS else 55 * 60_000L)) return@synchronized false
                write(owner, CacheKeepAliveConsent(request.taskId, window.toString(), request.provider.id.toString(),
                    request.identity.actualModel, expires, budget, binding = request.binding, armedAt = now,
                    continuous = continuous, intervalMinutes = minutes, ledger = history,
                    reservedOrSpentMicros = history.sumOf { it.amount }))
                true
            }
        }

    suspend fun stop(owner: Uuid, taskId: String): Unit = withContext(Dispatchers.IO) {
        synchronized(lock) {
            val current = load(owner) ?: return@synchronized
            if (current.taskId == taskId && current.enabled)
                write(owner, current.copy(enabled = false, result = if (current.reservation == null) "stopped" else "stopping"))
        }
    }

    fun gate(owner: Uuid, window: Uuid, usageRecorder: UsageRecorder,
             onCompletion: (PromptCacheRefreshCompletion) -> Unit): CacheRefreshGate = object : CacheRefreshGate {
        private fun CacheKeepAliveConsent.matches(request: PendingOfficialCacheRequest): Boolean =
            taskId == request.taskId && this.window == window.toString() &&
                providerId == request.provider.id.toString() && model == request.identity.actualModel &&
                request.binding == binding && request.dueAtMs <= expectedAt && (continuous || expectedAt == request.dueAtMs)

        override suspend fun currentPlan(request: PendingOfficialCacheRequest): PromptCacheKeepAlivePolicy.Plan? =
            withContext(Dispatchers.IO) {
                synchronized(lock) {
                    val consent = load(owner)?.takeIf { it.matches(request) } ?: return@synchronized null
                    val history = consent.rolling(System.currentTimeMillis())
                    PromptCacheKeepAlivePolicy.Plan(consent.enabled && consent.reservation == null,
                        request.dueAtMs, consent.expectedAt, consent.taskId, consent.budgetMicros, 1,
                        history.sumOf { it.amount }, 0)
                }
            }
        override suspend fun currentRates(request: PendingOfficialCacheRequest): PromptCacheKeepAlivePolicy.Rates? =
            verifiedCacheKeepAliveRates(request.identity.actualModel, System.currentTimeMillis())

        override suspend fun reserve(request: PendingOfficialCacheRequest, worstCaseMicros: Long): String? =
            withContext(Dispatchers.IO) {
                synchronized(lock) {
                    val now = System.currentTimeMillis()
                    val consent = load(owner)?.takeIf { it.matches(request) && it.enabled } ?: return@synchronized null
                    if (!consent.canReserve(now, worstCaseMicros)) return@synchronized null
                    val id = UUID.randomUUID().toString()
                    val ledger = consent.rolling(now) + WarmCharge(now, worstCaseMicros, unknown = true)
                    write(owner, consent.copy(attemptAt = now, reservation = id, attempts = consent.attempts + 1,
                        ledger = ledger, reservedOrSpentMicros = ledger.sumOf { it.amount }, result = "reserved"))
                    id
                }
            }

        override suspend fun stillAuthorized(request: PendingOfficialCacheRequest, reservation: String): Boolean =
            withContext(Dispatchers.IO) {
                synchronized(lock) {
                    val consent = load(owner) ?: return@synchronized false
                    consent.matches(request) && consent.enabled && consent.reservation == reservation &&
                        consent.expectedAt > System.currentTimeMillis()
                }
            }

        override suspend fun finish(request: PendingOfficialCacheRequest, reservation: String,
                                    completion: PromptCacheRefreshCompletion) {
            withContext(Dispatchers.IO) {
                synchronized(lock) {
                    val consent = load(owner) ?: return@synchronized
                    if (consent.reservation != reservation || !consent.matches(request)) return@synchronized
                    val known = completion.reason == "confirmed" && completion.estimatedMicros != null
                    val last = consent.ledger.last()
                    val amount = when {
                        !completion.sent -> 0L
                        known -> requireNotNull(completion.estimatedMicros)
                        else -> maxOf(last.amount, completion.estimatedMicros ?: 0)
                    }
                    val ledger = consent.ledger.dropLast(1) + last.copy(amount = amount, unknown = completion.sent && !known)
                    write(owner, consent.copy(enabled = consent.enabled && consent.continuous && known,
                        reservation = null, ledger = ledger, reservedOrSpentMicros = ledger.sumOf { it.amount },
                        result = completion.reason))
                }
            }
            val receipt = completion.receipt
            receipt?.usage?.let { actual ->
                usageRecorder.recordObservedUsage(UsageTag(UsageSource.CACHE_KEEPALIVE, owner, window),
                    request.provider, request.params, actual, receipt.durationMs,
                    receipt.actualModel, "response.model")
            }
            onCompletion(completion)
        }
    }
}

/** Official GPT-5.6 Sol direct standard Responses pricing verified 2026-12-27.
 * https://developers.openai.com/api/docs/models/gpt-5.6-sol
 * Do not silently refresh or guess prices. The UI exposes expiry; an updated verified snapshot
 * is required beyond this date. The actual guarded prewarm prefix is at most 272K input tokens. */
internal const val CACHE_PRICING_EXPIRY_LABEL = "2027-01-03"
internal fun verifiedCacheKeepAliveRates(model: String, now: Long): PromptCacheKeepAlivePolicy.Rates? {
    if (model != "gpt-5.6-sol" ||
        now >= Instant.parse("2027-01-03T00:00:00Z").toEpochMilli()) return null
    return PromptCacheKeepAlivePolicy.Rates(5.0, 0.50, 6.25, 30.0, verified = true)
}
