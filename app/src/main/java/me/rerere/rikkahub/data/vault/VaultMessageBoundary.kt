package me.rerere.rikkahub.data.vault

import kotlinx.serialization.json.JsonObject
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

/** Ordinary chat surfaces use a receipt. Only the mailbox opens the original. */
@Suppress("DEPRECATION")
internal fun UIMessage.forOrdinaryChat(keepPendingApproval: Boolean = false): UIMessage {
    val sealed = sealPrivateVaultParts()
    fun isLetter(part: UIMessagePart): Boolean = when (part) {
        is UIMessagePart.Tool -> mailboxPrivateInvocation(part.toolName, part.input) || part.output.any(::isLetter)
        is UIMessagePart.ToolCall -> mailboxPrivateInvocation(part.toolName, part.arguments)
        is UIMessagePart.ToolResult -> mailboxPrivateInvocation(part.toolName, part.arguments.toString())
        is UIMessagePart.ServerTool -> mailboxPrivateInvocation(part.toolName, part.input?.toString().orEmpty())
        else -> false
    }
    val letters = sealed.parts.filter(::isLetter)
    if (letters.isEmpty()) return sealed
    val ids = letters.mapNotNull { it.callId()?.takeIf(String::isNotBlank) }.toSet()
    return sealed.copy(
        parts = sealed.parts.map {
            when {
                keepPendingApproval && it is UIMessagePart.Tool && it.toolName == "mailbox_write_letter" && it.isPending ->
                    it.copy(input = "{}", output = emptyList(), metadata = null)
                it in letters || it.callId() in ids -> UIMessagePart.Text("未来信 · 请前往信箱查看", partId = it.partId)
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
