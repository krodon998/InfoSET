package me.rerere.rikkahub.data.vault

import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class VaultEndpointTest {
    private val model = Model(modelId = "fixture")
    private val chat = ProviderSetting.OpenAI(apiKey = "fixture", models = listOf(model))

    @Test fun onlyExplicitUnchangedEndpointIsEligible() {
        val settings = Settings(providers = listOf(chat))
        val actor = Uuid.random()
        val window = Uuid.random()
        fun resolve(s: Settings) = privateBrain(s, actor, window) { s }?.binding
        assertNull(resolve(settings))
        val pin = checkNotNull(vaultChoice(chat, model).endpoint).pin
        val bound = settings.copy(vaultModelPin = pin)
        assertNotNull(resolve(bound))
        assertEquals(resolve(bound), resolve(bound.copy(chatModelId = Uuid.random())))
        assertNull(resolve(bound.copy(providers = listOf(chat.copy(baseUrl = "https://changed.invalid/v1")))))
        assertNull(resolve(bound.copy(providers = listOf(chat.copy(useResponseApi = true)))))
        assertNull(vaultChoice(chat.copy(baseUrl = "http://localhost/v1"), model).endpoint)
        assertNull(vaultChoice(chat.copy(baseUrl = "https://fixture.invalid/v1?debug=true"), model).endpoint)
        assertNull(vaultChoice(chat.copy(apiKey = ""), model).endpoint)
        assertNull(vaultChoice(ProviderSetting.Google(apiKey = "fixture", vertexAI = true), model).endpoint)
    }

    @Test fun adaptersEmitNoThreadOrToolsAndOnlyCollectFinalText() {
        val fixtures = listOf(
            chat to """{"choices":[{"message":{"content":"ok"}}]}""",
            chat.copy(useResponseApi = true) to """{"status":"completed","output":[{"type":"reasoning"},{"type":"message","role":"assistant","content":[{"type":"output_text","text":"ok"}]}]}""",
            ProviderSetting.Claude(apiKey = "fixture") to """{"stop_reason":"end_turn","content":[{"type":"thinking"},{"type":"text","text":"ok"}]}""",
            ProviderSetting.Google(apiKey = "fixture") to """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"thought":true,"text":"skip"},{"text":"ok"}]}}]}""",
        )
        for ((provider, fixture) in fixtures) {
            val endpoint = checkNotNull(vaultChoice(provider, model).endpoint)
            val body = endpoint.payload("system", "input")
            assertTrue(body.keys.intersect(setOf("tools", "previous_response_id", "conversation", "session")).isEmpty())
            if (endpoint.api == PrivateApi.RESPONSES) assertEquals(JsonPrimitive(false), body["store"])
            assertNull(endpoint.request("system", "input").url.query)
            assertEquals("ok", endpoint.decode(Json.parseToJsonElement(fixture).jsonObject))
            assertTrue(runCatching { endpoint.decode(buildJsonObject {}) }.isFailure)
        }
        val local = chat.copy(baseUrl = "https://localhost:9443/v1")
        assertNotNull(vaultChoice(local, model).endpoint)
    }
}
