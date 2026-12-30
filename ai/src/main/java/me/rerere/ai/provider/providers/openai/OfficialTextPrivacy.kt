package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.Response
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull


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

/** A bounded, public diagnostic receipt, never the provider's raw error text or payload. */
class OfficialTextHttpFailure internal constructor(val statusCode: Int, val safeErrorCode: String?, val missingScope: String? = null,
    val safeParam: String? = null) :
    java.io.IOException("HTTP $statusCode" + (safeErrorCode?.let { " · $it" } ?: "") + "： " + when {
        missingScope == "api.responses.write" -> "此密钥缺少 Responses 写入权限（api.responses.write），请由项目管理员确认授权。"
        missingScope == "api.chat_completions.write" -> "此密钥缺少 Chat Completions 写入权限（api.chat_completions.write），请由项目管理员确认授权。"
        safeErrorCode == "flex_unavailable" -> "Flex 暂无容量，可以稍后手动重试。"
        statusCode == 429 -> "请求限额、余额或容量不足，请检查供应商状态后手动重试。"
        statusCode == 401 || statusCode == 403 -> "请检查 API 密钥、项目权限与模型权限。"
        statusCode == 400 || statusCode == 422 -> "请检查模型、处理档位和接口参数。"
        statusCode == 404 -> "请检查模型及接口是否可用。"
        statusCode >= 500 -> "服务暂不可用，请稍后手动重试。"
        else -> "请求未完成，请检查供应商状态。"
    } + (safeParam?.let { " param=$it" } ?: ""))

fun isSafeOfficialTextErrorCode(code: String): Boolean = code in setOf(
    "flex_unavailable", "rate_limit_exceeded", "insufficient_quota", "model_not_found",
    "invalid_api_key", "permission_denied", "unsupported_value", "invalid_request_error",
    "context_length_exceeded", "server_error", "service_unavailable", "insufficient_permissions",
    "invalid_encrypted_content", "unsupported_parameter", "invalid_json_schema", "invalid_prompt",
    "server_is_overloaded", "credit_balance_exhausted", "organization_spend_limit_exceeded", "api_key_spend_limit_exceeded")

internal fun Response.officialTextHttpFailure(): OfficialTextHttpFailure {
    val fields = runCatching {
        val root = Json.parseToJsonElement(peekBody(8192).string()) as? JsonObject
        val err = root?.get("error") as? JsonObject
        val code = ((err?.get("code") ?: root?.get("code")) as? JsonPrimitive)?.contentOrNull
            ?.takeIf(::isSafeOfficialTextErrorCode)
        val message = (err?.get("message") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val scope = if (this.code == 401 || this.code == 403) {
            Regex("""(?i)\bMissing scopes:\s*(api\.responses\.write|api\.chat_completions\.write)(?![A-Za-z0-9_]|\.[A-Za-z0-9_])""")
                .find(message)?.groupValues?.get(1)?.lowercase()
        } else null
        Triple(code, scope, (err ?: root)?.safeParam())
    }.getOrNull()
    return OfficialTextHttpFailure(this.code, fields?.first, fields?.second, fields?.third)
}

// Only protocol field names. Never copy user-defined keys from schemas or tool arguments.
private val safeParamPath = Regex(
    """(?:input|tools)(?:\[[0-9]{1,6}])?(?:\.(?:type|role|phase|content|text|call_id|id|arguments|name|output|summary|encrypted_content|parameters|prompt_cache_breakpoint)(?:\[[0-9]{1,6}])?){0,4}"""
)

fun isSafeOfficialTextParam(value: String): Boolean = value in setOf(
    "model", "temperature", "top_p", "service_tier", "store", "max_output_tokens",
    "reasoning", "reasoning.effort", "reasoning.summary", "reasoning.mode", "reasoning.context",
    "prompt_cache_key", "prompt_cache_options", "prompt_cache_options.mode", "prompt_cache_options.ttl",
    "include", "instructions", "tool_choice", "parallel_tool_calls",
) || safeParamPath.matches(value)

private fun JsonObject.safeParam() =
    (get("param") as? JsonPrimitive)?.contentOrNull?.takeIf(::isSafeOfficialTextParam)

/** A failed Responses payload can arrive on a successful transport. It has no HTTP error status. */
class OfficialResponsesFailure internal constructor(
    val event: String, val safeErrorCode: String?, val safeParam: String?,
) : RuntimeException("Responses $event" + (safeErrorCode?.let { " · $it" } ?: "") +
    "：请求失败。" + (safeParam?.let { " param=$it" } ?: ""))

internal fun officialResponsesFailure(error: JsonObject?, streamError: Boolean = false): OfficialResponsesFailure {
    val fields = error?.get("error") as? JsonObject ?: error
    val code = (fields?.get("code") as? JsonPrimitive)?.contentOrNull?.takeIf(::isSafeOfficialTextErrorCode)
    return OfficialResponsesFailure(if (streamError) "error" else "response.failed", code, fields?.safeParam())
}

internal fun JsonObject.checkOfficialResponseStatus() {
    if (get("status") == JsonPrimitive("failed")) throw officialResponsesFailure(this)
}
