package me.rerere.rikkahub.data.runtime

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.openai.isOfficialOpenAI
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** This describes the actual serializer/route, not a promise about vendor pricing or a bill. */
internal enum class OutputCapTransport { KNOWN_FIELD, UNVERIFIED_GATEWAY, OMITTED }

/** Codex OAuth deliberately omits the cap; compatible relays can encode it but enforcement
 * has not been verified. A paid hard-budget mode must not reserve an unenforceable max. */
internal fun ProviderSetting?.outputCapTransport(): OutputCapTransport = when (this) {
    is ProviderSetting.ChatGPT -> OutputCapTransport.OMITTED
    is ProviderSetting.Grok -> OutputCapTransport.KNOWN_FIELD // Grok Responses capability includes max_output_tokens.
    is ProviderSetting.OpenAI -> {
        val url = (baseUrl + if (useResponseApi) responsesPath else chatCompletionsPath).toHttpUrlOrNull()
        if (isOfficialOpenAI() ||
            (!useResponseApi && url != null && url.scheme == "https" && url.host == "api.deepseek.com" && url.port == 443 &&
                url.encodedPath in setOf("/chat/completions", "/v1/chat/completions") &&
                url.query == null && url.fragment == null))
            OutputCapTransport.KNOWN_FIELD
        else OutputCapTransport.UNVERIFIED_GATEWAY
    }
    is ProviderSetting.Claude -> if (baseUrl.toHttpUrlOrNull()?.let { it.isHttps && it.host == "api.anthropic.com" } == true)
        OutputCapTransport.KNOWN_FIELD else OutputCapTransport.UNVERIFIED_GATEWAY
    is ProviderSetting.Google -> if (vertexAI || baseUrl.toHttpUrlOrNull()?.let {
            it.isHttps && it.host == "generativelanguage.googleapis.com"
        } == true) OutputCapTransport.KNOWN_FIELD else OutputCapTransport.UNVERIFIED_GATEWAY
    null -> OutputCapTransport.UNVERIFIED_GATEWAY
}

private val outputFields = setOf("max_tokens", "max_completion_tokens", "max_output_tokens",
    "maxoutputtokens", "max_tokens_to_sample")

private fun keyName(key: String): String = key.trim().lowercase()

private fun pruneOutputOverrides(value: JsonElement): JsonElement =
    if (value is JsonObject) JsonObject(value.filterKeys { keyName(it) !in outputFields }
        .mapValues { pruneOutputOverrides(it.value) })
    else value

/** Remove all later-merged output aliases, including Google's nested generationConfig.
 * Never replace an entire generation object with a nonobject. Keep unrelated settings. */
internal fun TextGenerationParams.enforceOutputTokenCap(
    provider: ProviderSetting, cap: Int, requireVerifiedTransport: Boolean = false,
): TextGenerationParams {
    require(cap > 0)
    when (provider.outputCapTransport()) {
        OutputCapTransport.OMITTED -> throw TaskProfileBoundaryException(
            "当前订阅接口不接受最大输出预算，未发送请求。请清空本任务上限或更换支持的接口。")
        OutputCapTransport.UNVERIFIED_GATEWAY -> if (requireVerifiedTransport)
            throw TaskProfileBoundaryException(
                "当前中转接口的输出上限未核验，不在记忆硬费用预算下发送请求。")
        OutputCapTransport.KNOWN_FIELD -> Unit
    }
    val actual = minOf(cap, maxTokens?.takeIf { it > 0 } ?: cap,
        model.maxOutputTokens?.takeIf { it > 0 } ?: cap)
    val body = customBody.mapNotNull { custom ->
        val key = keyName(custom.key)
        if (key in outputFields) null
        else {
            if (key in setOf("generationconfig", "generation_config") && custom.value !is JsonObject)
                throw TaskProfileBoundaryException("自定义生成参数覆盖输出上限，未发送请求。")
            custom.copy(value = pruneOutputOverrides(custom.value))
        }
    }
    return copy(maxTokens = actual, customBody = body)
}
