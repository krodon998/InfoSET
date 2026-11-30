package me.rerere.rikkahub.data.vault

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

private val privateVaultTools = setOf(
    "infoset_vault_read", "infoset_vault_append", "infoset_vault_organize",
    "archive_ciphertext", "read_decrypted_by_source_tag", "list_vault_entries",
    "list_vault_categories", "revise_entry_metadata",
)

internal fun isPrivateVaultTool(name: String): Boolean = name.substringAfterLast("__") in privateVaultTools


internal fun safeVaultStatus(part: UIMessagePart): String {
    if (part is UIMessagePart.Tool && part.toolName in setOf("infoset_vault_read", "infoset_vault_append", "infoset_vault_organize")) {
        val result = (part.output.singleOrNull() as? UIMessagePart.Text)?.text
        when (result) {
            "已阅读" -> if (part.toolName == "infoset_vault_read") return "已阅读"
            "已整理" -> if (part.toolName == "infoset_vault_organize") return "已整理"
            "已写入" -> if (part.toolName == "infoset_vault_append") return "已写入"
            "私密操作暂不可用" -> return "私密操作暂不可用"
        }
    }
    return "受保护的私密操作"
}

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
    is UIMessagePart.Tool -> isPrivateVaultTool(toolName) || output.any { it.isVaultPart() }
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
    )
}
