package me.rerere.ai.provider.providers.openai

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.onFailure
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.VaultToolRequest
import me.rerere.ai.core.carriesVaultTools
import me.rerere.ai.core.hasDirectory
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.providers.PartGroup
import me.rerere.ai.provider.providers.groupPartsByToolBoundary
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.registry.ModelRegistry
import me.rerere.ai.ui.OpenAIReasoningMetadata
import me.rerere.ai.ui.ReasoningType
import me.rerere.ai.ui.ServerToolMetadata
import me.rerere.ai.ui.ServerToolProtocol
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.metadataAs
import me.rerere.ai.ui.toMetadata
import me.rerere.ai.util.KeyRoulette
import me.rerere.ai.util.configureReferHeaders
import me.rerere.ai.util.configureSessionHeaders
import me.rerere.ai.util.encodeBase64
import me.rerere.ai.util.json
import me.rerere.ai.util.logRequestBody
import me.rerere.ai.util.mergeCustomBody
import me.rerere.ai.util.mergeCustomHeaders
import me.rerere.ai.util.parseErrorDetail
import me.rerere.ai.util.stringSafe
import me.rerere.common.http.await
import me.rerere.common.http.jsonObjectOrNull
import me.rerere.common.http.jsonPrimitiveOrNull
import me.rerere.common.http.sse.newEventSource
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import me.rerere.ai.provider.MemorySingleDispatch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import kotlin.time.Clock

private const val TAG = "ResponseAPI"

/**
 * Responses API 请求的目标：发往哪里、怎么鉴权，以及该网关对请求体的特殊要求（[capabilities]）。
 *
 * OpenAI 兼容提供商由 [ProviderSetting.OpenAI] 生成；地址写死的账号型提供商各自构造。
 */
internal class ResponsesEndpoint(
    val url: String,
    val capabilities: ResponseProviderCapabilities = ResponseProviderCapabilities(),
    val explicitPromptCacheSupported: Boolean = false,
    val cacheObservationProvider: ProviderSetting.OpenAI? = null,
    // 构建请求时调用，负责请求头和鉴权；可挂起，以便先刷新 token
    val configureRequest: suspend Request.Builder.() -> Unit,
)

class ResponseAPI(
    private val client: OkHttpClient,
    private val keyRoulette: KeyRoulette = KeyRoulette.default()
) : OpenAIImpl {
    private val memoryTransport by lazy { MemorySingleDispatch.create(client) }
    override suspend fun generateText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): TextGenerationResult = generateText(providerSetting.toResponsesEndpoint(params), messages, params)

    override suspend fun streamText(
        providerSetting: ProviderSetting.OpenAI,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): Flow<StreamChunk> = streamText(providerSetting.toResponsesEndpoint(params), messages, params)

    private fun ProviderSetting.OpenAI.toResponsesEndpoint(params: TextGenerationParams) = ResponsesEndpoint(
        url = "$baseUrl$responsesPath",
        capabilities = resolveResponseProviderCapabilities(baseUrl.toHttpUrl().host),
        explicitPromptCacheSupported = baseUrl.trimEnd('/') == "https://api.openai.com/v1" && responsesPath == "/responses",
        cacheObservationProvider = this.takeIf { baseUrl.trimEnd('/') == "https://api.openai.com/v1" && responsesPath == "/responses" },
        configureRequest = {
            val selectedKey = keyRoulette.next(apiKey, id.toString())
            val effectiveHeaders = mergeCustomHeaders(params.customHeaders)
            headers(effectiveHeaders)
            val route = "$baseUrl$responsesPath"
            tag(ResponsesOpaqueScope::class.java, responsesOpaqueScope(route, id.toString(), selectedKey, effectiveHeaders,
                compatibleModel = params.model.modelId.takeUnless { route.toHttpUrl().isDirectOfficialOpenAITextEndpoint() }))
            addHeader("Authorization", "Bearer $selectedKey")
            configureReferHeaders(baseUrl)
            configureSessionHeaders(baseUrl, params.sessionId)
        },
    )

    internal suspend fun generateText(
        endpoint: ResponsesEndpoint,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): TextGenerationResult = withContext(Dispatchers.IO) {
        // Fail local privacy conflicts before any account credential refresh or key selection.
        JsonObject(params.customBody.associate { it.key to it.value }).withOfficialTextPrivacy(endpoint.url.toHttpUrl())
        val protectedPayload = carriesVaultTools(params.tools, messages)
        val suppressLogging = protectedPayload || params.tools.hasDirectory() ||
            endpoint.url.toHttpUrl().isDirectOfficialOpenAITextEndpoint()
        val builder = Request.Builder()
            .tag(VaultToolRequest::class.java, if (protectedPayload || params.tools.hasDirectory()) VaultToolRequest else null)
            .url(endpoint.url)
            .apply { endpoint.configureRequest(this) }
        val preparedScope = builder.build().tag(ResponsesOpaqueScope::class.java)
        val replayCapabilities = endpoint.capabilities.copy(
            enforceOpaqueReplayScope = preparedScope != null,
            opaqueReplayScope = preparedScope?.value,
        )
        val requestBody = buildRequestBody(
            capabilities = replayCapabilities,
            messages = messages,
            params = params,
            stream = false,
            explicitPromptCacheSupported = endpoint.explicitPromptCacheSupported,
        ).withOfficialTextPrivacy(endpoint.url.toHttpUrl())
        val request = builder
            .post(json.encodeToString(requestBody).toRequestBody("application/json".toMediaType()))
            .addHeader("Content-Type", "application/json")
            .build()

        if (!suppressLogging) logRequestBody(TAG, "generateText") { json.encodeToString(requestBody) }

        // await() waits for the response headers; reading the body can still block.
        // Invalidate old evidence before a new real dispatch, including failures and misses.
        if (endpoint.cacheObservationProvider != null) params.sessionId?.let(PromptCacheReadObservations::clearWindow)
        (if (params.singleDispatch) memoryTransport else client).newCall(request).await().use { response ->
            if (!response.isSuccessful) {
                if (request.url.isDirectOfficialOpenAITextEndpoint()) throw response.officialTextHttpFailure()
                if (protectedPayload) throw java.io.IOException("Provider request failed (${response.code})")
                throw Exception("Failed to get response: ${response.code} ${response.body.string()}")
            }

            runCatching { params.wirePrefixCapture?.observe(requestBody, request, response.request, protectedPayload) }
            val bodyStr = response.body.string()
            if (!suppressLogging) Log.i(TAG, "generateText: $bodyStr")
            val bodyJson = json.parseToJsonElement(bodyStr).jsonObject
            runCatching { params.wirePrefixCapture?.observeResponseMetadata(bodyJson) }
            if (request.url.isDirectOfficialOpenAITextEndpoint()) bodyJson.checkOfficialResponseStatus()
            parseResponseOutput(bodyJson, response.request.tag(ResponsesOpaqueScope::class.java)?.value.takeIf { response.request.url == request.url }).also { result ->
                endpoint.cacheObservationProvider?.let { provider ->
                    runCatching { PromptCacheReadObservations.observe(provider, params, requestBody, result.model,
                        result.modelEvidenceSource, result.usage, result.finishReason, System.currentTimeMillis()) }
                }
            }
        }
    }

    internal fun streamText(
        endpoint: ResponsesEndpoint,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): Flow<StreamChunk> = callbackFlow {
        // Fail local privacy conflicts before any account credential refresh or key selection.
        JsonObject(params.customBody.associate { it.key to it.value }).withOfficialTextPrivacy(endpoint.url.toHttpUrl())
        val protectedPayload = carriesVaultTools(params.tools, messages)
        val suppressLogging = protectedPayload || params.tools.hasDirectory() ||
            endpoint.url.toHttpUrl().isDirectOfficialOpenAITextEndpoint()
        val builder = Request.Builder()
            .tag(VaultToolRequest::class.java, if (protectedPayload || params.tools.hasDirectory()) VaultToolRequest else null)
            .url(endpoint.url)
            .apply { endpoint.configureRequest(this) }
        val preparedScope = builder.build().tag(ResponsesOpaqueScope::class.java)
        val replayCapabilities = endpoint.capabilities.copy(
            enforceOpaqueReplayScope = preparedScope != null,
            opaqueReplayScope = preparedScope?.value,
        )
        val requestBody = buildRequestBody(
            capabilities = replayCapabilities,
            messages = messages,
            params = params,
            stream = true,
            explicitPromptCacheSupported = endpoint.explicitPromptCacheSupported,
        ).withOfficialTextPrivacy(endpoint.url.toHttpUrl())
        val request = builder
            .post(json.encodeToString(requestBody).toRequestBody("application/json".toMediaType()))
            .build()

        if (!suppressLogging) logRequestBody(TAG, "streamText") { json.encodeToString(requestBody) }

        val decoder = ResponseApiStreamDecoder(
            opaqueReplayScope = preparedScope?.value,
            directOfficial = request.url.isDirectOfficialOpenAITextEndpoint(),
        ) { response ->
            params.wirePrefixCapture?.observeResponseMetadata(response)
        }
        var cacheUsage: TokenUsage? = null
        val cacheObserved = java.util.concurrent.atomic.AtomicBoolean(false)

        fun sendChunks(chunks: Iterable<StreamChunk>) {
            chunks.forEach { chunk ->
                if (chunk is StreamChunk.Usage) cacheUsage = chunk.usage
                if (chunk is StreamChunk.Finish && cacheObserved.compareAndSet(false, true)) {
                    endpoint.cacheObservationProvider?.let { provider ->
                        runCatching { PromptCacheReadObservations.observe(provider, params, requestBody, chunk.model,
                            chunk.modelEvidenceSource, cacheUsage, chunk.finishReason, System.currentTimeMillis()) }
                    }
                }
                trySend(chunk).onFailure { e ->
                    Log.w(TAG, "onEvent: chunk dropped (${e?.message})")
                }
            }
        }

        val listener = object : EventSourceListener() {
            override fun onOpen(eventSource: EventSource, response: Response) {
                decoder.bindOpaqueScope(response.request.tag(ResponsesOpaqueScope::class.java)?.value.takeIf { response.request.url == request.url })
                runCatching { params.wirePrefixCapture?.observe(requestBody, request, response.request, protectedPayload) }
            }

            override fun onEvent(
                eventSource: EventSource,
                id: String?,
                type: String?,
                data: String
            ) {
                if (!suppressLogging) Log.d(TAG, "onEvent: $id/$type $data")
                try {
                    val result = decoder.accept(SseEvent(id = id, event = type, data = data))
                    sendChunks(result.chunks)
                    if (result.completed) close()
                } catch (e: Throwable) {
                    close(e)
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (request.url.isDirectOfficialOpenAITextEndpoint() && response != null && !response.isSuccessful) {
                    close(response.officialTextHttpFailure())
                    return
                }
                if (protectedPayload) {
                    close(java.io.IOException("Provider request failed (${response?.code ?: 0})"))
                    return
                }
                var exception = t

                if (!suppressLogging) {
                    t?.printStackTrace()
                    println("[onFailure] 发生错误: ${t?.javaClass?.name} ${t?.message} / $response")
                }

                val bodyRaw = response?.body?.stringSafe()
                try {
                    if (!bodyRaw.isNullOrBlank()) {
                        val bodyElement = Json.parseToJsonElement(bodyRaw)
                        exception = bodyElement.parseErrorDetail()
                        if (!suppressLogging) {
                            println(bodyElement)
                            Log.i(TAG, "onFailure: $exception")
                        }
                    }
                } catch (e: Throwable) {
                    if (!suppressLogging) {
                        Log.w(TAG, "onFailure: failed to parse from $bodyRaw")
                        e.printStackTrace()
                    }
                } finally {
                    close(exception)
                }
            }

            override fun onClosed(eventSource: EventSource) {
                sendChunks(decoder.onClosed())
                close()
            }
        }

        if (endpoint.cacheObservationProvider != null) params.sessionId?.let(PromptCacheReadObservations::clearWindow)
        val eventSource = (if (params.singleDispatch) memoryTransport else client).newEventSource(request, listener)

        awaitClose {
            println("[awaitClose] 关闭eventSource ")
            eventSource.cancel()
        }
        // trySend 在缓冲满时会静默丢弃 delta，导致回复中间缺字 (#1295)，因此缓冲必须无界
    }.buffer(Channel.UNLIMITED).flowOn(Dispatchers.IO)

    /** Only a recently observed, fully metered developer prefix may be selected for a user-planned
     * continuation. No chat history is copied or reconstructed in this path. */
    fun prepareObservedCacheContinuation(
        provider: ProviderSetting.OpenAI,
        model: me.rerere.ai.provider.Model,
        conversationId: String,
        authorizationVersion: String,
        taskId: String,
        dueAtMs: Long,
        now: Long = System.currentTimeMillis(),
    ): PendingOfficialCacheRequest? = PromptCacheReadObservations.continuation(
        provider, model, conversationId, authorizationVersion, taskId, dueAtMs, now,
    )

    fun stopCacheObservation(conversationId: String) = PromptCacheReadObservations.clearWindow(conversationId)

    /** Called only by the one-shot scheduler after durable reservation and live checks.
     * Official prewarm is non-generating; suppress all body logs, redirects, and automatic retry. */
    internal suspend fun dispatchReservedCacheRefresh(
        planned: PendingOfficialCacheRequest,
    ): PromptCacheRefreshReceipt = withContext(Dispatchers.IO) {
        val endpoint = planned.provider.toResponsesEndpoint(planned.params)
        check(endpoint.explicitPromptCacheSupported && planned.params.customHeaders.isEmpty())
        val body = planned.projection.freshBody
        val options = body["prompt_cache_options"]?.jsonObject ?: error("cache options unavailable")
        check(options["prewarm"]?.jsonPrimitive?.contentOrNull == "true" &&
            options["mode"]?.jsonPrimitive?.contentOrNull == "explicit" &&
            options["ttl"]?.jsonPrimitive?.contentOrNull == "30m" && "tools" !in body &&
            "max_output_tokens" !in body && body["model"]?.jsonPrimitive?.contentOrNull == planned.identity.actualModel)
        val isolated = client.newBuilder().retryOnConnectionFailure(false)
            .followRedirects(false).followSslRedirects(false)
            .authenticator(okhttp3.Authenticator.NONE).proxyAuthenticator(okhttp3.Authenticator.NONE).apply {
                interceptors().clear()
                networkInterceptors().clear()
            }.build()
        val started = System.nanoTime()
        val request = Request.Builder()
            .url(endpoint.url)
            .apply { endpoint.configureRequest(this) }
            .post(json.encodeToString(body).toRequestBody("application/json".toMediaType()))
            .addHeader("Content-Type", "application/json")
            .build()
        isolated.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("Cache prewarm HTTP ${response.code}")
            val payload = json.parseToJsonElement(response.body.string()).jsonObject
            PromptCacheRefreshReceipt(
                actualModel = payload["model"]?.jsonPrimitive?.contentOrNull,
                usage = parseTokenUsage(payload["usage"] as? JsonObject)?.copy(
                    serviceTier = payload["service_tier"]?.jsonPrimitive?.contentOrNull,
                ),
                durationMs = (System.nanoTime() - started) / 1_000_000,
                completed = payload["status"]?.jsonPrimitive?.contentOrNull == "completed",
            )
        }
    }

    internal fun buildRequestBody(
        capabilities: ResponseProviderCapabilities,
        messages: List<UIMessage>,
        params: TextGenerationParams,
        stream: Boolean,
        explicitPromptCacheSupported: Boolean = false,
    ): JsonObject {
        val explicitSupported = explicitPromptCacheSupported && supportsExplicitResponseCache(params.model.modelId)
        val cache = responseExplicitCachePlan(messages, params, explicitSupported)
        val wireCache = cache?.takeIf { it.hasBreakpoints }
        return buildJsonObject {
            put("model", params.model.modelId)
            put("stream", stream)
            put("store", false)

            if (capabilities.supportsSamplingParams) {
                if (isModelAllowTemperature(params.model)) {
                    if (params.temperature != null) put("temperature", params.temperature)
                    if (params.topP != null) put("top_p", params.topP)
                }
                if (params.maxTokens != null) put("max_output_tokens", params.maxTokens)
            }

            // system instructions
            val systemPrompt = messages.firstOrNull { it.role == MessageRole.SYSTEM }
                ?.parts?.filterIsInstance<UIMessagePart.Text>()?.joinToString("\n") { it.text }
            // Only this endpoint flag denotes the exact official API-Key Responses
            // route. Leave OAuth capability projection and compatible gateways alone.
            // A caller overriding its transcript/model owns that wire contract.
            val officialLeadingDeveloper = explicitPromptCacheSupported &&
                supportsLeadingDeveloperCache(params.model.modelId) &&
                params.customBody.none { it.key in setOf("model", "input", "instructions", "previous_response_id", "conversation") }
            val systemRole = capabilities.systemMessageRole ?: "developer".takeIf { officialLeadingDeveloper }
            if (systemPrompt != null && systemRole == null && wireCache == null) put("instructions", systemPrompt)

            // messages
            putJsonArray("input") {
                if (!systemPrompt.isNullOrEmpty() && (systemRole != null || wireCache != null)) {
                    add(buildJsonObject {
                        // The official API documents developer input as the reusable equivalent
                        // of its top-level instructions. Never elevate ordinary user evidence.
                        put("role", systemRole ?: "developer")
                        if (wireCache != null) {
                            val parts = messages.first { it.role == MessageRole.SYSTEM }.parts.filterIsInstance<UIMessagePart.Text>()
                            put("content", wireCache.joinedInput(parts))
                        } else put("content", systemPrompt)
                    })
                }
                buildMessages(messages, capabilities, wireCache).forEach { add(it) }
            }

            // reasoning
            val reasoningModel = params.model.abilities.contains(ModelAbility.REASONING)
            if (reasoningModel) {
                val reasoning = buildJsonObject {
                    if (capabilities.supportsReasoningSummary) {
                        put("summary", "auto")
                    }
                    capabilities.reasoningEffort(params.reasoningLevel, params.model.modelId)?.let {
                        val floor = it == "none" && params.model.modelId.contains("gpt-6.3-astra", ignoreCase = true)
                        put("effort", if (floor) "low" else it)
                    }
                }
                if (reasoning.isNotEmpty()) put("reasoning", reasoning)
            }
            if (capabilities.supportEncryptedContent &&
                (reasoningModel || capabilities.alwaysIncludeEncryptedContent)) {
                put("include", buildJsonArray {
                    add("reasoning.encrypted_content")
                })
            }
            // Memory batches may share a prefix while retaining separate transport sessions.
            (params.promptCacheKey?.toString() ?: params.sessionId)?.let { put("prompt_cache_key", it) }

            // tools
            // Response API 的 tools 是扁平数组, 函数工具和内置工具可以共存, 必须写在同一个 key 下,
            // 否则后写入的会覆盖前者
            val useFunctionTools =
                params.model.abilities.contains(ModelAbility.TOOL) && params.tools.isNotEmpty()
            if (useFunctionTools || params.model.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    if (useFunctionTools) {
                        params.tools.forEach { tool ->
                            add(buildJsonObject {
                                put("type", "function")
                                put("name", tool.name)
                                put("description", tool.description)
                                put(
                                    "parameters",
                                    json.encodeToJsonElement(
                                        tool.parameters()
                                    )
                                )
                                // Response API 不传 strict 时默认按严格模式处理, 会把 schema 里的可选字段全部变成必填,
                                // 模型只能给本应省略的字段硬填默认值 (0 / "" / []), 导致工具参数校验失败
                                put("strict", false)
                            })
                        }
                    }
                    // built-in tools
                    params.model.tools.forEach { builtInTool ->
                        when (builtInTool) {
                            BuiltInTools.Search -> {
                                add(buildJsonObject {
                                    put("type", "web_search")
                                })
                            }

                            BuiltInTools.UrlContext -> {} // not supported

                            BuiltInTools.ImageGeneration -> {
                                add(buildJsonObject {
                                    put("type", "image_generation")
                                    put("model", "gpt-image-2.5-sunburst")
                                })
                            }
                        }
                    }
                }
            }
        }.mergeCustomBody(params.customBody.filterNot {
            it.key == "prompt_cache_breakpoint" ||
                (it.key == "prompt_cache_options" && (cache != null || !explicitSupported))
        })
            .normalizeEffort(params.model.modelId)
            .let { if (explicitPromptCacheSupported) it.forOfficialSolSampling(params) else it }
            .let { request ->
                if (cache == null) request else JsonObject(request + ("prompt_cache_options" to cache.options))
            }
    }

    internal fun buildMessages(
        messages: List<UIMessage>,
        capabilities: ResponseProviderCapabilities = ResponseProviderCapabilities(),
        cache: ExplicitResponseCachePlan? = null,
    ) = buildJsonArray {
        messages
            .filter { message ->
                message.role != MessageRole.SYSTEM && (
                    message.isValidToUpload() || message.parts.any { part ->
                        part is UIMessagePart.Reasoning &&
                            part.metadataAs<OpenAIReasoningMetadata>()?.encryptedContent != null
                    }
                    )
            }
            .forEach { message ->
                if (message.role == MessageRole.ASSISTANT) {
                    addAssistantItems(message, capabilities, cache)
                } else {
                    if (message.isSynthetic && message.developerInstruction) {
                        add(buildJsonObject {
                            put("role", "developer")
                            if (cache != null && message.parts.all { it is UIMessagePart.Text }) {
                                put("content", cache.joinedInput(message.parts.filterIsInstance<UIMessagePart.Text>()))
                            } else put("content", message.toText())
                        })
                    } else addUserItems(message, cache)
                }
            }
    }

    private fun JsonArrayBuilder.addAssistantItems(
        message: UIMessage,
        capabilities: ResponseProviderCapabilities,
        cache: ExplicitResponseCachePlan? = null,
    ) {
        val groups = groupPartsByToolBoundary(message.parts)
        val contentBuffer = mutableListOf<UIMessagePart>()

        for (group in groups) {
            when (group) {
                is PartGroup.Content -> {
                    val emittedReasoningIds = mutableSetOf<String>()
                    group.parts.forEach { part ->
                        when (part) {
                            is UIMessagePart.Reasoning -> {
                                val reasoningMetadata = part.metadataAs<OpenAIReasoningMetadata>()
                                val reasoningId = reasoningMetadata?.reasoningId
                                if (reasoningId != null && !emittedReasoningIds.add(reasoningId)) {
                                    return@forEach
                                }
                                // Resolve the completed metadata across all parts of this reasoning item.
                                val candidateParts = if (reasoningId == null) {
                                    listOf(part)
                                } else {
                                    group.parts.filterIsInstance<UIMessagePart.Reasoning>().filter {
                                        it.metadataAs<OpenAIReasoningMetadata>()?.reasoningId == reasoningId
                                    }
                                }
                                val reasoningParts = if (capabilities.enforceOpaqueReplayScope && candidateParts.any {
                                    it.metadataAs<OpenAIReasoningMetadata>()?.encryptedContent != null
                                }) candidateParts.filter {
                                    val scope = it.metadataAs<OpenAIReasoningMetadata>()?.responseOriginScope
                                    scope != null && scope == capabilities.opaqueReplayScope
                                } else candidateParts
                                if (reasoningParts.isEmpty()) return@forEach
                                val encryptedContent = reasoningParts.firstNotNullOfOrNull {
                                    it.metadataAs<OpenAIReasoningMetadata>()?.encryptedContent
                                        ?.takeIf(String::isNotBlank)
                                }
                                // Stateless OpenAI-compatible requests cannot replay arbitrary historical
                                // reasoning_text as native reasoning. Keep it in local history; only project
                                // replayable encrypted items, unless this endpoint explicitly supports plaintext.
                                if (encryptedContent == null && !capabilities.supportsPlaintextReasoningReplay) {
                                    return@forEach
                                }
                                if (contentBuffer.isNotEmpty()) {
                                    addContentItem(MessageRole.ASSISTANT, contentBuffer)
                                    contentBuffer.clear()
                                }
                                add(buildJsonObject {
                                    put("type", "reasoning")
                                    reasoningId?.let { put("id", it) }
                                    put("summary", buildJsonArray {
                                        reasoningParts
                                            .filter { it.reasoningType == ReasoningType.SUMMARY_TEXT }
                                            .filter { it.reasoning.isNotEmpty() }
                                            .forEach {
                                                add(buildJsonObject {
                                                    put("type", "summary_text")
                                                    put("text", it.reasoning)
                                                })
                                            }
                                    })
                                    val content = reasoningParts
                                        .filter { it.reasoningType == ReasoningType.REASONING_TEXT }
                                        .filter { it.reasoning.isNotEmpty() }
                                    if (capabilities.supportsPlaintextReasoningReplay && encryptedContent == null &&
                                        content.isNotEmpty()) {
                                        put("content", buildJsonArray {
                                            content.forEach {
                                                add(buildJsonObject {
                                                    put("type", "reasoning_text")
                                                    put("text", it.reasoning)
                                                })
                                            }
                                        })
                                    }
                                    encryptedContent?.let {
                                        put("encrypted_content", it)
                                    }
                                })
                            }

                            is UIMessagePart.Image -> {
                                if (contentBuffer.isNotEmpty()) {
                                    addContentItem(MessageRole.ASSISTANT, contentBuffer)
                                    contentBuffer.clear()
                                }
                                addContentItem(MessageRole.USER, listOf(part))
                            }

                            is UIMessagePart.Text -> {
                                contentBuffer.add(part)
                            }

                            is UIMessagePart.ServerTool -> {
                                if (contentBuffer.isNotEmpty()) {
                                    addContentItem(MessageRole.ASSISTANT, contentBuffer)
                                    contentBuffer.clear()
                                }
                                addServerToolItem(part, capabilities)
                            }

                            else -> {}
                        }
                    }
                }

                is PartGroup.Tools -> {
                    // 先输出累积的内容
                    if (contentBuffer.isNotEmpty()) {
                        addContentItem(MessageRole.ASSISTANT, contentBuffer)
                        contentBuffer.clear()
                    }

                    // 同一批并发工具调用需先输出全部 function_call，再输出对应结果。
                    group.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function_call")
                            put("call_id", tool.toolCallId)
                            put("name", tool.toolName)
                            // 使用 inputAsJson() 归一化，避免流式中断导致的残缺 JSON 被发送
                            put("arguments", tool.inputAsJson().toString())
                        })
                    }
                    group.tools.forEach { tool ->
                        add(buildJsonObject {
                            put("type", "function_call_output")
                            put("call_id", tool.toolCallId)
                            val hasImage = tool.output.any { it is UIMessagePart.Image }
                            if (hasImage) {
                                putJsonArray("output") {
                                    tool.output.forEach { part ->
                                        when (part) {
                                            is UIMessagePart.Image -> add(buildJsonObject {
                                                part.encodeBase64().onSuccess { encoded ->
                                                    put("type", "input_image")
                                                    put("image_url", encoded.base64)
                                                }.onFailure {
                                                    it.printStackTrace()
                                                    put("type", "input_text")
                                                    put("text", "Error: Failed to encode image to base64")
                                                }
                                            })
                                            is UIMessagePart.Text -> add(buildJsonObject {
                                                put("type", "input_text")
                                                put("text", part.text)
                                            })
                                            else -> {}
                                        }
                                    }
                                }
                            } else {
                                val text = tool.output.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                                if (cache?.textToolOutput(tool) == true) {
                                    // Responses accepts plain input_text output blocks. Keep one block
                                    // with exactly the former joined string on every eligible replay,
                                    // even if this tool's rolling breakpoint is no longer selected.
                                    putJsonArray("output") { add(buildJsonObject {
                                        put("type", "input_text")
                                        put("text", text)
                                        cache.breakpoint(tool)?.let { put("prompt_cache_breakpoint", it) }
                                    }) }
                                } else put("output", text)
                            }
                        })
                    }
                }
            }
        }

        // 输出剩余内容
        if (contentBuffer.isNotEmpty()) {
            addContentItem(MessageRole.ASSISTANT, contentBuffer)
        }
    }

    private fun JsonArrayBuilder.addServerToolItem(tool: UIMessagePart.ServerTool, capabilities: ResponseProviderCapabilities) {
        val metadata = tool.metadataAs<ServerToolMetadata>()
        val protocol = metadata?.protocol
        if (protocol != null && protocol != ServerToolProtocol.OPENAI_RESPONSES) return
        if (capabilities.enforceOpaqueReplayScope && (metadata?.responseOriginScope == null ||
                metadata.responseOriginScope != capabilities.opaqueReplayScope)) return

        val rawCall = metadata?.call.takeIf { protocol == ServerToolProtocol.OPENAI_RESPONSES }
        if (rawCall != null) {
            add(rawCall)
            return
        }

        add(buildJsonObject {
            put("type", "${tool.toolName.removeSuffix("_call")}_call")
            put("id", tool.toolCallId)
            put("status", tool.status.toOpenAIStatus())
            tool.input?.let { input ->
                if (tool.toolName.removeSuffix("_call") == "web_search") {
                    put("action", input)
                } else if (input is JsonObject) {
                    input.forEach { (key, value) -> put(key, value) }
                } else {
                    put("input", input)
                }
            }
            tool.output?.let { put("output", it) }
        })
    }

    private fun JsonArrayBuilder.addUserItems(message: UIMessage, cache: ExplicitResponseCachePlan? = null) {
        val contentParts = message.parts.filter { it is UIMessagePart.Text || it is UIMessagePart.Image }
        if (contentParts.isNotEmpty()) {
            addContentItem(message.role, contentParts, cache)
        }
    }

    private fun JsonArrayBuilder.addContentItem(role: MessageRole, parts: List<UIMessagePart>, cache: ExplicitResponseCachePlan? = null) {
        if (parts.isEmpty()) return

        add(buildJsonObject {
            put("role", JsonPrimitive(role.name.lowercase()))

            if (parts.isOnlyTextPart() && (cache == null || role != MessageRole.USER)) {
                put("content", (parts.first() as UIMessagePart.Text).text)
            } else {
                putJsonArray("content") {
                    parts.forEach { part ->
                        when (part) {
                            is UIMessagePart.Text -> {
                                add(buildJsonObject {
                                    put("type", if (role == MessageRole.USER) "input_text" else "output_text")
                                    put("text", part.text)
                                    if (role == MessageRole.USER) cache?.breakpoint(part)?.let { put("prompt_cache_breakpoint", it) }
                                })
                            }

                            is UIMessagePart.Image -> {
                                add(buildJsonObject {
                                    part.encodeBase64().onSuccess { encodedImage ->
                                        put("type", "input_image")
                                        put("image_url", encodedImage.base64)
                                    }.onFailure {
                                        it.printStackTrace()
                                        put("type", "input_text")
                                        put("text", "Error: Failed to encode image to base64")
                                    }
                                })
                            }

                            else -> {}
                        }
                    }
                }
            }
        })
    }

    internal fun parseResponseOutput(jsonObject: JsonObject, opaqueReplayScope: String? = null): TextGenerationResult {
        val outputs = jsonObject["output"]?.jsonArray ?: error("output not found")
        val parts = arrayListOf<UIMessagePart>()
        var refused = false

        outputs.forEach { outputItem ->
            val output = outputItem.jsonObject
            val type = output["type"]?.jsonPrimitive?.content ?: error("output type not found")
            when (type) {
                "reasoning" -> {
                    val reasoningMetadata = OpenAIReasoningMetadata(
                        reasoningId = output["id"]?.jsonPrimitive?.contentOrNull,
                        encryptedContent = output["encrypted_content"]?.jsonPrimitive?.contentOrNull,
                        responseOriginScope = opaqueReplayScope,
                    ).toMetadata()
                    val reasoningPartStart = parts.size
                    output["summary"]?.jsonArray.orEmpty().map { it.jsonObject }.forEach { part ->
                        val partType = part["type"]?.jsonPrimitive?.content ?: error("part type not found")
                        when (partType) {
                            "summary_text" -> {
                                val text = part["text"]?.jsonPrimitive?.content ?: error("text not found")
                                parts.add(
                                    UIMessagePart.Reasoning(
                                        reasoning = text,
                                        createdAt = Clock.System.now(),
                                        finishedAt = Clock.System.now(),
                                        metadata = reasoningMetadata,
                                        reasoningType = ReasoningType.SUMMARY_TEXT,
                                    )
                                )
                            }
                        }
                    }
                    output["content"]?.jsonArray.orEmpty().map { it.jsonObject }.forEach { part ->
                        if (part["type"]?.jsonPrimitive?.contentOrNull == "reasoning_text") {
                            parts.add(
                                UIMessagePart.Reasoning(
                                    reasoning = part["text"]?.jsonPrimitive?.content ?: error("text not found"),
                                    createdAt = Clock.System.now(),
                                    finishedAt = Clock.System.now(),
                                    metadata = reasoningMetadata,
                                    reasoningType = ReasoningType.REASONING_TEXT,
                                )
                            )
                        }
                    }
                    if (parts.size == reasoningPartStart) {
                        parts.add(
                            UIMessagePart.Reasoning(
                                reasoning = "",
                                createdAt = Clock.System.now(),
                                finishedAt = Clock.System.now(),
                                metadata = reasoningMetadata,
                                reasoningType = ReasoningType.REASONING_TEXT,
                            )
                        )
                    }
                }

                "function_call" -> {
                    val callId = output["call_id"]?.jsonPrimitive?.content ?: error("call_id not found")
                    val name = output["name"]?.jsonPrimitive?.content ?: error("name not found")
                    val arguments =
                        output["arguments"]?.jsonPrimitive?.content ?: error("arguments not found")
                    parts.add(
                        UIMessagePart.Tool(
                            toolCallId = callId,
                            toolName = name,
                            input = arguments,
                            output = emptyList()
                        )
                    )
                }

                // 部分兼容网关会在服务端执行函数工具，并把结果作为 function_call_output 一起返回
                "function_call_output" -> {
                    val callId = output["call_id"]?.jsonPrimitive?.content ?: error("call_id not found")
                    val index = parts.indexOfLast { it is UIMessagePart.Tool && it.toolCallId == callId }
                    if (index >= 0) {
                        val tool = parts[index] as UIMessagePart.Tool
                        parts[index] = tool.copy(output = listOf(UIMessagePart.Text(output.functionCallOutputText())))
                    }
                }

                "message" -> {
                    val content = output["content"]?.jsonArray ?: error("content not found")
                    content.map { it.jsonObject }.forEach { part ->
                        val partType = part["type"]?.jsonPrimitive?.content ?: error("part type not found")
                        when (partType) {
                            "output_text" -> {
                                val text = part["text"]?.jsonPrimitive?.content ?: error("text not found")
                                parts.add(
                                    UIMessagePart.Text(
                                        text = text
                                    )
                                )
                            }

                            "refusal" -> {
                                refused = true
                                part["refusal"]?.jsonPrimitive?.contentOrNull?.let { parts.add(UIMessagePart.Text(it)) }
                            }

                            else -> error("unknown part type $partType")
                        }
                    }
                }

                else -> if (isOpenAIServerToolCall(type)) {
                    parts.add(output.toOpenAIServerTool(opaqueReplayScope))
                }
            }
        }

        return TextGenerationResult(
            id = jsonObject["id"]?.jsonPrimitive?.contentOrNull ?: "",
            model = jsonObject["model"]?.jsonPrimitive?.contentOrNull ?: "",
            message = UIMessage(
                role = MessageRole.ASSISTANT,
                parts = parts,
            ),
            // Match streaming semantics; an output-limited response must not pass as a checkpoint.
            finishReason = if (refused) "refusal" else jsonObject["status"]?.jsonPrimitive?.contentOrNull?.let { status ->
                val reason = jsonObject["incomplete_details"]?.jsonObjectOrNull
                    ?.get("reason")?.jsonPrimitive?.contentOrNull
                if (status == "incomplete" && reason != null) "$status:$reason" else status
            },
            usage = parseTokenUsage(jsonObject["usage"]?.jsonObject)?.copy(
                serviceTier = jsonObject["service_tier"]?.jsonPrimitive?.contentOrNull,
            ),
            modelEvidenceSource = jsonObject["model"]?.jsonPrimitive?.contentOrNull
                ?.takeIf(String::isNotBlank)?.let { "response.model" },
        )
    }

    private fun parseTokenUsage(jsonObject: JsonObject?): TokenUsage? {
        if (jsonObject == null) return null
        val cachedReceipt = (jsonObject["input_tokens_details"] as? JsonObject)?.get("cached_tokens")
            ?.let { it as? JsonPrimitive }?.intOrNull?.takeIf { it >= 0 }
        val writeReceipt = responseCacheWrittenTokensOrNull(jsonObject)
        return TokenUsage(
            promptTokens = jsonObject["input_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            completionTokens = jsonObject["output_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            totalTokens = jsonObject["total_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
            cachedTokens = cachedReceipt ?: 0,
            cacheReadReported = cachedReceipt != null,
            cacheWriteReported = writeReceipt != null,
            cacheWriteTokens = writeReceipt ?: 0,
            cacheWriteTtlUsage = responseCacheWriteBreakdown(jsonObject),
            reasoningTokens =
            jsonObject["output_tokens_details"]?.jsonObjectOrNull?.get("reasoning_tokens")?.jsonPrimitive?.intOrNull
                ?: 0,
        )
    }
}

// function_call_output.output 可以是字符串，也可以是 input_text 等内容数组
internal fun JsonObject.functionCallOutputText(): String = when (val output = get("output")) {
    null, is JsonNull -> ""
    is JsonPrimitive -> output.content
    is JsonArray -> output.mapNotNull { item ->
        item.jsonObjectOrNull?.takeIf { it["type"]?.jsonPrimitive?.contentOrNull == "input_text" }
            ?.get("text")?.jsonPrimitive?.contentOrNull
    }.takeIf { it.isNotEmpty() }?.joinToString("\n") ?: output.toString()
    else -> output.toString()
}

internal fun isOpenAIServerToolCall(type: String): Boolean =
    type.endsWith("_call") && type !in setOf(
        "function_call",
        "custom_tool_call",
        "computer_call",
        "local_shell_call",
        "shell_call",
        "image_generation_call",
    )

internal fun JsonObject.toOpenAIServerTool(opaqueReplayScope: String? = null): UIMessagePart.ServerTool {
    val type = get("type")?.jsonPrimitive?.contentOrNull ?: "server_tool_call"
    val protocolFields = setOf("type", "id", "status", "result", "output")
    val input = get("action") ?: JsonObject(filterKeys { it !in protocolFields })
        .takeUnless { it.isEmpty() }
    return UIMessagePart.ServerTool(
        toolCallId = get("id")?.jsonPrimitive?.contentOrNull ?: "",
        toolName = type.removeSuffix("_call"),
        input = input,
        output = get("output") ?: get("result"),
        status = get("status")?.jsonPrimitive?.contentOrNull.toServerToolStatus(),
        metadata = ServerToolMetadata(
            protocol = ServerToolProtocol.OPENAI_RESPONSES,
            call = this,
            responseOriginScope = opaqueReplayScope,
        ).toMetadata(),
    )
}

internal fun String?.toServerToolStatus(): ServerToolStatus = when (this) {
    "completed" -> ServerToolStatus.COMPLETED
    "failed", "incomplete", "cancelled" -> ServerToolStatus.FAILED
    else -> ServerToolStatus.IN_PROGRESS
}

private fun ServerToolStatus.toOpenAIStatus(): String = when (this) {
    ServerToolStatus.IN_PROGRESS -> "in_progress"
    ServerToolStatus.COMPLETED -> "completed"
    ServerToolStatus.FAILED -> "failed"
}

private fun isModelAllowTemperature(model: Model): Boolean {
    return !ModelRegistry.OPENAI_O_MODELS.match(model.modelId) && !ModelRegistry.GPT_5.match(model.modelId)
}

private fun List<UIMessagePart>.isOnlyTextPart(): Boolean {
    val gonnaSend = filter { it is UIMessagePart.Text || it is UIMessagePart.Image }.size
    val texts = filter { it is UIMessagePart.Text }.size
    return gonnaSend == texts && texts == 1
}

internal data class ResponseProviderCapabilities(
    val supportsReasoningSummary: Boolean = true,
    val supportEncryptedContent: Boolean = true,
    // 不为 null 时 system 提示以这个角色的消息放在 input 开头，不用 instructions 字段
    val systemMessageRole: String? = null,
    // 是否接受 temperature、top_p 和 max_output_tokens
    val supportsSamplingParams: Boolean = true,
    // 非推理模型也请求加密推理内容：不保存会话时，自带推理的模型要靠它接上多轮推理
    val alwaysIncludeEncryptedContent: Boolean = false,
    // 推理档位对应的 reasoning.effort（参数依次是档位、模型 id），返回 null 时不带
    val reasoningEffort: (
        ReasoningLevel,
        String,
    ) -> String? = { level, _ -> level.effort.takeIf { level != ReasoningLevel.AUTO } },
    // OpenAI stateless reasoning uses encrypted_content; plaintext replay is endpoint-specific.
    val supportsPlaintextReasoningReplay: Boolean = false,
    val enforceOpaqueReplayScope: Boolean = false,
    val opaqueReplayScope: String? = null,
)

internal fun resolveResponseProviderCapabilities(host: String): ResponseProviderCapabilities {
    return when (host) {
        "ark.cn-beijing.volces.com" -> ResponseProviderCapabilities(
            supportsReasoningSummary = false,
            supportEncryptedContent = false,
            supportsPlaintextReasoningReplay = true,
        )

        else -> ResponseProviderCapabilities()
    }
}

internal fun JsonObject.normalizeEffort(model: String): JsonObject {
    // A custom body can select a different model after routing. Normalize the payload
    // that actually goes over the wire and leave explicit supported settings intact.
    val target = (this["model"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: model
    if (!target.contains("gpt-6.3-astra", ignoreCase = true)) return this
    fun JsonObject.off(key: String) =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().equals("none", ignoreCase = true)
    val reasoning = this["reasoning"] as? JsonObject
    if (!off("reasoning_effort") && reasoning?.off("effort") != true) return this
    val fields = toMutableMap()
    val low = JsonPrimitive("low")
    if (off("reasoning_effort")) fields["reasoning_effort"] = low
    if (reasoning != null && reasoning.off("effort")) {
        fields["reasoning"] = JsonObject(reasoning + ("effort" to low))
    }
    return JsonObject(fields)
}

// The general GPT_5 selector excludes dotted versions. Sol defaults to medium when
// effort is omitted. Narrow only the inherited assistant sampling controls, using
// the final model/effort after merging. Preserve explicit custom wire overrides.
private fun JsonObject.forOfficialSolSampling(params: TextGenerationParams): JsonObject {
    if (params.temperature == null && params.topP == null) return this
    val model = (get("model") as? JsonPrimitive)?.contentOrNull
    if (model != "gpt-5.6-sol" && model != "gpt-5.6") return this
    if ((get("reasoning") as? JsonObject)?.get("effort") == JsonPrimitive("none")) return this
    val inherited = setOf("temperature", "top_p") - params.customBody.map { it.key }.toSet()
    return JsonObject(this - inherited)
}
