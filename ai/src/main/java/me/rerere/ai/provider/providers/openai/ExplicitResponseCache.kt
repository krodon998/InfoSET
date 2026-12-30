package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.CacheWriteTtlUsage
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.PromptCacheDirective
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import java.util.IdentityHashMap

/** Official Responses cache options are not a generic OpenAI-compatible protocol feature. */
fun supportsExplicitResponseCache(modelId: String): Boolean {
    val version = Regex("^gpt-(\\d+)(?:\\.(\\d+))?(?:-|$)", RegexOption.IGNORE_CASE)
        .find(modelId) ?: return false
    val major = version.groupValues[1].toIntOrNull() ?: return false
    val minor = version.groupValues[2].toIntOrNull() ?: 0
    return major >= 6 || major == 5 && minor >= 6
}

/** GPT-6.2 and later bill top-level instructions as fresh input. Put the
 * unchanged system projection in leading developer input on the official route.
 * Unknown/compatible models retain their existing transport contract. */
fun supportsLeadingDeveloperCache(modelId: String): Boolean {
    val version = Regex("^gpt-(\\d+)(?:\\.(\\d+))?(?:-|$)", RegexOption.IGNORE_CASE)
        .find(modelId) ?: return false
    val major = version.groupValues[1].toIntOrNull() ?: return false
    val minor = version.groupValues[2].toIntOrNull() ?: 0
    return major > 6 || major == 6 && minor >= 2
}

internal class ExplicitResponseCachePlan(
    private val boundaries: IdentityHashMap<UIMessagePart.Text, String>,
    defaultTtl: String,
) {
    val hasBreakpoints: Boolean get() = boundaries.isNotEmpty()
    val options = buildJsonObject {
        put("mode", "explicit")
        put("ttl", defaultTtl)
    }
    fun breakpoint(part: UIMessagePart.Text): JsonObject? = boundaries[part]?.let { ttl ->
        buildJsonObject {
            put("mode", "explicit")
            put("ttl", ttl)
        }
    }
    fun joinedInput(parts: List<UIMessagePart.Text>): JsonArray = buildJsonArray {
        parts.forEachIndexed { index, part ->
            add(buildJsonObject {
                put("type", "input_text")
                put("text", if (index == 0) part.text else "\n" + part.text)
                breakpoint(part)?.let { put("prompt_cache_breakpoint", it) }
            })
        }
    }
}

/** Operates only on the already selected, actual ordered projection; no request or cache data is stored.
 * A dynamic or unknown part stops the reusable prefix. Do not reorder or mark past that boundary.
 * The minimum is an estimate (not the provider tokenizer); actual hits/writes are only from usage.
 */
internal fun responseExplicitCachePlan(
    messages: List<UIMessage>,
    params: TextGenerationParams,
    supportedEndpoint: Boolean,
): ExplicitResponseCachePlan? {
    if (!supportedEndpoint || !supportsExplicitResponseCache(params.model.modelId)) return null
    // A caller supplying its own wire input/model owns the complete contract; no inferred markers.
    if (params.customBody.any { it.key in setOf("model", "input", "instructions", "previous_response_id", "conversation") }) return null
    if (messages.none { m -> m.parts.any { it is UIMessagePart.Text && it.promptCacheDirective != null } }) return null
    val requestedTtl = params.customBody.lastOrNull { it.key == "prompt_cache_options" }
        ?.value.let { it as? JsonObject }?.get("ttl").let { it as? JsonPrimitive }?.contentOrNull
    val defaultTtl = requestedTtl?.takeIf { it == "30m" || it == "12h" } ?: "30m"
    val boundaries = IdentityHashMap<UIMessagePart.Text, String>()
    val runs = mutableListOf<Pair<UIMessagePart.Text, String>>()
    var shortSeen = false
    var estimated = 0L
    var firstSystem = true
    loop@ for (message in messages) {
        if (message.role == MessageRole.SYSTEM) {
            if (!firstSystem) continue
            firstSystem = false
        }
        if (message.role != MessageRole.SYSTEM && !message.isValidToUpload()) break
        if (message.role != MessageRole.ASSISTANT && message.role != MessageRole.USER &&
            message.role != MessageRole.SYSTEM) break
        for (part in message.parts) {
            // Tool/media may contain changing data; no cache writes beyond an unclassified block.
            if (part !is UIMessagePart.Text) break@loop
            val directive = part.promptCacheDirective ?: break@loop
            if (directive == PromptCacheDirective.NO_BREAKPOINT) break@loop
            if (directive == PromptCacheDirective.TTL_30M) shortSeen = true
            estimated += (part.text.length / 4L)
            // Only input_text supports this marker. Never attach to an assistant output part.
            if (message.role == MessageRole.ASSISTANT || estimated < 1024L || part.text.isBlank()) continue
            val ttl = if (shortSeen) "30m" else "12h"
            // Consecutive writes of the same lifetime are redundant; retain the latest boundary.
            if (runs.lastOrNull()?.second == ttl) runs[runs.lastIndex] = part to ttl
            else if (runs.size < 4) runs += part to ttl
        }
    }
    runs.forEach { (part, ttl) -> boundaries[part] = ttl }
    // No eligible breakpoint is intentionally explicit-only with no writes.
    return ExplicitResponseCachePlan(boundaries, defaultTtl)
}

/** Provider-observed receipts only. Never infer writes from requested TTL or estimated lengths. */
internal fun responseCacheWrittenTokens(usage: JsonObject): Int = responseCacheWrittenTokensOrNull(usage) ?: 0

internal fun responseCacheWrittenTokensOrNull(usage: JsonObject): Int? {
    fun count(value: kotlinx.serialization.json.JsonElement?): Int? =
        (value as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 }
    val input = usage["input_tokens_details"] as? JsonObject
    count(input?.get("cache_write_tokens"))?.let { return it }
    responseCacheWriteBreakdown(usage)?.let { return it.total }
    return count(usage["cache_creation_input_tokens"])
}

/** The API returns both non-overlapping lifetime buckets or no verified total split. */
internal fun responseCacheWriteBreakdown(usage: JsonObject): CacheWriteTtlUsage? {
    val input = usage["input_tokens_details"] as? JsonObject ?: return null
    val detail = input["cache_write_tokens_details"] as? JsonObject ?: return null
    val short = (detail["ttl_30m_tokens"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 } ?: return null
    val long = (detail["ttl_12h_tokens"] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 } ?: return null
    val total = short.toLong() + long
    if (total > Int.MAX_VALUE) return null
    val aggregate = (input["cache_write_tokens"] as? JsonPrimitive)?.intOrNull
    if (aggregate != null && aggregate.toLong() != total) return null
    return CacheWriteTtlUsage(short, long)
}
