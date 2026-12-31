package me.rerere.ai.provider.providers.chatgpt

import kotlinx.coroutines.flow.Flow
import me.rerere.ai.agent.ToolAssembly
import me.rerere.ai.core.ReasoningLevel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.AccountCredentialProvider
import me.rerere.ai.provider.CustomHeader
import me.rerere.ai.provider.providers.openai.ResponsesOpaqueScope
import me.rerere.ai.provider.providers.openai.responsesOpaqueScope
import me.rerere.ai.util.mergeCustomHeaders
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.ProviderQuota
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.provider.UsageWindow
import me.rerere.ai.provider.providers.configureAccountAuth
import me.rerere.ai.provider.providers.openai.ResponseAPI
import me.rerere.ai.provider.providers.openai.ResponseProviderCapabilities
import me.rerere.ai.provider.providers.openai.ResponsesEndpoint
import me.rerere.ai.provider.providers.withAccountAuthenticator
import me.rerere.ai.ui.StreamChunk
import me.rerere.ai.ui.StreamChunkHandler
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.util.fetchBody
import me.rerere.ai.util.json
import me.rerere.common.http.jsonPrimitiveOrNull
import me.rerere.common.http.stringOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.time.Instant

internal const val OPENAI_API_BASE_URL = "https://api.openai.com/v1"

/**
 * Sign in with ChatGPT uses the public Responses API with stateless encrypted reasoning replay.
 *
 * - system 提示以 developer 消息放在 `input` 开头，不使用 `instructions` 字段
 * - 不接受 `max_output_tokens`、`temperature`、`top_p`
 * - `store` 必须为 false，多轮推理要靠加密的推理内容接上
 */
internal val CODEX_CAPABILITIES = ResponseProviderCapabilities(
    systemMessageRole = "developer",
    supportsSamplingParams = false,
    alwaysIncludeEncryptedContent = true,
)

/**
 * ChatGPT account sessions use only the public OpenAI API surface.
 */
class ChatGPTProvider(
    client: OkHttpClient,
    private val credentials: AccountCredentialProvider,
) : Provider<ProviderSetting.ChatGPT> {
    private data class QuotaScope(val provider: kotlin.uuid.Uuid, val account: String)
    private fun scope(setting: ProviderSetting.ChatGPT): QuotaScope? {
        val credential = setting.credential ?: return null
        val account = credential.accountId?.takeIf { it.isNotBlank() }
            ?: credential.email?.takeIf { it.isNotBlank() } ?: return null
        return QuotaScope(setting.id, account)
    }
    private val observed = java.util.concurrent.ConcurrentHashMap<QuotaScope, Pair<Long, ProviderQuota.UsageLimits>>()
    private val client = client.withAccountAuthenticator(credentials).newBuilder().addInterceptor { chain ->
        val request = chain.request()
        val response = chain.proceed(request)
        val owner = request.tag(QuotaScope::class.java)
        if (owner != null && response.request.url.host == "api.openai.com" &&
            (response.isSuccessful || response.code == 429)) {
            val now = System.currentTimeMillis() / 1000L
            subscriptionWindows(now) { response.header(it) }?.let { limits ->
                observed[owner] = now to limits
            }
        }
        response
    }.build()
    private val responseAPI = ResponseAPI(this.client)

    override suspend fun listModels(providerSetting: ProviderSetting.ChatGPT): List<Model> {
        val request = Request.Builder()
            .url("$OPENAI_API_BASE_URL/models")
            .apply { configureAuth(providerSetting) }
            .get()
            .build()
        return parseCodexModels(client.fetchBody(request))
    }

    override suspend fun getQuota(providerSetting: ProviderSetting.ChatGPT): ProviderQuota? {
        val owner = scope(providerSetting) ?: return null
        val (sampled, limits) = observed[owner] ?: return null
        val now = System.currentTimeMillis() / 1000L
        if (now - sampled !in 0L..600L) return null
        val active = limits.windows.filter { (it.resetsAt?.epochSeconds ?: Long.MAX_VALUE) > now }
        if (active.isEmpty()) return null
        return ProviderQuota.UsageLimits(active, active.any { it.usedPercent >= 100.0 })
    }

    override suspend fun streamText(
        providerSetting: ProviderSetting.ChatGPT,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): Flow<StreamChunk> = responseAPI.streamText(
        endpoint = ResponsesEndpoint(
            url = "$OPENAI_API_BASE_URL/responses",
            capabilities = CODEX_CAPABILITIES,
            configureRequest = {
                configureAuth(providerSetting, params.customHeaders)
                scope(providerSetting)?.let { tag(QuotaScope::class.java, it) }
            },
        ),
        messages = messages,
        params = params,
    )

    override suspend fun generateText(
        providerSetting: ProviderSetting.ChatGPT,
        messages: List<UIMessage>,
        params: TextGenerationParams
    ): TextGenerationResult {
        val handler = StreamChunkHandler(params.model)
        var result = listOf(UIMessage(role = MessageRole.ASSISTANT, parts = emptyList(), modelId = params.model.id))
        val assembly = ToolAssembly(result.last())
        var finish: StreamChunk.Finish? = null
        streamText(providerSetting, messages, params).collect { chunk ->
            if (!assembly.accept(chunk)) return@collect
            if (chunk is StreamChunk.Finish) finish = chunk
            result = handler.handle(result, chunk)
        }
        val message = assembly.seal(result.last(), finish)
        return TextGenerationResult(
            id = finish?.responseId.orEmpty(),
            model = finish?.model.orEmpty(),
            message = message,
            finishReason = finish?.finishReason,
            usage = message.usage,
            modelEvidenceSource = finish?.modelEvidenceSource,
        )
    }

    private suspend fun Request.Builder.configureAuth(
        setting: ProviderSetting.ChatGPT,
        customHeaders: List<CustomHeader> = emptyList(),
    ) = configureAccountAuth(credentials, setting, customHeaders) { credential ->
        check(credential.accessToken.isNotBlank()) { "ChatGPT credential is unavailable" }
        tag(ResponsesOpaqueScope::class.java, responsesOpaqueScope("chatgpt:$OPENAI_API_BASE_URL/responses", setting.id.toString(),
            credential.accountId?.takeIf(String::isNotBlank) ?: credential.email?.takeIf(String::isNotBlank), setting.mergeCustomHeaders(customHeaders)))
    }
}

/** 解析 `GET /models` 的结果，只保留 Codex 选择器里可见的模型 */
internal fun parseCodexModels(body: String): List<Model> {
    val root = json.parseToJsonElement(body).jsonObject
    val models = (root["models"] ?: root["data"])?.jsonArray.orEmpty()
        .map { it.jsonObject }
    val visible = models.filter { it.stringOrNull("visibility") == "list" }.ifEmpty { models }
    return visible.mapNotNull { model ->
        val slug = model.stringOrNull("slug") ?: model.stringOrNull("id") ?: return@mapNotNull null
        val inputModalities = model["input_modalities"]?.jsonArray
            ?.mapNotNull { modality ->
                when (modality.jsonPrimitiveOrNull?.contentOrNull) {
                    "text" -> Modality.TEXT
                    "image" -> Modality.IMAGE
                    else -> null
                }
            }
            ?.ifEmpty { null }
            ?: listOf(Modality.TEXT, Modality.IMAGE)
        val advertised = model["supported_reasoning_levels"] as? kotlinx.serialization.json.JsonArray
        val reasoning = !advertised.isNullOrEmpty()
        val levels = advertised.orEmpty().mapNotNull { entry ->
            val value = (entry as? JsonObject)?.stringOrNull("effort") ?: entry.jsonPrimitiveOrNull?.contentOrNull
            ReasoningLevel.entries.firstOrNull { it.effort == value }
        }.distinct()
        Model(
            modelId = slug,
            displayName = model.stringOrNull("display_name") ?: slug,
            inputModalities = inputModalities,
            reasoningLevels = if (reasoning) (listOf(ReasoningLevel.AUTO) + levels).distinct() else emptyList(),
            abilities = if (reasoning) listOf(ModelAbility.TOOL, ModelAbility.REASONING) else listOf(ModelAbility.TOOL),
            contextLength = model["context_window"]?.jsonPrimitiveOrNull?.intOrNull ?: Model().contextLength,
        )
    }
}

/** 解析 `GET /wham/usage`，取 `rate_limit` 下的两个窗口（通常是 5 小时和一周） */
internal fun parseCodexUsage(body: String): ProviderQuota.UsageLimits {
    val rateLimit = json.parseToJsonElement(body).jsonObject["rate_limit"] as? JsonObject
    val windows = listOf("primary_window", "secondary_window").mapNotNull { key ->
        val window = rateLimit?.get(key) as? JsonObject ?: return@mapNotNull null
        val usedPercent = window["used_percent"]?.jsonPrimitiveOrNull?.doubleOrNull ?: return@mapNotNull null
        val seconds = window["limit_window_seconds"]?.jsonPrimitiveOrNull?.longOrNull
        val resetAt = window["reset_at"]?.jsonPrimitiveOrNull?.longOrNull
        UsageWindow(
            usedPercent = usedPercent,
            windowMinutes = seconds?.takeIf { it > 0 }?.let { ((it + 59) / 60).toInt() },
            resetsAt = resetAt?.takeIf { it > 0 }?.let { Instant.fromEpochSeconds(it) },
        )
    }
    return ProviderQuota.UsageLimits(
        windows = windows,
        limitReached = rateLimit?.get("limit_reached")?.jsonPrimitiveOrNull?.booleanOrNull == true,
    )
}
