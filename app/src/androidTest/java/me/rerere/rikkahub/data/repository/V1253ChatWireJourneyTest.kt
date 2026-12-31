package me.rerere.rikkahub.data.repository

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import me.rerere.ai.agent.*
import me.rerere.ai.provider.WireRequestDebugBuffer
import me.rerere.ai.provider.*
import me.rerere.ai.provider.providers.chatgpt.ChatGPTProvider
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.ChatRequestFactory
import me.rerere.rikkahub.data.ai.account.ProviderCredentialVault
import me.rerere.rikkahub.data.runtime.ProviderAvailabilityRepository
import me.rerere.rikkahub.data.ai.ContextComposer
import me.rerere.rikkahub.data.ai.ContextInsertionPoint
import me.rerere.rikkahub.data.ai.ContextCachePolicy
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.defaultContextSlots
import me.rerere.rikkahub.data.datastore.contextFor
import me.rerere.rikkahub.data.datastore.saveContextFor
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.model.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.uuid.Uuid

/** Whole application request path, synthetic local Room data, all three real serializer transports.
 * Application interceptor terminates every HTTP request before DNS; no provider is called. */
@RunWith(AndroidJUnit4::class)
class V1253ChatWireJourneyTest {
    @Test(timeout = 240_000)
    fun legacyDisabledEnabledAndRevokedAcrossRealTurnsAndToolContinuations() = runBlocking<Unit> {
        check(InstrumentationRegistry.getArguments().getString("disposableChatWire") == "yes" &&
            Build.HARDWARE in setOf("ranchu", "goldfish")) { "Disposable emulator only" }
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val k = GlobalContext.get()
        val store = k.get<SettingsStore>()
        val manager = k.get<ProviderManager>()
        val archive = k.get<ConversationRepository>()
        val files = k.get<MemoryRepository>()
        val factory = k.get<ChatRequestFactory>()
        val credentialVault = k.get<ProviderCredentialVault>()
        val availability = k.get<ProviderAvailabilityRepository>()
        val prior = store.awaitLoaded()
        val originalApi = manager.getProvider("openai")
        val originalAccount = manager.getProvider("chatgpt")
        val evidence = linkedMapOf<String, JsonElement>()
        val disabled = RecallPreferences(includeSegments = false, includeAtoms = false, includeArchive = false,
            includeGalaxyLedgers = false, semanticRecall = false)
        val enableSegments = disabled.copy(includeSegments = true)
        val legacy = "Keep headings compact.\n\n" + "灯光色温与文字层级设计。".repeat(1200)
        val profile = "Prefers neutral punctuation."
        assertTrue(ContextComposer.estimateTextTokens(legacy) > 14000)
        assertTrue(legacy.toByteArray().size <= MemoryFile.MAX_BYTES)
        try {
            for (route in listOf("deepseek", "api", "subscription")) {
                val model = Model(modelId = if (route == "subscription") "gpt-6.3-astra" else "synthetic-wire-model",
                    contextLength = 128_000, maxOutputTokens = 4096,
                    abilities = if (route == "subscription") listOf(ModelAbility.TOOL, ModelAbility.REASONING)
                        else listOf(ModelAbility.TOOL))
                val provider: ProviderSetting = if (route == "subscription")
                    ProviderSetting.ChatGPT(name = "Synthetic subscription", models = listOf(model),
                        credential = OAuthCredential("synthetic-only", accountId = "fixture-account"))
                else ProviderSetting.OpenAI(name = "Synthetic " + route, models = listOf(model), apiKey = "synthetic-only",
                    baseUrl = if (route == "api") "https://api.openai.com/v1" else "https://api.deepseek.com/v1",
                    useResponseApi = route == "api")
                var actor = Assistant(name = "Cache fixture", systemPrompt = "Stable identity fixture. ".repeat(256),
                    enableMemory = true, autoConsolidateMemory = false, streamOutput = false,
                    recallPolicy = RecallPolicy(disabled), enableTimeReminder = true, timeReminderIntervalMinutes = 60,
                    contextTokenBudget = 64_000, localTools = emptyList(), mcpServers = emptySet())
                val wire = ChatWireFixture(route, model.modelId)
                manager.registerProvider("openai", OpenAIProvider(wire.client, ctx))
                manager.registerProvider("chatgpt", ChatGPTProvider(wire.client,
                    AccountCredentialProvider { setting, _ -> checkNotNull(setting.credential) }))
                suspend fun saveActor() {
                    store.update { it.copy(assistants = it.assistants.filter { a -> a.id != actor.id } + actor,
                        assistantId = actor.id, providers = listOf(provider), chatModelId = model.id,
                        fastModelId = model.id, memoryModelId = model.id, modelRoutingPolicy = ModelRoutingPolicy()) }
                }
                saveActor()
                assertTrue(files.writeFile(actor.memoryId, MemoryFile.PREFERENCES_PATH, legacy) is MemoryWriteResult.Success)
                assertTrue(files.writeFile(actor.memoryId, MemoryFile.PROFILE_PATH, profile) is MemoryWriteResult.Success)
                val priorHistory = (1..8).flatMap { index ->
                    listOf(UIMessage.user("Historical fixture chapter $index\n" +
                        "历史阅读片段记录文字样式与书页留白，供测试完整保留。".repeat(200)),
                        UIMessage.assistant("Historical reply $index"))
                }
                val historyChars = priorHistory.sumOf { it.toText().length }
                assertTrue("real persisted history ~40K characters", historyChars in 35_000..50_000)
                var chat = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                    .updateCurrentMessages(priorHistory)
                suspend fun request(cue: String, tools: Boolean = false, revokeBeforeDispatch: Boolean = false,
                                    revokeDuringTools: Boolean = false, clock: Boolean = false,
                                    runtime: Boolean = false): IntRange {
                    val first = wire.bodies.size
                    chat = chat.updateCurrentMessages(chat.currentMessages + UIMessage.user(cue))
                    if (first == 0) archive.insertConversation(chat) else archive.updateConversation(chat)
                    val taskId = if (runtime) Uuid.random().toString() else null
                    val turn = factory.createContext(store.awaitLoaded(), chat, taskId)
                    if (revokeBeforeDispatch) {
                        actor = actor.copy(recallPolicy = actor.recallPolicy.change(actor.recallPolicy.revision, disabled))
                        saveActor()
                    }
                    wire.toolBatches = if (tools) 2 else 0
                    wire.clockNext = clock
                    val (request, hooks) = factory.createAgent(turn, chat.currentMessages, MutableStateFlow<String?>(null),
                        runtimeTaskId = taskId, runtimeCheckpointRef = taskId?.let { "fixture:$it" })
                    var didRevoke = false
                    val guarded = if (!revokeDuringTools) hooks else object : AgentHooks by hooks {
                        override suspend fun onStepRequestSucceeded() {
                            hooks.onStepRequestSucceeded()
                            if (!didRevoke) {
                                didRevoke = true
                                actor = actor.copy(recallPolicy = actor.recallPolicy.change(actor.recallPolicy.revision, disabled))
                                saveActor()
                            }
                        }
                    }
                    val result = runAgent(request, guarded).filterIsInstance<AgentEvent.Finished>().single()
                    assertEquals("fixture response", result.message.toText().trim())
                    if (tools) {
                        val dispatched = result.message.getTools()
                        assertEquals(3, dispatched.size)
                        assertEquals(listOf(dispatched[0].toolCallId, dispatched[0].toolCallId,
                            dispatched[2].toolCallId), dispatched.map { it.dispatchBatchId })
                        assertTrue(dispatched.all { it.isExecuted })
                    }
                    if (clock) {
                        val resultClock = result.message.getTools().single { it.toolName == "get_time_info" }
                        val payload = Json.parseToJsonElement(resultClock.output.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text }).jsonObject
                        assertTrue(payload.getValue("timestamp_ms").jsonPrimitive.long in (System.currentTimeMillis() - 120_000)..System.currentTimeMillis())
                        assertTrue(payload.getValue("timezone").jsonPrimitive.content.isNotBlank())
                    }
                    chat = chat.updateCurrentMessages(chat.currentMessages + result.message)
                    archive.updateConversation(chat)
                    if (taskId != null) {
                        val runtimeExecutor = k.get<me.rerere.rikkahub.data.runtime.RuntimeModelExecutor>()
                        val attemptIds = requireNotNull(runtimeExecutor.taskDetail(taskId)).attempts.map { it.id }
                        assertEquals(wire.bodies.size - first, attemptIds.size)
                        for ((offset, attemptId) in attemptIds.withIndex()) {
                            val captured = requireNotNull(WireRequestDebugBuffer.get(chat.id.toString(), attemptId))
                            val copied = Json.parseToJsonElement(captured.body).jsonObject
                            val field = if (route == "deepseek") "messages" else "input"
                            assertEquals(wire.bodies[first + offset].getValue(field).jsonArray.size, copied.getValue(field).jsonArray.size)
                            assertTrue(copied.getValue(field).toString().contains(cue.take(30)))
                            assertFalse(captured.body.contains("synthetic-only"))
                        }
                        runtimeExecutor.completeTask(taskId)
                    }
                    return first until wire.bodies.size
                }
                try {
                    val first = request("Discuss fixture typography in the reading room.", tools = true)
                    assertEquals(3, first.count())
                    val second = request("Consecutive second actual user message.")
                    val third = request("Consecutive third actual user message.")
                    val fourth = request("Consecutive fourth actual user message.")
                    val clean = (first + second + third + fourth).map { wire.bodies[it] }
                    assertTrue(clean.all { !it.toString().contains("Keep headings compact.") && !it.toString().contains(profile) })
                    val inputName = if (route == "deepseek") "messages" else "input"
                    val rows = clean.map { it.getValue(inputName).jsonArray }
                    assertTrue(clean.all { it.toString().contains("Stable identity fixture.") })
                    assertTrue(clean.all { it["instructions"] == clean.first()["instructions"] })
                    assertTrue(rows.all { it.toString().contains("<runtime_state>") && it.toString().contains("<time_reminder>") })
                    assertTrue(rows.last().toString().contains("Discuss fixture typography in the reading room."))
                    assertTrue(rows.all { row -> (1..8).all { row.toString().contains("Historical fixture chapter $it") } })
                    assertTrue(rows.last().toString().contains("Consecutive second actual user message."))
                    assertTrue(rows.last().toString().contains("Consecutive third actual user message."))
                    assertTrue(rows.last().toString().contains("Consecutive fourth actual user message."))
                    // Completed earlier tool-result ordering is immutable. Runtime guidance can
                    // legitimately change before the tail; compare the causal call/result subsequence.
                    fun toolRows(row: JsonArray) = row.filter { item ->
                        val o = item.jsonObject
                        o["type"]?.jsonPrimitive?.contentOrNull in setOf("function_call", "function_call_output") ||
                            o["role"]?.jsonPrimitive?.contentOrNull == "tool" || "tool_calls" in o
                    }
                    assertEquals(toolRows(rows[1]), toolRows(rows[2]).take(toolRows(rows[1]).size))
                    assertEquals(toolRows(rows[2]), toolRows(rows[5]))
                    // Time/runtime is intentionally recalculated and not persisted only for cache.
                    // With that explicitly identified tail removed, verify actual unchanged dialogue
                    // bytes/items (including earlier sequential tool results), not a hand-built input.
                    fun withoutLiveRuntime(row: JsonArray) = row.filterNot { "<runtime_state>" in it.toString() }
                    for ((index, pair) in rows.zipWithNext().withIndex()) {
                        val (a,b) = pair
                        val stableA = withoutLiveRuntime(a)
                        val stableB = withoutLiveRuntime(b)
                        assertEquals("stable raw prefix route=$route request=$index", stableA,
                            stableB.take(stableA.size))
                    }
                    // Tool schema must stay stable when permissions and advertised tools do not change.
                    assertTrue(clean.all { it["tools"] == clean.first()["tools"] })
                    actor = actor.copy(recallPolicy = actor.recallPolicy.change(actor.recallPolicy.revision, enableSegments)); saveActor()
                    val authorized = request("Discuss typography in the reading room again.")
                    val enabledBody = wire.bodies[authorized.first].toString()
                    assertTrue(enabledBody.contains("Keep headings compact."))
                    assertTrue(enabledBody.contains(profile))
                    assertFalse(enabledBody.contains("灯光色温与文字层级设计。".repeat(100)))
                    val revoked = request("Discuss typography after the user revokes memory.", revokeBeforeDispatch = true)
                    assertFalse(wire.bodies[revoked.first].toString().contains("Keep headings compact."))
                    assertFalse(wire.bodies[revoked.first].toString().contains(profile))
                    actor = actor.copy(recallPolicy = actor.recallPolicy.change(actor.recallPolicy.revision, enableSegments)); saveActor()
                    val midflight = request("Dispatch the tool inspection then withdraw recall.", tools = true, revokeDuringTools = true)
                    assertTrue(wire.bodies[midflight.first].toString().contains("Keep headings compact."))
                    assertTrue(midflight.drop(1).all { !wire.bodies[it].toString().contains("Keep headings compact.") })
                    assertEquals(legacy, files.getFile(actor.memoryId, MemoryFile.PREFERENCES_PATH)?.content)
                    // Ordinary no-memory, no-time-reminder requests now have a truly static route
                    // block and should append without touching earlier wire items at all.
                    actor = actor.copy(enableTimeReminder = false); saveActor()
                    val noTimeFirst = request("Time reminder is disabled, first append-only request.")
                    val noTimeSecond = request("Time reminder stays disabled, next append-only request.")
                    val a = wire.bodies[noTimeFirst.first].getValue(inputName).jsonArray
                    val b = wire.bodies[noTimeSecond.first].getValue(inputName).jsonArray
                    assertFalse(a.toString().contains("<time_reminder>"))
                    assertEquals("$route real no-time payload extends unchanged",a.toList(),b.take(a.size))
                    val noTimeFirstIndex = noTimeFirst.first
                    val noTimeSecondIndex = noTimeSecond.first
                    var clockFollowUpIndex: Int? = null
                    if (route == "subscription") {
                        actor = actor.copy(enableTimeReminder = true,
                            localTools = listOf(me.rerere.rikkahub.data.ai.tools.local.LocalToolOption.TimeInfo))
                        saveActor()
                        val clockTurn = request("Read the current clock after a long wait.", clock = true)
                        val follow = request("Follow-up without fetching the clock again.")
                        val clockInput = wire.bodies[clockTurn.first].getValue(inputName).jsonArray
                        val nextInput = wire.bodies[follow.first].getValue(inputName).jsonArray
                        assertTrue(clockInput.toString().contains("<message_sent_at>"))
                        assertFalse(clockInput.toString().contains("<time_reminder>"))
                        assertTrue(clockInput.toString().contains("get_time_info"))
                        val priorLast = wire.bodies[clockTurn.last].getValue(inputName).jsonArray
                        assertEquals(priorLast.toList(), nextInput.take(priorLast.size))
                        clockFollowUpIndex = follow.first
                        actor = actor.copy(localTools = emptyList()); saveActor()
                        val fallback = request("Clock tool is revoked.")
                        assertTrue(wire.bodies[fallback.first].toString().contains("<time_reminder>"))
                        assertFalse(wire.bodies[fallback.first].toString().contains("<message_sent_at>"))
                        actor = actor.copy(enableTimeReminder = false); saveActor()
                    }
                    // A user explicitly moved the Runtime State slot: the default optimization
                    // cannot silently move this combined block back to the leading prefix.
                    store.update { current ->
                        val cfg = current.contextFor(actor.id)
                        current.saveContextFor(actor.id, cfg.copy(slots = cfg.slots.map { slot ->
                            if (slot.id == "runtime_state") slot.copy(version = slot.version + 1,
                                insertionPoint = ContextInsertionPoint.AFTER_RECENT) else slot
                        }))
                    }
                    val moved = request("Explicitly moved Runtime State slot.")
                    val movedItems = wire.bodies[moved.first].getValue(inputName).jsonArray
                    val runtimeIndex = movedItems.indexOfFirst { "<runtime_state>" in it.toString() }
                    assertTrue(runtimeIndex > movedItems.indexOfFirst { "Time reminder stays disabled, next append-only request." in it.toString() })
                    assertTrue(runtimeIndex < movedItems.indexOfLast { "Explicitly moved Runtime State slot." in it.toString() })
                    // Read the SAME persisted production WirePrefixTracker evidence which the user sees;
                    // compare FINAL, unmodified provider JSON, including runtime/time. No hit inferred.
                    val db = k.get<AppDatabase>().openHelper.readableDatabase
                    suspend fun receipts(): List<JsonObject> = db.query(
                        """SELECT prefix_relation,prefix_common_chars,prefix_previous_chars,prefix_current_chars,
                            prefix_change_kind,prefix_same_tools,prefix_limited,cache_read_reported,cached_tokens
                            FROM usage_record WHERE conversation_id = ? ORDER BY created_at,id""",
                        arrayOf(chat.id.toString())
                    ).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) add(buildJsonObject {
                                put("relation",cursor.getString(0)); if (!cursor.isNull(1)) put("commonChars",cursor.getLong(1))
                                if (!cursor.isNull(2)) put("previousChars",cursor.getLong(2))
                                if (!cursor.isNull(3)) put("currentChars",cursor.getLong(3))
                                if (!cursor.isNull(4)) put("change",cursor.getString(4))
                                if (!cursor.isNull(5)) put("sameTools",cursor.getInt(5) == 1)
                                if (!cursor.isNull(6)) put("limited",cursor.getInt(6) == 1)
                                put("readReported",cursor.getInt(7) == 1); put("fixtureReadTokens",cursor.getInt(8))
                            })
                        }
                    }
                    val observed = withTimeout(20_000) {
                        var result: List<JsonObject>
                        do { result = receipts(); if (result.size < wire.bodies.size) delay(40) }
                        while (result.size < wire.bodies.size)
                        result
                    }
                    assertEquals(wire.bodies.size, observed.size)
                    val cleanReceipts = observed.take(clean.size)
                    assertTrue(cleanReceipts.first().getValue("relation").jsonPrimitive.content.contains("FIRST_OR_PROCESS_RESTART"))
                    for ((i, receipt) in cleanReceipts.drop(1).withIndex()) {
                        assertTrue("$route actual wire prefix request $i: $receipt",
                            receipt.getValue("commonChars").jsonPrimitive.long >= historyChars - 512)
                        assertEquals(true,receipt.getValue("sameTools").jsonPrimitive.boolean)
                        assertEquals(false,receipt.getValue("limited").jsonPrimitive.boolean)
                    }
                    val noTimeReceipt = observed[noTimeSecondIndex]
                    assertEquals("APPENDED",noTimeReceipt.getValue("change").jsonPrimitive.content)
                    assertEquals(observed[noTimeFirstIndex].getValue("currentChars"),noTimeReceipt.getValue("commonChars"))
                    if (route == "subscription") {
                        val relation = { row: JsonObject -> row.getValue("relation").jsonPrimitive.content.split('/') }
                        assertEquals("PREVIOUS_ENDPOINT_ABSENT", relation(cleanReceipts[first.count()])[4])
                        assertEquals("PREVIOUS_ENDPOINT_PRESENT", relation(noTimeReceipt)[4])
                        assertEquals("PREVIOUS_ENDPOINT_PRESENT", relation(observed[requireNotNull(clockFollowUpIndex)])[4])
                        assertTrue(observed.all { relation(it)[5] == "ALL_TURNS" && relation(it)[6] == "0" })
                        assertTrue(cleanReceipts[0].getValue("readReported").jsonPrimitive.boolean)
                        assertEquals(0, cleanReceipts[0].getValue("fixtureReadTokens").jsonPrimitive.int)
                        assertTrue(cleanReceipts[1].getValue("readReported").jsonPrimitive.boolean)
                        assertEquals(256, cleanReceipts[1].getValue("fixtureReadTokens").jsonPrimitive.int)
                        assertFalse(cleanReceipts[2].getValue("readReported").jsonPrimitive.boolean)
                        assertEquals(0, cleanReceipts[2].getValue("fixtureReadTokens").jsonPrimitive.int)
                        assertTrue(rows[1].toString().contains("encrypted-fixture-1"))
                    } else assertTrue(observed.all { it.getValue("readReported").jsonPrimitive.boolean &&
                        it.getValue("fixtureReadTokens").jsonPrimitive.int == 0 })
                    // The existing 46-call journey intentionally covers the legacy agent
                    // overload (no runtime attempt IDs). Separately exercise the routed
                    // production path used by chat details, not fabricated DB rows.
                    // Real runtime availability checks the Keystore-backed OAuth vault, not
                    // the fixture's direct credential callback or the display-only Settings entry.
                    // A fresh synthetic provider ID owns this disposable local credential only.
                    if (provider is ProviderSetting.ChatGPT) {
                        credentialVault.write(provider.id, requireNotNull(provider.credential))
                    }
                    val readiness = availability.status(provider)
                    assertTrue("$route runtime fixture must be locally ready: ${readiness.reason}", readiness.ready)
                    WireRequestDebugBuffer.enable(chat.id.toString())
                    val runtimeFirst = request("Runtime request copy first fixture.", tools = true, runtime = true)
                    val runtimeSecond = request("Runtime request copy second fixture.", runtime = true)
                    assertEquals(3, runtimeFirst.count())
                    assertEquals(1, runtimeSecond.count())
                    evidence[route] = buildJsonObject {
                        put("priorHistoryChars", historyChars)
                        put("noTimeAppendOnlyReceipt", noTimeReceipt)
                        put("actualProductionWireReceipts", JsonArray(observed))
                        put("requests", observed.size)
                        put("runtimeCaptureRequests", runtimeFirst.count() + runtimeSecond.count())
                        put("legacyTokensBefore", ContextComposer.estimateTextTokens(legacy))
                        put("sharedPrefixItems", JsonArray(rows.zipWithNext().map { (a,b) ->
                            JsonPrimitive(a.zip(b).takeWhile { (x,y) -> x == y }.count())
                        }))
                        put("firstDifferenceKinds", JsonArray(rows.zipWithNext().map { (a,b) ->
                            val common = a.zip(b).takeWhile { (x,y) -> x == y }.count()
                            val item = a.getOrNull(common)?.toString().orEmpty()
                            JsonPrimitive(when {
                                common == a.size -> "APPENDED"
                                "<runtime_state>" in item -> "LIVE_RUNTIME"
                                "<style_preferences>" in item -> "LEGACY_PREFERENCES"
                                else -> "OTHER_CONTEXT"
                            })
                        }))
                        put("cacheMeaning", "Local serialized prefix and synthetic usage receipts only; no paid provider cache observation.")
                    }
                } finally {
                    WireRequestDebugBuffer.stop(chat.id.toString())
                    if (provider is ProviderSetting.ChatGPT) credentialVault.remove(provider.id)
                    archive.deleteConversation(chat)
                    files.deleteFilesOfAssistant(actor.memoryId)
                    wire.client.dispatcher.executorService.shutdown()
                    wire.client.connectionPool.evictAll()
                }
            }
            File(ctx.cacheDir, "v1253-chat-wire.json").writeText(buildJsonObject {
                put("passed", true); put("routes", JsonObject(evidence))
            }.toString())
        } finally {
            store.update { prior }
            manager.registerProvider("openai", originalApi)
            manager.registerProvider("chatgpt", originalAccount)
        }
    }
}

/** Real default runtime and real three-step directory tools on official Sol. No external provider. */
@RunWith(AndroidJUnit4::class)
class V1260DefaultRuntimeCacheJourneyTest {
    @Test(timeout=180_000)
    fun defaultStableRouteAllowsGrowingHistoryAcrossActualToolTurnsWithoutCachingLiveRuntime() = runBlocking<Unit> {
        check(InstrumentationRegistry.getArguments().getString("disposableChatWire")=="yes" && Build.HARDWARE in setOf("ranchu","goldfish"))
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val k=GlobalContext.get()
        val store=k.get<SettingsStore>()
        val manager=k.get<ProviderManager>()
        val archive=k.get<ConversationRepository>()
        val factory=k.get<ChatRequestFactory>()
        val prior=store.awaitLoaded()
        val oldApi=manager.getProvider("openai")
        val model=Model(modelId="gpt-5.6-sol",contextLength=64000,maxOutputTokens=4096,
            abilities=listOf(ModelAbility.TOOL,ModelAbility.REASONING))
        val provider=ProviderSetting.OpenAI(name="Synthetic official cache",models=listOf(model),
            apiKey="synthetic-only",baseUrl="https://api.openai.com/v1",useResponseApi=true)
        val wire=ChatWireFixture("api",model.modelId)
        manager.registerProvider("openai",OpenAIProvider(wire.client,ctx))
        var actor=Assistant(name="Default runtime cache fixture",systemPrompt="Stable synthetic identity. ".repeat(600),
            enableMemory=false,autoConsolidateMemory=false,streamOutput=false,
            recallPolicy=RecallPolicy(RecallPreferences(includeSegments=false,includeAtoms=false,includeArchive=false,
                includeGalaxyLedgers=false,semanticRecall=false)),enableTimeReminder=true,timeReminderIntervalMinutes=60,
            contextTokenBudget=32000,localTools=emptyList(),mcpServers=emptySet())
        fun configuration(denyHistory:Boolean=false) = ContextConfiguration(slots=defaultContextSlots().map { slot ->
            when {
                slot.id=="core_identity" -> slot.copy(cachePolicy=ContextCachePolicy.CACHEABLE)
                denyHistory && slot.id=="recent_raw" -> slot.copy(cachePolicy=ContextCachePolicy.NO_CACHE)
                else -> slot // Every other built-in remains at the actual default, including runtime.
            }
        })
        var chat=Conversation.ofId(Uuid.random(),assistantId=actor.id).updateCurrentMessages(listOf(
            UIMessage.user("Historical initial fixture"),UIMessage.assistant("Historical reply fixture")))
        try {
            store.update { it.copy(assistants=it.assistants+actor,assistantId=actor.id,providers=listOf(provider),
                chatModelId=model.id,fastModelId=model.id,memoryModelId=model.id,modelRoutingPolicy=ModelRoutingPolicy(),
                contextConfiguration=configuration()) }
            archive.insertConversation(chat)
            suspend fun request(user:String,tools:Boolean=true):List<JsonObject> {
                val start=wire.bodies.size
                chat=chat.updateCurrentMessages(chat.currentMessages+UIMessage.user(user))
                archive.updateConversation(chat)
                val context=factory.createContext(store.awaitLoaded(),chat)
                val(request,hooks)=factory.createAgent(context,chat.currentMessages,MutableStateFlow<String?>(null))
                wire.toolBatches=if(tools) 2 else 0
                val result=runAgent(request,hooks).filterIsInstance<AgentEvent.Finished>().single()
                assertEquals("fixture response",result.message.toText().trim())
                if(tools) {
                    assertEquals(3,result.message.getTools().size)
                    assertTrue(result.message.getTools().all { it.isExecuted && it.startedAt!=null && it.finishedAt!=null })
                }
                chat=chat.updateCurrentMessages(chat.currentMessages+result.message)
                archive.updateConversation(chat)
                return wire.bodies.drop(start)
            }
            fun rows(body:JsonObject)=body.getValue("input").jsonArray
            fun markers(body:JsonObject)=rows(body).flatMap { row ->
                val field=if(row.jsonObject["type"]==JsonPrimitive("function_call_output")) "output" else "content"
                (row.jsonObject[field] as? JsonArray).orEmpty().mapNotNull { part ->
                    part.jsonObject["prompt_cache_breakpoint"]?.let { marker ->
                        part.jsonObject.getValue("text").jsonPrimitive.content to marker.jsonObject
                    }
                }
            }
            fun toolRows(body:JsonObject)=rows(body).filter { it.jsonObject["type"] in
                setOf(JsonPrimitive("function_call"),JsonPrimitive("function_call_output")) }.map { item ->
                    val row=item.jsonObject
                    val output=row["output"] as? JsonArray
                    if(output==null) row else JsonObject(row+("output" to JsonPrimitive(output.joinToString("\n") {
                        it.jsonObject.getValue("text").jsonPrimitive.content
                    })))
                }
            fun latestMarkerIndex(body:JsonObject):Int=rows(body).indexOfLast { item ->
                listOf("output","content").any { field -> (item.jsonObject[field] as? JsonArray).orEmpty().any {
                    "prompt_cache_breakpoint" in it.jsonObject
                } }
            }
            fun userIndex(body:JsonObject,text:String)=rows(body).indexOfFirst { it.jsonObject["role"]==JsonPrimitive("user") &&
                text in it.toString() }
            fun toolMarkers(body:JsonObject)=rows(body).filter { row ->
                row.jsonObject["type"]==JsonPrimitive("function_call_output") &&
                    (row.jsonObject["output"] as? JsonArray).orEmpty().any { "prompt_cache_breakpoint" in it.jsonObject }
            }.map { it.jsonObject.getValue("call_id").jsonPrimitive.content }
            val one=request("First actual tool turn")
            val two=request("Second actual tool turn")
            val three=request("Third actual tool turn")
            assertEquals(listOf(3,3,3),listOf(one.size,two.size,three.size))
            val all=one+two+three
            for(body in all) {
                assertEquals(JsonPrimitive("flex"),body["service_tier"])
                assertEquals(JsonPrimitive("explicit"),body["prompt_cache_options"]?.jsonObject?.get("mode"))
                assertEquals(JsonPrimitive("12h"),body["prompt_cache_options"]?.jsonObject?.get("ttl"))
                assertTrue(markers(body).all { (text,marker) -> marker["ttl"]==JsonPrimitive("12h") && "<time_reminder>" !in text })
                assertTrue(rows(body).any { "context_segment=" in it.toString() })
                assertTrue(rows(body).any { "<time_reminder>" in it.toString() })
                assertEquals(all.first()["tools"],body["tools"])
            }
            fun markerTexts(body:JsonObject)=markers(body).map { it.first }
            assertTrue("default runtime must not permanently block the preceding history",
                markerTexts(one.last()).contains("Historical initial fixture"))
            assertFalse(markerTexts(one.last()).contains("First actual tool turn"))
            assertTrue(latestMarkerIndex(two.last())>=userIndex(two.last(),"First actual tool turn"))
            assertTrue(latestMarkerIndex(two.last())<userIndex(two.last(),"Second actual tool turn"))
            assertTrue(latestMarkerIndex(three.last())>=userIndex(three.last(),"Second actual tool turn"))
            assertTrue(latestMarkerIndex(three.last())<userIndex(three.last(),"Third actual tool turn"))
            assertEquals(6,toolRows(one.last()).size)
            assertEquals(toolRows(one.last()),toolRows(two.last()).take(6))
            assertEquals(toolRows(two.last()),toolRows(three.last()).take(12))
            store.update { it.copy(contextConfiguration=configuration(denyHistory=true)) }
            val blocked=request("History explicitly not cacheable",tools=false).single()
            assertTrue(rows(blocked).toString().contains("First actual tool turn"))
            assertTrue(markerTexts(blocked).none { it.contains("actual tool turn") || it=="Historical initial fixture" })
            // No live runtime/recall is in this second scenario. The same real tool agent
            // can now mark the actual user and successively completed tool-group outputs.
            actor=actor.copy(enableTimeReminder=false)
            store.update { it.copy(assistants=it.assistants.map { if(it.id==actor.id) actor else it },
                contextConfiguration=configuration()) }
            val same=request("Stable current user with tool continuation")
            assertEquals(3,same.size)
            assertTrue(markerTexts(same[0]).contains("Stable current user with tool continuation"))
            val firstGroup=toolMarkers(same[1]).last()
            assertTrue(toolMarkers(same[2]).contains(firstGroup))
            assertNotEquals(firstGroup,toolMarkers(same[2]).last())
            assertTrue(latestMarkerIndex(same[2])>latestMarkerIndex(same[1]))
            assertTrue(same.all { rows(it).none { row -> "<time_reminder>" in row.toString() } })
            assertEquals(toolRows(same[1]),toolRows(same[2]).take(toolRows(same[1]).size))
            assertTrue(same.all { body -> body["service_tier"]==JsonPrimitive("flex") &&
                markers(body).all { it.second["ttl"]==JsonPrimitive("12h") } })
            File(ctx.cacheDir,"v1260-default-runtime-cache.json").writeText(buildJsonObject {
                put("passed",true);put("externalProviderCalls",0);put("actualRequests",wire.bodies.size)
                put("toolTurns",4);put("explicitDefaultHistoryGrows",true)
                put("liveTimeUnmarked",true);put("noCacheHistoryStops",true);put("sameTurnToolGroupsGrow",true)
            }.toString())
        } finally {
            archive.deleteConversation(chat)
            store.update{prior}
            manager.registerProvider("openai",oldApi)
            wire.client.dispatcher.executorService.shutdown();wire.client.connectionPool.evictAll()
        }
    }
}

private class ChatWireFixture(private val route: String, private val model: String) {
    val bodies = mutableListOf<JsonObject>()
    var toolBatches = 0
    var clockNext = false
    private val counter = AtomicInteger()
    val client = OkHttpClient.Builder().dns(Dns { throw UnknownHostException("External DNS forbidden") })
        .addInterceptor { chain ->
            val req = chain.request()
            check(req.method == "POST" && req.header("Authorization") == "Bearer synthetic-only")
            check(req.url.host == if (route == "deepseek") "api.deepseek.com" else "api.openai.com")
            val buffer = Buffer(); checkNotNull(req.body).writeTo(buffer)
            val body = Json.parseToJsonElement(buffer.readUtf8()).jsonObject
            val step = counter.incrementAndGet()
            val batch = synchronized(bodies) { bodies.add(body); toolBatches.also { if (it > 0) toolBatches-- } }
            val calls = if (clockNext) { clockNext = false; listOf("clock") }
                else if (batch == 2) listOf("catalog", "search") else if (batch == 1) listOf("search") else emptyList()
            fun arguments(kind: String) = if (kind == "clock") "{}" else if (kind == "catalog") """{"action":"catalog"}""" else
                """{"action":"search","query":"fixture-$step"}"""
            fun function(id: String, kind: String) = buildJsonObject {
                put("type","function_call"); put("id","item-$id"); put("call_id",id)
                put("name",if (kind == "clock") "get_time_info" else "infoset_tool_directory"); put("arguments",arguments(kind))
            }
            val ids = calls.mapIndexed { i, kind -> "call-$step-$i" to kind }
            fun responseRoot() = buildJsonObject {
                put("id","fixture-$step"); put("model",model); put("status","completed")
                put("output",buildJsonArray {
                    if (calls.isEmpty()) add(buildJsonObject {
                        put("type","message"); put("content",buildJsonArray { add(buildJsonObject {
                            put("type","output_text"); put("text","fixture response")
                        }) })
                    }) else ids.forEach { (id, kind) -> add(function(id,kind)) }
                })
                if (route == "subscription") {
                    put("reasoning",buildJsonObject { put("context","all_turns") })
                    put("input_transformations",buildJsonArray {})
                }
                put("usage",buildJsonObject { put("input_tokens",1000); put("output_tokens",20)
                    put("total_tokens",1020)
                    if (route != "subscription" || step != 3) put("input_tokens_details",buildJsonObject {
                        put("cached_tokens",if (route == "subscription" && step == 2) 256 else 0)
                    })
                })
            }
            val (mime, raw) = when (route) {
                "deepseek" -> "application/json" to buildJsonObject {
                    put("id","fixture-$step"); put("model",model)
                    put("choices",buildJsonArray { add(buildJsonObject {
                        put("finish_reason",if (calls.isEmpty()) "stop" else "tool_calls")
                        put("message",buildJsonObject {
                            put("role","assistant")
                            if (calls.isEmpty()) put("content","fixture response") else {
                                put("content",JsonNull)
                                put("tool_calls",buildJsonArray { ids.forEach { (id,kind) -> add(buildJsonObject {
                                    put("id",id); put("type","function")
                                    put("function",buildJsonObject { put("name","infoset_tool_directory"); put("arguments",arguments(kind)) })
                                }) } })
                            }
                        })
                    }) })
                    put("usage",buildJsonObject { put("prompt_tokens",1000); put("completion_tokens",20)
                        put("total_tokens",1020); put("prompt_cache_hit_tokens",0) })
                }.toString()
                "api" -> "application/json" to responseRoot().toString()
                else -> "text/event-stream" to buildString {
                    fun event(type: String, fields: JsonObject) {
                        append("event: $type\ndata: ")
                        append(JsonObject(fields + ("type" to JsonPrimitive(type))))
                        append("\n\n")
                    }
                    if (route == "subscription") {
                        val reasoning = buildJsonObject {
                            put("type","reasoning"); put("id","reasoning-$step")
                            put("summary",buildJsonArray {})
                            put("encrypted_content","encrypted-fixture-$step")
                        }
                        event("response.output_item.added",buildJsonObject { put("item",reasoning) })
                        event("response.output_item.done",buildJsonObject { put("item",reasoning) })
                    }
                    if (calls.isEmpty()) {
                        event("response.output_text.delta", buildJsonObject {
                            put("item_id","text-$step"); put("content_index",0); put("delta","fixture response")
                        })
                        event("response.output_text.done", buildJsonObject { put("item_id","text-$step"); put("content_index",0) })
                    } else ids.forEach { (id,kind) ->
                        event("response.output_item.added",buildJsonObject { put("item",function(id,kind)) })
                        event("response.output_item.done",buildJsonObject { put("item",function(id,kind)) })
                    }
                    event("response.completed",buildJsonObject { put("response",responseRoot()) })
                }
            }
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type",mime).body(raw.toResponseBody(mime.toMediaType())).build()
        }.build()
}
