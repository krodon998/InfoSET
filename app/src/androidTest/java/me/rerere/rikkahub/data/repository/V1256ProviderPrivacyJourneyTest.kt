package me.rerere.rikkahub.data.repository

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.agent.*
import me.rerere.ai.provider.*
import me.rerere.ai.provider.providers.chatgpt.ChatGPTProvider
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.core.MessageRole
import kotlin.time.Instant
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.toMetadata
import me.rerere.common.android.Logging
import me.rerere.common.android.LogEntry
import me.rerere.rikkahub.data.ai.ChatRequestFactory
import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextCachePolicy
import me.rerere.rikkahub.data.ai.defaultContextSlots
import me.rerere.rikkahub.data.ai.RequestLoggingInterceptor
import me.rerere.rikkahub.data.ai.backgroundTextGenerationParams
import me.rerere.rikkahub.data.ai.compressionTextGenerationParams
import me.rerere.rikkahub.data.datastore.SettingsStore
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
import kotlin.uuid.Uuid

/** Real serializers and ChatRequestFactory on Android; every request terminates in a local
 * interceptor at its configured URL, with DNS blocked before socket creation. No real provider. */
@RunWith(AndroidJUnit4::class)
class V1256ProviderPrivacyJourneyTest {
    @Test(timeout=150_000)
    fun actualChatAndBackgroundTextWireArePrivateOnlyForOfficialEndpoints() = runBlocking<Unit> {
        check(InstrumentationRegistry.getArguments().getString("disposableChatWire") == "yes" &&
            Build.HARDWARE in setOf("ranchu","goldfish"))
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val k = GlobalContext.get()
        val settings = k.get<SettingsStore>()
        val manager = k.get<ProviderManager>()
        val archive = k.get<ConversationRepository>()
        val factory = k.get<ChatRequestFactory>()
        val prior = settings.awaitLoaded()
        val oldApi = manager.getProvider("openai")
        val oldAccount = manager.getProvider("chatgpt")
        val previousLocalLogging = Logging.isRequestLoggingEnabled()
        val evidence = linkedMapOf<String, JsonElement>()
        try {
            for (route in listOf("responses","completions","subscription","compatible")) {
                val official = route != "compatible"
                val responses = route == "responses" || route == "subscription"
                val model = Model(modelId=if (route == "subscription") "gpt-6.3-astra" else if (route=="responses") "gpt-5.6-sol" else if (official) "gpt-5.6-luna" else "synthetic-privacy-model",
                    contextLength=32000,maxOutputTokens=4096,
                    abilities=if(route=="subscription"||route=="responses") listOf(ModelAbility.TOOL,ModelAbility.REASONING) else listOf(ModelAbility.TOOL))
                val provider: ProviderSetting = if (route=="subscription") {
                    ProviderSetting.ChatGPT(name="Synthetic account",models=listOf(model),
                        credential=OAuthCredential("synthetic-only",accountId="fixture-account"))
                } else ProviderSetting.OpenAI(name="Synthetic "+route,models=listOf(model),apiKey="synthetic-only",
                    baseUrl=if (official) "https://api.openai.com/v1" else "https://api.deepseek.com/v1",
                    useResponseApi=responses)
                val wire = PrivacyWireFixture(route, model.modelId)
                manager.registerProvider("openai",OpenAIProvider(wire.client,ctx))
                manager.registerProvider("chatgpt",ChatGPTProvider(wire.client,
                    AccountCredentialProvider { setting, _ -> checkNotNull(setting.credential) }))
                val actor = Assistant(name="Privacy fixture",systemPrompt=if(route=="responses") "Synthetic identity. ".repeat(640) else "Synthetic identity.",
                    enableMemory=false,autoConsolidateMemory=false,streamOutput=false,
                    recallPolicy=RecallPolicy(RecallPreferences(includeSegments=false,includeAtoms=false,
                        includeArchive=false,includeGalaxyLedgers=false,semanticRecall=false)),
                    enableTimeReminder=false,contextTokenBudget=16000,localTools=emptyList(),mcpServers=emptySet())
                settings.update { it.copy(assistants=it.assistants.filter{ a -> a.id!=actor.id }+actor,
                    assistantId=actor.id,providers=listOf(provider),chatModelId=model.id,
                    fastModelId=model.id,memoryModelId=model.id,modelRoutingPolicy=ModelRoutingPolicy(),
                    contextConfiguration=if(route=="responses") ContextConfiguration(slots=defaultContextSlots().map { slot ->
                        if(slot.id=="core_identity") slot.copy(cachePolicy=ContextCachePolicy.CACHEABLE) else slot
                    }) else prior.contextConfiguration) }
                // Existing generic log capture remains useful for compatible gateways, but must
                // not collect direct official prompts even when explicitly enabled globally.
                Logging.clear()
                Logging.setRequestLoggingEnabled(true)
                var chat=Conversation.ofId(Uuid.random(),assistantId=actor.id)
                    .updateCurrentMessages(listOf(UIMessage.user("First synthetic conversation turn.")))
                archive.insertConversation(chat)
                try {
                    repeat(2) { turnIndex ->
                        val turn=factory.createContext(settings.awaitLoaded(),chat)
                        val (request,hooks)=factory.createAgent(turn,chat.currentMessages,MutableStateFlow<String?>(null))
                        val result=runAgent(request,hooks).filterIsInstance<AgentEvent.Finished>().single()
                        assertEquals("fixture response",result.message.toText().trim())
                        if(turnIndex==0) {
                            chat=chat.updateCurrentMessages(chat.currentMessages+result.message+UIMessage.user("Second synthetic conversation turn."))
                            archive.updateConversation(chat)
                        }
                    }
                    assertTrue(wire.bodies[1].toString().contains("First synthetic conversation turn."))
                    assertTrue(wire.bodies[1].toString().contains("Second synthetic conversation turn."))
                    if(responses) {
                        assertTrue(wire.bodies[0].toString().contains("reasoning.encrypted_content"))
                        assertTrue(wire.bodies[1].toString().contains(if(route=="subscription")"encrypted-fixture-1" else "encrypted-responses-fixture-1"))
                    }
                    val api=manager.getProviderByType(provider)
                    val background=backgroundTextGenerationParams(model,Uuid.random())
                    val compression=compressionTextGenerationParams(model,Uuid.random(),me.rerere.ai.core.ReasoningLevel.AUTO,1000)
                    val input=listOf(UIMessage.system("Synthetic background contract."),UIMessage.user("Synthetic source."))
                    val backgroundResult=api.generateText(provider,input,background)
                    assertEquals("fixture response",backgroundResult.message.toText().trim())
                    if(route=="responses"||route=="completions"){
                        assertEquals("flex",backgroundResult.usage?.serviceTier)
                        assertEquals(true,backgroundResult.usage?.cacheReadReported)
                        assertEquals(true,backgroundResult.usage?.cacheWriteReported)
                        assertEquals(0,backgroundResult.usage?.cachedTokens)
                    }
                    assertEquals("fixture response",api.generateText(provider,input,compression).message.toText().trim())
                    val short = if (route=="responses") background.copy(model=background.model.copy(officialPromptCacheTtl=me.rerere.ai.provider.providers.openai.OfficialOpenAICacheTtl.SHORT)) else background
                    val stream=api.streamText(provider,input,short).toList()
                    assertTrue(stream.any{it is StreamChunk.Finish})
                    assertEquals(5,wire.bodies.size)
                    val beforeConflict=wire.bodies.size
                    val requestedStore=background.copy(customBody=listOf(CustomBody("store",JsonPrimitive(true))))
                    if(official) {
                        val nonstream=runCatching{api.generateText(provider,input,requestedStore)}.exceptionOrNull()
                        assertTrue(nonstream is IllegalArgumentException && nonstream.message!!.contains("store"))
                        val streaming=runCatching{api.streamText(provider,input,requestedStore).toList()}.exceptionOrNull()
                        assertTrue(streaming is IllegalArgumentException && streaming.message!!.contains("store"))
                        if(responses) {
                            val stateful=background.copy(customBody=listOf(CustomBody("previous_response_id",JsonPrimitive("fixture"))))
                            assertTrue(runCatching{api.generateText(provider,input,stateful)}.exceptionOrNull() is IllegalArgumentException)
                        }
                        assertEquals(beforeConflict,wire.bodies.size)
                        assertTrue(wire.bodies.all{it["store"]==JsonPrimitive(false)})
                        if(route=="responses"||route=="completions") {
                            assertTrue(wire.bodies.all{it["service_tier"]==JsonPrimitive("flex")})
                            if(route=="responses"){
                                assertTrue(wire.bodies.take(4).all{it["prompt_cache_options"]?.jsonObject?.get("ttl")==JsonPrimitive("12h")})
                                // Exercise the actual app context projection, official model default,
                                // and final body; request-level ttl alone cannot prove marker inheritance.
                                for (chatBody in wire.bodies.take(2)) {
                                    assertEquals(JsonPrimitive("explicit"), chatBody["prompt_cache_options"]?.jsonObject?.get("mode"))
                                    val markers = chatBody["input"]!!.jsonArray.flatMap { item ->
                                        (item.jsonObject["content"] as? JsonArray).orEmpty().mapNotNull { entry ->
                                            entry.jsonObject["prompt_cache_breakpoint"]
                                        }
                                    }
                                    assertTrue("actual context opt-in marker missing", markers.isNotEmpty())
                                    assertTrue("generic context must inherit 12h", markers.all { it.jsonObject["ttl"] == JsonPrimitive("12h") })
                                }
                                assertEquals(JsonPrimitive("30m"),wire.bodies.last()["prompt_cache_options"]?.jsonObject?.get("ttl"))
                            }else assertTrue(wire.bodies.all{"prompt_cache_options" !in it})
                        }else assertTrue(wire.bodies.all{"service_tier" !in it&&"prompt_cache_options" !in it})
                        val modelLogs=Logging.getRequestLogs().filterNot(::isPublicCatalogRead)
                        assertEquals("unexpected non-catalog request log for $route",0,modelLogs.size)
                    } else {
                        assertTrue(wire.bodies.all{"store" !in it&&"service_tier" !in it&&"prompt_cache_options" !in it})
                        api.generateText(provider,input,requestedStore)
                        assertEquals(JsonPrimitive(true),wire.bodies.last()["store"])
                        assertTrue(Logging.getRequestLogs().any { !isPublicCatalogRead(it) && it.url=="https://api.deepseek.com/v1/chat/completions" && it.method=="POST" && it.requestBody?.contains("Synthetic")==true })
                    }
                    evidence[route]=buildJsonObject {
                        put("model",model.modelId)
                        put("requests",wire.bodies.size)
                        put("storeFalse",wire.bodies.count{it["store"]==JsonPrimitive(false)})
                        put("explicitStoreTrue",wire.bodies.count{it["store"]==JsonPrimitive(true)})
                        put("omittedStore",wire.bodies.count{"store" !in it})
                        val logs=Logging.getRequestLogs()
                        put("localGenericRequestLogs",logs.count { !isPublicCatalogRead(it) })
                        put("unrelatedPublicCatalogLogs",logs.count(::isPublicCatalogRead))
                        put("statefulRejectedBeforeDispatch",official)
                    }
                    if(official){
                        val baseline=wire.bodies.size
                        val solParams=background.copy(model=background.model.copy(modelId="gpt-5.6-sol",abilities=listOf(ModelAbility.TOOL,ModelAbility.REASONING)))
                        val modes=if(route=="subscription") listOf(background) else listOf(solParams, solParams.copy(
                            model=solParams.model.copy(officialProcessingTier=me.rerere.ai.provider.providers.openai.OfficialOpenAITier.STANDARD)))
                        for((modeIndex, failureParams) in modes.withIndex()){
                            val from=wire.bodies.size
                            for(status in listOf(400,401,403,404,429,503)){
                                wire.failStatus=status
                                val errors=listOf(runCatching{api.generateText(provider,input,failureParams)}.exceptionOrNull(),
                                    runCatching{api.streamText(provider,input,failureParams).toList()}.exceptionOrNull())
                                errors.forEach{ e ->
                                    val cause=generateSequence(requireNotNull(e)){it.cause}.filterIsInstance<me.rerere.ai.provider.providers.openai.OfficialTextHttpFailure>().single()
                                    assertEquals(status,cause.statusCode)
                                    assertEquals(when(status){429->"rate_limit_exceeded";403->"insufficient_permissions";else->null},cause.safeErrorCode)
                                    assertTrue(cause.message!!.contains("HTTP $status"))
                                    assertTrue("$route mode=$modeIndex HTTP $status safe message: ${cause.message}", cause.message!!.contains(when(status){
                                        400 -> "模型、处理档位和接口参数"
                                        401 -> "密钥、项目权限与模型权限"
                                        403 -> "api.responses.write"
                                        404 -> "模型及接口"
                                        429 -> "限额、余额或容量"
                                        else -> "服务暂不可用"
                                    }))
                                    assertEquals(if(status==403) "api.responses.write" else null,cause.missingScope)
                                    assertFalse(e.toString().contains("PRIVATE-FIXTURE"))
                                    assertFalse(cause.toString().contains("PRIVATE-FIXTURE"))
                                    if(route!="subscription"&&modeIndex==0) assertTrue(e is me.rerere.ai.provider.providers.openai.DiscountedProcessingException && e.message!!.contains("HTTP $status"))
                                    else assertFalse(e is me.rerere.ai.provider.providers.openai.DiscountedProcessingException)
                                }
                            }
                            assertEquals(from+12,wire.bodies.size) // no automatic charge or tier fallback
                            if(route!="subscription") assertTrue(wire.bodies.drop(from).all{it["model"]==JsonPrimitive("gpt-5.6-sol") && it["service_tier"]==JsonPrimitive(if(modeIndex==0)"flex"else"default")})
                        }
                        wire.failStatus=null
                        assertEquals(baseline+12*modes.size,wire.bodies.size)
                        evidence[route]=JsonObject(evidence.getValue(route).jsonObject+("safeHttpFailureRequests" to JsonPrimitive(12*modes.size)))
                        if(route=="responses"){
                            val before=wire.bodies.size
                            for((modeIndex, mode) in modes.withIndex()){
                                val full=mode.copy(model=mode.model.copy(tools=setOf(BuiltInTools.Search)),
                                    temperature=0.5f,topP=1f,reasoningLevel=me.rerere.ai.core.ReasoningLevel.MAX)
                                for(event in listOf("response.failed","error")){
                                    wire.successTransportError=event
                                    val errors=if(event=="response.failed") listOf(
                                        runCatching{api.generateText(provider,input,full)}.exceptionOrNull(),
                                        runCatching{api.streamText(provider,input,full).toList()}.exceptionOrNull())
                                        else listOf(runCatching{api.streamText(provider,input,full).toList()}.exceptionOrNull())
                                    errors.forEach{ e ->
                                        val cause=generateSequence(requireNotNull(e)){it.cause}
                                            .filterIsInstance<me.rerere.ai.provider.providers.openai.OfficialResponsesFailure>().single()
                                        assertEquals(event,cause.event)
                                        assertEquals(if(event=="response.failed")"invalid_encrypted_content" else "unsupported_parameter",cause.safeErrorCode)
                                        assertEquals(if(event=="response.failed")"input[401].encrypted_content" else "top_p",cause.safeParam)
                                        assertFalse(cause.message!!.contains("HTTP"))
                                        assertFalse(cause.message!!.contains("PRIVATE-FIXTURE"))
                                        assertFalse(e.toString().contains("PRIVATE-FIXTURE"))
                                        if(modeIndex==0) assertTrue(e is me.rerere.ai.provider.providers.openai.DiscountedProcessingException &&
                                            e.message!!.contains(event))
                                        else assertTrue(e is me.rerere.ai.provider.providers.openai.OfficialResponsesFailure)
                                    }
                                }
                            }
                            wire.successTransportError=null
                            assertEquals(before+6,wire.bodies.size)
                            wire.bodies.drop(before).forEach{
                                assertEquals(JsonPrimitive("max"),it["reasoning"]?.jsonObject?.get("effort"))
                                assertEquals(JsonPrimitive("web_search"),it["tools"]?.jsonArray?.single()?.jsonObject?.get("type"))
                                assertFalse("temperature" in it || "top_p" in it)
                                assertEquals(JsonPrimitive(false),it["store"])
                                assertEquals(JsonPrimitive("12h"),it["prompt_cache_options"]?.jsonObject?.get("ttl"))
                            }
                            evidence[route]=JsonObject(evidence.getValue(route).jsonObject+("http200ErrorRequests" to JsonPrimitive(6)))
                        }
                    }
                } finally {
                    archive.deleteConversation(chat)
                    wire.client.dispatcher.executorService.shutdown()
                    wire.client.connectionPool.evictAll()
                }
            }
            File(ctx.cacheDir,"v1256-provider-privacy.json").writeText(buildJsonObject{
                put("passed",true);put("externalProviderCalls",0);put("routes",JsonObject(evidence))
            }.toString())
        } finally {
            Logging.clear();Logging.setRequestLoggingEnabled(previousLocalLogging)
            settings.update{prior}
            manager.registerProvider("openai",oldApi)
            manager.registerProvider("chatgpt",oldAccount)
        }
    }
    @Test(timeout=100_000)
    fun opaqueOriginSurvivesTierSwitchButNeverCrossesCredentials() = runBlocking<Unit> {
        check(InstrumentationRegistry.getArguments().getString("disposableChatWire")=="yes" && Build.HARDWARE in setOf("ranchu","goldfish"))
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val sol=Model(modelId="gpt-5.6-sol",abilities=listOf(ModelAbility.REASONING,ModelAbility.TOOL))
        val luna=sol.copy(modelId="gpt-5.6-luna")
        val keyProvider=ProviderSetting.OpenAI(name="synthetic Direct Sol",baseUrl="https://api.openai.com/v1",useResponseApi=true,
            apiKey="synthetic-only",models=listOf(sol,luna))
        val subscription=ProviderSetting.ChatGPT(name="synthetic subscription",models=listOf(luna),
            credential=OAuthCredential("synthetic-only",accountId="first-account"))
        val subscription2=subscription.copy(credential=OAuthCredential("synthetic-only",accountId="second-account"))
        val directWire=PrivacyWireFixture("responses",sol.modelId)
        val accountWire=PrivacyWireFixture("subscription",luna.modelId)
        val changedKeyWire=PrivacyWireFixture("responses",sol.modelId,expectedKey="synthetic-other")
        val direct=OpenAIProvider(directWire.client,ctx)
        val account=ChatGPTProvider(accountWire.client,AccountCredentialProvider{ setting,_ -> checkNotNull(setting.credential) })
        val changedKey=OpenAIProvider(changedKeyWire.client,ctx)
        val base=TextGenerationParams(model=sol)
        val visible="legacy visible text survives"
        val legacy=UIMessage(role=me.rerere.ai.core.MessageRole.ASSISTANT,parts=listOf(
            me.rerere.ai.ui.UIMessagePart.Reasoning(reasoning="",metadata=me.rerere.ai.ui.OpenAIReasoningMetadata(
                reasoningId="legacy-id",encryptedContent="legacy-opaque-fixture").toMetadata()),
            me.rerere.ai.ui.UIMessagePart.Text(visible)
        ))
        var history=listOf(UIMessage.user("Synthetic original user request."),legacy,UIMessage.user("First covered turn."))
        fun addTurn(result:TextGenerationResult, text:String){
            val durable=Json.encodeToString(UIMessage.serializer(),result.message)
            val persisted=Json.decodeFromString(UIMessage.serializer(),durable)
            history=history+persisted+UIMessage.user(text)
        }
        fun bodyContains(body:JsonObject, token:String)=body.toString().contains(token)
        fun assertSafe(body:JsonObject){
            assertTrue(bodyContains(body,visible))
            assertFalse(bodyContains(body,"legacy-opaque-fixture"))
            assertFalse(bodyContains(body,"response_origin_scope"))
            assertFalse(bodyContains(body,"synthetic-only"))
            assertFalse(bodyContains(body,"synthetic-other"))
            assertFalse(bodyContains(body,"first-account"))
            assertFalse(bodyContains(body,"second-account"))
        }
        try{
            // Same main timeline: subscription → Sol Standard → Sol Flex → Luna using same key
            // → Sol Standard → subscription (same account) → another account → rotated API key.
            addTurn(account.generateText(subscription,history,base.copy(model=luna)),"Now use Sol on a direct key.")
            assertSafe(accountWire.bodies.last())
            assertTrue(history.toString().contains("encrypted-fixture-1"))
            val standard=base.copy(model=sol.copy(officialProcessingTier=me.rerere.ai.provider.providers.openai.OfficialOpenAITier.STANDARD))
            addTurn(direct.generateText(keyProvider,history,standard),"Switch tier to Flex.")
            assertSafe(directWire.bodies.last())
            assertFalse(bodyContains(directWire.bodies.last(),"encrypted-fixture-1"))
            addTurn(direct.generateText(keyProvider,history,base),"Switch to same-key Luna.")
            assertSafe(directWire.bodies.last())
            assertTrue(bodyContains(directWire.bodies.last(),"encrypted-responses-fixture-1"))
            addTurn(direct.generateText(keyProvider,history,base.copy(model=luna)),"Back to Sol standard.")
            assertTrue(bodyContains(directWire.bodies.last(),"encrypted-responses-fixture-2"))
            addTurn(direct.generateText(keyProvider,history,standard),"Return to the same subscription account.")
            assertTrue(bodyContains(directWire.bodies.last(),"encrypted-responses-fixture-3"))
            addTurn(account.generateText(subscription,history,base.copy(model=luna)),"Switch subscription account.")
            assertSafe(accountWire.bodies.last())
            assertTrue(bodyContains(accountWire.bodies.last(),"encrypted-fixture-1"))
            assertFalse(bodyContains(accountWire.bodies.last(),"encrypted-responses-fixture"))
            account.generateText(subscription2,history,base.copy(model=luna))
            assertSafe(accountWire.bodies.last())
            assertFalse(bodyContains(accountWire.bodies.last(),"encrypted-fixture-"))
            changedKey.generateText(keyProvider.copy(apiKey="synthetic-other"),history,standard)
            assertSafe(changedKeyWire.bodies.last())
            assertFalse(bodyContains(changedKeyWire.bodies.last(),"encrypted-responses-fixture"))
            assertTrue(history.toString().contains("encrypted-fixture-1"))
            assertTrue(history.toString().contains("encrypted-responses-fixture-3"))
            assertTrue(history.toString().contains("legacy-opaque-fixture")) // the local archive remains intact
        }finally{
            listOf(directWire,accountWire,changedKeyWire).forEach{it.client.dispatcher.executorService.shutdown();it.client.connectionPool.evictAll()}
        }
    }

}

/** Isolate process-global request logging from the privacy journey. */
@RunWith(AndroidJUnit4::class)
class V1257HistoricalToolCacheJourneyTest {
    @Test(timeout=120_000)
    fun completedPersistedToolDialogueRetainsOriginalWireAndGrowingExplicitUserMarkers() = runBlocking<Unit> {
        check(InstrumentationRegistry.getArguments().getString("disposableChatWire")=="yes" && Build.HARDWARE in setOf("ranchu","goldfish"))
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val k = GlobalContext.get()
        val settings = k.get<SettingsStore>()
        val manager = k.get<ProviderManager>()
        val archive = k.get<ConversationRepository>()
        val factory = k.get<ChatRequestFactory>()
        val prior = settings.awaitLoaded()
        val oldApi = manager.getProvider("openai")
        val model = Model(modelId="gpt-5.6-sol", contextLength=32000, maxOutputTokens=4096,
            abilities=listOf(ModelAbility.TOOL, ModelAbility.REASONING))
        val provider = ProviderSetting.OpenAI(name="Synthetic tools", models=listOf(model), apiKey="synthetic-only",
            baseUrl="https://api.openai.com/v1", useResponseApi=true)
        val wire=PrivacyWireFixture("responses",model.modelId)
        manager.registerProvider("openai",OpenAIProvider(wire.client,ctx))
        val actor = Assistant(name="Historical tools fixture",systemPrompt="Synthetic stable identity. ".repeat(600),
            enableMemory=false,autoConsolidateMemory=false,streamOutput=false,enableTimeReminder=false,contextTokenBudget=16000,
            recallPolicy=RecallPolicy(RecallPreferences(includeSegments=false,includeAtoms=false,includeArchive=false,
                includeGalaxyLedgers=false,semanticRecall=false)),localTools=emptyList(),mcpServers=emptySet())
        try {
            settings.update { it.copy(assistants=it.assistants.filter{ a -> a.id!=actor.id }+actor,
                assistantId=actor.id,providers=listOf(provider),chatModelId=model.id,fastModelId=model.id,memoryModelId=model.id,
                modelRoutingPolicy=ModelRoutingPolicy(),contextConfiguration=ContextConfiguration(slots=defaultContextSlots().map { slot ->
                    when(slot.id) {
                        "core_identity", "recent_raw" -> slot.copy(enabled=true,cachePolicy=ContextCachePolicy.CACHEABLE)
                        "current_user_message" -> slot
                        // A deliberately stable historical prefix. The full-chat journey independently
                        // covers runtime guidance, live clocks and recall revocation.
                        else -> slot.copy(enabled=false)
                    }
                })) }
            val instant=Instant.parse("2026-01-01T00:00:00Z")
            val tool=UIMessagePart.Tool("fixture-history-call","fixture_read","{}",listOf(UIMessagePart.Text("original stored tool output")),
                ToolApprovalState.Approved,startedAt=instant,finishedAt=instant)
            for (completed in listOf(true,false)) {
                var chat=Conversation.ofId(Uuid.random(),assistantId=actor.id).updateCurrentMessages(listOf(
                    UIMessage.user("Historical question with tool."),
                    UIMessage(role=MessageRole.ASSISTANT,parts=listOf(if(completed) tool else tool.copy(finishedAt=null),
                        UIMessagePart.Text("Historical final answer."))),
                    UIMessage.user("Historical question after tool."),UIMessage.assistant("Historical subsequent answer."),
                    UIMessage.user("Live fixture turn 0")))
                archive.insertConversation(chat)
                val start=wire.bodies.size
                try {
                    repeat(3) { i ->
                        val turn=factory.createContext(settings.awaitLoaded(),chat)
                        val(request,hooks)=factory.createAgent(turn,chat.currentMessages,MutableStateFlow<String?>(null))
                        val observedHooks=object:AgentHooks by hooks {
                            override suspend fun prepareStep(messages:List<UIMessage>): StepRequest {
                                val step=hooks.prepareStep(messages)
                                val projected=step.messages.flatMap { it.parts }.filterIsInstance<UIMessagePart.Tool>()
                                    .single { it.toolCallId=="fixture-history-call" }
                                assertEquals("historical scope missing",me.rerere.ai.ui.PromptCacheDirective.INHERIT_REQUEST_TTL,projected.promptCacheDirective)
                                assertEquals(completed,projected.finishedAt!=null)
                                return step
                            }
                        }
                        val result=runAgent(request,observedHooks).filterIsInstance<AgentEvent.Finished>().single()
                        assertEquals("fixture response",result.message.toText().trim())
                        chat=chat.updateCurrentMessages(chat.currentMessages+result.message+UIMessage.user("Live fixture turn "+(i+1)))
                        archive.updateConversation(chat)
                    }
                    val bodies=wire.bodies.drop(start)
                    assertEquals(3,bodies.size)
                    fun tools(b:JsonObject)=b.getValue("input").jsonArray.filter { row ->
                        row.jsonObject["type"] in setOf(JsonPrimitive("function_call"),JsonPrimitive("function_call_output"))
                    }.map { item ->
                        val row=item.jsonObject
                        val output=row["output"] as? JsonArray
                        if(output==null) row else JsonObject(row+("output" to JsonPrimitive(output.joinToString("\n") {
                            it.jsonObject.getValue("text").jsonPrimitive.content
                        })))
                    }
                    fun endpoints(b:JsonObject)=b.getValue("input").jsonArray.flatMap { row ->
                        (row.jsonObject["content"] as? JsonArray).orEmpty().mapNotNull { entry ->
                            if("prompt_cache_breakpoint" in entry.jsonObject) entry.jsonObject["text"]?.jsonPrimitive?.content else null
                        }
                    }
                    assertEquals(2,tools(bodies.first()).size)
                    for((i,body) in bodies.withIndex()) {
                        assertEquals(tools(bodies.first()),tools(body))
                        assertEquals(bodies.first()["tools"],body["tools"])
                        assertTrue(tools(body).any { it.jsonObject["output"]==JsonPrimitive("original stored tool output") })
                        if(completed) {
                            if(i==0) assertTrue(endpoints(body).contains("Historical question after tool."))
                            assertTrue("completed history reaches current user turn=$i",endpoints(body).contains("Live fixture turn "+i))
                            if(i>0) assertTrue("prior user remains an explicit endpoint",endpoints(body).contains("Live fixture turn "+(i-1)))
                        } else {
                            assertFalse(endpoints(body).contains("Historical question after tool."))
                            assertFalse(endpoints(body).contains("Live fixture turn "+i))
                        }
                    }
                } finally { archive.deleteConversation(chat) }
            }
        } finally {
            settings.update{prior}
            manager.registerProvider("openai",oldApi)
            wire.client.dispatcher.executorService.shutdown()
            wire.client.connectionPool.evictAll()
        }
    }

}

/** The app's asynchronous public catalog refresh can complete during the synthetic model
 * journey. Only this exact bodyless, credentialless GET is unrelated to model prompt privacy. */
private fun isPublicCatalogRead(log: LogEntry.RequestLog): Boolean =
    log.url=="https://models.dev/api.json" && log.method=="GET" && log.requestBody==null &&
        log.requestHeaders.keys.none { key -> key.lowercase() in setOf(
            "authorization","proxy-authorization","cookie","set-cookie","x-api-key","x-goog-api-key") }

private class PrivacyWireFixture(private val route:String,private val model:String,private val expectedKey:String="synthetic-only") {
    val bodies=mutableListOf<JsonObject>()
    @Volatile var failStatus: Int? = null
    @Volatile var successTransportError: String? = null
    val client=OkHttpClient.Builder().dns(Dns{throw UnknownHostException("External DNS forbidden")})
        .addInterceptor(RequestLoggingInterceptor())
        .addInterceptor{ chain ->
            val req=chain.request()
            val host=if(route=="compatible")"api.deepseek.com" else "api.openai.com"
            val responses=route=="responses"||route=="subscription"
            check(req.url.scheme=="https"&&req.url.host==host&&req.url.encodedPath==
                if(responses)"/v1/responses" else "/v1/chat/completions")
            check(req.method=="POST"&&req.header("Authorization")=="Bearer $expectedKey")
            val buf=Buffer();checkNotNull(req.body).writeTo(buf)
            val body=Json.parseToJsonElement(buf.readUtf8()).jsonObject
            val index=synchronized(bodies){bodies.add(body);bodies.size}
            val stream=body["stream"]?.jsonPrimitive?.booleanOrNull==true
            failStatus?.let { status ->
                val code=when(status){429->"rate_limit_exceeded";403->"insufficient_permissions";else->"private-fixture-code"}
                val scopeMessage=if(status==403) "Missing scopes: api.responses.write. " else ""
                return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(status).message("Fixture failure")
                    .header("Content-Type","application/json").body("""{"error":{"code":"$code","message":"${scopeMessage}PRIVATE-FIXTURE-PAYLOAD"}}""".toResponseBody("application/json".toMediaType())).build()
            }
            successTransportError?.let { event ->
                val err=if(event=="response.failed") """{"code":"invalid_encrypted_content","param":"input[401].encrypted_content","message":"PRIVATE-FIXTURE-PAYLOAD"}"""
                    else """{"code":"unsupported_parameter","param":"top_p","message":"PRIVATE-FIXTURE-PAYLOAD"}"""
                val failed="""{"status":"failed","error":$err,"usage":null,"output":[]}"""
                val mime=if(stream)"text/event-stream" else "application/json"
                val raw=if(!stream) failed else if(event=="response.failed") "event: response.failed\ndata: "+"""{"type":"response.failed","response":$failed}"""+"\n\n"
                    else "event: error\ndata: "+"""{"type":"error","error":$err}"""+"\n\n"
                return@addInterceptor Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("Fixture failed event")
                    .header("Content-Type",mime).body(raw.toResponseBody(mime.toMediaType())).build()
            }
            fun responseRoot()=buildJsonObject{
                put("id","fixture-$index");put("model",model);put("status","completed")
                if(route=="responses")put("service_tier","flex")
                put("output",buildJsonArray{
                    if(responses)add(buildJsonObject{
                        put("type","reasoning");put("id","reasoning-$route-$index");put("summary",buildJsonArray{});put("encrypted_content",if(route=="subscription")"encrypted-fixture-$index"else"encrypted-$route-fixture-$index")
                    })
                    add(buildJsonObject{
                    put("type","message");put("content",buildJsonArray{add(buildJsonObject{
                        put("type","output_text");put("text","fixture response")
                    })})
                })})
                put("usage",buildJsonObject{put("input_tokens",100);put("output_tokens",10);put("total_tokens",110)
                    put("input_tokens_details",buildJsonObject{put("cached_tokens",0);put("cache_write_tokens",0)})})
            }
            fun cc(delta:Boolean, finish:Boolean=false)=buildJsonObject{
                put("id","fixture-$index");put("model",model);if(route=="completions")put("service_tier","flex");put("choices",buildJsonArray{add(buildJsonObject{
                    put("index",0);put("finish_reason",if(finish||!delta)JsonPrimitive("stop")else JsonNull)
                    put(if(delta)"delta" else "message",buildJsonObject{
                        put("role","assistant");if(!finish)put("content","fixture response")
                    })
                })})
                put("usage",buildJsonObject{put("prompt_tokens",100);put("completion_tokens",10);put("total_tokens",110)
                    if(route=="completions")put("prompt_tokens_details",buildJsonObject{put("cached_tokens",0);put("cache_write_tokens",0)})})
            }
            val mime=if(stream)"text/event-stream" else "application/json"
            val raw=if(!stream) {
                if(responses)responseRoot().toString()else cc(false).toString()
            } else if(responses)buildString{
                fun event(type:String,fields:JsonObject){
                    append("event: $type\ndata: ");append(JsonObject(fields+("type" to JsonPrimitive(type))));append("\n\n")
                }
                if(responses){
                    val reasoning=buildJsonObject{
                        put("type","reasoning");put("id","reasoning-$route-$index");put("summary",buildJsonArray{});put("encrypted_content",if(route=="subscription")"encrypted-fixture-$index"else"encrypted-$route-fixture-$index")
                    }
                    event("response.output_item.added",buildJsonObject{put("item",reasoning)})
                    event("response.output_item.done",buildJsonObject{put("item",reasoning)})
                }
                event("response.output_text.delta",buildJsonObject{put("item_id","text-$index");put("content_index",0);put("delta","fixture response")})
                event("response.output_text.done",buildJsonObject{put("item_id","text-$index");put("content_index",0)})
                event("response.completed",buildJsonObject{put("response",responseRoot())})
            } else "data: "+cc(true).toString()+"\n\ndata: "+cc(true,true).toString()+"\n\ndata: [DONE]\n\n"
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .header("Content-Type",mime).body(raw.toResponseBody(mime.toMediaType())).build()
        }.build()
}
