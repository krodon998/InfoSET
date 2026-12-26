package me.rerere.ai.provider.providers.openai

import me.rerere.ai.core.TokenUsage

/**
 * Guard for a future scheduler of *real*, user-authorized Responses requests.
 * No scheduler, old request replay, persistence, network action or model invocation here.
 * Identity and prefix digests must come from the actual outgoing JSON and current
 * credential/authorization versions, never from estimated token counts or a prompt label.
 */
object PromptCacheKeepAlivePolicy {
    const val TTL_MS = 30 * 60 * 1000L
    const val MIN_AGE_MS = 25 * 60 * 1000L
    const val OUTPUT_CAP = 16
    const val MIN_CACHED_TOKENS = 1024

    data class Identity(
        val officialEndpoint: String,
        val directApiKey: Boolean,
        val accountRouteDigest: String,
        val actualModel: String,
        val prefixDigest: String,
        val authorizationVersion: String,
    )

    data class ObservedHit(
        val identity: Identity,
        val readAtMs: Long,
        val ttl: String,
        /** Exact isolated 30m breakpoint, not a mixture of partial/12h coverage. */
        val observedFullPrefixTokens: Int,
        val usage: TokenUsage,
    )

    data class Plan(
        val explicitlyEnabled: Boolean = false,
        val expectedRealRequestAtMs: Long? = null,
        /** User-chosen expiry; consent never renews itself. */
        val consentExpiresAtMs: Long = 0,
        /** A real pending request ID, not a periodic keepalive or activity job. */
        val upcomingRequestId: String? = null,
        val budgetMicros: Long = 0,
        val maxAttempts: Int = 0,
        val reservedOrSpentMicros: Long = 0,
        val attemptsAlreadyReserved: Int = 0,
    )

    data class Rates(
        val inputPerMillion: Double,
        val cacheReadPerMillion: Double,
        val cacheWrite30mPerMillion: Double,
        /** Upper bound for all billed output, including any reasoning tokens. */
        val outputPerMillion: Double,
        /** Must be current, official direct API prices for this exact route and model. */
        val verified: Boolean,
    )

    data class Decision(
        val reason: String,
        val estimatedRefreshMicros: Long? = null,
        val reserveWorstCaseMicros: Long? = null,
        val estimatedSavingsMicros: Long? = null,
    ) {
        val allowed: Boolean get() = reason == "eligible"
    }

    fun evaluate(
        plan: Plan,
        hit: ObservedHit?,
        current: Identity?,
        rates: Rates?,
        nowMs: Long,
        // Number of tokens outside the exact breakpoint, including refresh instruction.
        // Use a conservative upper bound for the newly serialized minimal request.
        uncachedSuffixUpperBound: Int,
        normalRequestInFlight: Boolean,
        priorFailureOrMiss: Boolean,
        // GPT-5.6+ capability comes from the real provider route, not the model display name.
        supportsExplicit30m: Boolean,
        hasToolsOrExternalEffects: Boolean,
    ): Decision {
        fun reject(reason: String) = Decision(reason)
        if (!plan.explicitlyEnabled || plan.consentExpiresAtMs <= nowMs) return reject("not_authorized")
        if (normalRequestInFlight) return reject("prefer_normal_request")
        if (priorFailureOrMiss) return reject("previous_failure_or_miss")
        if (!supportsExplicit30m || hasToolsOrExternalEffects) return reject("unsupported_or_side_effects")
        if (plan.maxAttempts != 1 || plan.attemptsAlreadyReserved != 0) return reject("attempt_limit")
        if (plan.budgetMicros <= 0 || plan.reservedOrSpentMicros < 0 ||
            plan.reservedOrSpentMicros >= plan.budgetMicros) return reject("budget_limit")
        if (plan.upcomingRequestId.isNullOrBlank()) return reject("no_real_pending_request")
        val next = plan.expectedRealRequestAtMs ?: return reject("no_expected_use")
        if (next > plan.consentExpiresAtMs) return reject("outside_consent_window")
        if (hit == null || current == null) return reject("missing_observed_prefix")
        if (!current.directApiKey || current.officialEndpoint != "https://api.openai.com/v1/responses" ||
            current.accountRouteDigest.isBlank() || current.actualModel.isBlank() ||
            current.prefixDigest.isBlank() || current.authorizationVersion.isBlank() ||
            hit.identity != current) return reject("route_or_prefix_changed")
        if (hit.ttl != "30m") return reject("not_refreshable_30m")
        val age = nowMs - hit.readAtMs
        if (age !in MIN_AGE_MS until TTL_MS) return reject("outside_refresh_window")
        // A normal request within original coverage saves the refresh cost entirely.
        if (next <= hit.readAtMs + TTL_MS || next > nowMs + TTL_MS) return reject("no_incremental_coverage")
        val n = hit.observedFullPrefixTokens
        val usage = hit.usage
        if (n < MIN_CACHED_TOKENS || usage.cachedTokens != n || usage.cacheWriteTokens != 0 ||
            usage.promptTokens < n || usage.completionTokens < 0) return reject("no_full_metered_hit")
        if (uncachedSuffixUpperBound !in 0..128) return reject("unknown_or_excessive_suffix")
        if (rates == null || !rates.verified) return reject("unverified_pricing")
        val values = listOf(rates.inputPerMillion, rates.cacheReadPerMillion,
            rates.cacheWrite30mPerMillion, rates.outputPerMillion)
        if (values.any { !it.isFinite() || it <= 0.0 } ||
            rates.cacheReadPerMillion >= rates.inputPerMillion ||
            rates.cacheWrite30mPerMillion < rates.inputPerMillion) return reject("invalid_pricing")
        // Dollars/million tokens = micro-dollars/token. Reserve a miss (incl. new
        // 30m write), and cap all output including reasoning at OUTPUT_CAP.
        fun cost(readRate: Double): Long = kotlin.math.ceil(
            n * readRate + uncachedSuffixUpperBound * rates.inputPerMillion +
                OUTPUT_CAP * rates.outputPerMillion
        ).toLong()
        val expected = cost(rates.cacheReadPerMillion)
        val reserve = cost(rates.cacheWrite30mPerMillion)
        val savings = kotlin.math.floor(n * (rates.inputPerMillion - rates.cacheReadPerMillion)).toLong()
        if (expected >= savings) return reject("not_economic")
        if (reserve <= 0 || reserve > plan.budgetMicros - plan.reservedOrSpentMicros) return reject("budget_limit")
        return Decision("eligible", expected, reserve, savings)
    }

    /**
     * Validate billing after one real, independently authorized minimal refresh.
     * Failure, a cache miss, new writes or excess output stop the plan permanently;
     * never retry or infer a renewed TTL from a successful HTTP status.
     */
    fun confirmedRefresh(hit: ObservedHit, actualIdentity: Identity?, usage: TokenUsage?): Boolean =
        actualIdentity == hit.identity && usage != null &&
            usage.cachedTokens == hit.observedFullPrefixTokens &&
            usage.cacheWriteTokens == 0 &&
            usage.promptTokens in hit.observedFullPrefixTokens..(hit.observedFullPrefixTokens + 128) &&
            usage.completionTokens in 0..OUTPUT_CAP
}
