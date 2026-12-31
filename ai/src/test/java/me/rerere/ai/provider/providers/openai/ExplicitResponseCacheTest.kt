package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.provider.ModelPricing
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.ui.estimatedCostMicros
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.OpenAIReasoningMetadata
import me.rerere.ai.ui.toMetadata
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.PromptCacheDirective
import me.rerere.ai.ui.ToolApprovalState
import kotlin.time.Instant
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

    @Test fun genericDirectivesInheritActualOfficialDefaultAndExplicitOverride() {
        val provider = ProviderSetting.OpenAI(baseUrl = "https://api.openai.com/v1", useResponseApi = true)
        val model = Model(modelId = "gpt-5.6-sol")
        val rows = listOf(
            msg(MessageRole.SYSTEM, "stable identity ".repeat(600), PromptCacheDirective.INHERIT_REQUEST_TTL),
            msg(MessageRole.USER, "stable raw history ".repeat(400), PromptCacheDirective.INHERIT_REQUEST_TTL),
            msg(MessageRole.USER, "unwritten current", PromptCacheDirective.NO_BREAKPOINT))
        fun body(model: Model) = api.buildRequestBody(ResponseProviderCapabilities(), rows,
            TextGenerationParams(model).forOfficialProcessing(provider), false, true)
        fun markers(b: JsonObject) = b.getValue("input").jsonArray.flatMap { row ->
            (row.jsonObject["content"] as? JsonArray).orEmpty().mapNotNull { it.jsonObject["prompt_cache_breakpoint"] }
        }.map { it.jsonObject.getValue("ttl").jsonPrimitive.content }
        val long = body(model)
        assertEquals("12h", long.getValue("prompt_cache_options").jsonObject.getValue("ttl").jsonPrimitive.content)
        assertEquals(listOf("12h", "12h"), markers(long))
        val short = body(model.withOfficialCacheTtl(OfficialOpenAICacheTtl.SHORT))
        assertEquals("30m", short.getValue("prompt_cache_options").jsonObject.getValue("ttl").jsonPrimitive.content)
        assertEquals(listOf("30m", "30m"), markers(short))
        assertFalse(long.getValue("input").jsonArray.last().toString().contains("prompt_cache_breakpoint"))
    }

    @Test fun rollingExplicitEndpointsKeepPriorLookupAndPassOnlyCompletedHistoricalReasoning() {
        val provider = ProviderSetting.OpenAI(baseUrl = "https://api.openai.com/v1", useResponseApi = true)
        val p = TextGenerationParams(model = Model(modelId = "gpt-5.6-sol")).forOfficialProcessing(provider)
        val inherited = PromptCacheDirective.INHERIT_REQUEST_TTL
        val identity = msg(MessageRole.SYSTEM, "fixed identity ".repeat(700), inherited)
        val user1 = msg(MessageRole.USER, "earlier question", inherited)
        val user2 = msg(MessageRole.USER, "later historical question", inherited)
        val answer = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Reasoning(reasoning = "", metadata = OpenAIReasoningMetadata(
                reasoningId = "rs_fixture", encryptedContent = "encrypted-synthetic").toMetadata()),
            UIMessagePart.Text("earlier answer", promptCacheDirective = inherited)))
        val current = msg(MessageRole.USER, "unwritten current", PromptCacheDirective.NO_BREAKPOINT)
        fun wire(rows: List<UIMessage>) = api.buildRequestBody(ResponseProviderCapabilities(), rows, p, false, true)
        fun endpoints(b: JsonObject) = b.getValue("input").jsonArray.flatMap { row ->
            (row.jsonObject["content"] as? JsonArray).orEmpty().mapNotNull {
                if ("prompt_cache_breakpoint" in it.jsonObject) it.jsonObject["text"]?.jsonPrimitive?.content else null
            }
        }
        val a = wire(listOf(identity, user1, answer, current))
        val b = wire(listOf(identity, user1, answer, user2, current))
        assertTrue(b.toString().contains("encrypted-synthetic"))
        assertTrue(endpoints(b).containsAll(endpoints(a)))
        assertTrue(endpoints(b).contains("later historical question"))
        assertFalse(endpoints(b).contains("unwritten current"))
        val live = answer.copy(parts = listOf((answer.parts.first() as UIMessagePart.Reasoning).copy(finishedAt = null), answer.parts.last()))
        assertFalse(endpoints(wire(listOf(identity, user1, live, user2, current))).contains("later historical question"))
        val noCache = answer.copy(parts = listOf(answer.parts.first(), UIMessagePart.Text("private boundary", promptCacheDirective = PromptCacheDirective.NO_BREAKPOINT)))
        assertFalse(endpoints(wire(listOf(identity, user1, noCache, user2, current))).contains("later historical question"))
        val longHistory = listOf(identity) + (1..10).map { msg(MessageRole.USER, "history $it", inherited) } + current
        val markers = endpoints(wire(longHistory))
        assertEquals(4, markers.size)
        assertTrue(markers.contains("history 9") && markers.contains("history 10"))
    }

    @Test fun completedHistoricalToolsOnlyPassThroughToLaterAuthorizedUserMarker() {
        val directive = PromptCacheDirective.TTL_12H
        val identity = msg(MessageRole.SYSTEM, "stable identity ".repeat(700), directive)
        val question = msg(MessageRole.USER, "original user", directive)
        val later = msg(MessageRole.USER, "following historical user", directive)
        val current = msg(MessageRole.USER, "current", PromptCacheDirective.NO_BREAKPOINT)
        val now = Instant.parse("2026-01-01T00:00:00Z")
        val actual = UIMessagePart.Tool("call_fixture", "read_fixture", "{}", listOf(UIMessagePart.Text("stable result")),
            ToolApprovalState.Approved, startedAt = now, finishedAt = now, promptCacheDirective = directive)
        fun wire(tool: UIMessagePart.Tool, synthetic: Boolean = false) = api.buildRequestBody(
            ResponseProviderCapabilities(), listOf(identity, question, UIMessage(role = MessageRole.ASSISTANT,
                parts = listOf(tool, UIMessagePart.Text("complete answer", promptCacheDirective = directive)),
                isSynthetic = synthetic), later, current), params, false, true).getValue("input").jsonArray
        fun hasLater(rows: JsonArray) = rows.any { "following historical user" in it.toString() &&
            "prompt_cache_breakpoint" in it.toString() }
        val allowed = wire(actual)
        assertTrue(hasLater(allowed))
        assertTrue(allowed.any { it.jsonObject["type"] == JsonPrimitive("function_call_output") &&
            it.jsonObject["output"] == JsonPrimitive("stable result") })
        assertFalse(allowed.filter { it.jsonObject["type"] in setOf(JsonPrimitive("function_call"), JsonPrimitive("function_call_output")) }
            .any { "prompt_cache_breakpoint" in it.toString() })
        for (bad in listOf(actual.copy(promptCacheDirective = null), actual.copy(promptCacheDirective = PromptCacheDirective.NO_BREAKPOINT),
            actual.copy(finishedAt = null), actual.copy(output = emptyList()), actual.copy(approvalState = ToolApprovalState.Pending),
            actual.copy(approvalState = ToolApprovalState.Denied()), actual.copy(approvalState = ToolApprovalState.Answered("manual")),
            actual.copy(toolName = "infoset_vault_search"),
            actual.copy(toolName = "infoset_tool_directory", input = """{"action":"execute","tool_name":"infoset_vault_search"}"""),
            actual.copy(output = listOf(UIMessagePart.Text("""{"status":"cancel_requested"}"""))),
            actual.copy(output = listOf(UIMessagePart.Text("""{"status":"error"}"""))),
            actual.copy(output = listOf(UIMessagePart.Text("not eligible", promptCacheDirective = PromptCacheDirective.NO_BREAKPOINT))))) {
            assertFalse(hasLater(wire(bad)))
        }
        assertFalse(hasLater(wire(actual, synthetic = true)))
        assertFalse(Json.encodeToString(UIMessagePart.serializer(), actual).contains("promptCacheDirective"))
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
    @Test fun actualCompletedToolGroupsHaveStableExplicitOutputShapeAndRollingMarkers() {
        val directive = PromptCacheDirective.TTL_12H
        val identity = msg(MessageRole.SYSTEM, "stable identity ".repeat(700), directive)
        val current = msg(MessageRole.USER, "current query fixture", directive)
        val now = Instant.parse("2026-01-01T00:00:00Z")
        fun tool(id: String, batch: String) = UIMessagePart.Tool(id,"fixture_read","{}",listOf(UIMessagePart.Text("output-$id")),
            ToolApprovalState.Auto,startedAt=now,finishedAt=now,dispatchBatchId=batch,
            promptCacheDirective=directive,promptCacheToolOutput=true)
        val a=tool("a","first"); val b=tool("b","first"); val c=tool("c","second")
        fun body(parts:List<UIMessagePart>, tail:UIMessage?=null)=api.buildRequestBody(ResponseProviderCapabilities(),
            listOf(identity)+listOfNotNull(tail)+listOf(current,UIMessage(role=MessageRole.ASSISTANT,parts=parts)),
            params,false,true).getValue("input").jsonArray
        fun output(rows:JsonArray,id:String)=rows.single { it.jsonObject["type"]==JsonPrimitive("function_call_output") &&
            it.jsonObject["call_id"]==JsonPrimitive(id) }.jsonObject.getValue("output")
        fun marker(output:JsonElement)=(output as? JsonArray)?.singleOrNull()?.jsonObject?.get("prompt_cache_breakpoint")
        val one=body(listOf(a,b))
        val two=body(listOf(a,b,c))
        assertNull(marker(output(one,"a")))
        assertNotNull(marker(output(one,"b")))
        assertNotNull(marker(output(two,"b")))
        assertNotNull(marker(output(two,"c")))
        assertEquals(output(one,"a"),output(two,"a"))
        assertEquals(output(one,"b"),output(two,"b"))
        assertEquals("output-c",output(two,"c").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content)
        val noCache=msg(MessageRole.USER,"live state",PromptCacheDirective.NO_BREAKPOINT)
        val blocked=body(listOf(a,b,c),noCache)
        assertTrue(listOf("a","b","c").all { marker(output(blocked,it))==null && output(blocked,it) is JsonPrimitive })
        val failed=c.copy(output=listOf(UIMessagePart.Text("""{"status":"cancel_requested"}""")))
        assertNull(marker(output(body(listOf(a,b,failed)),"c")))
        val private=c.copy(toolName="infoset_vault_search")
        assertNull(marker(output(body(listOf(a,b,private)),"c")))
        val dynamic=c.copy(output=listOf(UIMessagePart.Text("live-state",promptCacheDirective=PromptCacheDirective.NO_BREAKPOINT)))
        assertNull(marker(output(body(listOf(a,b,dynamic)),"c")))
        assertFalse(Json.encodeToString(UIMessagePart.serializer(),a).contains("promptCacheToolOutput"))
    }

}
