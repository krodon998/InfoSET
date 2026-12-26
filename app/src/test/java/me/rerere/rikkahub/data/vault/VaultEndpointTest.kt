package me.rerere.rikkahub.data.vault

import kotlinx.serialization.json.*
import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.OAuthCredential
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.data.datastore.EffortRange
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import org.junit.Assert.*
import org.junit.Test
import kotlin.uuid.Uuid

class VaultEndpointTest {
    private val model = Model(modelId = "fixture")
    private val chat = ProviderSetting.OpenAI(apiKey = "fixture", models = listOf(model))

    private val noCalls = VaultDispatch { _, _, _ -> error("unexpected request") }

    @Test fun subscriptionsApisAndLocalModelsRemainVisibleWithUnavailableReasons() {
        val account = ProviderSetting.ChatGPT(name = "A", models = listOf(model),
            credential = OAuthCredential("", accountId = "one", email = "me@example.invalid"))
        val local = chat.copy(id = Uuid.random(), name = "Local", apiKey = "", baseUrl = "http://localhost:8080/v1")
        val choices = Settings(providers = listOf(account, chat, local,
            account.copy(id = Uuid.random(), credential = null), local.copy(id = Uuid.random(), enabled = false)))
            .vaultChoices()
        assertEquals(5, choices.size)
        assertEquals(3, choices.mapNotNull { it.pin }.distinct().size)
        assertTrue(choices[0].label.contains("me@example.invalid"))
        assertTrue(choices[1].label.contains("OpenAI"))
        assertEquals("localhost", choices[2].host)
        assertTrue(choices.drop(3).all { it.pin == null && it.problem != null })
        assertNull(vaultChoice(account, model) { false }.pin)
    }

    @Test fun selectionDrivesTheActualPrivateRequestAndNeverFallsBack() = runBlocking {
        val account = ProviderSetting.ChatGPT(models = listOf(model),
            credential = OAuthCredential("", accountId = "one"))
        val local = chat.copy(id = Uuid.random(), apiKey = "", baseUrl = "http://localhost:8080/v1")
        for (provider in listOf(account, local)) {
            var current = Settings(providers = listOf(chat, provider),
                vaultModelPin = checkNotNull(vaultChoice(provider, model).pin))
            val calls = mutableListOf<Uuid>()
            val dispatch = VaultDispatch { target, messages, params ->
                calls.add(target.id)
                assertEquals(listOf("contract", "source"), messages.map { it.toText() })
                assertEquals(model.id, params.model.id)
                assertTrue(params.tools.isEmpty() && params.contextBlocks.isEmpty() && params.sessionId == null)
                UIMessage.assistant("success")
            }
            val brain = checkNotNull(privateBrain(current, Uuid.random(), Uuid.random(), dispatch) { current })
            assertEquals("success", brain.run("contract", "source"))
            current = current.copy(providers = listOf(chat, account.copy(credential = OAuthCredential("", accountId = "two"))))
            assertTrue(runCatching { brain.run("contract", "source") }.isFailure)
            assertEquals(listOf(provider.id), calls)
        }
    }

    @Test fun onlyExplicitUnchangedEndpointIsEligible() {
        val settings = Settings(providers = listOf(chat))
        val actor = Uuid.random()
        val window = Uuid.random()
        fun resolve(s: Settings) = privateBrain(s, actor, window, noCalls) { s }?.binding
        assertNull(resolve(settings))
        val pin = checkNotNull(vaultChoice(chat, model).endpoint).pin
        val bound = settings.copy(vaultModelPin = pin)
        assertNotNull(resolve(bound))
        assertEquals(resolve(bound), resolve(bound.copy(chatModelId = Uuid.random())))
        assertNull(resolve(bound.copy(providers = listOf(chat.copy(baseUrl = "https://changed.invalid/v1")))))
        assertNull(resolve(bound.copy(providers = listOf(chat.copy(useResponseApi = true)))))
        assertNotNull(vaultChoice(chat.copy(baseUrl = "http://localhost/v1"), model).pin)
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
    @Test fun dedicatedVaultEffortReachesPinnedProviderOnly() = runBlocking {
        val reasoning = model.copy(abilities = listOf(ModelAbility.REASONING))
        val account = ProviderSetting.ChatGPT(models = listOf(reasoning),
            credential = OAuthCredential("", accountId = "one"))
        val pin = requireNotNull(vaultChoice(account, reasoning).pin)
        val effort = EffortRange(ReasoningLevel.HIGH, ReasoningLevel.HIGH)
        val settings = Settings(providers = listOf(chat, account), vaultModelPin = pin, vaultModelEffort = effort)
        val dispatch = VaultDispatch { target, messages, params ->
            assertEquals(account.id, target.id)
            assertEquals(listOf("contract", "source"), messages.map { it.toText() })
            assertEquals(ReasoningLevel.HIGH, params.reasoningLevel)
            assertTrue(params.tools.isEmpty())
            UIMessage.assistant("ok")
        }
        val brain = requireNotNull(privateBrain(settings, Uuid.random(), Uuid.random(), dispatch) { settings })
        assertEquals("ok", brain.run("contract", "source"))
        val directProvider = chat.copy(baseUrl = "https://api.deepseek.com/v1", models = listOf(reasoning))
        val endpoint = requireNotNull(vaultChoice(directProvider, reasoning).endpoint)
        val direct = endpoint.payload("contract", "source", ReasoningLevel.HIGH)
        assertEquals(JsonPrimitive("high"), direct["reasoning_effort"])
        assertEquals(JsonPrimitive("enabled"), direct["thinking"]?.jsonObject?.get("type"))
        assertNull(endpoint.payload("contract", "source")["reasoning_effort"])
        Unit
    }
}
