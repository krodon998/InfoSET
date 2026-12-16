package me.rerere.rikkahub.data.vault

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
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
    val binding: VaultBrainBinding
    suspend fun run(instruction: String, input: String): String
}

private val privateHttp = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
    .retryOnConnectionFailure(false).callTimeout(90, TimeUnit.SECONDS).build()

internal enum class PrivateApi(val label: String) {
    CHAT("Chat Completions"), RESPONSES("Responses"), CLAUDE("Anthropic"), GEMINI("Gemini"),
}

internal class PrivateEndpoint(
    val api: PrivateApi, val url: HttpUrl, val model: String, private val key: String, val pin: String,
) {
    fun payload(instruction: String, input: String) = buildJsonObject {
        if (api != PrivateApi.GEMINI) put("model", model)
        when (api) {
            PrivateApi.CHAT, PrivateApi.CLAUDE -> {
                if (api == PrivateApi.CLAUDE) {
                    put("max_tokens", 4096)
                    put("system", instruction)
                }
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
            }
            PrivateApi.GEMINI -> {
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
    }

    fun request(instruction: String, input: String): Request {
        val builder = Request.Builder().url(url)
        when (api) {
            PrivateApi.CLAUDE -> builder.header("x-api-key", key).header("anthropic-version", "2023-06-01")
            PrivateApi.GEMINI -> builder.header("x-goog-api-key", key)
            else -> builder.header("Authorization", "Bearer $key")
        }
        return builder.post(payload(instruction, input).toString().toRequestBody("application/json".toMediaType())).build()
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

    suspend fun generate(instruction: String, input: String): String = withContext(Dispatchers.IO) {
        try {
            privateHttp.newCall(request(instruction, input)).execute().use { response ->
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
    val provider: ProviderSetting, val model: Model, val endpoint: PrivateEndpoint?, val problem: String?,
)

internal fun vaultChoice(p: ProviderSetting, m: Model): VaultChoice {
    fun reject(reason: String) = VaultChoice(p, m, null, reason)
    if (!p.enabled) return reject("供应商未启用")
    if (p !is ProviderSetting.ApiKey) return reject("账号型接口不支持独立密钥会话")
    if (m.type != ModelType.CHAT || m.modelId.isBlank() ||
        Modality.TEXT !in m.inputModalities || Modality.TEXT !in m.outputModalities) return reject("需要文本输入与输出")
    if (p.customHeaders.isNotEmpty() || m.customHeaders.isNotEmpty() ||
        m.customBodies.isNotEmpty() || m.providerOverwrite != null) return reject("不支持自定义请求或供应商覆盖")
    val key = p.apiKey.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty)
        ?: return reject("缺少独立接口密钥")
    if (key.any { it.code !in 33..126 }) return reject("密钥格式无效")
    val base = p.baseUrl.toHttpUrlOrNull() ?: return reject("接口地址无效")
    if (!base.isHttps || base.username.isNotEmpty() || base.password.isNotEmpty() ||
        base.query != null || base.fragment != null) return reject("需要无凭据、无查询参数的 HTTPS 地址")
    val api = when (p) {
        is ProviderSetting.OpenAI -> if (p.useResponseApi) PrivateApi.RESPONSES else PrivateApi.CHAT
        is ProviderSetting.Claude -> PrivateApi.CLAUDE
        is ProviderSetting.Google -> {
            if (p.vertexAI || p.useInteractionsApi) return reject("请选择 Gemini 密钥模式的 generateContent")
            PrivateApi.GEMINI
        }
    }
    val path = when (p) {
        is ProviderSetting.OpenAI -> if (p.useResponseApi) p.responsesPath else p.chatCompletionsPath
        is ProviderSetting.Claude -> "messages"
        is ProviderSetting.Google -> {
            val id = m.modelId.removePrefix("models/")
            if (!id.matches(Regex("[a-zA-Z0-9_.-]+"))) return reject("Gemini 模型名称无效")
            "models/$id:generateContent"
        }
    }.trimStart('/')
    if (path.isBlank() || path.any { it in "?#\\%" || it.isWhitespace() } ||
        path.split('/').any { it == "." || it == ".." }) return reject("接口路径无效")
    val url = (base.toString().trimEnd('/') + "/" + path).toHttpUrlOrNull() ?: return reject("接口路径无效")
    val identity = listOf(p.id, m.id, m.modelId, api.name, url).joinToString("\u0000")
    val pin = "${p.id}/${m.id}/" + java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
        .joinToString("") { "%02x".format(it) }
    return VaultChoice(p, m, PrivateEndpoint(api, url, m.modelId, key, pin), null)
}

internal fun Settings.vaultChoices() = providers.flatMap { p -> p.models.map { vaultChoice(p, it) } }

internal fun privateBrain(settings: Settings, actor: Uuid, chat: Uuid, latest: () -> Settings): VaultBrain? {
    if (settings.vaultModelPin.isEmpty()) return null
    fun selected(s: Settings): PrivateEndpoint? {
        val ids = s.vaultModelPin.split('/')
        if (ids.size != 3) return null
        val p = s.providers.singleOrNull { it.id.toString() == ids[0] } ?: return null
        val m = p.models.singleOrNull { it.id.toString() == ids[1] } ?: return null
        return vaultChoice(p, m).endpoint?.takeIf { it.pin == s.vaultModelPin }
    }
    val destination = selected(settings) ?: return null
    return object : VaultBrain {
        override val binding = VaultBrainBinding(actor, chat, destination.pin, destination.url.toString())
        override suspend fun run(instruction: String, input: String): String {
            val current = checkNotNull(selected(latest()))
            check(current.pin == destination.pin)
            val result = current.generate(instruction, input)
            check(selected(latest())?.pin == destination.pin)
            return result
        }
    }
}
