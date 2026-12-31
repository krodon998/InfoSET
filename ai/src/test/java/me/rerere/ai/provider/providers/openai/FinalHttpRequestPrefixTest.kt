package me.rerere.ai.provider.providers.openai

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.*
import me.rerere.ai.provider.providers.chatgpt.ChatGPTProvider
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.KeyRoulette
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

/** Actual provider dispatch intercepted locally, never opened to the network. */
class FinalHttpRequestPrefixTest {
    @Test fun sameTurnAndThreeLaterTurnsKeepCausalWirePrefixOnAllThreeRoutes() = runBlocking {
        val stable = UIMessage.system("Stable synthetic identity. ".repeat(256))
        val user = UIMessage.user("The first actual message.")
        val later = (1..3).map { UIMessage.user("Consecutive actual message $it") }
        fun call(id: String, batch: String) = UIMessagePart.Tool(id, "fixture_read", "{}",
            output = listOf(UIMessagePart.Text("output-$id")), dispatchBatchId = batch)
        val a = call("a", "a")
        val b = call("b", "a")
        val c = call("c", "c")
        val parallel = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(a,b))
        val sequential = parallel.copy(parts = listOf(a,b,c))
        val finished = sequential.copy(parts = sequential.parts + UIMessagePart.Text("First complete answer."))
        fun tool(name: String) = Tool(name, "Fixture only", execute = { emptyList() })
        val directory = tool("infoset_tool_directory")
        val extra = tool("fixture_read")
        val params = TextGenerationParams(Model(modelId = "fixture-model", abilities = listOf(ModelAbility.TOOL)),
            sessionId = "fixture-conversation", contextSegmentId = "fixture-segment", tools = listOf(directory, extra))
        val rows = mutableListOf<List<UIMessage>>()
        rows += listOf(stable, user)
        rows += listOf(stable, user, parallel)
        rows += listOf(stable, user, sequential)
        rows += listOf(stable, user, finished, later[0])
        rows += rows.last() + UIMessage.assistant("Answer 2") + later[1]
        rows += rows.last() + UIMessage.assistant("Answer 3") + later[2]

        for (route in listOf("subscription", "api", "deepseek")) {
            val captures = mutableListOf<Pair<Request, JsonObject>>()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val buffer = Buffer()
                checkNotNull(request.body).writeTo(buffer)
                synchronized(captures) { captures += request to Json.parseToJsonElement(buffer.readUtf8()).jsonObject }
                val (contentType, payload) = when (route) {
                    "subscription" -> "text/event-stream" to
                        ("event: response.completed\ndata: " +
                          """{"type":"response.completed","response":{"id":"r","model":"fixture-model","status":"completed"}}""" +
                          "\n\n")
                    "api" -> "application/json" to
                        """{"id":"r","model":"fixture-model","status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"fixture"}]}]}"""
                    else -> "application/json" to
                        """{"id":"r","model":"fixture-model","choices":[{"finish_reason":"stop","message":{"role":"assistant","content":"fixture"}}]}"""
                }
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").header("Content-Type",contentType)
                    .body(payload.toResponseBody(contentType.toMediaType())).build()
            }.build()
            val setting = ProviderSetting.OpenAI(apiKey = "synthetic-only",
                baseUrl = if (route == "deepseek") "https://api.deepseek.com/v1" else "https://api.openai.com/v1")
            val account = ProviderSetting.ChatGPT(credential = OAuthCredential("synthetic-only", accountId = "fixture-account"))
            val subscription = ChatGPTProvider(client, AccountCredentialProvider { s, _ -> checkNotNull(s.credential) })
            val api = ResponseAPI(client)
            val ds = ChatCompletionsAPI(client, KeyRoulette.default())
            suspend fun dispatch(messages: List<UIMessage>, p: TextGenerationParams = params, changedAccount: Boolean = false) {
                when (route) {
                    "subscription" -> subscription.streamText(
                        if (changedAccount) account.copy(credential = OAuthCredential("other-synthetic", accountId = "other-account")) else account,
                        messages, p).toList()
                    "api" -> api.generateText(if (changedAccount) setting.copy(apiKey = "other-synthetic") else setting, messages, p)
                    else -> ds.generateText(if (changedAccount) setting.copy(apiKey = "other-synthetic") else setting, messages, p)
                }
            }
            rows.forEach { dispatch(it) }
            dispatch(rows.last(), params.copy(tools = listOf(directory))) // permission revoked
            dispatch(rows.last(), params.copy(tools = listOf(directory)), changedAccount = true)
            val key = if (route == "deepseek") "messages" else "input"
            val bodies = captures.map { it.second.getValue(key).jsonArray }
            assertEquals(8, captures.size)
            for (index in 1..5) {
                assertEquals("$route prefix at request $index", bodies[index-1].toList(),
                    bodies[index].take(bodies[index-1].size))
            }
            assertEquals(bodies[5], bodies[6])
            assertNotEquals(captures[5].second["tools"], captures[6].second["tools"])
            assertNotEquals(captures[6].first.header("Authorization"), captures[7].first.header("Authorization"))
            assertTrue(bodies[5].toString().contains("The first actual message."))
            assertTrue(bodies[5].toString().contains("Consecutive actual message 3"))
            if (route == "subscription") assertFalse("prompt_cache_options" in captures.first().second)
        }
    }
}
