package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.provider.CustomBody
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.util.json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.random.Random

@kotlinx.serialization.Serializable
enum class OfficialOpenAITier(val wire: String) { AUTO("auto"), STANDARD("default"), FLEX("flex") }

fun ProviderSetting?.isOfficialOpenAI(): Boolean {
    val provider = this as? ProviderSetting.OpenAI ?: return false
    // Match the actual request URL, not merely the configured base host.
    val url = (provider.baseUrl + if (provider.useResponseApi) provider.responsesPath else provider.chatCompletionsPath)
        .toHttpUrlOrNull() ?: return false
    val expected = if (provider.useResponseApi) "/v1/responses" else "/v1/chat/completions"
    return url.scheme == "https" && url.host == "api.openai.com" && url.port == 443 &&
        url.encodedPath == expected && url.query == null && url.fragment == null &&
        url.username.isEmpty() && url.password.isEmpty()
}

fun Model.supportsOfficialFlex(): Boolean {
    if (type != ModelType.CHAT) return false
    // Deliberately conservative. No alias matching across gateway names or newer model families.
    return modelId.lowercase() in setOf(
        "gpt-5.6", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna",
        "gpt-6-astra", "gpt-6-sol", "gpt-6-luna", "gpt-6.1-sol", "gpt-6.1-terra",
    )
}

/** Verified official model IDs from the current pricing and cache docs, not a generic name regex. */
private val officialCacheLifetimeModelIds = setOf(
    "gpt-5.6", "gpt-5.6-sol", "gpt-5.6-terra", "gpt-5.6-luna",
    "gpt-6-astra", "gpt-6-sol", "gpt-6-luna", "gpt-6.1-sol", "gpt-6.1-terra",
    "gpt-6.2-astra", "gpt-6.2-sol", "gpt-6.3-astra",
)

/** String-based ID check for use without a full Model instance (e.g. from context projection). */
fun supportsOfficialCacheLifetimeModelId(modelId: String): Boolean =
    modelId.lowercase() in officialCacheLifetimeModelIds

fun Model.supportsOfficialCacheLifetime(): Boolean =
    type == ModelType.CHAT && supportsOfficialCacheLifetimeModelId(modelId)

@kotlinx.serialization.Serializable
enum class OfficialOpenAICacheTtl(val wire: String) { SHORT("30m"), LONG("12h") }

fun Model.officialCacheTtl(): OfficialOpenAICacheTtl {
    val body = customBodies.lastOrNull { it.key == "prompt_cache_options" }?.value as? JsonObject
    val ttl = (body?.get("ttl") as? JsonPrimitive)?.contentOrNull
    return OfficialOpenAICacheTtl.entries.firstOrNull { it.wire == ttl }
        ?: officialPromptCacheTtl ?: OfficialOpenAICacheTtl.LONG
}

/** Explicitly editing the control may replace the TTL in the model's own custom
 * body, but keep the remaining options. Assistant/task overrides remain deliberate. */
fun Model.withOfficialCacheTtl(ttl: OfficialOpenAICacheTtl): Model = copy(
    officialPromptCacheTtl = ttl,
    customBodies = customBodies.map {
        if (it.key == "prompt_cache_options" && it.value is JsonObject)
            it.copy(value = JsonObject(it.value + ("ttl" to JsonPrimitive(ttl.wire)))) else it
    },
)

fun Model.supportsOfficialDiscountedBackground(): Boolean =
    type == ModelType.CHAT && modelId.lowercase() in setOf(
        "gpt-6.3-astra", "gpt-6.2-astra", "gpt-6.2-sol", "gpt-6.1-terra", "gpt-6-luna"
    )

private fun List<CustomBody>.configuredTier(): String? =
    lastOrNull { it.key == "service_tier" }?.value?.let { (it as? JsonPrimitive)?.contentOrNull }

fun Model.officialTier(): OfficialOpenAITier? = officialProcessingTier

fun Model.withOfficialTier(tier: OfficialOpenAITier?): Model = copy(
    officialProcessingTier = tier,
)

/** Prevent generic model routing from converting a discounted request into a higher-priced one. */
class DiscountedProcessingException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Called by both concrete OpenAI provider and shared runtime, including account/other providers. */
fun Model.requireOfficialProcessingProvider(provider: ProviderSetting?) {
    if (officialProcessingTier != null && !provider.isOfficialOpenAI()) {
        throw DiscountedProcessingException("所选处理档位仅适用官方 OpenAI API 端点；未发送请求。请改回官方端点或清除该设置。")
    }
}

internal fun TextGenerationParams.forOfficialProcessing(provider: ProviderSetting.OpenAI): TextGenerationParams {
    model.requireOfficialProcessingProvider(provider)
    if (!provider.isOfficialOpenAI()) return this
    val custom = customBody
    val modelOverride = custom.lastOrNull { it.key == "model" }?.value
    val sameModel = modelOverride == null ||
        (modelOverride is JsonPrimitive && modelOverride.isString && modelOverride.content == model.modelId)
    val reasoning = (custom.lastOrNull { it.key == "reasoning" }?.value
        ?: model.customBodies.lastOrNull { it.key == "reasoning" }?.value) as? JsonObject
    val proMode = (reasoning?.get("mode") as? JsonPrimitive)?.contentOrNull == "pro"
    val tier = model.officialProcessingTier?.wire ?: customBody.configuredTier()
        ?: model.customBodies.configuredTier() ?: if (sameModel && !proMode && model.supportsOfficialFlex()) "flex" else null
    val background = (custom + model.customBodies).any {
        it.key == "background" && (it.value as? JsonPrimitive)?.contentOrNull == "true" ||
            it.key == "background_options"
    }
    if (background) throw DiscountedProcessingException(
        "通用请求不支持后台完成窗口；请在官方模型高级设置启用后台待办分析，未发送请求。"
    )
    if (tier == "flex") {
        if (proMode) throw DiscountedProcessingException("Pro 模式按标准费率计费，不能与 Flex 同时使用；未发送请求。")
        if (!model.supportsOfficialFlex()) throw DiscountedProcessingException(
            "该官方 API 模型的 Flex 能力尚未确认；未发送请求。"
        )
        // Generic custom bodies are merged last by both wire encoders. Never validate one
        // model and send a different model, even if a profile changes after selection.
        val override = custom.lastOrNull { it.key == "model" }?.value
        if (override != null && (override !is JsonPrimitive || !override.isString || override.content != model.modelId)) {
            throw DiscountedProcessingException("Flex 模型不能由自定义请求体替换；未发送请求。")
        }
    }
    var effective = if (tier == null) custom else
        custom.filterNot { it.key == "service_tier" } + CustomBody("service_tier", JsonPrimitive(tier))
    // Only direct key-based Responses with a documented model. The compatibility
    // path and OAuth never inherit these defaults, and Chat Completions has no 12h TTL.
    if (provider.useResponseApi && sameModel && model.supportsOfficialCacheLifetime()) {
        val requestOptions = effective.lastOrNull { it.key == "prompt_cache_options" }
        val explicit = requestOptions?.value ?: model.customBodies.lastOrNull { it.key == "prompt_cache_options" }?.value
        if (explicit == null || explicit is JsonObject && "ttl" !in explicit) {
            val ttl = (model.officialPromptCacheTtl ?: OfficialOpenAICacheTtl.LONG).wire
            val options = (explicit as? JsonObject).orEmpty() + ("ttl" to JsonPrimitive(ttl))
            effective = effective.filterNot { it.key == "prompt_cache_options" } +
                CustomBody("prompt_cache_options", JsonObject(options))
        } else if (requestOptions == null) {
            effective = effective + CustomBody("prompt_cache_options", explicit)
        }
    }
    return if (effective == custom) this else copy(customBody = effective)
}

internal fun TextGenerationParams.isFlexRequest(): Boolean = customBody.configuredTier() == "flex"

internal fun flexRepeatDelayMillis(
    status: Int, errorCode: String?, shouldRetry: String?, retryAfterMs: String?,
    retryAfter: String?, nowWallMs: Long, elapsedMs: Long, attempt: Int,
    fallbackMs: Long,
): Long? {
    if (status != 429 || errorCode != "flex_unavailable" ||
        shouldRetry.equals("false", ignoreCase = true) || attempt >= 3) return null
    val millis = retryAfterMs?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
        ?: retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0 && it <= Long.MAX_VALUE / 1000 }?.times(1000)
        ?: retryAfter?.let {
            runCatching {
                (ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - nowWallMs)
                    .coerceAtLeast(0)
            }.getOrNull()
        }
        ?: fallbackMs.coerceAtLeast(1000)
    // Only retry within a fixed per-dispatch 15-minute budget, never reset on each attempt.
    return millis.takeIf { elapsedMs < 900_000 && it < 900_000 - elapsedMs }
}

/** Runs on OkHttp's IO worker, before any SSE or response body is handed to the user. */
internal class OfficialFlexRetryInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val started = System.nanoTime()
        var attempt = 1
        while (true) {
            if (chain.call().isCanceled()) throw IOException("Flex request cancelled")
            val response = chain.proceed(request)
            // Durable memory attempts cannot repeat even a Flex rejection inside the same charge fence.
            if (response.code != 429 || request.body?.isOneShot() == true) return response
            val code = runCatching {
                json.parseToJsonElement(response.peekBody(64 * 1024L).string()).jsonObject["error"]
                    ?.jsonObject?.get("code")?.jsonPrimitive?.contentOrNull
            }.getOrNull()
            val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
            val delay = flexRepeatDelayMillis(response.code, code, response.header("x-should-retry"),
                response.header("retry-after-ms"), response.header("Retry-After"),
                System.currentTimeMillis(), elapsed, attempt,
                (1000L shl (attempt - 1)) + Random.nextLong(1000))
                ?: return response
            response.close()
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delay)
            while (true) {
                if (chain.call().isCanceled()) throw IOException("Flex request cancelled")
                val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
                if (remaining <= 0) break
                Thread.sleep(minOf(remaining + 1, 250))
            }
            if (TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started) >= 900_000)
                throw IOException("Flex deadline reached; no request was repeated")
            attempt++
        }
    }
}
