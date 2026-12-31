package me.rerere.rikkahub.data.vault

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.isPrivateVaultTool
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.core.safeVaultStatus
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.rikkahub.data.ai.tools.secretaryMayRead
import me.rerere.rikkahub.data.ai.tools.secretaryMayExecuteApproved
import me.rerere.rikkahub.data.ai.tools.secretaryLocalTools
import me.rerere.rikkahub.data.ai.tools.SecretaryProfile

// Responses and imported histories can identify the actual MCP function inside the protocol
// envelope, while the top-level name is just "mcp". Never inspect arguments or result text for names.
private fun UIMessagePart.ServerTool.isVaultCall(): Boolean {
    if (isPrivateVaultTool(toolName)) return true
    val call = metadata?.get("server_tool_call") as? JsonObject
    val type = (call?.get("type") as? JsonPrimitive)?.content
    if (toolName !in setOf("mcp", "mcp_call") && type != "mcp_call") return false
    val names = listOfNotNull((call?.get("name") as? JsonPrimitive)?.content,
        ((input as? JsonObject)?.get("name") as? JsonPrimitive)?.content).filter(String::isNotBlank)
    return names.isEmpty() || names.any(::isPrivateVaultTool)
}

@Suppress("DEPRECATION")
private fun UIMessagePart.isVaultPart(): Boolean = when (this) {
    is UIMessagePart.Tool -> isProtectedVaultInvocation() || output.any { it.isVaultPart() }
    is UIMessagePart.ServerTool -> isVaultCall()
    is UIMessagePart.ToolCall -> isPrivateVaultTool(toolName)
    is UIMessagePart.ToolResult -> isPrivateVaultTool(toolName)
    else -> false
}

@Suppress("DEPRECATION")
private fun UIMessagePart.callId(): String? = when (this) {
    is UIMessagePart.Tool -> toolCallId
    is UIMessagePart.ToolCall -> toolCallId
    is UIMessagePart.ToolResult -> toolCallId
    is UIMessagePart.ServerTool -> toolCallId
    else -> null
}

@Suppress("DEPRECATION")
internal fun UIMessage.sealPrivateVaultParts(): UIMessage {
    val protected = parts.filter { part ->
        if (part is UIMessagePart.ToolResult && part.toolName.isBlank()) {
            // Old standalone results may have no name. A matching named call can establish their origin.
            val call = parts.filterIsInstance<UIMessagePart.ToolCall>()
                .firstOrNull { it.toolCallId.isNotBlank() && it.toolCallId == part.toolCallId }
            call == null || call.toolName.isBlank() || call.isVaultPart()
        } else part.isVaultPart()
    }
    if (protected.isEmpty()) return this
    val privateIds = protected.mapNotNull { it.callId()?.takeIf(String::isNotBlank) }.toSet()
    return copy(
        parts = parts.map { part ->
            if (part in protected || part.callId() in privateIds) {
                UIMessagePart.Text(safeVaultStatus(part), partId = part.partId)
            } else part
        },
        // These whole-message derivatives may have been generated before the record was sealed.
        translation = null,
        annotations = emptyList(),
    )
}

private val privateMailboxTools = setOf("mailbox_write_letter", "mailbox_draft")
private val privateMailboxSourceTools = setOf(
    "discover_history_sources",
    "workspace_historical_import",
    "archive_import_attachment",
    "webdav_historical_import",
)
private const val INFOSET_TOOL_DIRECTORY = "infoset_tool_directory"

private fun mailboxPrivateInvocation(toolName: String, raw: String): Boolean {
    if (toolName in privateMailboxTools) return true
    val obj = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw).jsonObject }.getOrNull()
        ?: return toolName == INFOSET_TOOL_DIRECTORY
    if (toolName in privateMailboxSourceTools) {
        return obj["domain"]?.jsonPrimitive?.contentOrNull in setOf("mailbox_draft", "mailbox-draft")
    }
    if (toolName != INFOSET_TOOL_DIRECTORY) return false
    return when (obj["action"]?.jsonPrimitive?.contentOrNull) {
        "catalog", "search", "describe" -> false
        "execute" -> {
            val target = obj["tool_name"]?.jsonPrimitive?.contentOrNull ?: return true
            if (target in privateMailboxTools) return true
            if (target !in privateMailboxSourceTools) return false
            val arguments = obj["arguments"]?.jsonObject ?: return true
            arguments["domain"]?.jsonPrimitive?.contentOrNull in setOf("mailbox_draft", "mailbox-draft")
        }
        else -> true
    }
}


// An ordinary delegate is not a future letter. Use only the secretary's known
// local read scopes, never the returned preview/summary, IDs or arbitrary arguments.
// This is a presentation projection of an existing call, not execution permission.
private fun JsonObject.stringField(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

private val secretaryReceiptStatuses = setOf(
    "returned", "not_permitted", "permission_withdrawn", "secretary_not_selected",
    "tool_error", "unavailable", "schema_invalid", "permission_withdrawn_after_dispatch",
    "unavailable_verify_before_retry", "task_limit_or_expired", "empty_result", "use_direct_approval",
)
private val secretaryLocalExecuteActions = mapOf(
    "infoset_reading" to setOf("shared_annotations", "read_section", "read_original"),
    "infoset_tasks" to setOf("read"),
    "infoset_now_manage" to setOf("read"),
)

private fun ordinaryDelegateProjection(tool: UIMessagePart.Tool, keepPendingApproval: Boolean): UIMessagePart.Tool? {
    if (tool.toolName != INFOSET_TOOL_DIRECTORY || tool.isProtectedVaultInvocation()) return null
    val envelope = tool.inputAsJson() as? JsonObject ?: return null
    val action = envelope.stringField("action") ?: return null
    val rawCalls = when (action) {
        "delegate_read" -> (envelope["calls"] as? JsonArray)?.takeIf { it.size in 1..3 }?.map {
            it as? JsonObject ?: return null
        } ?: return null
        "delegate_execute" -> listOf(envelope)
        else -> return null
    }
    val localShape = SecretaryProfile("presentation-shape", "", secretaryLocalTools)
    val projected = rawCalls.map { call ->
        val target = call.stringField("tool_name") ?: return null
        val args = call["arguments"] as? JsonObject ?: return null
        val operation = args.stringField("action") ?: return null
        if (target !in secretaryLocalTools) return null
        when (action) {
            "delegate_read" -> if (!secretaryMayRead(target, args)) return null
            "delegate_execute" -> {
                if (operation !in secretaryLocalExecuteActions[target].orEmpty()) return null
                // A second projection may receive an already minimized receipt.
                // That exception is safe only with no arbitrary argument left.
                if (!secretaryMayExecuteApproved(localShape, target, args) &&
                    (args.keys != setOf("action") || tool.isPending && keepPendingApproval)) return null
            }
        }
        // Retain only finite, policy-relevant values. In particular no item IDs,
        // task references, search queries, user content or returned documents.
        val safeArgs = buildJsonObject {
            put("action", operation)
            if (action == "delegate_read") {
                if (args["scope"] == JsonPrimitive("self")) put("scope", "self")
                if (args["status"] == JsonPrimitive("PUBLISHED")) put("status", "PUBLISHED")
                if (args["app_id"] in setOf(JsonPrimitive("infoset.settings"), JsonPrimitive("infoset.app-drawer")))
                    put("app_id", args.getValue("app_id"))
            }
        }
        buildJsonObject {
            put("tool_name", target)
            put("arguments", safeArgs)
        }
    }
    val input = buildJsonObject {
        put("action", action)
        if (action == "delegate_read") put("calls", JsonArray(projected))
        else {
            put("tool_name", projected.single().getValue("tool_name"))
            put("arguments", projected.single().getValue("arguments"))
        }
    }
    if (tool.isPending && keepPendingApproval) {
        // Actual existing approval cards must still show exact arguments. This
        // shape check is not a grant; dispatch rechecks the real Agent/profile.
        if (action != "delegate_execute") return null
        val target = envelope.stringField("tool_name") ?: return null
        val args = envelope["arguments"] as? JsonObject ?: return null
        if (!secretaryMayExecuteApproved(localShape, target, args)) return null
        return tool.copy(metadata = null)
    }

    val output = if (!tool.isExecuted) emptyList() else {
        val raw = (tool.output.singleOrNull() as? UIMessagePart.Text)?.text
        val receipt = raw?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val safe = buildJsonObject {
            if (receipt != null && receipt.stringField("actor") == "secretary") {
                val targets = projected.map { it.getValue("tool_name").jsonPrimitive.content }
                val status = receipt.stringField("status")?.takeIf { it in secretaryReceiptStatuses }
                if (action == "delegate_read") {
                    val results = receipt["results"] as? JsonArray
                    val valid = results != null && results.size == targets.size && results.withIndex().all { (index, item) ->
                        val result = item as? JsonObject
                        result?.stringField("tool_name") == targets[index] &&
                            result?.stringField("status") in secretaryReceiptStatuses
                    }
                    if (valid) {
                        put("actor", "secretary")
                        put("results", JsonArray(results!!.map { item ->
                            val result = item as JsonObject
                            buildJsonObject {
                                put("tool_name", result.getValue("tool_name"))
                                put("status", result.getValue("status"))
                            }
                        }))
                        receipt.stringField("summary_status")?.takeIf { it in setOf("returned", "not_available") }
                            ?.let { put("summary_status", it) }
                    } else if (status != null && status != "returned") {
                        put("actor", "secretary"); put("status", status)
                    }
                } else if (receipt.stringField("tool_name") == targets.single() && status != null) {
                    put("actor", "secretary"); put("tool_name", targets.single()); put("status", status)
                }
            }
        }
        // A malformed receipt remains an executed, unverified receipt. It can
        // never acquire a success status merely by being projected.
        listOf(UIMessagePart.Text(safe.toString()))
    }
    val approval = when (tool.approvalState) {
        is ToolApprovalState.Denied -> ToolApprovalState.Denied()
        is ToolApprovalState.Answered -> ToolApprovalState.Answered("")
        else -> tool.approvalState
    }
    return tool.copy(input = input.toString(), output = output, approvalState = approval, metadata = null)
}

/** Ordinary chat surfaces use a receipt. Only the mailbox opens the original. */
@Suppress("DEPRECATION")
internal fun UIMessage.forOrdinaryChat(keepPendingApproval: Boolean = false): UIMessage {
    val sealed = sealPrivateVaultParts()
    fun isLetter(part: UIMessagePart, direct: Boolean = false): Boolean = when (part) {
        is UIMessagePart.Tool -> ((!direct || ordinaryDelegateProjection(part, keepPendingApproval) == null) &&
            mailboxPrivateInvocation(part.toolName, part.input)) || part.output.any { isLetter(it) }
        is UIMessagePart.ToolCall -> mailboxPrivateInvocation(part.toolName, part.arguments)
        is UIMessagePart.ToolResult -> mailboxPrivateInvocation(part.toolName, part.arguments.toString())
        is UIMessagePart.ServerTool -> mailboxPrivateInvocation(part.toolName, part.input?.toString().orEmpty())
        else -> false
    }
    val letters = sealed.parts.filter { isLetter(it, direct = true) }
    val delegates = sealed.parts.filterIsInstance<UIMessagePart.Tool>()
        .mapNotNull { tool -> ordinaryDelegateProjection(tool, keepPendingApproval)?.let { tool to it } }.toMap()
    if (letters.isEmpty() && delegates.isEmpty()) return sealed
    val ids = letters.mapNotNull { it.callId()?.takeIf(String::isNotBlank) }.toSet()
    return sealed.copy(
        parts = sealed.parts.map {
            when {
                keepPendingApproval && it is UIMessagePart.Tool && it.toolName == "mailbox_write_letter" && it.isPending ->
                    it.copy(input = "{}", output = emptyList(), metadata = null)
                it in letters || it.callId() in ids -> UIMessagePart.Text("未来信 · 请前往信箱查看", partId = it.partId)
                it is UIMessagePart.Tool -> delegates[it] ?: it
                else -> it
            }
        },
        translation = null,
        annotations = emptyList(),
    )
}

// A legacy TOOL envelope can contain bare text or attachments with no named
// producer. Preserve its position and IDs without publishing that payload.
@Suppress("DEPRECATION")
internal fun UIMessage.forOrdinaryExport(): UIMessage {
    val sealed = forOrdinaryChat()
    if (role != MessageRole.TOOL) return sealed
    return sealed.copy(
        parts = sealed.parts.map { part ->
            val named = when (part) {
                is UIMessagePart.Tool -> part.toolName.isNotBlank()
                is UIMessagePart.ToolCall -> part.toolName.isNotBlank()
                is UIMessagePart.ToolResult -> part.toolName.isNotBlank()
                is UIMessagePart.ServerTool -> part.toolName.isNotBlank()
                else -> false
            }
            if (named) part else UIMessagePart.Text(safeVaultStatus(part), partId = part.partId)
        },
        translation = null,
        annotations = emptyList(),
    )
}
