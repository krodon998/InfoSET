package me.rerere.ai.provider.providers.openai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import me.rerere.ai.core.Tool
import me.rerere.ai.core.VaultToolRequest
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.util.KeyRoulette
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class VaultRequestDiagnosticTest {
    @Test
    fun `streaming and blocking vault turns mark requests and suppress provider error bodies`() {
        val tagged = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.tag(VaultToolRequest::class.java) != null) tagged.incrementAndGet()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(400).message("Bad request").body("synthetic-private-error".toResponseBody()).build()
        }.build()
        val api = ChatCompletionsAPI(client, KeyRoulette.default())
        val settings = ProviderSetting.OpenAI(baseUrl = "https://example.invalid", apiKey = "test")
        val messages = listOf(UIMessage.user("test"))
        val params = TextGenerationParams(model = Model(modelId = "test", abilities = listOf(ModelAbility.TOOL)), tools = listOf(
            Tool(name = "infoset_vault_read", description = "test", execute = { emptyList() }),
        ))
        val blocking = runBlocking { runCatching { api.generateText(settings, messages, params) }.exceptionOrNull() }
        val streaming = runBlocking { runCatching { api.streamText(settings, messages, params).toList() }.exceptionOrNull() }
        for ((path, error) in listOf("blocking" to blocking, "streaming" to streaming)) {
            assertEquals(path, "私密操作暂不可用", error?.message)
            // Coroutines may wrap a sanitized failure when restoring async stack frames.
            for (cause in generateSequence(error) { it.cause }) {
                assertEquals(path, "私密操作暂不可用", cause.message)
            }
            assertFalse(path, error.toString().contains("synthetic-private-error"))
        }
        assertEquals("both requests reached the tagged HTTP interceptor", 2, tagged.get())
    }
}
