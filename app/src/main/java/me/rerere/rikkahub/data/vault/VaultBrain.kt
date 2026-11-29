package me.rerere.rikkahub.data.vault

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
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

// The general provider stack can record request/response bodies. This text-only client has
// no event logger, cache, tools, redirects, or chat persistence.
internal fun privateBrain(settings: Settings, model: Model?, actor: Uuid, chat: Uuid): VaultBrain? {
    model ?: return null
    val provider = model.findProvider(settings.providers) as? ProviderSetting.OpenAI ?: return null
    if (!provider.enabled || provider.useResponseApi || provider.customHeaders.isNotEmpty() ||
        provider.apiKey.isBlank() || model.modelId.isBlank()) return null
    val url = (provider.baseUrl.trimEnd('/') + "/" + provider.chatCompletionsPath.trimStart('/')).toHttpUrlOrNull()
        ?: return null
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
    val apiKey = provider.apiKey.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty) ?: return null
    return object : VaultBrain {
        override val binding = VaultBrainBinding(actor, chat, model.modelId, url.toString())
        override suspend fun run(instruction: String, input: String): String = withContext(Dispatchers.IO) {
            val body = buildJsonObject {
                put("model", model.modelId)
                put("stream", false)
                put("messages", buildJsonArray {
                    add(buildJsonObject { put("role", "system"); put("content", instruction) })
                    add(buildJsonObject { put("role", "user"); put("content", input) })
                })
            }
            val req = Request.Builder().url(url).header("Authorization", "Bearer $apiKey")
                .post(body.toString().toRequestBody("application/json".toMediaType())).build()
            privateHttp.newCall(req).execute().use { response ->
                check(response.isSuccessful)
                val result = Json.parseToJsonElement(response.body.string()).jsonObject
                result.getValue("choices").jsonArray.first().jsonObject.getValue("message")
                    .jsonObject.getValue("content").jsonPrimitive.also { check(it.isString) }.content
                    .also { check(it.isNotBlank() && it.length <= 80_000) }
            }
        }
    }
}
