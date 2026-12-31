package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.agent.ToolReceipt
import me.rerere.ai.core.CacheWriteTtlUsage
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.providers.PartGroup
import me.rerere.ai.provider.providers.groupPartsByToolBoundary
import me.rerere.ai.ui.PromptCacheDirective
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.ToolApprovalState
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
    private val boundaries: IdentityHashMap<UIMessagePart, String>,
    private val textToolOutputs: IdentityHashMap<UIMessagePart.Tool, Boolean>,
    defaultTtl: String,
) {
    val hasBreakpoints: Boolean get() = boundaries.isNotEmpty()
    fun textToolOutput(tool: UIMessagePart.Tool): Boolean = textToolOutputs.containsKey(tool)
    val options = buildJsonObject {
        put("mode", "explicit")
        put("ttl", defaultTtl)
    }
    fun breakpoint(part: UIMessagePart): JsonObject? = boundaries[part]?.let { ttl ->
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
    val boundaries = IdentityHashMap<UIMessagePart, String>()
    val textToolOutputs = IdentityHashMap<UIMessagePart.Tool, Boolean>()
    data class Candidate(val part: UIMessagePart, val ttl: String, val stablePrefix: Boolean)
    val runs = mutableListOf<MutableList<Candidate>>()
    var shortSeen = false
    var estimated = 0L
    var firstSystem = true
    fun candidate(part: UIMessagePart, stable: Boolean) {
        if (estimated < 1024L) return
        val ttl = if (shortSeen) "30m" else "12h"
        val row = Candidate(part, ttl, stable)
        if (runs.lastOrNull()?.lastOrNull()?.ttl == ttl) runs.last().add(row)
        else runs.add(mutableListOf(row))
    }
    loop@ for (message in messages) {
        if (message.role == MessageRole.SYSTEM) {
            if (!firstSystem) continue
            firstSystem = false
        }
        if (message.role != MessageRole.SYSTEM && !message.isValidToUpload()) break
        if (message.role != MessageRole.ASSISTANT && message.role != MessageRole.USER &&
            message.role != MessageRole.SYSTEM) break
        fun settledOutput(text: UIMessagePart.Text): Boolean {
            if (text.promptCacheDirective == PromptCacheDirective.NO_BREAKPOINT ||
                ToolReceipt.fromOutput(text.text) == ToolReceipt.FAILED) return false
            val obj = runCatching { Json.parseToJsonElement(text.text) }.getOrNull() as? JsonObject
            val status = (obj?.get("status") as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
            return status !in setOf("cancel_requested", "cancelled", "canceled", "interrupted",
                "interrupted_before_dispatch", "pending", "in_progress") &&
                (obj?.get("outcome") as? JsonPrimitive)?.contentOrNull != "unknown"
        }
        fun eligibleTool(part: UIMessagePart.Tool): Boolean =
            !part.isProtectedVaultInvocation() &&
                part.promptCacheDirective != null && part.promptCacheDirective != PromptCacheDirective.NO_BREAKPOINT &&
                part.approvalState in setOf(ToolApprovalState.Auto, ToolApprovalState.Approved) &&
                part.startedAt != null && part.finishedAt != null && part.finishedAt >= part.startedAt &&
                part.toolCallId.isNotBlank() && part.toolName.isNotBlank() &&
                part.output.isNotEmpty() && part.output.all { it is UIMessagePart.Text && settledOutput(it) }
        val eligibleHistoricalAnswer = message.role == MessageRole.ASSISTANT && !message.isSynthetic &&
            message.parts.filterIsInstance<UIMessagePart.Text>().let { text ->
                (text.isNotEmpty() || message.parts.filterIsInstance<UIMessagePart.Tool>().any(::eligibleTool)) &&
                    text.all { it.promptCacheDirective != null && it.promptCacheDirective != PromptCacheDirective.NO_BREAKPOINT }
            }
        val groupEnds = IdentityHashMap<UIMessagePart.Tool, Boolean>()
        val grouped = IdentityHashMap<UIMessagePart.Tool, Boolean>()
        if (eligibleHistoricalAnswer) groupPartsByToolBoundary(message.parts).filterIsInstance<PartGroup.Tools>()
            .filter { group -> group.tools.all { it.promptCacheToolOutput && eligibleTool(it) } }.forEach { group ->
                group.tools.forEach { grouped[it] = true }
                groupEnds[group.tools.last()] = true
            }
        for (part in message.parts) {
            // A completed reasoning item inside an already selected historical answer is
            // ordinary replay, not a writable breakpoint. The serializer still scopes/filters
            // opaque reasoning as before; never infer authorization from this cache hint.
            if (part is UIMessagePart.Reasoning && eligibleHistoricalAnswer && part.finishedAt != null) continue
            // A completed ordinary tool response may use the documented input_text output block.
            // Only mark the end of the actual complete tool group; retain the same representation
            // for every eligible output in later requests, including those whose marker rolls off.
            // Untimed legacy, refused, answered, pending, synthetic or media tools remain barriers.
            if (part is UIMessagePart.Tool && eligibleHistoricalAnswer && eligibleTool(part)) {
                if (part.promptCacheDirective == PromptCacheDirective.TTL_30M ||
                    part.promptCacheDirective == PromptCacheDirective.INHERIT_REQUEST_TTL && defaultTtl == "30m") shortSeen = true
                if (grouped.containsKey(part)) {
                    textToolOutputs[part] = true
                    estimated += part.input.length / 4L + part.output.filterIsInstance<UIMessagePart.Text>().sumOf { it.text.length / 4L }
                    if (groupEnds.containsKey(part)) candidate(part, false)
                }
                continue
            }
            // Unclassified tool/media, live reasoning, and explicit no-cache terminate the prefix.
            if (part !is UIMessagePart.Text) break@loop
            val directive = part.promptCacheDirective ?: break@loop
            if (directive == PromptCacheDirective.NO_BREAKPOINT) break@loop
            if (directive == PromptCacheDirective.TTL_30M ||
                directive == PromptCacheDirective.INHERIT_REQUEST_TTL && defaultTtl == "30m") shortSeen = true
            estimated += (part.text.length / 4L)
            // Only input_text supports this marker. Never attach to an assistant output part.
            if (message.role == MessageRole.ASSISTANT || estimated < 1024L || part.text.isBlank()) continue
            candidate(part, message.role == MessageRole.SYSTEM || message.isSynthetic && message.developerInstruction)
        }
    }
    // Explicit-only lookup considers the endpoints in the incoming request, so sliding a
    // single breakpoint forward discards the previous endpoint even on an unchanged prefix.
    // Keep a stable anchor and recent endpoints inside the same eligible prefix. The longest
    // selected write and its lifetime are unchanged; at most four markers are emitted.
    fun select(run: List<Candidate>, count: Int, anchor: Boolean): List<Candidate> {
        if (run.size <= count) return run
        val indices = if (anchor) {
            val stable = run.indexOfLast { it.stablePrefix }.takeIf { it >= 0 } ?: 0
            (listOf(stable) + run.indices.toList().takeLast(count - 1)).distinct()
        } else run.indices.toList().takeLast(count)
        return indices.sorted().map { run[it] }
    }
    val selected = when (runs.size) {
        0 -> emptyList()
        1 -> select(runs.single(), 4, true)
        else -> {
            val early = select(runs.first(), 2, true)
            early + select(runs.last(), 4 - early.size, false)
        }
    }
    selected.forEach { boundaries[it.part] = it.ttl }
    // No eligible breakpoint is intentionally explicit-only with no writes.
    return ExplicitResponseCachePlan(boundaries, textToolOutputs, defaultTtl)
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
