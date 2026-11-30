package me.rerere.rikkahub.data.vault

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
        if (vaultPart(it)) UIMessagePart.Text(safeVaultStatus(it), partId = it.partId) else it
    })
}
