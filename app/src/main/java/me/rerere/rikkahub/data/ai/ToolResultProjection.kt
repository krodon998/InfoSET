package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.isPrivateVaultTool
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.PromptCacheDirective

private const val DIRECTORY = "infoset_tool_directory"
private const val MAX_ANCHORS = 256
private const val FILE_PREVIEW_CHARS = 4096
private val readOnlyHistoryTools = setOf(
    "memory_atom_read", "memory_atom_find", "memory_read", "memory_atom_receipt", "mailbox_query",
    "conversation_search", "conversation_read",
)
private val readActions = mapOf(
    "infoset_reading" to setOf("read_original", "read_section", "list_sections", "list_items", "list_groups", "search"),
    "infoset_tasks" to setOf("read", "list"),
    "memory_segment" to setOf("read", "search", "revision"),
    "memory_galaxy_manage" to setOf("list", "resolve"),
    "memory_atom_provenance" to setOf("read"),
    "memory_ledger" to setOf("status"),
    "memory_review" to setOf("status"),
    "github_project_files" to setOf("read", "list", "search", "history", "compare", "branches"),
)

private fun UIMessagePart.Tool.plainResult(): UIMessagePart.Text? {
    if (metadata != null || toolCallId.isBlank() || toolCallId.length > 128 ||
        approvalState != ToolApprovalState.Auto || toolName.startsWith("mcp__")) return null
    return (output.singleOrNull() as? UIMessagePart.Text)?.takeIf { it.metadata == null }
}

private fun UIMessagePart.Tool.replacing(raw: UIMessagePart.Text, text: String): UIMessagePart.Tool =
    if (text.length >= raw.text.length) this else copy(output = listOf(raw.copy(text = text)))

private fun resultReference(id: String, preview: Boolean = false) = buildJsonObject {
    put(if (preview) "identical_result_preview_to_call" else "identical_result_to_call", id)
}.toString()

/**
 * A full-file GitHub read has a revision-pinned, line-addressable recovery path.
 * Limit only the model copy of a successful unrestricted read. Never cut a line,
 * shorten explicitly requested ranges or hide errors, receipts, approvals or
 * private tool results. The underlying stored Tool/output remains unchanged.
 */
internal fun UIMessagePart.Tool.boundedFileReadPreview(): UIMessagePart.Tool {
    val raw = plainResult() ?: return this
    if (raw.text.length < FILE_PREVIEW_CHARS || input.length > 16384 || isProtectedVaultInvocation()) return this
    val invocation = input.asObject() ?: return this
    val args = if (toolName == DIRECTORY) {
        if (invocation.string("action") != "execute" ||
            invocation.string("tool_name") != "github_project_files") return this
        invocation["arguments"] as? JsonObject ?: return this
    } else {
        if (toolName != "github_project_files") return this
        invocation
    }
    if (args.string("action") != "read" || "startLine" in args || "endLine" in args ||
        args.string("bindingId").isNullOrBlank() || args.string("path").isNullOrBlank()) return this
    val result = raw.text.asObject() ?: return this
    if (result.keys != setOf("repository", "branch", "revision", "blob", "text")) return this
    val revision = result.string("revision") ?: return this
    val blob = result.string("blob") ?: return this
    val body = result.string("text") ?: return this
    if (!revision.matches(Regex("[0-9a-fA-F]{40}")) || !blob.matches(Regex("[0-9a-fA-F]{40}")) ||
        body.length <= FILE_PREVIEW_CHARS) return this
    val lines = body.lines()
    var count = 0
    var chars = 0
    for (line in lines) {
        val cost = line.length + if (count == 0) 0 else 1
        if (cost > FILE_PREVIEW_CHARS - chars) break
        chars += cost
        count++
    }
    // A single oversized line cannot be safely paged in this schema.
    if (count == 0 || count >= lines.size) return this
    val projection = buildJsonObject {
        result.forEach { (key, value) ->
            if (key != "text") put(key, value)
        }
        put("text", lines.take(count).joinToString("\n"))
        put("startLine", 1)
        put("endLine", count)
        put("totalLines", lines.size)
        put("model_projection_only", true)
        put("nextStartLine", count + 1)
        put("read_more", "Preview only; omitted lines were not sent to the model. Re-read the same binding/path with this revision and blob, using an explicit startLine/endLine range as needed.")
    }
    return replacing(raw, projection.toString())
}

/** Legacy exact repeats stay local to one reply. Leave all directory and supported reads
 * intact until selection, so a locally shortened copy can never become a second-hop reference. */
internal fun UIMessage.projectToolResults(): UIMessage {
    if (role != MessageRole.ASSISTANT) return this
    val local = if (turnTiming != null) copy(turnTiming = null) else this
    if (parts.size < 2 || parts.none { it is UIMessagePart.Tool }) return local
    val sent = HashMap<Triple<String, String, String>, String>()
    val ids = parts.filterIsInstance<UIMessagePart.Tool>().groupingBy { it.toolCallId }.eachCount()
    val reduced = parts.map { part ->
        if (part !is UIMessagePart.Tool || part.toolName == DIRECTORY || part.toolName in readOnlyHistoryTools ||
            part.toolName in readActions || ids[part.toolCallId] != 1) return@map part
        val raw = part.plainResult() ?: return@map part
        if (raw.text.length < 384 || part.isProtectedVaultInvocation()) return@map part
        val key = Triple(part.toolName, part.input, raw.text)
        val original = sent.getOrPut(key) { part.toolCallId }
        if (original == part.toolCallId || raw.text.keepReceipt()) part else part.replacing(raw, resultReference(original))
    }
    return if (reduced == parts) local else local.copy(parts = reduced)
}

private fun String.asObject(): JsonObject? =
    runCatching { Json.parseToJsonElement(this) as? JsonObject }.getOrNull()

private fun JsonObject.string(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

// Examine a structured result only after an exact repeat, not on every large first read.
private fun String.keepReceipt(): Boolean {
    if (startsWith("Error:", ignoreCase = true)) return true
    if (firstOrNull { !it.isWhitespace() } != '{') return false
    if (length > 65536) return true
    val obj = asObject() ?: return true
    return "error" in obj || "receipt" in obj || "operationId" in obj || "receiptId" in obj ||
        "receipts" in obj || "operation_id" in obj || "receipt_id" in obj ||
        obj["ok"] == JsonPrimitive(false) || obj["success"] == JsonPrimitive(false) ||
        obj.string("status")?.lowercase() in setOf("error", "failed", "denied", "conflict", "cancelled",
            "canceled", "rejected", "stale", "partial", "not_found", "permission_required", "locked_by_user",
            "needs_user", "review_requires_user", "actor_not_allowed", "unavailable")
}

private fun String.readOnly(args: JsonObject?): Boolean =
    this in readOnlyHistoryTools || readActions[this]?.contains(args?.string("action")) == true

private data class ReadResult(val name: String, val input: JsonObject?, val literal: String?, val output: String)

private val versionFormat = Regex("[0-9a-f]{32}")
private val contractFields = setOf("tool_name", "category", "description", "usage_notes", "parameters", "schema_version")

/** A contract can arrive as the top search match or as a standalone description.
 * Compare the complete descriptor, including notes and schema, never the version alone. */
private class SelectedResults {
    private data class Anchor(val id: String, val preview: Boolean)
    private val reads = HashMap<ReadResult, Anchor>()
    private val schemas = HashMap<JsonObject, String>()

    fun compact(tool: UIMessagePart.Tool): UIMessagePart.Tool {
        val raw = tool.plainResult() ?: return tool
        if (raw.text.length < 384 || tool.input.length > 16384) return tool
        val directory = tool.toolName == DIRECTORY
        if (!directory && tool.toolName !in readOnlyHistoryTools && tool.toolName !in readActions) return tool
        val input = tool.input.asObject()
        if (directory) {
            input ?: return tool
            when (input.string("action")) {
                "search", "describe" -> return contract(tool, raw, input)
                "execute" -> {
                    val target = input.string("tool_name") ?: return tool
                    if (!target.readOnly(input["arguments"] as? JsonObject)) return tool
                }
                else -> return tool
            }
        } else if (!tool.toolName.readOnly(input)) return tool

        // Keep schema versions, array order and original call arguments. Object key order
        // and insignificant JSON whitespace alone do not make a different lookup.
        val key = ReadResult(tool.toolName, input, if (input == null) tool.input else null, raw.text)
        val preview = tool.boundedFileReadPreview()
        val first = reads[key]
        if (first == null) {
            if (reads.size < MAX_ANCHORS) reads[key] = Anchor(tool.toolCallId, preview != tool)
            return preview
        }
        if (first.preview) return tool.replacing(raw, resultReference(first.id, preview = true))
        // Large exact local conversation-read JSON can be safely referenced only
        // when it has the precise successful read schema and its first full body
        // remains in this selected provider context.
        val readTarget = if (directory) input?.string("tool_name") else tool.toolName
        val knownConversationPage = readTarget == "conversation_read" && raw.text.asObject()?.let {
            it.keys == setOf("title", "total", "messages") && it["messages"] is JsonArray &&
                it["total"] is JsonPrimitive && it.string("title") != null
        } == true
        if (raw.text.keepReceipt() && !knownConversationPage) return preview
        return tool.replacing(raw, resultReference(first.id))
    }

    private fun contract(
        tool: UIMessagePart.Tool,
        raw: UIMessagePart.Text,
        input: JsonObject,
    ): UIMessagePart.Tool {
        if (raw.text.length > 16384) return tool
        val response = raw.text.asObject() ?: return tool
        if ("error" in response || "status" in response) return tool
        val search = input.string("action") == "search"
        val matches = if (search) response["matches"] as? JsonArray ?: return tool else null
        val doc = if (matches == null) response else matches.firstOrNull() as? JsonObject ?: return tool
        val name = doc.string("tool_name") ?: return tool
        val version = doc.string("schema_version") ?: return tool
        if (name.isBlank() || name.startsWith("mcp__") || name.startsWith("infoset_vault_") ||
            isPrivateVaultTool(name) || !versionFormat.matches(version) ||
            doc.string("category") == null || doc.string("description") == null || "parameters" !in doc ||
            !contractFields.containsAll(doc.keys) ||
            (!search && input.string("tool_name") != name) ||
            (search && response.string("next_step") != "execute")) return tool
        val first = schemas[doc]
        if (first == null) {
            if (schemas.size < MAX_ANCHORS) schemas[doc] = tool.toolCallId
            return tool
        }
        val ref = buildJsonObject {
            put("tool_name", name)
            put("schema_version", version)
            put("not_modified", true)
            put("schema_from_call", first)
        }
        val shorter = if (matches == null) ref else JsonObject(
            response + ("matches" to JsonArray(listOf(ref) + matches.drop(1)))
        )
        return tool.replacing(raw, shorter.toString())
    }
}

/** No surviving Tool, authorization or output cache. Each projection starts from its own
 * first complete result. Duplicate IDs cannot serve as unambiguous references. */
internal fun List<UIMessage>.projectRepeatedResults(): List<UIMessage> {
    val ids = asSequence().filter { it.role == MessageRole.ASSISTANT }.flatMap { it.parts.asSequence() }
        .filterIsInstance<UIMessagePart.Tool>().groupingBy { it.toolCallId }.eachCount()
    if (ids.isEmpty()) return this
    val selected = SelectedResults()
    return map { message ->
        if (message.role != MessageRole.ASSISTANT) return@map message
        val parts = message.parts.map { part ->
            if (part is UIMessagePart.Tool && ids[part.toolCallId] == 1) selected.compact(part) else part
        }
        if (parts == message.parts) message else message.copy(parts = parts)
    }
}

/** Only the active tool step may receive a fresh partner reading. Older turns and summaries
 * keep call/result pairing without copying a temporary observation into permanent memory. */
internal fun UIMessage.projectPartnerReads(current: String = "[]"): UIMessage {
    if (role != MessageRole.ASSISTANT) return this
    var changed = false
    val safe = parts.map { part ->
        if (part !is UIMessagePart.Tool || !part.isExecuted) return@map part
        if (part.toolName != "infoset_shared_state" && part.toolName != "infoset_tool_directory") return@map part
        val value = part.output.singleOrNull() as? UIMessagePart.Text ?: return@map part
        if (!value.text.startsWith("[") || value.text == "[]") return@map part
        val input = runCatching { Json.parseToJsonElement(part.input) as? JsonObject }.getOrNull() ?: return@map part
        val args = if (part.toolName == "infoset_tool_directory") {
            if (input["action"] != JsonPrimitive("execute") ||
                input["tool_name"] != JsonPrimitive("infoset_shared_state")) return@map part
            input["arguments"] as? JsonObject ?: return@map part
        } else input
        if (args["action"] != JsonPrimitive("read_partner")) return@map part
        // The active result is refreshed from current state, not immutable execution
        // history. Never let a cache marker cross that live reading (even if equal).
        val directive = if (current != "[]") PromptCacheDirective.NO_BREAKPOINT else value.promptCacheDirective
        if (value.text == current && value.promptCacheDirective == directive) return@map part
        changed = true
        part.copy(output = listOf(value.copy(text = current, promptCacheDirective = directive)))
    }
    return if (changed) copy(parts = safe) else this
}
