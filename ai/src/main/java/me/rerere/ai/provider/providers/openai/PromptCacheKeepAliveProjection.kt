package me.rerere.ai.provider.providers.openai

import java.security.MessageDigest
import kotlinx.serialization.json.*
import me.rerere.ai.provider.ProviderSetting

/**
 * Derives a minimal request from a freshly assembled real request, never from retained
 * conversation content. Deliberately supports only an isolated text/developer prefix
 * and one explicit 30m breakpoint, without tools, private transcript replay or custom
 * headers. The caller must obtain the authoritative fresh authorization/version and
 * actual upcoming request, and must atomically reserve budget before dispatch.
 */
internal object PromptCacheKeepAliveProjection {
    data class Projection(
        val identity: PromptCacheKeepAlivePolicy.Identity,
        val freshBody: JsonObject,
    )

    fun fromFreshRequest(
        provider: ProviderSetting.OpenAI,
        actualModel: String,
        serializedRequest: JsonObject,
        authorizationVersion: String,
    ): Projection? {
        if (!provider.enabled || !provider.useResponseApi ||
            provider.baseUrl.trimEnd('/') != "https://api.openai.com/v1" ||
            provider.responsesPath != "/responses" ||
            provider.customHeaders.isNotEmpty() || authorizationVersion.isBlank()) return null
        // Multi-key roulette cannot establish the same account/credential.
        val key = provider.apiKey.trim()
        if (key.isBlank() || key.any { it.isWhitespace() || it == ',' }) return null
        if (serializedRequest["model"]?.primitiveString() != actualModel) return null
        // Strict allowlist. New fields require explicit review; especially no tools,
        // configuration updates, previous_response_id, service tier or external effects.
        if (serializedRequest.keys.any { it !in setOf(
                "model", "stream", "store", "input", "reasoning", "include", "text",
                "temperature", "top_p", "max_output_tokens", "prompt_cache_key", "prompt_cache_options"
            ) }) return null
        val options = serializedRequest["prompt_cache_options"] as? JsonObject ?: return null
        if (options["mode"]?.primitiveString() != "explicit" ||
            options["ttl"]?.primitiveString() != "30m" ||
            options.keys.any { it !in setOf("mode", "ttl") }) return null
        val input = serializedRequest["input"] as? JsonArray ?: return null
        val prefix = mutableListOf<JsonElement>()
        var reached = false
        var markerCount = 0
        for (raw in input) {
            val message = raw as? JsonObject ?: return null
            val content = message["content"] as? JsonArray
            val pieces = content.orEmpty()
            for (part in pieces) {
                val block = part as? JsonObject ?: return null
                if ("prompt_cache_breakpoint" in block) markerCount++
            }
            if (reached) continue
            if (message["role"]?.primitiveString() != "developer" ||
                content == null || content.isEmpty() ||
                message.keys.any { it !in setOf("type", "role", "content") }) return null
            for ((index, part) in content.withIndex()) {
                val block = part as? JsonObject ?: return null
                if (block["type"]?.primitiveString() != "input_text" ||
                    block["text"]?.primitiveString() == null ||
                    block.keys.any { it !in setOf("type", "text", "prompt_cache_breakpoint") }) return null
                if ("prompt_cache_breakpoint" in block) {
                    val marker = block["prompt_cache_breakpoint"] as? JsonObject ?: return null
                    if (marker["mode"]?.primitiveString() != "explicit" ||
                        marker["ttl"]?.primitiveString()?.let { it != "30m" } == true ||
                        marker.keys.any { it !in setOf("mode", "ttl") } ||
                        index != content.lastIndex) return null
                    reached = true
                }
            }
            prefix += message
        }
        if (!reached || markerCount != 1) return null
        val stable = JsonObject(serializedRequest.filterKeys { it !in setOf(
            "input", "stream", "store", "max_output_tokens"
        ) } + ("input" to JsonArray(prefix)))
        // Route digest is for memory-local comparison only, not logging/persistence.
        val route = sha256(provider.id.toString() + "\n" + key)
        val identity = PromptCacheKeepAlivePolicy.Identity(
            officialEndpoint = "https://api.openai.com/v1/responses",
            directApiKey = true,
            accountRouteDigest = route,
            actualModel = actualModel,
            prefixDigest = sha256(stable.toString()),
            authorizationVersion = authorizationVersion,
        )
        val body = JsonObject(stable + mapOf(
            "stream" to JsonPrimitive(false),
            "store" to JsonPrimitive(false),
            "max_output_tokens" to JsonPrimitive(PromptCacheKeepAlivePolicy.OUTPUT_CAP),
            "input" to JsonArray(prefix + buildJsonObject {
                put("role", "user")
                put("content", buildJsonArray {
                    add(buildJsonObject {
                        put("type", "input_text")
                        put("text", "Reply OK.")
                    })
                })
            }),
        ))
        return Projection(identity, body)
    }

    private fun JsonElement.primitiveString(): String? = (this as? JsonPrimitive)
        ?.takeIf { it.isString }?.content

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
