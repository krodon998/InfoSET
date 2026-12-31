package me.rerere.rikkahub.data.vault

import me.rerere.rikkahub.data.sync.withMigrationGuard
import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.supportedReasoningLevels
import me.rerere.ai.core.ReasoningLevel
import me.rerere.rikkahub.data.datastore.EffortRange
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.taskModelProfile
import me.rerere.rikkahub.data.ai.ContextComposer
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.Modality
import okhttp3.HttpUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

internal enum class VaultRecordKind(val prefix: String) { JOURNAL("JRN"), HANDOFF("HOF"), INTENT("INT") }

internal data class VaultBrainBinding(val actor: Uuid, val chat: Uuid, val model: String, val endpoint: String)

internal interface VaultBrain {
    fun instruction(task: TaskPrompt, original: String): String = original
    fun verify() = Unit
    val binding: VaultBrainBinding
    suspend fun run(instruction: String, input: String): String
}

private val privateHttp = OkHttpClient.Builder().withMigrationGuard().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).callTimeout(90, TimeUnit.SECONDS).build()

internal enum class PrivateApi(val label: String) {
    CHAT("Chat Completions"), RESPONSES("Responses"), CLAUDE("Anthropic"), GEMINI("Gemini"),
}

internal class PrivateEndpoint(
    val api: PrivateApi, val url: HttpUrl, val model: String, private val key: String, val pin: String,
) {
    fun payload(instruction: String, input: String, level: ReasoningLevel? = null,
                outputLimit: Int? = null) = buildJsonObject {
        if (api != PrivateApi.GEMINI) put("model", model)
        when (api) {
            PrivateApi.CHAT, PrivateApi.CLAUDE -> {
                if (api == PrivateApi.CLAUDE) {
                    put("max_tokens", outputLimit ?: 4096)
                    put("system", instruction)
                } else outputLimit?.let { put(if (url.host == "api.openai.com") "max_completion_tokens" else "max_tokens", it) }
                put("stream", false)
                putJsonArray("messages") {
                    if (api == PrivateApi.CHAT) addJsonObject { put("role", "system"); put("content", instruction) }
                    addJsonObject { put("role", "user"); put("content", input) }
                }
            }
            PrivateApi.RESPONSES -> {
                put("instructions", instruction)
                put("input", input)
                put("stream", false)
                put("store", false)
                outputLimit?.let { put("max_output_tokens", it) }
            }
            PrivateApi.GEMINI -> {
                if (level == null && outputLimit != null) putJsonObject("generationConfig") {
                    put("maxOutputTokens", outputLimit)
                }
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") { addJsonObject { put("text", instruction) } }
                }
                putJsonArray("contents") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("parts") { addJsonObject { put("text", input) } }
                    }
                }
            }
        }
        // The explicit vault policy affects the existing pinned route only; no fallback.
        if (level != null) when (api) {
            PrivateApi.CHAT -> when (url.host) {
                "openrouter.ai" -> putJsonObject("reasoning") { put("effort", level.effort) }
                "api.deepseek.com" -> {
                    putJsonObject("thinking") { put("type", if (level.isEnabled) "enabled" else "disabled") }
                    if (level.isEnabled) put("reasoning_effort", when (level) {
                        ReasoningLevel.MEDIUM, ReasoningLevel.HIGH -> "high"
                        ReasoningLevel.XHIGH, ReasoningLevel.MAX -> "max"
                        else -> level.effort
                    })
                }
                "api.moonshot.cn", "ark.cn-beijing.volces.com", "chat.intern-ai.org.cn" ->
                    putJsonObject("thinking") { put("type", if (level.isEnabled) "enabled" else "disabled") }
                "api.mistral.ai" -> Unit
                else -> put("reasoning_effort", level.effort)
            }
            PrivateApi.RESPONSES -> putJsonObject("reasoning") { put("effort", level.effort) }
            PrivateApi.CLAUDE -> {
                putJsonObject("thinking") {
                    put("type", if (level.isEnabled) "adaptive" else "disabled")
                    if (level.isEnabled) put("display", "summarized")
                }
                if (level.isEnabled) putJsonObject("output_config") { put("effort", level.effort) }
            }
            PrivateApi.GEMINI -> putJsonObject("generationConfig") {
                outputLimit?.let { put("maxOutputTokens", it) }
                putJsonObject("thinkingConfig") {
                    val modern = model.contains("gemini-3", true) || model.contains("gemini-4", true)
                    if (modern) put("thinkingLevel", when (level) {
                        ReasoningLevel.OFF -> "minimal"
                        ReasoningLevel.LOW -> "low"
                        ReasoningLevel.MEDIUM -> "medium"
                        else -> "high"
                    }) else if (level.isEnabled || !model.contains("2.5-pro", true)) {
                        put("thinkingBudget", level.budgetTokens.coerceAtLeast(0))
                    }
                }
            }
        }

    }

    fun request(instruction: String, input: String, level: ReasoningLevel? = null,
                outputLimit: Int? = null): Request {
        val builder = Request.Builder().url(url)
        when (api) {
            PrivateApi.CLAUDE -> builder.header("x-api-key", key).header("anthropic-version", "2023-06-01")
            PrivateApi.GEMINI -> builder.header("x-goog-api-key", key)
            else -> builder.header("Authorization", "Bearer $key")
        }
        return builder.post(payload(instruction, input, level, outputLimit).toString().toRequestBody("application/json".toMediaType())).build()
    }

    // Only final text is eligible. Ignore reasoning and fail closed on a tool request or partial output.
    fun decode(result: JsonObject): String {
        fun JsonObject.str(k: String) = (get(k) as? JsonPrimitive)?.takeIf { it.isString }?.content
        fun JsonObject.blocks(k: String) = getValue(k).jsonArray.map { it.jsonObject }
        val answer = when (api) {
            PrivateApi.CHAT -> {
                val choice = result.blocks("choices").single()
                check(choice.str("finish_reason") in listOf(null, "stop"))
                val message = choice.getValue("message").jsonObject
                check(message["tool_calls"] == null && message["function_call"] == null && message.str("refusal") == null)
                message.str("content").orEmpty()
            }
            PrivateApi.RESPONSES -> {
                check(result.str("status") == "completed")
                result.blocks("output").filterNot { it.str("type") == "reasoning" }.joinToString("") {
                    check(it.str("type") == "message" && it.str("role") == "assistant")
                    it.blocks("content").joinToString("") { part ->
                        check(part.str("type") == "output_text")
                        part.str("text").orEmpty()
                    }
                }
            }
            PrivateApi.CLAUDE -> {
                check(result.str("stop_reason") in listOf("end_turn", "stop_sequence"))
                result.blocks("content").filterNot { it.str("type") in listOf("thinking", "redacted_thinking") }
                    .joinToString("") { check(it.str("type") == "text"); it.str("text").orEmpty() }
            }
            PrivateApi.GEMINI -> {
                val candidate = result.blocks("candidates").single()
                check(candidate.str("finishReason") == "STOP")
                candidate.getValue("content").jsonObject.blocks("parts")
                    .filterNot { it["thought"] == JsonPrimitive(true) }
                    .joinToString("") { check("functionCall" !in it); checkNotNull(it.str("text")) }
            }
        }
        return answer.also { check(it.isNotBlank() && it.length <= 80_000) }
    }

    suspend fun generate(instruction: String, input: String, level: ReasoningLevel? = null,
                         outputLimit: Int? = null): String = withContext(Dispatchers.IO) {
        try {
            privateHttp.newCall(request(instruction, input, level, outputLimit)).execute().use { response ->
                if (!response.isSuccessful) throw PrivateFailure(when (response.code) {
                    401, 403 -> "密钥或模型访问权限无效"
                    in 300..399 -> "接口重定向已拒绝"
                    400, 404, 405, 422 -> "请核对接口模式、路径和模型名称"
                    429 -> "接口限流或额度不足"
                    else -> "服务暂不可用"
                })
                val source = checkNotNull(response.body).source()
                check(!source.request(1_048_577L))
                currentCoroutineContext().ensureActive()
                decode(Json.parseToJsonElement(source.readUtf8()).jsonObject)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: PrivateFailure) {
            throw e
        } catch (_: javax.net.ssl.SSLException) {
            throw PrivateFailure("HTTPS 证书或握手失败")
        } catch (_: java.io.IOException) {
            throw PrivateFailure("连接失败或超时")
        } catch (_: Exception) {
            // JSON exceptions may include fragments of the response. Never propagate the cause.
            throw PrivateFailure("未收到完整纯文本，请核对接口模式")
        }
    }
}

internal class PrivateFailure(val reason: String) : Exception()

internal class VaultChoice(
    val provider: ProviderSetting,
    val model: Model,
    val target: ProviderSetting,
    val type: String,
    val endpoint: PrivateEndpoint?,
    val pin: String?,
    val problem: String?,
) {
    val source: String get() {
        val owner = if (provider.id == target.id) provider.name else "${provider.name} → ${target.name}"
        val account = (target as? ProviderSetting.Account)?.credential?.email?.takeIf { it.isNotBlank() }
        return if (account == null) owner else "$owner / $account"
    }
    val host get() = (target as? ProviderSetting.ApiKey)?.baseUrl?.toHttpUrlOrNull()?.host.orEmpty()
    val label get() = "${model.displayName.ifBlank { model.modelId }} · $source · $type"
}

// Existing HTTPS pins keep their isolated transport. Other configurations use their
// registered Provider directly, never as a retry after a failure.
private fun directEndpoint(p: ProviderSetting, m: Model): PrivateEndpoint? {
    if (!p.enabled) return null
    if (p !is ProviderSetting.ApiKey) return null
    if (m.type != ModelType.CHAT || m.modelId.isBlank() ||
        Modality.TEXT !in m.inputModalities || Modality.TEXT !in m.outputModalities) return null
    if (p.customHeaders.isNotEmpty() || m.customHeaders.isNotEmpty() ||
        m.customBodies.isNotEmpty() || m.providerOverwrite != null) return null
    val key = p.apiKey.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty)
        ?: return null
    if (key.any { it.code !in 33..126 }) return null
    val base = p.baseUrl.toHttpUrlOrNull() ?: return null
    if (!base.isHttps || base.username.isNotEmpty() || base.password.isNotEmpty() ||
        base.query != null || base.fragment != null) return null
    val api = when (p) {
        is ProviderSetting.OpenAI -> if (p.useResponseApi) PrivateApi.RESPONSES else PrivateApi.CHAT
        is ProviderSetting.Claude -> PrivateApi.CLAUDE
        is ProviderSetting.Google -> {
            if (p.vertexAI || p.useInteractionsApi) return null
            PrivateApi.GEMINI
        }
    }
    val path = when (p) {
        is ProviderSetting.OpenAI -> if (p.useResponseApi) p.responsesPath else p.chatCompletionsPath
        is ProviderSetting.Claude -> "messages"
        is ProviderSetting.Google -> {
            val id = m.modelId.removePrefix("models/")
            if (!id.matches(Regex("[a-zA-Z0-9_.-]+"))) return null
            "models/$id:generateContent"
        }
    }.trimStart('/')
    if (path.isBlank() || path.any { it in "?#\\%" || it.isWhitespace() } ||
        path.split('/').any { it == "." || it == ".." }) return null
    val url = (base.toString().trimEnd('/') + "/" + path).toHttpUrlOrNull() ?: return null
    val identity = listOf(p.id, m.id, m.modelId, api.name, url).joinToString("\u0000")
    val pin = "${p.id}/${m.id}/" + java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
        .joinToString("") { "%02x".format(it) }
    return PrivateEndpoint(api, url, m.modelId, key, pin)
}

internal fun vaultChoice(
    p: ProviderSetting, m: Model,
    accountReady: (ProviderSetting.Account) -> Boolean = { it.credential != null },
): VaultChoice {
    val target = m.providerOverwrite ?: p
    val type = when (target) {
        is ProviderSetting.ChatGPT -> "ChatGPT 订阅"
        is ProviderSetting.Grok -> "Grok 订阅"
        is ProviderSetting.Claude -> "Anthropic"
        is ProviderSetting.Google -> when {
            target.vertexAI -> "Vertex AI"
            target.useInteractionsApi -> "Gemini Interactions"
            else -> "Gemini"
        }
        is ProviderSetting.OpenAI -> if (target.useResponseApi) "Responses" else "OpenAI 兼容"
    }
    val url = (target as? ProviderSetting.ApiKey)?.baseUrl?.toHttpUrlOrNull()
    val problem = when {
        !p.enabled || !target.enabled -> "供应商未启用"
        m.modelId.isBlank() -> "缺少模型名称"
        m.type != ModelType.CHAT || Modality.TEXT !in m.inputModalities ||
            Modality.TEXT !in m.outputModalities -> "需要文本输入与输出"
        target is ProviderSetting.Account && (target.credential == null || !accountReady(target)) -> "请登录或重新授权"
        target is ProviderSetting.Google && target.vertexAI && target.useServiceAccount ->
            if (target.projectId.isBlank() || target.serviceAccountEmail.isBlank() ||
                target.privateKey.isBlank()) "服务账号配置不完整" else null
        target is ProviderSetting.ApiKey && url == null -> "接口地址无效"
        target is ProviderSetting.ApiKey && target.apiKey.isBlank() &&
            target.customHeaders.isEmpty() && m.customHeaders.isEmpty() &&
            url?.host in setOf("api.openai.com", "api.anthropic.com", "generativelanguage.googleapis.com") ->
            "缺少接口凭据"
        else -> null // A local or custom service may intentionally need no key.
    }
    val direct = if (problem == null) directEndpoint(p, m) else null
    val identity = when (target) {
        is ProviderSetting.Account -> listOf(target.credential?.accountId, target.credential?.email)
        is ProviderSetting.OpenAI -> listOf(url, if (target.useResponseApi) target.responsesPath else target.chatCompletionsPath)
        is ProviderSetting.Google -> listOf(url, target.projectId, target.location, target.useInteractionsApi,
            target.useServiceAccount, target.serviceAccountEmail)
        is ProviderSetting.Claude -> listOf(url)
    }
    val pin = if (problem != null) null else direct?.pin ?: run {
        val key = (listOf("provider", p.id, m.id, m.modelId, target.id, type) + identity).joinToString("\u0000")
        "${p.id}/${m.id}/" + java.security.MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
    return VaultChoice(p, m, target, type, direct, pin, problem)
}

internal fun Settings.vaultChoices(
    ready: (ProviderSetting.Account) -> Boolean = { it.credential != null },
) = providers.flatMap { p -> p.models.map { vaultChoice(p, it, ready) } }

internal fun interface VaultDispatch {
    suspend fun generate(provider: ProviderSetting, messages: List<UIMessage>, params: TextGenerationParams): UIMessage
}

internal fun ProviderManager.vaultDispatch() = VaultDispatch { provider, messages, params ->
    getProviderByType(provider).generateText(provider, messages, params).message
}

internal fun VaultChoice.supportsOutputBudget(): Boolean = endpoint != null || when (val actual = target) {
    is ProviderSetting.OpenAI -> true
    is ProviderSetting.Claude -> true
    is ProviderSetting.Google -> !actual.useInteractionsApi
    else -> false
}

internal suspend fun VaultChoice.generate(
    dispatch: VaultDispatch, instruction: String, input: String, effort: EffortRange? = null,
    outputLimit: Int? = null, contextLimit: Int? = null,
): String {
    check(pin != null)
    if (outputLimit != null && !supportsOutputBudget())
        throw PrivateFailure("此私库接口未确认支持最大输出预算，请清空该项或选择支持接口")
    val cap = outputLimit?.let { minOf(it, model.maxOutputTokens ?: it) }
    if (cap != null && cap <= 0) throw PrivateFailure("私库输出预算无效")
    val estimate = ContextComposer.estimateTextTokens(instruction).toLong() + ContextComposer.estimateTextTokens(input) + 16L
    if (contextLimit != null && estimate > contextLimit)
        throw PrivateFailure("本次私库输入超过设置预算；完整原文已保留，未发送")
    if ((cap != null || contextLimit != null) && model.contextLength > 0 &&
        estimate + (cap ?: 0) > model.contextLength)
        throw PrivateFailure("本次私库请求超过模型上下文；未发送")
    val levels = model.supportedReasoningLevels()
    val level = effort?.takeIf { levels.any { it.isEnabled } }?.resolve(ReasoningLevel.AUTO, levels)
    if (endpoint != null) return endpoint.generate(instruction, input, level, cap)
    return try {
        val outputKeys = setOf("max_tokens", "max_completion_tokens", "max_output_tokens", "maxoutputtokens", "max_tokens_to_sample")
        fun prune(value: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement =
            if (value is JsonObject && cap != null) JsonObject(value.filterKeys { it.lowercase() !in outputKeys }.mapValues { prune(it.value) })
            else value
        val data = model.customBodies.mapNotNull {
            val key = it.key.trim().lowercase()
            if (key in protectedFields || (effort != null && key in setOf("thinking", "reasoning", "reasoning_effort", "output_config", "generationconfig")) ||
                (cap != null && key in outputKeys)) null
            else {
                if (cap != null && key in setOf("generationconfig", "generation_config") && it.value !is JsonObject)
                    throw PrivateFailure("自定义生成参数覆盖私库输出预算；未发送")
                it.copy(value = prune(it.value))
            }
        }
        val isolated = model.copy(tools = emptySet(), providerOverwrite = null, customBodies = data)
        val params = TextGenerationParams(model = isolated, customHeaders = isolated.customHeaders,
            customBody = data, sessionId = null, tools = emptyList(), providerId = target.id,
            reasoningLevel = level ?: ReasoningLevel.OFF, maxTokens = cap)
        val answer = dispatch.generate(target, listOf(UIMessage.system(instruction), UIMessage.user(input)), params)
        currentCoroutineContext().ensureActive()
        check(answer.getTools().isEmpty())
        answer.toText().also { check(it.isNotBlank() && it.length <= 80_000) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: PrivateFailure) {
        throw e
    } catch (_: Exception) {
        // Provider errors may contain private input. No raw errors, retries or alternate providers.
        throw PrivateFailure("未取得完整文本，请检查账号、接口或模型可用性")
    }
}

private val protectedFields = setOf("messages", "system", "instructions", "systeminstruction", "system_instruction",
    "input", "prompt", "contents", "tools", "tool_choice", "toolconfig", "tool_config", "model", "store",
    "previous_response_id", "previous_interaction_id", "session_id", "conversation", "thread_id", "cached_content",
    "cachedcontent", "metadata", "history", "context", "assistant_id")

internal fun privateBrain(
    settings: Settings, actor: Uuid, chat: Uuid,
    dispatch: VaultDispatch,
    accountReady: (ProviderSetting.Account) -> Boolean = { it.credential != null },
    latest: () -> Settings,
): VaultBrain? {
    fun selected(s: Settings): VaultChoice? {
        val ids = s.vaultModelPin.split('/')
        if (ids.size != 3) return null
        val p = s.providers.singleOrNull { it.id.toString() == ids[0] } ?: return null
        val m = p.models.singleOrNull { it.id.toString() == ids[1] } ?: return null
        return vaultChoice(p, m, accountReady).takeIf { it.pin == s.vaultModelPin }
    }
    val destination = selected(settings) ?: return null
    return object : VaultBrain {
        override fun instruction(task: TaskPrompt, original: String): String =
            task.resolve(settings.assistants.singleOrNull { it.id == actor }, original)
        override val binding = VaultBrainBinding(actor, chat, checkNotNull(destination.pin),
            destination.endpoint?.url?.toString() ?: "${destination.type} · ${destination.target.id}")
        override suspend fun run(instruction: String, input: String): String {
            val live = latest()
            val current = checkNotNull(selected(live))
            check(current.pin == destination.pin)
            val budget = live.taskModelProfile(actor, TaskModelKey.PRIVATE_VAULT)
            val result = current.generate(dispatch, instruction, input, live.vaultModelEffort,
                budget?.maxOutputTokens, budget?.contextTokens)
            check(selected(latest())?.pin == destination.pin)
            return result
        }
    }
}
