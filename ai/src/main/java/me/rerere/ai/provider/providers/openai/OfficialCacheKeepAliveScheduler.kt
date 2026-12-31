package me.rerere.ai.provider.providers.openai

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams

/**
 * Only hashes and provider-reported usage are retained. A process restart loses observation
 * evidence and therefore cannot cause an automatic refresh. No source text is persisted here.
 */
internal object PromptCacheReadObservations {
    private data class Entry(
        val hit: PromptCacheKeepAlivePolicy.ObservedHit,
        val session: String,
        val providerId: String,
        val model: me.rerere.ai.provider.Model,
        val reasoningLevel: me.rerere.ai.core.ReasoningLevel,
        val projection: PromptCacheKeepAliveProjection.Projection,
    )
    // Stable developer prefix only, in volatile memory and bounded; never the user/history suffix.
    private val latest = linkedMapOf<PromptCacheKeepAlivePolicy.Identity, Entry>()

    @Synchronized
    fun observe(
        provider: ProviderSetting.OpenAI,
        params: TextGenerationParams,
        body: JsonObject,
        model: String?,
        modelEvidence: String?,
        usage: TokenUsage?,
        finish: String?,
        readAtMs: Long,
    ) {
        val session = params.sessionId?.takeIf(String::isNotBlank) ?: return
        // The latest real request is the only valid evidence; an ineligible or missing
        // receipt invalidates earlier observations in this same conversation.
        latest.entries.removeAll { it.value.session == session }
        val auth = params.promptCacheAuthorizationVersion?.takeIf(String::isNotBlank) ?: return
        if (params.customHeaders.isNotEmpty() || model.isNullOrBlank() ||
            modelEvidence != "response.model" || !supportsExplicitResponseCache(model)) return
        val projection = PromptCacheKeepAliveProjection.fromFreshRequest(provider, model, body, auth) ?: return
        val identity = projection.identity
        latest.remove(identity)
        // Single explicit eligible read boundary, complete observed hit, no write (the official
        // response includes both TTL write buckets, even when zero). Missing usage is not zero.
        if (usage?.serviceTier !in listOf(null, "default", "standard")) return
        if (finish !in setOf("completed", "stop") || usage == null ||
            usage.cachedTokens !in PromptCacheKeepAlivePolicy.MIN_CACHED_TOKENS..272_000 ||
            usage.cacheReadReported != true || usage.cacheWriteReported != true ||
            usage.cacheWriteTokens != 0 || usage.promptTokens < usage.cachedTokens) return
        latest[identity] = Entry(PromptCacheKeepAlivePolicy.ObservedHit(
            identity, readAtMs, "30m", usage.cachedTokens, usage,
        ), session, provider.id.toString(), params.model, params.reasoningLevel, projection)
        while (latest.size > 64) latest.remove(latest.keys.first())
    }

    @Synchronized
    fun get(identity: PromptCacheKeepAlivePolicy.Identity): PromptCacheKeepAlivePolicy.ObservedHit? = latest[identity]?.hit

    @Synchronized
    fun continuation(provider: ProviderSetting.OpenAI, model: me.rerere.ai.provider.Model, session: String,
        authorizationVersion: String, taskId: String, dueAtMs: Long, now: Long): PendingOfficialCacheRequest? {
        val key = provider.apiKey.trim()
        if (!provider.enabled || !provider.useResponseApi || provider.baseUrl.trimEnd('/') != "https://api.openai.com/v1" ||
            provider.responsesPath != "/responses" || provider.customHeaders.isNotEmpty() ||
            key.isBlank() || key.any { it.isWhitespace() || it == ',' }) return null
        val route = java.security.MessageDigest.getInstance("SHA-256")
            .digest((provider.id.toString() + "\n" + key).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val entry = latest.values.lastOrNull {
            it.providerId == provider.id.toString() && it.model == model && it.session == session &&
                it.hit.identity.accountRouteDigest == route && it.hit.identity.authorizationVersion == authorizationVersion &&
                now - it.hit.readAtMs in 0 until PromptCacheKeepAlivePolicy.TTL_MS
        } ?: return null
        return PendingOfficialCacheRequest(taskId, dueAtMs, provider,
            TextGenerationParams(model = model, sessionId = session, reasoningLevel = entry.reasoningLevel,
                promptCacheAuthorizationVersion = authorizationVersion),
            entry.projection)
    }

    @Synchronized
    fun advance(request: PendingOfficialCacheRequest, old: PromptCacheKeepAlivePolicy.ObservedHit,
                usage: TokenUsage, sentAt: Long) {
        val entry = latest[request.identity] ?: return
        if (entry.session == request.params.sessionId && entry.hit == old && sentAt > old.readAtMs) {
            latest[request.identity] = entry.copy(hit = old.copy(readAtMs = sentAt, usage = usage))
        }
    }

    @Synchronized
    fun clearWindow(session: String) { latest.entries.removeAll { it.value.session == session } }

}

/** Created from the live provider serializer, not a model name, prompt label or cached old transcript.
 * The owner of a genuine pending request must supply this fresh snapshot at every check. */
class PendingOfficialCacheRequest internal constructor(
    val taskId: String,
    val dueAtMs: Long,
    val provider: ProviderSetting.OpenAI,
    val params: TextGenerationParams,
    internal val projection: PromptCacheKeepAliveProjection.Projection,
) {
    val identity: PromptCacheKeepAlivePolicy.Identity get() = projection.identity
    val observedAt: Long? get() = PromptCacheReadObservations.get(identity)?.readAtMs
    val binding: String get() = java.security.MessageDigest.getInstance("SHA-256")
        .digest(listOf(provider.id.toString(), params.sessionId.orEmpty(), identity.officialEndpoint,
            identity.accountRouteDigest, identity.actualModel, identity.prefixDigest,
            identity.authorizationVersion).joinToString("\u0000").toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }

}

data class PromptCacheRefreshReceipt(
    val actualModel: String?,
    val usage: TokenUsage?,
    val durationMs: Long,
    val completed: Boolean,
)

data class PromptCacheRefreshCompletion(
    val reason: String,
    val receipt: PromptCacheRefreshReceipt? = null,
    val estimatedMicros: Long? = null,
    val sent: Boolean = false,
)

/**
 * Durable application-owned budget/consent boundary. The caller must identify the real pending
 * task, not an inferred chat time. reserve() is atomic and never grants two leases.
 */
interface CacheRefreshGate {
    suspend fun currentPlan(request: PendingOfficialCacheRequest): PromptCacheKeepAlivePolicy.Plan?
    suspend fun currentRates(request: PendingOfficialCacheRequest): PromptCacheKeepAlivePolicy.Rates?
    suspend fun reserve(request: PendingOfficialCacheRequest, worstCaseMicros: Long): String?
    suspend fun stillAuthorized(request: PendingOfficialCacheRequest, reservation: String): Boolean
    suspend fun finish(request: PendingOfficialCacheRequest, reservation: String, completion: PromptCacheRefreshCompletion)
}

/**
 * Real one-shot scheduler; never polls in a loop and cannot run without a genuine next request.
 * There is deliberately no recurring Android alarm, synthetic model task, or automatic retry.
 * If the process expires, the durable reservation stops re-dispatch and the observation is gone.
 */
class OfficialCacheKeepAliveScheduler(
    private val api: ResponseAPI,
    private val now: () -> Long = System::currentTimeMillis,
    private val wait: suspend (Long) -> Unit = { delay(it) },
    private val dispatch: suspend (PendingOfficialCacheRequest) -> PromptCacheRefreshReceipt = { api.dispatchReservedCacheRefresh(it) },
) {
    suspend fun runOnce(
        // The actual queue owns this callback. It returns null when the task is cancelled, due,
        // moved to another route, or cannot safely be rebuilt without side effects.
        pending: suspend () -> PendingOfficialCacheRequest?,
        normalRequestInFlight: suspend () -> Boolean,
        gate: CacheRefreshGate,
    ): String {
        val first = pending() ?: return "no_real_pending_request"
        val originalHit = PromptCacheReadObservations.get(first.identity) ?: return "missing_observed_prefix"
        val initialPlan = gate.currentPlan(first) ?: return "not_authorized"
        if (!initialPlan.explicitlyEnabled || initialPlan.upcomingRequestId != first.taskId ||
            initialPlan.expectedRealRequestAtMs != first.dueAtMs || initialPlan.consentExpiresAtMs <= now() ||
            first.dueAtMs <= originalHit.readAtMs + PromptCacheKeepAlivePolicy.TTL_MS ||
            first.dueAtMs > originalHit.readAtMs + PromptCacheKeepAlivePolicy.TTL_MS + PromptCacheKeepAlivePolicy.MIN_AGE_MS)
            return "no_incremental_coverage"
        val due = originalHit.readAtMs + PromptCacheKeepAlivePolicy.MIN_AGE_MS
        val delayMs = (due - now()).coerceAtLeast(0)
        if (delayMs > 0) wait(delayMs)
        val current = pending() ?: return "no_real_pending_request"
        if (current.taskId != first.taskId || current.dueAtMs != first.dueAtMs || current.identity != first.identity)
            return "route_or_prefix_changed"
        val plan = gate.currentPlan(current) ?: return "not_authorized"
        if (plan.upcomingRequestId != current.taskId || plan.expectedRealRequestAtMs != current.dueAtMs)
            return "no_real_pending_request"
        val hit = PromptCacheReadObservations.get(current.identity) ?: return "missing_observed_prefix"
        val rates = gate.currentRates(current) ?: return "unverified_pricing"
        val decision = PromptCacheKeepAlivePolicy.evaluate(
            plan, hit, current.identity, rates, now(), 0,
            normalRequestInFlight(), false, true, false,
        )
        if (!decision.allowed) return decision.reason
        val reservation = gate.reserve(current, requireNotNull(decision.reserveWorstCaseMicros)) ?: return "budget_limit"
        var sent = false
        var completion = PromptCacheRefreshCompletion("reserved_not_sent")
        try {
            val live = pending()
            if (live == null || live.identity != current.identity || live.taskId != current.taskId ||
                live.dueAtMs != current.dueAtMs || !gate.stillAuthorized(live, reservation) ||
                normalRequestInFlight() || PromptCacheReadObservations.get(current.identity) != hit ||
                now() !in (hit.readAtMs + PromptCacheKeepAlivePolicy.MIN_AGE_MS) until
                    (hit.readAtMs + PromptCacheKeepAlivePolicy.TTL_MS)) return "changed_before_dispatch"
            if (gate.currentRates(live) != rates) return "unverified_pricing"
            val sentAt = now()
            sent = true
            val receipt = dispatch(live)
            val usage = receipt.usage
            val exact = usage?.serviceTier in listOf(null, "default", "standard") && receipt.completed && receipt.actualModel == live.identity.actualModel &&
                usage?.cacheReadReported == true && usage.cacheWriteReported == true &&
                usage.completionTokens == 0 && usage.reasoningTokens == 0 &&
                PromptCacheKeepAlivePolicy.confirmedRefresh(hit, live.identity, usage)
            if (exact) PromptCacheReadObservations.advance(live, hit, requireNotNull(usage), sentAt)
            completion = PromptCacheRefreshCompletion(
                reason = if (exact) "confirmed" else "miss_or_unknown_receipt",
                receipt = receipt,
                estimatedMicros = usage?.let { meteredUpperEstimate(it, rates) },
                sent = true,
            )
            return completion.reason
        } catch (cancelled: CancellationException) {
            completion = PromptCacheRefreshCompletion(if (sent) "cancelled_unknown" else "cancelled_before_dispatch", sent = sent)
            throw cancelled
        } catch (_: Exception) {
            completion = PromptCacheRefreshCompletion("failed_unknown", sent = sent)
            return completion.reason
        } finally {
            withContext(NonCancellable) { gate.finish(current, reservation, completion) }
        }
    }

    private fun meteredUpperEstimate(usage: TokenUsage, rates: PromptCacheKeepAlivePolicy.Rates): Long? {
        if (usage.cacheReadReported != true || usage.cacheWriteReported != true ||
            usage.promptTokens < usage.cachedTokens + usage.cacheWriteTokens ||
            usage.promptTokens <= 0 || usage.completionTokens < 0) return null
        val ordinary = usage.promptTokens - usage.cachedTokens - usage.cacheWriteTokens
        val split = usage.cacheWriteTtlUsage?.takeIf { it.total == usage.cacheWriteTokens }
        val write = if (split == null) usage.cacheWriteTokens * maxOf(rates.cacheWrite30mPerMillion, rates.inputPerMillion * 2.5)
            else split.ttl30mTokens * rates.cacheWrite30mPerMillion + split.ttl12hTokens * rates.inputPerMillion * 2.5
        return kotlin.math.ceil(ordinary * rates.inputPerMillion + usage.cachedTokens * rates.cacheReadPerMillion +
            write + usage.completionTokens * rates.outputPerMillion).toLong()
    }
}
