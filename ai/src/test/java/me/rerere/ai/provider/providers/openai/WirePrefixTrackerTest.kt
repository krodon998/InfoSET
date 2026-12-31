package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.*
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.*
import me.rerere.ai.provider.providers.chatgpt.CODEX_CAPABILITIES
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.OpenAIReasoningMetadata
import me.rerere.ai.ui.ReasoningType
import me.rerere.ai.ui.toMetadata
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

    @Test fun explicitMarkerMovementIsNotAnInputContentMismatchAndLookupIsBounded() {
        val uri = "https://api.openai.com/v1/responses"
        fun wire(markers: Set<Int>, mutation: Int = -1) = buildJsonObject {
            put("model", "gpt-5.6-sol")
            putJsonObject("prompt_cache_options") { put("mode", "explicit"); put("ttl", "12h") }
            putJsonArray("input") {
                repeat(60) { i -> add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("content") { add(buildJsonObject {
                        put("type", "input_text"); put("text", if (i == mutation) "changed fixture" else "fixture $i")
                        if (i in markers) putJsonObject("prompt_cache_breakpoint") { put("mode", "explicit"); put("ttl", "12h") }
                    }) }
                }) }
            }
        }
        fun compare(a: JsonObject, b: JsonObject): WirePrefixEvidence {
            val t = WirePrefixTracker()
            observe(t, "explicit-test", a, current, uri)
            return observe(t, "explicit-test", b, later, uri)
        }
        val same = compare(wire(setOf(0, 10)), wire(setOf(0, 10, 59)))
        assertEquals("PREVIOUS_ENDPOINT_PRESENT", same.eligibleBoundary)
        assertEquals(60, same.commonInputItems)
        assertEquals("IDENTICAL", same.firstChangedInputKind)
        assertEquals("PREVIOUS_ENDPOINT_ABSENT", compare(wire(setOf(0, 10)), wire(setOf(0, 59))).eligibleBoundary)
        assertEquals("PREVIOUS_ENDPOINT_ABSENT", compare(wire(setOf(0, 10)), wire(setOf(0, 10, 59), mutation = 4)).eligibleBoundary)
        assertEquals("PREVIOUS_ENDPOINT_OLDER", compare(wire(setOf(3)), wire((0..59).toSet())).eligibleBoundary)
        assertEquals("PREVIOUS_ENDPOINT_PRESENT", compare(wire(setOf(1)), wire((0..59).toSet())).eligibleBoundary)
        assertEquals("NO_PREVIOUS_ENDPOINT", compare(wire(emptySet()), wire(setOf(1))).eligibleBoundary)
    }

    @Test fun explicitToolOutputEndpointsAreComparedWithoutLoggingContents() {
        val uri="https://api.openai.com/v1/responses"
        fun wire(extra:Boolean, change:Boolean=false)=buildJsonObject {
            put("model","gpt-5.6-sol")
            putJsonObject("prompt_cache_options") { put("mode","explicit"); put("ttl","12h") }
            putJsonArray("input") {
                add(buildJsonObject { put("role","user"); put("content","fixture user") })
                fun pair(id:String, output:String) {
                    add(buildJsonObject { put("type","function_call"); put("call_id",id); put("name","fixture"); put("arguments","{}") })
                    add(buildJsonObject { put("type","function_call_output"); put("call_id",id); putJsonArray("output") {
                        add(buildJsonObject { put("type","input_text"); put("text",output)
                            putJsonObject("prompt_cache_breakpoint") { put("mode","explicit"); put("ttl","12h") }
                        })
                    } })
                }
                pair("first",if(change) "changed" else "fixture output")
                if(extra) pair("second","new output")
            }
        }
        fun comparison(change:Boolean):WirePrefixEvidence {
            val t=WirePrefixTracker()
            observe(t,"tool-cache",wire(false),current,uri)
            return observe(t,"tool-cache",wire(true,change),later,uri)
        }
        assertEquals("PREVIOUS_ENDPOINT_PRESENT",comparison(false).eligibleBoundary)
        assertEquals("EXPLICIT_12H_SENT",comparison(false).cacheMode)
        assertEquals(3,comparison(false).commonInputItems)
        assertEquals("PREVIOUS_ENDPOINT_ABSENT",comparison(true).eligibleBoundary)
    }

    @Test fun exactServerRemovalIdsAreMatchedAndRepeatedWithoutExportingIds() {
        val uri = "https://api.openai.com/v1/responses"
        val body = buildJsonObject {
            put("model", "gpt-6.3-astra")
            putJsonArray("input") {
                add(buildJsonObject { put("role", "developer"); put("content", "long".repeat(50000)) })
                repeat(70) { i -> add(buildJsonObject { put("type", "reasoning"); put("id", "private-reasoning-$i"); put("encrypted_content", "opaque-$i") }) }
                add(buildJsonObject { put("role", "user"); put("content", "fixture question") })
            }
        }
        val req = Request.Builder().url(uri).header("Authorization", "Bearer synthetic-test")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        fun receipt(turn: String, range: IntRange): WirePrefixEvidence {
            val capture = tracker.begin("reasoning-ids", "fixture", true, "seg", turn)
            capture.observe(body, req, req)
            capture.observeResponseMetadata(buildJsonObject {
                putJsonArray("input_transformations") {
                    range.forEach { i -> add(buildJsonObject {
                        put("id", "private-reasoning-$i"); put("type", "reasoning"); put("action", "removed"); put("reason", "prefix_mismatch")
                    }) }
                    add(buildJsonObject {
                        put("id", "not-in-request"); put("type", "reasoning"); put("action", "removed"); put("reason", "prefix_mismatch")
                    })
                }
            })
            return requireNotNull(capture.complete("gpt-6.3-astra"))
        }
        val first = receipt("one", 0..67)
        val second = receipt("two", 0..67)
        assertEquals(69, second.prefixMismatchCount)
        assertEquals(68, second.matchedRemovedReasoning)
        assertEquals(68, second.repeatedRemovedReasoning)
        assertEquals(1, second.firstRemovedReasoningIndex)
        assertEquals(72, second.commonInputItems)
        assertNull(first.repeatedRemovedReasoning)
        assertFalse(second.toString().contains("private-reasoning"))
        assertFalse(second.toString().contains("not-in-request"))
    }

    @Test fun requestCaptureUsesAcceptedBytesOnlyWhenOptedInAndKeepsCorrectAttempt() {
        val conversation = "capture-test"
        val other = "other-conversation"
        val uri = "https://api.openai.com/v1/responses"
        val raw = """{"input":[{"role":"user","content":"fixture"}],"api_key":"secret-fixture","prompt_cache_key":"session-fixture"}"""
        val body = Json.parseToJsonElement(raw).jsonObject
        val req = Request.Builder().url(uri).header("Authorization", "Bearer synthetic-only")
            .post(raw.toRequestBody("application/json".toMediaType())).build()
        val capture0 = tracker.begin(conversation, "fixture", true, "seg", "turn", "old")
        capture0.observe(body, req, req); capture0.complete("gpt-6.3-astra")
        assertNull(WireRequestDebugBuffer.get(conversation, "old"))
        WireRequestDebugBuffer.enable(conversation)
        try {
            val a = tracker.begin(conversation, "fixture", true, "seg", "turn", "one")
            a.observe(body, req, req); a.complete("gpt-6.3-astra")
            val one = requireNotNull(WireRequestDebugBuffer.get(conversation, "one"))
            assertTrue(one.redacted)
            assertTrue(one.body.contains("fixture"))
            assertFalse(one.body.contains("secret-fixture"))
            assertFalse(one.body.contains("session-fixture"))
            assertFalse(one.body.contains("synthetic-only"))
            val raw2 = """{ "input": [{"role":"user","content":"different"}] }"""
            val req2 = req.newBuilder().post(raw2.toRequestBody("application/json".toMediaType())).build()
            val b = tracker.begin(conversation, "fixture", true, "seg", "turn", "two")
            b.observe(Json.parseToJsonElement(raw2).jsonObject, req2, req2); b.complete("gpt-6.3-astra")
            assertEquals(raw2, WireRequestDebugBuffer.get(conversation, "two")?.body)
            assertEquals(one, WireRequestDebugBuffer.get(conversation, "one"))
            val c = tracker.begin(conversation, "fixture", true, "seg", "turn", "protected")
            c.observe(body, req, req, protectedPayload = true); c.complete("gpt-6.3-astra")
            assertNull(WireRequestDebugBuffer.get(conversation, "protected"))
            val d = tracker.begin(conversation, "fixture", true, "seg", "turn", "rewritten")
            d.observe(body, req, req2); d.complete("gpt-6.3-astra")
            assertNull(WireRequestDebugBuffer.get(conversation, "rewritten"))
            assertNull(WireRequestDebugBuffer.get(other, "one"))
        } finally { WireRequestDebugBuffer.stop(conversation) }
        assertNull(WireRequestDebugBuffer.get(conversation, "one"))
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

    @Test fun completeEligibleEndpointsDetectTailRewriteBeyondSampleAndEncryptedToolReplay() {
        val url = "https://api.openai.com/v1/responses"
        val p = params.copy(model = Model(modelId = "gpt-6.3-astra",
            abilities = listOf(ModelAbility.TOOL, ModelAbility.REASONING)))
        val longHistory = (0 until 180).flatMap {
            listOf(UIMessage.user("historical user $it " + "long text ".repeat(110)),
                UIMessage.assistant("historical answer $it " + "long reply ".repeat(110)))
        }
        fun runtime(clock: String) = UIMessage.user("<runtime_state>$clock</runtime_state>").copy(isSynthetic = true)
        fun assistantWithTools(secret: String) = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(
            UIMessagePart.Reasoning(reasoning = "", metadata = OpenAIReasoningMetadata(
                reasoningId = "fixture-reason", encryptedContent = secret).toMetadata(),
                reasoningType = ReasoningType.REASONING_TEXT),
            UIMessagePart.Tool("call-a", "fixture", "{}", output = listOf(UIMessagePart.Text("first result")),
                dispatchBatchId = "parallel"),
            UIMessagePart.Tool("call-b", "fixture", "{}", output = listOf(UIMessagePart.Text("second result")),
                dispatchBatchId = "parallel"),
        ))
        fun wire(rows: List<UIMessage>) = responses.buildRequestBody(CODEX_CAPABILITIES, rows, p, true)
        val first = listOf(identity) + longHistory + runtime("minute0") + current
        val tool = assistantWithTools("opaque-fixture-one")
        val a = observe(tracker, "endpoint", wire(first), current, url, signIn = true)
        assertTrue(a.limited)
        val b = observe(tracker, "endpoint", wire(first + tool), current, url, signIn = true)
        assertEquals("PREVIOUS_ENDPOINT_PRESENT", b.eligibleBoundary)
        assertEquals("LIMIT_REACHED", b.changeKind)
        val c = observe(tracker, "endpoint", wire(first + assistantWithTools("opaque-fixture-two")), current, url, signIn = true)
        assertEquals("PREVIOUS_ENDPOINT_ABSENT", c.eligibleBoundary)
        assertEquals("LIMIT_REACHED", c.changeKind)
        assertEquals("REASONING", c.firstChangedInputKind)
        assertTrue(c.commonInputItems!! > 300)
        assertTrue(c.previousInputItems!! > c.commonInputItems!!)
        assertFalse(c.toString().contains("opaque-fixture"))
        val changedRuntime = listOf(identity) + longHistory + runtime("minute1") + current + tool
        val d = observe(tracker, "endpoint", wire(changedRuntime), current, url, signIn = true)
        assertEquals("PREVIOUS_ENDPOINT_ABSENT", d.eligibleBoundary)
        val next = listOf(identity) + longHistory + current + tool + reply + runtime("minute2") + later
        val e = observe(tracker, "endpoint", wire(next), later, url, signIn = true)
        assertEquals("PREVIOUS_ENDPOINT_ABSENT", e.eligibleBoundary)
        val f = observe(tracker, "endpoint", wire(next + reply + UIMessage.user("appended")), later, url, signIn = true)
        assertEquals("PREVIOUS_ENDPOINT_PRESENT", f.eligibleBoundary)
        assertEquals(false, "prompt_cache_options" in wire(next))
    }

    @Test fun serverReasoningMetadataIsFixedCodesAndDistinguishesOmittedFromEmpty() {
        val url = "https://api.openai.com/v1/responses"
        val body = responses.buildRequestBody(CODEX_CAPABILITIES, listOf(identity, current), params, true)
        val request = Request.Builder().url(url).header("Authorization", "Bearer synthetic-test")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        fun receipt(response: JsonObject): WirePrefixEvidence {
            val capture = tracker.begin("metadata", "provider-fixture", true, "seg", "turn")
            capture.observe(body, request, request)
            capture.observeResponseMetadata(response)
            return requireNotNull(capture.complete("gpt-6.3-astra"))
        }
        val omitted = receipt(buildJsonObject {})
        assertEquals("UNREPORTED", omitted.reasoningContext)
        assertNull(omitted.prefixMismatchCount)
        val empty = receipt(buildJsonObject {
            put("reasoning",buildJsonObject { put("context","all_turns") })
            put("input_transformations",buildJsonArray {})
        })
        assertEquals("ALL_TURNS", empty.reasoningContext)
        assertEquals(0, empty.prefixMismatchCount)
        val removal = receipt(buildJsonObject {
            put("reasoning",buildJsonObject { put("context","current_turn") })
            put("input_transformations",buildJsonArray { add(buildJsonObject {
                put("id","PRIVATE_FIXTURE_ID"); put("reason","prefix_mismatch"); put("action","removed")
            }) })
        })
        assertEquals("CURRENT_TURN", removal.reasoningContext)
        assertEquals(1, removal.prefixMismatchCount)
        assertFalse(removal.toString().contains("PRIVATE_FIXTURE_ID"))
    }

}