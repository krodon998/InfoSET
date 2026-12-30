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
import me.rerere.ai.ui.StreamChunk
import me.rerere.common.android.Logging
import me.rerere.rikkahub.data.ai.ChatRequestFactory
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
                val actor = Assistant(name="Privacy fixture",systemPrompt="Synthetic identity.",
                    enableMemory=false,autoConsolidateMemory=false,streamOutput=false,
                    recallPolicy=RecallPolicy(RecallPreferences(includeSegments=false,includeAtoms=false,
                        includeArchive=false,includeGalaxyLedgers=false,semanticRecall=false)),
                    enableTimeReminder=false,contextTokenBudget=16000,localTools=emptyList(),mcpServers=emptySet())
                settings.update { it.copy(assistants=it.assistants.filter{ a -> a.id!=actor.id }+actor,
                    assistantId=actor.id,providers=listOf(provider),chatModelId=model.id,
                    fastModelId=model.id,memoryModelId=model.id,modelRoutingPolicy=ModelRoutingPolicy()) }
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
                    if(route=="subscription") {
                        assertTrue(wire.bodies[0].toString().contains("reasoning.encrypted_content"))
                        assertTrue(wire.bodies[1].toString().contains("encrypted-fixture-1"))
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
                                assertEquals(JsonPrimitive("30m"),wire.bodies.last()["prompt_cache_options"]?.jsonObject?.get("ttl"))
                            }else assertTrue(wire.bodies.all{"prompt_cache_options" !in it})
                        }else assertTrue(wire.bodies.all{"service_tier" !in it&&"prompt_cache_options" !in it})
                        assertEquals(0,Logging.getRequestLogs().size)
                    } else {
                        assertTrue(wire.bodies.all{"store" !in it&&"service_tier" !in it&&"prompt_cache_options" !in it})
                        api.generateText(provider,input,requestedStore)
                        assertEquals(JsonPrimitive(true),wire.bodies.last()["store"])
                        assertTrue(Logging.getRequestLogs().isNotEmpty())
                    }
                    evidence[route]=buildJsonObject {
                        put("model",model.modelId)
                        put("requests",wire.bodies.size)
                        put("storeFalse",wire.bodies.count{it["store"]==JsonPrimitive(false)})
                        put("explicitStoreTrue",wire.bodies.count{it["store"]==JsonPrimitive(true)})
                        put("omittedStore",wire.bodies.count{"store" !in it})
                        put("localGenericRequestLogs",Logging.getRequestLogs().size)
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
                                    assertTrue(cause.message!!.contains(when(status){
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
}

private class PrivacyWireFixture(private val route:String,private val model:String) {
    val bodies=mutableListOf<JsonObject>()
    @Volatile var failStatus: Int? = null
    val client=OkHttpClient.Builder().dns(Dns{throw UnknownHostException("External DNS forbidden")})
        .addInterceptor(RequestLoggingInterceptor())
        .addInterceptor{ chain ->
            val req=chain.request()
            val host=if(route=="compatible")"api.deepseek.com" else "api.openai.com"
            val responses=route=="responses"||route=="subscription"
            check(req.url.scheme=="https"&&req.url.host==host&&req.url.encodedPath==
                if(responses)"/v1/responses" else "/v1/chat/completions")
            check(req.method=="POST"&&req.header("Authorization")=="Bearer synthetic-only")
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
            fun responseRoot()=buildJsonObject{
                put("id","fixture-$index");put("model",model);put("status","completed")
                if(route=="responses")put("service_tier","flex")
                put("output",buildJsonArray{add(buildJsonObject{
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
                if(route=="subscription"){
                    val reasoning=buildJsonObject{
                        put("type","reasoning");put("id","reasoning-$index");put("summary",buildJsonArray{});put("encrypted_content","encrypted-fixture-$index")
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
