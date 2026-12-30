package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl

/** Match the actual direct HTTPS destination, not a provider name, alias or compatible gateway. */
fun HttpUrl.isDirectOfficialOpenAITextEndpoint(): Boolean =
    scheme == "https" && host == "api.openai.com" && port == 443 &&
        encodedPath in setOf("/v1/responses", "/v1/chat/completions") &&
        query == null && fragment == null && username.isEmpty() && password.isEmpty()

internal class OfficialTextPrivacyException(message: String) : IllegalArgumentException(message)
private inline fun requirePrivacy(condition: Boolean, message: () -> String) {
    if (!condition) throw OfficialTextPrivacyException(message())
}

/**
 * Normal InfoSET text requests use locally managed history. Explicitly decline persisted
 * response/completion state, including when the project's API call logging defaults to all.
 * This is not Zero Data Retention and does not override provider abuse-monitoring policies.
 * Validate AFTER custom-body merge. Never silently discard a caller's stateful reference.
 */
internal fun JsonObject.withOfficialTextPrivacy(destination: HttpUrl): JsonObject {
    if (!destination.isDirectOfficialOpenAITextEndpoint()) return this
    requirePrivacy(this["store"] == null || this["store"] == JsonPrimitive(false)) {
        "官方直连默认不保存响应；自定义请求体 store 必须为 false。请移除冲突参数，未发送请求。"
    }
    if (destination.encodedPath == "/v1/responses") {
        requirePrivacy(listOf("conversation", "previous_response_id").all { this[it] == null || this[it] == JsonNull }) {
            "官方直连使用本地上下文，不支持自定义服务端会话引用（conversation / previous_response_id）。请移除冲突参数，未发送请求。"
        }
        requirePrivacy(this["background"] == null || this["background"] == JsonPrimitive(false) ||
            this["background"] == JsonNull) {
            "普通官方直连不支持自定义后台保存窗口；请使用单独的后台任务设置，未发送请求。"
        }
    } else {
        val options = this["prompt_cache_options"] as? JsonObject
        requirePrivacy(options?.get("ttl") != JsonPrimitive("12h")) {
            "12 小时缓存需要官方 Responses API；请切换接口或选择 30 分钟，未发送请求。"
        }
    }
    return if (this["store"] == JsonPrimitive(false)) this else JsonObject(this + ("store" to JsonPrimitive(false)))
}
