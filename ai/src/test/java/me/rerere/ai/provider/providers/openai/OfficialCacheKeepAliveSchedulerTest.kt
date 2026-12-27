package me.rerere.ai.provider.providers.openai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class OfficialCacheKeepAliveSchedulerTest {
    private val api = ResponseAPI(OkHttpClient())
    private val provider = ProviderSetting.OpenAI(apiKey = "test-key", useResponseApi = true)
    private val model = Model(modelId = "gpt-5.6-sol", displayName = "fixture")
    private val session = java.util.UUID.randomUUID().toString()
    private val auth = "configured-static-revision"
    private val params = TextGenerationParams(model = model, sessionId = session, promptCacheAuthorizationVersion = auth)
    private val now = 3_000_000L
    private val hitAt = now - 25 * 60_000L
    private val due = now + 20 * 60_000L
    private val body = Json.parseToJsonElement("""
        {"model":"gpt-5.6-sol","store":false,"stream":true,"prompt_cache_key":"$session",
         "prompt_cache_options":{"mode":"explicit","ttl":"30m"},
         "input":[{"role":"developer","content":[{"type":"input_text","text":"Stable configured identity",
                    "prompt_cache_breakpoint":{"mode":"explicit","ttl":"30m"}}]},
                  {"role":"user","content":[{"type":"input_text","text":"Not part of prewarm"}]}]}
    """.trimIndent()).jsonObject
    private val usage = TokenUsage(promptTokens = 2100, cachedTokens = 2048,
        cacheReadReported = true, cacheWriteReported = true, cacheWriteTokens = 0)

    private fun observe(value: TokenUsage = usage) =
        PromptCacheReadObservations.observe(provider, params, body, "gpt-5.6-sol", "response.model", value, "completed", hitAt)

    private fun request() = api.prepareObservedCacheContinuation(provider, model, session, auth, "user-plan", due, now)

    private class Gate(private val due: Long, private val budget: Long = 100_000) : CacheRefreshGate {
        var reservations = 0
        var finished: PromptCacheRefreshCompletion? = null
        override suspend fun currentPlan(request: PendingOfficialCacheRequest) =
            PromptCacheKeepAlivePolicy.Plan(true, due, due, "user-plan", budget, 1)
        override suspend fun currentRates(request: PendingOfficialCacheRequest) =
            PromptCacheKeepAlivePolicy.Rates(5.0, 0.50, 6.25, 30.0, true)
        override suspend fun reserve(request: PendingOfficialCacheRequest, worstCaseMicros: Long): String {
            reservations++
            return "fixture-reservation"
        }
        override suspend fun stillAuthorized(request: PendingOfficialCacheRequest, reservation: String) = true
        override suspend fun finish(request: PendingOfficialCacheRequest, reservation: String, completion: PromptCacheRefreshCompletion) {
            finished = completion
        }
    }

    @Test fun oneShotUsesOnlyOfficialPrewarmAndRetainsActualReceipt() = runBlocking {
        observe()
        val planned = requireNotNull(request())
        val gate = Gate(due)
        var calls = 0
        val scheduler = OfficialCacheKeepAliveScheduler(api, { now }, { }) { live ->
            calls++
            assertEquals(planned.identity, live.identity)
            val wire = live.projection.freshBody
            assertEquals(true, wire["prompt_cache_options"]!!.jsonObject["prewarm"]!!.jsonPrimitive.boolean)
            assertEquals(1, wire["input"]!!.jsonArray.size)
            assertFalse(wire.toString().contains("Not part of prewarm"))
            assertFalse("max_output_tokens" in wire)
            assertFalse("tools" in wire)
            PromptCacheRefreshReceipt("gpt-5.6-sol", usage.copy(promptTokens = 2048), 10, true)
        }
        assertEquals("confirmed", scheduler.runOnce({ planned }, { false }, gate))
        assertEquals(1, calls)
        assertEquals(1, gate.reservations)
        assertEquals(2048, gate.finished?.receipt?.usage?.cachedTokens)
    }

    @Test fun oneAuthorizedTaskRequiresNewRealUseBeforeAnotherPaidCycle() = runBlocking {
        observe()
        var clock = now
        var calls = 0
        val scheduler = OfficialCacheKeepAliveScheduler(api, { clock }, { error("already due") }) {
            calls++
            PromptCacheRefreshReceipt("gpt-5.6-sol", usage.copy(promptTokens = 2048), 10, true)
        }
        val first = requireNotNull(request())
        assertEquals("confirmed", scheduler.runOnce({ first }, { false }, Gate(due)))
        assertEquals(now, first.observedAt)
        assertEquals("no_incremental_coverage", scheduler.runOnce({ first }, { false }, Gate(due)))
        clock += 10 * 60000L
        PromptCacheReadObservations.observe(provider, params, body, "gpt-5.6-sol", "response.model",
            usage, "completed", clock)
        assertEquals("no_incremental_coverage", scheduler.runOnce({ first }, { false }, Gate(due)))
        clock += 25 * 60000L
        val next = clock + 20 * 60000L
        val second = requireNotNull(api.prepareObservedCacheContinuation(provider, model, session, auth, first.taskId, next, clock))
        assertEquals(first.binding, second.binding)
        assertEquals("confirmed", scheduler.runOnce({ second }, { false }, Gate(next)))
        assertEquals(2, calls)
    }

    @Test fun incompleteReceiptRouteChangeAndNormalGenerationPreventAnyPrewarm() = runBlocking {
        observe(usage.copy(cacheWriteReported = false))
        assertNull(request())
        observe()
        val planned = requireNotNull(request())
        assertNull(api.prepareObservedCacheContinuation(provider, model, session, "revoked", "user-plan", due, now))
        val gate = Gate(due)
        val scheduler = OfficialCacheKeepAliveScheduler(api, { now }, { }) {
            error("No paid dispatch permitted in this case")
        }
        assertEquals("prefer_normal_request", scheduler.runOnce({ planned }, { true }, gate))
        assertEquals(0, gate.reservations)
        val tooSmall = Gate(due, budget = 1)
        assertEquals("budget_limit", scheduler.runOnce({ planned }, { false }, tooSmall))
        assertEquals(0, tooSmall.reservations)
    }
}
