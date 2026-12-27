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
)

/**
 * Exactly one paid attempt per owner per rolling 24 hours. No reset by clock date/timezone or
 * editing the cap. An unknown dispatch retains the reserved worst-case amount. No prompt, key,
 * private text or credential digest is saved here.
 */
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
    suspend fun authorize(owner: Uuid, request: PendingOfficialCacheRequest, window: Uuid, budget: Long): Boolean =
        withContext(Dispatchers.IO) {
            synchronized(lock) {
                val previous = load(owner)
                val now = System.currentTimeMillis()
                if (previous?.reservation != null || previous?.attemptAt?.let { now - it < DAY_MS } == true ||
                    budget !in 1L..1_000_000L || request.dueAtMs <= now ||
                    request.dueAtMs > now + 55 * 60_000L) return@synchronized false
                write(owner, CacheKeepAliveConsent(request.taskId, window.toString(), request.provider.id.toString(),
                    request.identity.actualModel, request.dueAtMs, budget))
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
                expectedAt == request.dueAtMs

        override suspend fun currentPlan(request: PendingOfficialCacheRequest): PromptCacheKeepAlivePolicy.Plan? =
            withContext(Dispatchers.IO) {
                synchronized(lock) {
                    val consent = load(owner)?.takeIf { it.matches(request) } ?: return@synchronized null
                    PromptCacheKeepAlivePolicy.Plan(consent.enabled, consent.expectedAt, consent.expectedAt,
                        consent.taskId, consent.budgetMicros, 1, consent.reservedOrSpentMicros,
                        if (consent.attemptAt == null) 0 else 1)
                }
            }
        override suspend fun currentRates(request: PendingOfficialCacheRequest): PromptCacheKeepAlivePolicy.Rates? =
            verifiedCacheKeepAliveRates(request.identity.actualModel, System.currentTimeMillis())

        override suspend fun reserve(request: PendingOfficialCacheRequest, worstCaseMicros: Long): String? =
            withContext(Dispatchers.IO) {
                synchronized(lock) {
                    val now = System.currentTimeMillis()
                    val consent = load(owner)?.takeIf { it.matches(request) && it.enabled } ?: return@synchronized null
                    if (consent.expectedAt <= now || consent.attemptAt != null || consent.reservation != null ||
                        worstCaseMicros <= 0 || worstCaseMicros > consent.budgetMicros - consent.reservedOrSpentMicros)
                        return@synchronized null
                    val id = UUID.randomUUID().toString()
                    write(owner, consent.copy(attemptAt = now, reservation = id,
                        reservedOrSpentMicros = consent.reservedOrSpentMicros + worstCaseMicros, result = "reserved"))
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
                    val amount = if (!completion.sent) 0 else completion.estimatedMicros
                        ?: consent.reservedOrSpentMicros
                    write(owner, consent.copy(enabled = false, reservation = null,
                        reservedOrSpentMicros = amount, result = completion.reason))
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
