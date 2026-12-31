package me.rerere.rikkahub.data.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IntentModelAccessTest {
    @Test fun oneDevicePinNeverFollowsAnotherAssistantAndRevocationStopsInFlightRead() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val owner = Assistant(id = Uuid.random())
        val chat = Uuid.random()
        val model = Model(modelId = "test-private-model")
        val provider = ProviderSetting.OpenAI(apiKey = "", baseUrl = "http://localhost:8080/v1", models = listOf(model))
        var current = Settings(assistantId = owner.id, assistants = listOf(owner), providers = listOf(provider))
        val pin = checkNotNull(vaultChoice(provider, model).pin)
        var calls = 0
        var revoke = false
        val dispatch = VaultDispatch { _, messages, params ->
            calls++
            assertEquals(listOf("rules", "fixture-only"), messages.map { it.toText() })
            assertTrue(params.tools.isEmpty() && params.contextBlocks.isEmpty() && params.sessionId == null)
            if (revoke) IntentModelAccess.set(context, owner.id, null)
            UIMessage.assistant("isolated")
        }
        fun open() = IntentModelAccess.open(context, owner.id, chat, dispatch, { true }) { current }
        try {
            assertTrue(runCatching { open() }.isFailure)
            IntentModelAccess.set(context, owner.id, pin)
            val brain = open()
            assertEquals("isolated", brain.run("rules", "fixture-only"))
            current = current.copy(assistantId = Uuid.random())
            assertTrue(runCatching { brain.run("rules", "fixture-only") }.isFailure)
            current = current.copy(assistantId = owner.id)
            revoke = true
            assertTrue(runCatching { brain.run("rules", "fixture-only") }.isFailure)
            current = current.copy(vaultModelPin = pin)
            assertTrue(runCatching { open() }.isFailure)
            IntentModelAccess.set(context, owner.id, pin)
            assertTrue(runCatching { brain.run("rules", "fixture-only") }.isFailure)
            current = current.copy(providers = listOf(provider.copy(baseUrl = "https://example.invalid/changed")))
            assertTrue(runCatching { open() }.isFailure)
            assertEquals(2, calls)
        } finally {
            context.getSharedPreferences("intent-model-v1", Context.MODE_PRIVATE)
                .edit().remove(owner.id.toString()).apply()
        }
    }
}
