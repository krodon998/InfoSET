package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.*
import me.rerere.ai.provider.providers.chatgpt.CODEX_CAPABILITIES
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.PromptCacheDirective
import me.rerere.ai.util.KeyRoulette
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import org.junit.Assert.*
import org.junit.Test

/** The production serializers, not the old UI-message approximation. No network call. */
class WirePrefixTrackerTest {
    private val tracker = WirePrefixTracker()
    private val responses = ResponseAPI(OkHttpClient())
    private val chat = ChatCompletionsAPI(OkHttpClient(), KeyRoulette.default())
    private val ds = ProviderSetting.OpenAI(baseUrl = "https://api.deepseek.com/v1")
    private val identity = UIMessage.system("synthetic stable identity ".repeat(256))
    private val previous = listOf(UIMessage.user("previous query ".repeat(450)),
        UIMessage.assistant("previous answer ".repeat(450)))
    private val current = UIMessage.user("current query ".repeat(320))
    private val reply = UIMessage.assistant("synthetic answer")
    private val later = UIMessage.user("later prompt")
    private val model = Model(modelId = "deepseek-chat")
    private val params = TextGenerationParams(model, sessionId = "test-session", contextSegmentId = "seg")
    private val endpoint = "https://api.deepseek.com/v1/chat/completions"

    private fun observe(tracker: WirePrefixTracker, conversation: String, body: JsonObject, turn: UIMessage,
        url: String = endpoint, model: String? = "reported-same-model", auth: String = "Bearer synthetic-test",
        signIn: Boolean = false): WirePrefixEvidence {
        val req = Request.Builder().url(url).header("Authorization", auth)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val final = req.newBuilder().header("Content-Length", body.toString().length.toString()).build()
        val capture = tracker.begin(conversation, "provider-fixture", signIn, "seg", turn.id.toString())
        capture.observe(body, req, final)
        return requireNotNull(capture.complete(model))
    }

    @Test fun realDsSerializerShowsDynamicTailVersusAppendOnlyAcrossThreeTurns() {
        val fixed = listOf(identity) + previous
        fun runtime(clock: String) = UIMessage.user("<runtime_state>$clock</runtime_state>").copy(isSynthetic = true)
        fun serialize(rows: List<UIMessage>) = chat.buildChatCompletionRequest(rows, params, ds, true)
        val first = fixed + runtime("minute0") + current
        val postTool = current.let {
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
                UIMessagePart.Tool("fixture-call", "read", "{}", output = listOf(UIMessagePart.Text("result")))
            ))
        }
        val secondSame = first + postTool
        val changed = fixed + runtime("minute1") + current + postTool
        val next = fixed + current + reply + runtime("minute2") + later

        val a = observe(tracker, "home", serialize(first), current)
        val b = observe(tracker, "home", serialize(secondSame), current)
        assertEquals("DEEPSEEK_AUTOMATIC", a.cacheMode)
        assertEquals("SAME_TURN", b.relation)
        assertEquals("APPENDED", b.changeKind)
        assertEquals(a.currentTextChars, b.commonTextChars)

        val c = observe(tracker, "home", serialize(changed), current)
        assertEquals("RUNTIME_STATE", c.changeKind)
        assertTrue(c.commonTextChars!! < b.currentTextChars)
        val d = observe(tracker, "home", serialize(next), later)
        assertEquals("CROSS_TURN", d.relation)
        assertEquals("RUNTIME_STATE", d.changeKind)

        val upstream1 = observe(tracker, "append-only", serialize(fixed + current), current)
        val upstream2 = observe(tracker, "append-only", serialize(fixed + current + reply + later), later)
        assertEquals("APPENDED", upstream2.changeKind)
        assertEquals(upstream1.currentTextChars, upstream2.commonTextChars)
        assertTrue(upstream2.commonTextChars!! > d.commonTextChars!!)
        println("Serialized DS comparison: unchanged tool continuation=${b.commonTextChars}, changed live state=${c.commonTextChars}, next turn=${d.commonTextChars}, append-only baseline=${upstream2.commonTextChars}; local characters, not provider hits.")
    }

    @Test fun signInReportsActualDefaultAndNeverComparesAcrossAccountOrActualModel() {
        val url = "https://api.openai.com/v1/responses"
        val p = params.copy(model = Model(modelId = "gpt-6.3-astra"))
        fun wire(rows: List<UIMessage>) = responses.buildRequestBody(CODEX_CAPABILITIES, rows, p, true)
        val initial = wire(listOf(identity, current))
        assertFalse("prompt_cache_options" in initial)
        assertEquals("developer", initial.getValue("input").jsonArray.first().jsonObject.getValue("role").jsonPrimitive.content)
        val a = observe(tracker, "codex", initial, current, url, signIn = true)
        assertEquals("CHATGPT_RESPONSES", a.route)
        assertEquals("UNCONFIRMED_DEFAULT", a.cacheMode)
        val second = wire(listOf(identity, current, reply, later))
        val b = observe(tracker, "codex", second, later, url, signIn = true)
        assertEquals(a.currentTextChars, b.commonTextChars)
        val newAccount = observe(tracker, "codex", second, later, url, auth = "Bearer other-fixture", signIn = true)
        assertEquals("ROUTE_CHANGED", newAccount.relation); assertNull(newAccount.commonTextChars)
        val newModel = observe(tracker, "codex", second, later, url, auth = "Bearer other-fixture", signIn = true, model = "other model")
        assertEquals("ROUTE_CHANGED", newModel.relation); assertNull(newModel.commonTextChars)
        val unknown = observe(tracker, "codex", second, later, url, auth = "Bearer other-fixture", signIn = true, model = null)
        assertEquals("ACTUAL_MODEL_UNKNOWN", unknown.relation); assertNull(unknown.commonTextChars)
        assertFalse(b.toString().contains(identity.toText()))
        assertFalse(b.toString().contains("Bearer"))
    }

    @Test fun finalSerializedOptionsAndToolDefinitionsAreObservedNotGuessed() {
        val p = params.copy(model = Model(modelId = "gpt-6.2-sol"))
        val system = UIMessage(role = MessageRole.SYSTEM,
            parts = listOf(UIMessagePart.Text("stable synthetic identity ".repeat(450),
                promptCacheDirective = PromptCacheDirective.TTL_12H)))
        val first = responses.buildRequestBody(ResponseProviderCapabilities(), listOf(system, current), p, false, true)
        val uri = "https://api.openai.com/v1/responses"
        val a = observe(tracker, "key", first, current, uri)
        assertEquals("EXPLICIT_12H_SENT", a.cacheMode)
        val changed = JsonObject(first + ("tools" to buildJsonArray { add(buildJsonObject {
            put("type", "function"); put("name", "fixture")
        }) }))
        val b = observe(tracker, "key", changed, current, uri)
        assertEquals(false, b.sameTools)
        assertEquals("TOOLS_CHANGED", b.changeKind)
        val c = observe(tracker, "key", JsonObject(changed + ("prompt_cache_key" to JsonPrimitive("different"))), current, uri)
        assertEquals("REQUEST_OPTIONS", c.changeKind)
    }

    @Test fun rewrittenOrIncompleteRequestCannotBeComparedAsIfItWereObserved() {
        val body = chat.buildChatCompletionRequest(listOf(identity, current), params, ds)
        observe(tracker, "fail", body, current)
        val capture = tracker.begin("fail", "provider-fixture", false, "seg", "x")
        val req = Request.Builder().url(endpoint).header("Authorization","Bearer synthetic-test")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        capture.observe(body, req, req.newBuilder().post("replacement".toRequestBody()).build())
        assertNull(capture.complete("reported-same-model"))
        val after = observe(tracker, "fail", body, current)
        assertEquals("FIRST_OR_PROCESS_RESTART", after.relation)
    }
}
