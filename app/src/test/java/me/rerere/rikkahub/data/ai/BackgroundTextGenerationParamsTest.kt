package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.Model
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.uuid.Uuid

class BackgroundTextGenerationParamsTest {
    @Test
    fun `background generation params include model custom request configuration`() {
        val headers = listOf(CustomHeader(name = "X-Gateway-Token", value = "test-token"))
        val bodies = listOf(CustomBody(key = "gateway_mode", value = JsonPrimitive("strict")))
        val model = Model(
            modelId = "custom-chat-model",
            customHeaders = headers,
            customBodies = bodies,
        )

        val conversationId = Uuid.random()
        val params = backgroundTextGenerationParams(model, conversationId)

        assertEquals(model, params.model)
        assertEquals(ReasoningLevel.OFF, params.reasoningLevel)
        assertEquals(headers, params.customHeaders)
        assertEquals(bodies, params.customBody)
        assertEquals(conversationId.toString(), params.sessionId)
    }
    @Test
    fun `compression retains vendor settings without allowing output contract override`() {
        val required = CustomBody(key = "gateway_mode", value = JsonPrimitive("strict"))
        val model = Model(
            modelId = "custom-chat-model",
            customHeaders = listOf(CustomHeader(name = "X-Gateway-Token", value = "test-token")),
            customBodies = listOf(
                required, CustomBody(key = "max_tokens", value = JsonPrimitive(99)),
                CustomBody(key = "messages", value = JsonPrimitive("wrong")),
                CustomBody(key = "response_format", value = JsonPrimitive("wrong")),
            ),
        )
        val params = compressionTextGenerationParams(model, Uuid.random(), ReasoningLevel.AUTO, 2048)
        assertEquals(listOf(required), params.customBody)
        assertEquals(model.customHeaders, params.customHeaders)
        assertEquals(2048, params.maxTokens ?: -1)
        assertEquals(emptyList<me.rerere.ai.core.Tool>(), params.tools)
    }
}
