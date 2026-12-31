package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.*
import me.rerere.ai.provider.ProviderSetting
import org.junit.Assert.*
import org.junit.Test

class PromptCacheKeepAliveProjectionTest {
    private val p = PromptCacheKeepAliveProjection
    private val provider = ProviderSetting.OpenAI(apiKey = "test-key", useResponseApi = true)
    private val request = Json.parseToJsonElement("""
        {"model":"gpt-6.2-sol","stream":true,"store":false,"prompt_cache_key":"session",
         "prompt_cache_options":{"mode":"explicit","ttl":"30m"},
         "reasoning":{"effort":"low"},"max_output_tokens":400,
         "input":[
           {"role":"developer","content":[{"type":"input_text","text":"Stable text",
             "prompt_cache_breakpoint":{"mode":"explicit"}}]},
           {"role":"user","content":[{"type":"input_text","text":"Private new turn"}]}
         ]}
    """.trimIndent()).jsonObject
    private fun build(provider: ProviderSetting.OpenAI = this.provider, request: JsonObject = this.request) =
        p.fromFreshRequest(provider, "gpt-6.2-sol", request, "scope-v1")

    @Test fun minimalBodyUsesOnlyStableDeveloperPrefixAndNoPrivateTurn() {
        val result = requireNotNull(build())
        assertFalse(result.freshBody.toString().contains("Private new turn"))
        assertTrue(result.freshBody.toString().contains("Stable text"))
        assertFalse("max_output_tokens" in result.freshBody)
        assertEquals(true, result.freshBody["prompt_cache_options"]!!.jsonObject["prewarm"]!!.jsonPrimitive.boolean)
        assertEquals(1, result.freshBody["input"]!!.jsonArray.size)
        assertFalse(result.freshBody.toString().contains("Reply OK"))
        assertEquals("false", result.freshBody["store"]!!.jsonPrimitive.content)
        val changedTail = JsonObject(request + ("input" to JsonArray(request["input"]!!.jsonArray.dropLast(1))))
        assertEquals(result.identity, build(request = changedTail)?.identity)
    }
    @Test fun deniesToolsCustomRouteNoBreakpointAndKeyRoulette() {
        assertNull(build(provider = provider.copy(baseUrl = "https://example.com/v1")))
        assertNull(build(provider = provider.copy(apiKey = "key-a key-b")))
        assertNull(build(request = JsonObject(request + ("tools" to JsonArray(emptyList())))))
        assertNull(build(request = JsonObject(request + ("prompt_cache_options" to JsonObject(mapOf(
            "mode" to JsonPrimitive("explicit"), "ttl" to JsonPrimitive("12h")
        ))))))
        assertNull(build(request = JsonObject(request - "prompt_cache_options")))
    }
}
