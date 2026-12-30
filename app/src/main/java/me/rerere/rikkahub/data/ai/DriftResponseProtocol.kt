package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.*
import me.rerere.ai.provider.TextGenerationResult
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.MemoryGalaxyToolNames

/** Strict assignment proposals, not authority or write receipts. Never expose raw model content
 * in diagnostics. Explicit provider refusal and interrupted output authorize no writes. */
internal data class DriftTerminal(val reason: String, val confirmedCap: Boolean = false)

internal data class DriftReply(
    val response: TextGenerationResult,
    val kept: Set<String>,
    val diagnostic: String? = null,
    val terminal: DriftTerminal? = null,
) {
    /** A business terminal is not a transport error. Feed a nonempty, sanitized local
     * completion to the single-step AgentLoop rather than throw through its suspended
     * response callback. The original Provider usage was already recorded. No tools,
     * reasoning, partial model text or retry is allowed from a terminal response. */
    fun forLocalDispatch(): DriftReply {
        val stop = terminal ?: diagnostic?.takeIf {
            response.message.getTools().isEmpty() && kept.isEmpty()
        }?.let { DriftTerminal(it) } ?: return this
        return copy(response = response.copy(message = response.message.copy(
            parts = listOf(UIMessagePart.Text(stop.reason)))),
            diagnostic = stop.reason, terminal = stop, kept = emptySet())
    }
}

internal fun driftResponseStop(reason: String?, completion: Int?, limit: Int?): String? {
    val status = reason?.trim()?.lowercase().orEmpty()
    return when {
        status in setOf("refusal", "refused", "content_filter", "safety", "blocked", "recitation", "prohibited_content",
            "incomplete:content_filter", "incomplete:safety") -> "模型明确拒绝或安全过滤；未执行本次输出，也不会自动重试。"
        compressionOutputInterrupted(reason, completion, limit) || status in setOf("max_output_tokens", "max_token") ->
            "模型输出达到长度上限；未执行截断结果。本次输出额度 ${limit ?: "未知"}，已报输出 token ${completion ?: "未知"}。可手动选择更少的原子或提高本任务输出额度。"
        compressionUnsuccessfulFinish(reason) || status in setOf("aborted", "insufficient_system_resource", "malformed_function_call", "other") ->
            "模型返回未完成状态；未执行本次结果，不自动重试。"
        else -> null
    }
}

/** Native function calls and a plain JSON envelope are both supported. The latter is
 * translated into local-only calls, never sent back to the model. Do not salvage an
 * unparseable/truncated envelope: only independently well-formed records qualify. */
internal fun inspectDriftReply(
    response: TextGenerationResult,
    outputLimit: Int?,
    atoms: Set<String>,
    galaxies: Set<String>,
    atomAliases: List<String> = emptyList(),
    galaxyAliases: List<String> = emptyList(),
): DriftReply {
    driftResponseStop(response.finishReason, response.usage?.completionTokens, outputLimit)?.let {
        // A provider may enforce its own smaller default even without a requested cap.
        // Explicit length status plus a positive actual receipt is authoritative. Without
        // a finish status only an actually reached known cap can justify a smaller page.
        val completion = response.usage?.completionTokens ?: -1
        val finish = response.finishReason?.trim()?.lowercase()?.removePrefix("incomplete:")
        val explicitLength = finish in setOf("length", "max_tokens", "max_output_tokens", "max_token")
        val confirmedCap = it.startsWith("模型输出达到长度上限") && completion > 0 &&
            (explicitLength || finish.isNullOrBlank() && outputLimit != null && outputLimit > 0 && completion >= outputLimit)
        return DriftReply(response, emptySet(), it, DriftTerminal(it, confirmedCap)).forLocalDispatch()
    }
    val valid = mutableListOf<UIMessagePart.Tool>()
    val kept = linkedSetOf<String>()
    var malformed = 0
    var outside = 0
    val names = hashSetOf<String>()
    fun string(value: JsonElement?): String? = (value as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
    fun strings(value: JsonElement?): List<String>? {
        val arr = value as? JsonArray ?: return null
        val result = arr.mapNotNull(::string)
        return result.takeIf { it.size == arr.size && it.isNotEmpty() }
    }
    fun accept(id: String, args: JsonObject, original: UIMessagePart.Tool?) {
        if (id.isBlank() || !names.add(id) || original?.isExecuted == true) { malformed++; return }
        val mode = args["mode"]?.let(::string) ?: "add"
        val requested = when {
            args.containsKey("atom_ids") -> strings(args["atom_ids"])
            else -> string(args["atom_id"])?.let(::listOf)
        }
        val targets = strings(args["galaxy_ids"])
        val anchor = args["anchor_galaxy_id"]?.let(::string)
        if (mode != "add" || requested == null || targets == null ||
            args.containsKey("mode") && string(args["mode"]) == null ||
            args.containsKey("anchor_galaxy_id") && (anchor == null || anchor !in targets) ||
            args.containsKey("atom_ids") && args.containsKey("atom_id")) {
            malformed++; return
        }
        if (targets.any { it !in galaxies } || anchor != null && anchor !in galaxies) { outside++; return }
        val permitted = requested.distinct().filter { it in atoms }
        if (permitted.size != requested.distinct().size) outside++
        if (permitted.isEmpty()) return
        val clean = buildJsonObject {
            put("mode", "add")
            put("atom_ids", JsonArray(permitted.map(::JsonPrimitive)))
            put("galaxy_ids", JsonArray(targets.distinct().map(::JsonPrimitive)))
            anchor?.let { put("anchor_galaxy_id", it) }
            string(args["reason"])?.let { put("reason", it.take(400)) }
        }.toString()
        valid += original?.copy(input = clean) ?: UIMessagePart.Tool(
            toolCallId = id, toolName = MemoryGalaxyToolNames.ASSIGN, input = clean, output = emptyList())
    }
    val native = response.message.getTools()
    native.forEach { call ->
        val args = runCatching { Json.parseToJsonElement(call.input) as? JsonObject }.getOrNull()
        if (call.toolName != MemoryGalaxyToolNames.ASSIGN || args == null) malformed++
        else accept(call.toolCallId, args, call)
    }
    val text = response.message.toText().trim()
    if (text.isNotBlank()) {
        val raw = text.removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val obj = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        if (obj == null) {
            // A model may accompany valid native calls with prose; do not discard the
            // independent calls, but they cannot certify unassigned atoms as reviewed.
            if (native.isEmpty()) malformed++
        } else {
            // Compact page-local format: [atom ordinal, destination ordinal...] with
            // one negative/zero code for an explicit retention. Neither alias is authority.
            val compact = obj["a"]
            if (compact != null) {
                if (native.isNotEmpty() || obj.keys != setOf("a") || compact !is JsonArray ||
                    atomAliases.isEmpty() || atomAliases.toSet() != atoms || galaxyAliases.toSet() != galaxies ||
                    atomAliases.distinct().size != atomAliases.size || galaxyAliases.distinct().size != galaxyAliases.size) malformed++
                else {
                    fun number(value: JsonElement?) = (value as? JsonPrimitive)
                        ?.takeUnless { it.isString }?.intOrNull
                    val duplicate = compact.mapNotNull { (it as? JsonArray)?.firstOrNull()?.let(::number) }
                        .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
                    val grouped = linkedMapOf<List<String>, MutableList<String>>()
                    for (value in compact) {
                        val row = value as? JsonArray
                        val n = row?.firstOrNull()?.let(::number)
                        if (row == null || n == null || row.size < 2 || n in duplicate) { malformed++; continue }
                        val atom = atomAliases.getOrNull(n - 1)
                        if (atom == null || n <= 0) { outside++; continue }
                        val choices = row.drop(1).mapNotNull(::number)
                        if (choices.size != row.size - 1) { malformed++; continue }
                        if (choices.size == 1 && choices.single() in -2..0) {
                            kept += atom
                            continue
                        }
                        if (choices.any { it <= 0 }) { malformed++; continue }
                        val targets = choices.mapNotNull { galaxyAliases.getOrNull(it - 1) }
                        if (targets.size != choices.size) { outside++; continue }
                        grouped.getOrPut(targets.distinct()) { mutableListOf() }.add(atom)
                    }
                    grouped.entries.forEachIndexed { index, (targets, ids) ->
                        accept("local-compact-$index", buildJsonObject {
                            put("mode", "add")
                            put("atom_ids", JsonArray(ids.map(::JsonPrimitive)))
                            put("galaxy_ids", JsonArray(targets.map(::JsonPrimitive)))
                        }, null)
                    }
                }
            }
            val assignments = obj["assignments"]
            if (assignments != null) {
                if (compact != null || native.isNotEmpty() || assignments !is JsonArray) malformed++
                else assignments.forEachIndexed { index, value ->
                    val args = value as? JsonObject
                    if (args == null) malformed++ else accept("local-drift-$index", args, null)
                }
            }
            val retained = obj["kept"]
            if (retained != null) {
                if (compact != null || retained !is JsonArray) malformed++
                else retained.forEach { value ->
                    val row = value as? JsonObject
                    val id = string(row?.get("id"))
                    val why = string(row?.get("reason"))
                    if (id == null || why !in setOf("no_match", "insufficient_evidence", "manual_choice")) malformed++
                    else if (id !in atoms) outside++ else kept += id
                }
            }
            if (compact == null && assignments == null && retained == null && native.isEmpty()) malformed++
        }
    }
    val diagnostic = when {
        malformed > 0 || outside > 0 -> "本批包含 $malformed 条格式无效、$outside 条超出范围的结果；只执行独立且符合范围的归类。未确认项可手动重试。"
        valid.isEmpty() && kept.isEmpty() && text.isBlank() && native.isEmpty() ->
            "模型返回空内容（没有归类调用或保留结论）；请核对模型设置和记忆用量后手动重试。"
        else -> null
    }
    return DriftReply(response.copy(message = response.message.copy(parts =
        response.message.parts.filterNot { it is UIMessagePart.Tool } + valid)), kept, diagnostic)
}
