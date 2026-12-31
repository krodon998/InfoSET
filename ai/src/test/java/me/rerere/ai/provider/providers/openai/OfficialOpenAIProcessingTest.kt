package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import org.junit.Assert.*
import org.junit.Test
import okhttp3.OkHttpClient
import me.rerere.ai.util.KeyRoulette

class OfficialOpenAIProcessingTest {
    @Test fun modelTierPersistsAndOverridesGeneralCustomBody() {
        val model = Model(modelId = "gpt-5.6-sol", customBodies = listOf(CustomBody("temperature", JsonPrimitive(0.3))))
            .withOfficialTier(OfficialOpenAITier.FLEX)
        val provider = ProviderSetting.OpenAI(baseUrl = "https://api.openai.com/v1")
        val p = TextGenerationParams(model = model, customBody = listOf(CustomBody("service_tier", JsonPrimitive("default"))))
            .forOfficialProcessing(provider)
        assertEquals(OfficialOpenAITier.FLEX, model.officialTier())
        assertTrue(p.isFlexRequest())
        assertEquals("flex", (p.customBody.single { it.key == "service_tier" }.value as JsonPrimitive).content)
        assertEquals("temperature", model.withOfficialTier(null).customBodies.single().key)
        val responses = ResponseAPI(OkHttpClient()).buildRequestBody(
            resolveResponseProviderCapabilities("api.openai.com"), emptyList(), p, false)
        val completions = ChatCompletionsAPI(OkHttpClient(), KeyRoulette.default())
            .buildChatCompletionRequest(emptyList(), p, provider)
        assertEquals(JsonPrimitive("flex"), responses["service_tier"])
        assertEquals(JsonPrimitive("flex"), completions["service_tier"])
    }

    @Test fun unknownAndBackgroundNotPretended() {
        val official = ProviderSetting.OpenAI(baseUrl = "https://api.openai.com/v1")
        val relay = ProviderSetting.OpenAI(baseUrl = "https://api.openai.com.example.net/v1")
        val model = Model(modelId = "gpt-6.2-sol").withOfficialTier(OfficialOpenAITier.FLEX)
        val params = TextGenerationParams(model)
        assertFalse(relay.isOfficialOpenAI())
        assertThrows(DiscountedProcessingException::class.java) { params.forOfficialProcessing(relay) }
        val compatible = params.copy(model = model.withOfficialTier(null), customBody = listOf(CustomBody("service_tier", JsonPrimitive("fast"))))
        assertSame(compatible, compatible.forOfficialProcessing(relay))
        assertFalse(model.supportsOfficialFlex())
        assertTrue(model.supportsOfficialDiscountedBackground())
        assertFalse(Model(modelId = "gpt-5.6-sol").supportsOfficialDiscountedBackground())
        assertThrows(DiscountedProcessingException::class.java) { params.forOfficialProcessing(official) }
        assertThrows(DiscountedProcessingException::class.java) {
            params.copy(model = model.withOfficialTier(null), customBody = listOf(CustomBody("background", JsonPrimitive(true))))
                .forOfficialProcessing(official)
        }
    }

    @Test fun exactWireEndpointAndModelOverride() {
        val model = Model(modelId = "gpt-5.6-sol").withOfficialTier(OfficialOpenAITier.FLEX)
        val p = TextGenerationParams(model)
        val official = ProviderSetting.OpenAI(baseUrl = "https://api.openai.com/v1", useResponseApi = true)
        assertTrue(official.isOfficialOpenAI())
        assertFalse(official.copy(responsesPath = "/other").isOfficialOpenAI())
        assertFalse(official.copy(baseUrl = "https://api.openai.com/v1?x=1").isOfficialOpenAI())
        assertThrows(DiscountedProcessingException::class.java) { p.forOfficialProcessing(official.copy(responsesPath = "/other")) }
        assertThrows(DiscountedProcessingException::class.java) {
            p.copy(customBody = listOf(CustomBody("model", JsonPrimitive("gpt-6.2-sol")))).forOfficialProcessing(official)
        }
        assertTrue(p.copy(customBody = listOf(CustomBody("model", JsonPrimitive(model.modelId)))).forOfficialProcessing(official).isFlexRequest())
        assertTrue(model.customBodies.none { it.key == "service_tier" })
        assertThrows(DiscountedProcessingException::class.java) { model.requireOfficialProcessingProvider(null) }
    }

    @Test fun respectsServerDelayAndStops() {
        fun wait(code: String = "flex_unavailable", stop: String? = null, ms: String? = null,
                 seconds: String? = null, elapsed: Long = 0, attempt: Int = 1): Long? =
            flexRepeatDelayMillis(429, code, stop, ms, seconds, 0, elapsed, attempt, 1500)
        assertEquals(300_000L, wait(seconds = "300"))
        assertEquals(4500L, wait(ms = "4500", seconds = "1"))
        assertEquals(1500L, wait(ms = "invalid"))
        assertNull(wait(code = "insufficient_quota"))
        assertNull(wait(stop = "false"))
        assertNull(wait(seconds = "300", elapsed = 700_000))
        assertNull(wait(attempt = 3))
    }
}
