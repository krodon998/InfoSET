package me.rerere.ai.provider.providers.openai

import me.rerere.ai.core.TokenUsage
import org.junit.Assert.*
import org.junit.Test

class PromptCacheKeepAlivePolicyTest {
    private val p = PromptCacheKeepAlivePolicy
    private val minute = 60_000L
    private val now = 26 * minute
    private val id = PromptCacheKeepAlivePolicy.Identity(
        "https://api.openai.com/v1/responses", true, "account+route", "gpt-6.2-sol", "prefix", "grant-v3"
    )
    private val usage = TokenUsage(promptTokens = 12000, cachedTokens = 11000, completionTokens = 20)
    private val hit = PromptCacheKeepAlivePolicy.ObservedHit(id, 0, "30m", 11000, usage)
    private val plan = PromptCacheKeepAlivePolicy.Plan(true, 40 * minute, 50 * minute, "pending-real-turn", 60_000, 1)
    private val prices = PromptCacheKeepAlivePolicy.Rates(4.0, .2, 5.0, 20.0, true)

    private fun decide(
        plan: PromptCacheKeepAlivePolicy.Plan = this.plan,
        hit: PromptCacheKeepAlivePolicy.ObservedHit? = this.hit,
        current: PromptCacheKeepAlivePolicy.Identity? = id,
        prices: PromptCacheKeepAlivePolicy.Rates? = this.prices,
        now: Long = this.now,
        normal: Boolean = false,
        fail: Boolean = false,
        supported: Boolean = true,
        tools: Boolean = false,
        suffix: Int = 32,
    ) = p.evaluate(plan, hit, current, prices, now, suffix, normal, fail, supported, tools)

    @Test fun userPlanAllowsOnlyOneMeteredUsefulRead() {
        val decision = decide()
        assertTrue(decision.allowed)
        assertEquals(2648L, decision.estimatedRefreshMicros)
        assertEquals(55448L, decision.reserveWorstCaseMicros)
        assertEquals(41800L, decision.estimatedSavingsMicros)
        assertFalse(decide(plan = plan.copy(attemptsAlreadyReserved = 1)).allowed)
        assertFalse(decide(plan = plan.copy(maxAttempts = 2)).allowed)
    }
    @Test fun failClosedForAuthRoutePrefixAndPricing() {
        assertFalse(decide(plan = plan.copy(explicitlyEnabled = false)).allowed)
        assertFalse(decide(current = id.copy(directApiKey = false)).allowed)
        assertFalse(decide(current = id.copy(officialEndpoint = "https://proxy.example/v1/responses")).allowed)
        assertFalse(decide(current = id.copy(accountRouteDigest = "other")).allowed)
        assertFalse(decide(current = id.copy(actualModel = "other")).allowed)
        assertFalse(decide(current = id.copy(prefixDigest = "different")).allowed)
        assertFalse(decide(current = id.copy(authorizationVersion = "revoked")).allowed)
        assertFalse(decide(prices = prices.copy(verified = false)).allowed)
        assertFalse(decide(prices = null).allowed)
        assertFalse(decide(supported = false).allowed)
        assertFalse(decide(tools = true).allowed)
    }
    @Test fun noSpeculationOrRedundantRefresh() {
        assertFalse(decide(plan = plan.copy(upcomingRequestId = null)).allowed)
        assertFalse(decide(plan = plan.copy(expectedRealRequestAtMs = null)).allowed)
        assertFalse(decide(plan = plan.copy(expectedRealRequestAtMs = 29 * minute)).allowed)
        assertFalse(decide(plan = plan.copy(consentExpiresAtMs = 25 * minute)).allowed)
        assertFalse(decide(plan = plan.copy(expectedRealRequestAtMs = 57 * minute, consentExpiresAtMs = 60 * minute)).allowed)
        assertFalse(decide(now = 24 * minute).allowed)
        assertFalse(decide(now = 30 * minute).allowed)
        assertFalse(decide(normal = true).allowed)
        assertFalse(decide(fail = true).allowed)
        assertFalse(decide(hit = hit.copy(ttl = "12h")).allowed)
        assertFalse(decide(hit = hit.copy(usage = usage.copy(cachedTokens = 0))).allowed)
        assertFalse(decide(hit = hit.copy(usage = usage.copy(cacheWriteTokens = 1))).allowed)
    }
    @Test fun includeOutputCostAndReserveMissBeforeDispatch() {
        assertFalse(decide(prices = prices.copy(outputPerMillion = 10_000.0)).allowed)
        assertFalse(decide(plan = plan.copy(budgetMicros = 5000)).allowed)
        assertFalse(decide(suffix = 129).allowed)
        val refresh = TokenUsage(promptTokens = 11032, cachedTokens = 11000, completionTokens = 16)
        assertTrue(p.confirmedRefresh(hit, id, refresh))
        assertFalse(p.confirmedRefresh(hit, id, refresh.copy(cachedTokens = 0)))
        assertFalse(p.confirmedRefresh(hit, id, refresh.copy(cacheWriteTokens = 1)))
        assertFalse(p.confirmedRefresh(hit, id, refresh.copy(completionTokens = 17)))
        assertFalse(p.confirmedRefresh(hit, id.copy(prefixDigest = "changed"), refresh))
        assertFalse(p.confirmedRefresh(hit, id, null))
    }
}
