package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.ModelPricing
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.ui.estimatedCostMicros
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.PromptCacheDirective
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class ExplicitResponseCacheTest {
    private val api = ResponseAPI(OkHttpClient())
    private fun msg(role: MessageRole, text: String, policy: PromptCacheDirective,
                    developer: Boolean = false) = UIMessage(role = role,
        parts = listOf(UIMessagePart.Text(text, promptCacheDirective = policy)),
        isSynthetic = developer, developerInstruction = developer)
    private val params = TextGenerationParams(model = Model(modelId = "gpt-6.2-sol", displayName = "fixture"))
    private fun wire(suffix: String, endpoint: Boolean = true, model: String = "gpt-6.2-sol"): JsonObject = api.buildRequestBody(
        ResponseProviderCapabilities(), listOf(
            msg(MessageRole.SYSTEM, "a stable identity ".repeat(400), PromptCacheDirective.TTL_12H),
            msg(MessageRole.USER, "historical session ".repeat(400), PromptCacheDirective.TTL_30M),
            msg(MessageRole.ASSISTANT, "prior answer", PromptCacheDirective.TTL_30M),
            msg(MessageRole.USER, suffix, PromptCacheDirective.NO_BREAKPOINT),
            msg(MessageRole.USER, "can't write past dynamic ".repeat(400), PromptCacheDirective.TTL_12H),
        ), params.copy(model = params.model.copy(modelId = model)), false, endpoint)

    @Test fun realRequestHasLongPrefixShortHistoryAndUnwrittenDynamicSuffix() {
        val a = wire("one")
        val b = wire("two")
        assertEquals("explicit", a.getValue("prompt_cache_options").jsonObject.getValue("mode").jsonPrimitive.content)
        val input = a.getValue("input").jsonArray
        assertEquals(listOf("developer", "user", "assistant", "user", "user"),
            input.map { it.jsonObject.getValue("role").jsonPrimitive.content })
        assertEquals(input.take(3), b.getValue("input").jsonArray.take(3))
        val markers = input.flatMap { row ->
            (row.jsonObject["content"] as? JsonArray).orEmpty().mapNotNull { it.jsonObject["prompt_cache_breakpoint"] }
        }
        assertEquals(listOf("12h", "30m"), markers.map { it.jsonObject.getValue("ttl").jsonPrimitive.content })
        assertFalse("instructions" in a)
        assertFalse(input[3].toString().contains("prompt_cache_breakpoint"))
        assertFalse(input[4].toString().contains("prompt_cache_breakpoint"))
    }

    @Test fun unknownAndOAuthCompatibleEndpointsKeepOriginalWireFormat() {
        for (body in listOf(wire("new", endpoint = false), wire("new", model = "gpt-5.5"))) {
            assertFalse("prompt_cache_options" in body)
            assertFalse(body.toString().contains("prompt_cache_breakpoint"))
            assertTrue("instructions" in body)
        }
    }

    @Test fun tooShortPrefixCreatesNoExplicitWriteAndDoesNotExtendIntoDynamicData() {
        val body = api.buildRequestBody(ResponseProviderCapabilities(), listOf(
            msg(MessageRole.USER, "short rule", PromptCacheDirective.TTL_12H, developer = true),
            msg(MessageRole.USER, "changing data ".repeat(800), PromptCacheDirective.NO_BREAKPOINT),
        ), params, true, true)
        assertEquals("explicit", body.getValue("prompt_cache_options").jsonObject.getValue("mode").jsonPrimitive.content)
        assertFalse(body.toString().contains("prompt_cache_breakpoint"))
    }

    @Test fun ordinaryOfficial62AndLaterUseLeadingDeveloperWithoutOptingIntoExplicitCache() {
        val identity = "identity ".repeat(900)
        val messages = listOf(UIMessage.system(identity),
            UIMessage.user("ordinary user evidence").copy(isSynthetic = true),
            UIMessage.assistant("answer"), UIMessage.user("second question"))
        val direct = api.buildRequestBody(ResponseProviderCapabilities(), messages, params, false, true)
        assertFalse("instructions" in direct)
        assertFalse("prompt_cache_options" in direct)
        val input = direct.getValue("input").jsonArray
        assertEquals(listOf("developer", "user", "assistant", "user"),
            input.map { it.jsonObject.getValue("role").jsonPrimitive.content })
        assertEquals(identity, input.first().jsonObject.getValue("content").jsonPrimitive.content)
        val followup = api.buildRequestBody(ResponseProviderCapabilities(),
            messages + UIMessage.assistant("second answer") + UIMessage.user("third question"), params, true, true)
        assertEquals(input, followup.getValue("input").jsonArray.take(input.size).let(::JsonArray))
        for (model in listOf("gpt-6.1-sol", "gpt-5.6-luna", "custom-model")) {
            val earlier = params.copy(model = params.model.copy(modelId = model))
            assertEquals(api.buildRequestBody(ResponseProviderCapabilities(), messages, earlier, false),
                api.buildRequestBody(ResponseProviderCapabilities(), messages, earlier, false, true))
        }
        val compatible = api.buildRequestBody(ResponseProviderCapabilities(), messages, params, false, false)
        assertEquals(identity, compatible.getValue("instructions").jsonPrimitive.content)
        val custom = params.copy(customBody = listOf(CustomBody("instructions", JsonPrimitive("custom override"))))
        val customWire = api.buildRequestBody(ResponseProviderCapabilities(), messages, custom, false, true)
        assertEquals("custom override", customWire.getValue("instructions").jsonPrimitive.content)
        assertEquals("user", customWire.getValue("input").jsonArray.first().jsonObject.getValue("role").jsonPrimitive.content)
        val modelConfigured = params.copy(customBody = listOf(CustomBody("prompt_cache_options",
            buildJsonObject { put("ttl", "12h") })))
        val unsupported = api.buildRequestBody(ResponseProviderCapabilities(), messages, modelConfigured, false, false)
        assertFalse("prompt_cache_options" in unsupported)
    }

    @Test fun receiptNeverInventsCacheWrites() {
        assertEquals(7_000, responseCacheWrittenTokens(buildJsonObject {
            put("input_tokens_details", buildJsonObject {
                put("cache_write_tokens_details", buildJsonObject {
                    put("ttl_30m_tokens", 3_000)
                    put("ttl_12h_tokens", 4_000)
                })
            })
        }))
        assertEquals(0, responseCacheWrittenTokens(buildJsonObject { put("input_tokens", 8_000) }))
        val split = responseCacheWriteBreakdown(buildJsonObject {
            put("input_tokens_details", buildJsonObject {
                put("cache_write_tokens", 7_000)
                put("cache_write_tokens_details", buildJsonObject { put("ttl_30m_tokens", 3_000); put("ttl_12h_tokens", 4_000) })
            })
        })
        assertEquals(3_000, split?.ttl30mTokens)
        assertEquals(4_000, split?.ttl12hTokens)
        val price = ModelPricing(inputPerMillion = 1.0, cachedInputPerMillion = 0.1, outputPerMillion = 1.0)
        val usage = TokenUsage(promptTokens = 12_000, cachedTokens = 4_000, cacheWriteTokens = 7_000,
            cacheWriteTtlUsage = split)
        assertEquals(15_150L, requireNotNull(usage.estimatedCostMicros(price, officialExplicitCache = true)))
        assertEquals(18_900L, requireNotNull(usage.copy(cacheWriteTtlUsage = null).estimatedCostMicros(price, officialExplicitCache = true)))
    }
}
