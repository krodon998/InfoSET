package me.rerere.rikkahub.data.vault

import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

private val privateVaultTools = setOf(
    "infoset_vault_read", "infoset_vault_append",
    "archive_ciphertext", "read_decrypted_by_source_tag", "list_vault_entries",
    "list_vault_categories", "revise_entry_metadata",
)

internal fun isPrivateVaultTool(name: String): Boolean = name.substringAfterLast("__") in privateVaultTools


@Suppress("DEPRECATION")
internal fun UIMessage.sealPrivateVaultParts(): UIMessage {
    fun vaultPart(part: UIMessagePart): Boolean = when (part) {
        is UIMessagePart.Tool -> isPrivateVaultTool(part.toolName)
        is UIMessagePart.ToolCall -> isPrivateVaultTool(part.toolName)
        is UIMessagePart.ToolResult -> isPrivateVaultTool(part.toolName)
        is UIMessagePart.ServerTool -> isPrivateVaultTool(part.toolName)
        else -> false
    }
    if (parts.none(::vaultPart)) return this
    return copy(parts = parts.map {
        if (vaultPart(it)) UIMessagePart.Text("受保护的私密操作", partId = it.partId) else it
    })
}
