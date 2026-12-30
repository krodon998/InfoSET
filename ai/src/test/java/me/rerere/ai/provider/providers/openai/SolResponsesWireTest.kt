package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.*
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class SolResponsesWireTest {
    private val api = ResponseAPI(OkHttpClient())
    private val model = Model(modelId = "gpt-5.6-sol", abilities = listOf(ModelAbility.REASONING, ModelAbility.TOOL),
        tools = setOf(BuiltInTools.Search))
    private val params = TextGenerationParams(model = model, temperature = 0.5f, topP = 1f, maxTokens = 8192,
        reasoningLevel = ReasoningLevel.MAX, sessionId = "fixture")
    private val history = listOf(UIMessage.user("fixture"),
        UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Tool(toolCallId = "call_1", toolName = "lookup", input = "{}", output = listOf(UIMessagePart.Text("done")))
        )), UIMessage.user("continue"))

    private fun body(p: TextGenerationParams, official: Boolean = true, stream: Boolean = true) =
        api.buildRequestBody(ResponseProviderCapabilities(), history, p, stream, official)

    @Test fun officialSolKeepsToolsMaxAndOutputBudgetAcrossTiers() {
        val direct = ProviderSetting.OpenAI(baseUrl = "https://api.openai.com/v1", useResponseApi = true)
        for (id in listOf("gpt-5.6-sol", "gpt-5.6")) for (stream in listOf(true, false))
            for (tier in OfficialOpenAITier.entries) {
                val p = params.copy(model = model.copy(modelId = id, officialProcessingTier = tier))
                val request = body(p.forOfficialProcessing(direct), stream = stream)
                assertFalse("top_p" in request || "temperature" in request)
                assertEquals(JsonPrimitive(tier.wire), request["service_tier"])
                assertEquals(JsonPrimitive("max"), request["reasoning"]!!.jsonObject["effort"])
                assertEquals(JsonPrimitive(8192), request["max_output_tokens"])
                assertEquals(JsonPrimitive("fixture"), request["prompt_cache_key"])
                assertEquals(JsonPrimitive("web_search"), request["tools"]!!.jsonArray.single().jsonObject["type"])
                val input = request["input"]!!.jsonArray
                assertEquals(listOf("function_call", "function_call_output"),
                    input.mapNotNull { it.jsonObject["type"]?.jsonPrimitive?.content })
                assertEquals(JsonPrimitive("call_1"), input[1].jsonObject["call_id"])
                assertEquals(JsonPrimitive("call_1"), input[2].jsonObject["call_id"])
                assertEquals(1f, requireNotNull(p.topP), 0f)
            }
    }

    @Test fun onlyInheritedSettingsFollowEffectiveOfficialSolReasoning() {
        assertTrue("top_p" in body(params, official = false))
        assertTrue("temperature" in body(params.copy(model = model.copy(modelId = "other"))))
        assertTrue("top_p" in body(params.copy(reasoningLevel = ReasoningLevel.OFF)))
        assertFalse("top_p" in body(params.copy(reasoningLevel = ReasoningLevel.AUTO)))
        val override = CustomBody("reasoning", buildJsonObject { put("effort", "none") })
        assertTrue("top_p" in body(params.copy(customBody = listOf(override))))
        val custom = body(params.copy(customBody = listOf(CustomBody("top_p", JsonPrimitive(0.7)))))
        assertEquals(JsonPrimitive(0.7), custom["top_p"])
        assertFalse("temperature" in custom)
    }
}
