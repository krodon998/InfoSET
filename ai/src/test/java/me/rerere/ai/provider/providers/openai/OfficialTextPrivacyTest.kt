package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.officialApiPricing
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.toMetadata
import me.rerere.ai.util.KeyRoulette
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class OfficialTextPrivacyTest {

    @Test fun scopesBindCredentialAndProjectWithoutTransmittingIdentity() {
        val route="https://api.openai.com/v1/responses"
        val none=okhttp3.Headers.Builder().build()
        val first=responsesOpaqueScope(route,"provider","synthetic-key-one",none).value
        assertNotNull(first)
        assertEquals(first,responsesOpaqueScope(route,"provider","synthetic-key-one",none).value)
        assertNotEquals(first,responsesOpaqueScope(route,"provider","synthetic-key-two",none).value)
        assertNotEquals(first,responsesOpaqueScope("chatgpt:$route","provider","synthetic-key-one",none).value)
        assertNotEquals(first,responsesOpaqueScope(route,"provider","synthetic-key-one",okhttp3.Headers.Builder().add("OpenAI-Project","new-project").build()).value)
        assertNull(responsesOpaqueScope(route,"provider","synthetic-key-one",okhttp3.Headers.Builder().add("Authorization","override").build()).value)
        assertNull(responsesOpaqueScope(route,"provider",null,none).value)
        assertFalse(first!!.contains("synthetic"))
    }
    @Test fun opaqueReasoningAndServerCallsAreFilteredOnlyFromWire() {
        val api=ResponseAPI(OkHttpClient(),KeyRoulette.default())
        val local=me.rerere.ai.ui.UIMessage(role=me.rerere.ai.core.MessageRole.ASSISTANT,parts=listOf(
            me.rerere.ai.ui.UIMessagePart.Text("visible-assistant"),
            me.rerere.ai.ui.UIMessagePart.Reasoning(reasoning="",metadata=me.rerere.ai.ui.OpenAIReasoningMetadata(
                reasoningId="rs_local",encryptedContent="local-opaque",responseOriginScope="scope-a").toMetadata()),
            me.rerere.ai.ui.UIMessagePart.Reasoning(reasoning="",metadata=me.rerere.ai.ui.OpenAIReasoningMetadata(
                reasoningId="rs_foreign",encryptedContent="foreign-opaque",responseOriginScope="scope-b").toMetadata()),
            me.rerere.ai.ui.UIMessagePart.Reasoning(reasoning="",metadata=me.rerere.ai.ui.OpenAIReasoningMetadata(
                reasoningId="rs_legacy",encryptedContent="legacy-opaque").toMetadata()),
            me.rerere.ai.ui.UIMessagePart.ServerTool(toolCallId="ws_local",toolName="web_search",status=me.rerere.ai.ui.ServerToolStatus.COMPLETED,metadata=
                me.rerere.ai.ui.ServerToolMetadata(me.rerere.ai.ui.ServerToolProtocol.OPENAI_RESPONSES,
                    call=obj("""{"type":"web_search_call","id":"ws_local"}"""),responseOriginScope="scope-a").toMetadata()),
            me.rerere.ai.ui.UIMessagePart.ServerTool(toolCallId="ws_foreign",toolName="web_search",status=me.rerere.ai.ui.ServerToolStatus.COMPLETED,metadata=
                me.rerere.ai.ui.ServerToolMetadata(me.rerere.ai.ui.ServerToolProtocol.OPENAI_RESPONSES,
                    call=obj("""{"type":"web_search_call","id":"ws_foreign"}"""),responseOriginScope="scope-b").toMetadata()),
            me.rerere.ai.ui.UIMessagePart.Tool(toolCallId="local-function",toolName="note",input="{}",output=listOf(me.rerere.ai.ui.UIMessagePart.Text("local result")))
        ))
        val messages=listOf(UIMessage.user("first"),local,UIMessage.user("next"))
        val wire=api.buildMessages(messages,ResponseProviderCapabilities(enforceOpaqueReplayScope=true,opaqueReplayScope="scope-a")).toString()
        assertTrue(wire.contains("visible-assistant"));assertTrue(wire.contains("local-opaque"));assertTrue(wire.contains("ws_local"))
        listOf("foreign-opaque","legacy-opaque","ws_foreign","scope-a","scope-b","response_origin_scope").forEach{assertFalse(wire.contains(it))}
        val unknown=api.buildMessages(messages,ResponseProviderCapabilities(enforceOpaqueReplayScope=true)).toString()
        assertTrue(unknown.contains("visible-assistant"));assertFalse(unknown.contains("opaque"));assertFalse(unknown.contains("ws_local"))
        assertTrue(unknown.contains("function_call"));assertTrue(unknown.contains("local-function"));assertTrue(unknown.contains("local result"))
        assertTrue(local.toString().contains("legacy-opaque"));assertTrue(local.toString().contains("foreign-opaque"))
    }

    private val officialResponses = "https://api.openai.com/v1/responses".toHttpUrl()
    private val officialChat = "https://api.openai.com/v1/chat/completions".toHttpUrl()
    private fun obj(json: String) = Json.parseToJsonElement(json).jsonObject

    @Test fun onlyExactDirectEndpoints() {
        assertTrue(officialResponses.isDirectOfficialOpenAITextEndpoint())
        assertTrue(officialChat.isDirectOfficialOpenAITextEndpoint())
        listOf("https://api.openai.com.example.org/v1/responses", "https://gateway.invalid/v1/responses",
            "http://api.openai.com/v1/responses", "https://api.openai.com:445/v1/responses",
            "https://username@api.openai.com/v1/responses", "https://api.openai.com/v1/responses?fixture=1",
            "https://api.openai.com/v1/responses#fixture", "https://api.openai.com/v1/embeddings",
            "https://api.openai.com/v1/responses/fixture").forEach {
            assertFalse(it, it.toHttpUrl().isDirectOfficialOpenAITextEndpoint())
        }
    }

    @Test fun finalBodyKeepsHistoryAndCacheAndDefaultsFalse() {
        val old = obj("""{"model":"fixture","stream":true,"store":false,"input":[{"role":"user","content":"fixture"}],"include":["reasoning.encrypted_content"],"prompt_cache_key":"fixture","reasoning":{"effort":"high"}}""")
        assertEquals(old.toString(), old.withOfficialTextPrivacy(officialResponses).toString())
        val cc = obj("""{"model":"fixture","messages":[{"role":"user","content":"fixture"}]}""")
        val sanitized = cc.withOfficialTextPrivacy(officialChat)
        assertEquals(JsonPrimitive(false), sanitized["store"])
        assertEquals(cc, JsonObject(sanitized - "store"))
        assertEquals(JsonPrimitive(false), obj("""{"store":false,"conversation":null,"previous_response_id":null}""")
            .withOfficialTextPrivacy(officialResponses)["store"])
    }

    @Test fun conflictIsExplicitAndNonOfficialBodiesUnchanged() {
        val conflicting = listOf("""{"store":true}""", """{"store":"false"}""", """{"store":null}""")
        for (json in conflicting) {
            for (dest in listOf(officialChat, officialResponses)) {
                val e = runCatching { obj(json).withOfficialTextPrivacy(dest) }.exceptionOrNull()
                assertTrue(e is IllegalArgumentException && e.message!!.contains("store"))
            }
        }
        listOf("""{"conversation":{"id":"fixture"}}""", """{"previous_response_id":"fixture"}""", """{"background":true}""").forEach {
            assertTrue(runCatching { obj(it).withOfficialTextPrivacy(officialResponses) }.exceptionOrNull()
                is IllegalArgumentException)
        }
        for (json in conflicting + """{"conversation":"fixture","store":true}""") {
            val body = obj(json)
            assertSame(body, body.withOfficialTextPrivacy("https://gateway.invalid/v1/responses".toHttpUrl()))
        }
    }

    @Test fun chatCompletionActualBuilderEnforcesAfterCustomMerge() {
        val api = ChatCompletionsAPI(OkHttpClient(), KeyRoulette.default())
        val model = Model(modelId="fixture")
        val setting = ProviderSetting.OpenAI(baseUrl="https://api.openai.com/v1")
        for (stream in listOf(false,true)) {
            val params = TextGenerationParams(model=model)
            val messages = listOf(UIMessage.user("fixture text"))
            assertEquals(JsonPrimitive(false), api.buildChatCompletionRequest(messages,params,setting,stream)["store"])
            assertTrue(runCatching { api.buildChatCompletionRequest(messages,
                params.copy(customBody=listOf(CustomBody("store",JsonPrimitive(true)))),setting,stream) }
                .exceptionOrNull() is IllegalArgumentException)
            val other = setting.copy(baseUrl="https://gateway.invalid/v1")
            assertFalse("store" in api.buildChatCompletionRequest(messages,params,other,stream))
            assertEquals(JsonPrimitive(true), api.buildChatCompletionRequest(messages,
                params.copy(customBody=listOf(CustomBody("store",JsonPrimitive(true)))),other,stream)["store"])
        }
    }

    @Test fun verifiedFlexAndLifetimeDefaultsPreserveExplicitChoices() {
        val direct = ProviderSetting.OpenAI(useResponseApi=true, baseUrl="https://api.openai.com/v1")
        val model = Model(modelId="gpt-5.6-luna")
        fun opts(p: TextGenerationParams) = p.customBody.lastOrNull{it.key=="prompt_cache_options"}?.value?.jsonObject
        val fresh = TextGenerationParams(model).forOfficialProcessing(direct)
        assertTrue(fresh.isFlexRequest())
        assertEquals("12h", opts(fresh)?.get("ttl")?.jsonPrimitive?.contentOrNull)
        val chosen = TextGenerationParams(model.withOfficialCacheTtl(OfficialOpenAICacheTtl.SHORT)
            .withOfficialTier(OfficialOpenAITier.STANDARD)).forOfficialProcessing(direct)
        assertFalse(chosen.isFlexRequest())
        assertEquals("30m",opts(chosen)?.get("ttl")?.jsonPrimitive?.contentOrNull)
        val old = TextGenerationParams(model,customBody=listOf(
            CustomBody("service_tier",JsonPrimitive("auto")),
            CustomBody("prompt_cache_options",obj("""{"mode":"implicit","ttl":"30m"}"""))))
            .forOfficialProcessing(direct)
        assertFalse(old.isFlexRequest());assertEquals("30m",opts(old)?.get("ttl")?.jsonPrimitive?.contentOrNull)
        val unsupported = TextGenerationParams(Model(modelId="gpt-6.3-astra")).forOfficialProcessing(direct)
        assertFalse(unsupported.isFlexRequest())
        assertEquals("12h",opts(unsupported)?.get("ttl")?.jsonPrimitive?.contentOrNull)
        val unknown = TextGenerationParams(Model(modelId="gpt-9-imaginary")).forOfficialProcessing(direct)
        assertFalse(unknown.isFlexRequest());assertNull(opts(unknown))
        val compatible=TextGenerationParams(model).forOfficialProcessing(direct.copy(baseUrl="https://gateway.invalid/v1"))
        assertTrue(compatible.customBody.isEmpty())
        val chat=TextGenerationParams(model).forOfficialProcessing(direct.copy(useResponseApi=false))
        assertTrue(chat.isFlexRequest());assertNull(opts(chat))
        val modelCustom=model.copy(customBodies=listOf(CustomBody("prompt_cache_options",obj("""{"ttl":"30m","mode":"implicit"}"""))))
        val updated=modelCustom.withOfficialCacheTtl(OfficialOpenAICacheTtl.LONG)
        assertEquals("12h",updated.customBodies.single().value.jsonObject["ttl"]?.jsonPrimitive?.contentOrNull)
        assertEquals("implicit",updated.customBodies.single().value.jsonObject["mode"]?.jsonPrimitive?.contentOrNull)
        assertEquals(OfficialOpenAICacheTtl.LONG, updated.officialCacheTtl())
    }

    @Test fun verifiedCurrentOfficialRatesExactModelsOnly() {
        val price=Model(modelId="gpt-5.6-luna").officialApiPricing()
        assertEquals(0.2,price.inputPerMillion);assertEquals(0.02,price.cachedInputPerMillion)
        assertEquals(0.25,price.cacheWritePerMillion);assertEquals(1.2,price.outputPerMillion)
        assertEquals(272000,price.longContextThreshold)
        assertEquals(5.0,Model(modelId="gpt-5.6-sol").officialApiPricing(1_796_112_000_000L).inputPerMillion)
        assertNull(Model(modelId="gateway/gpt-5.6-luna").officialApiPricing().inputPerMillion)
    }

}
