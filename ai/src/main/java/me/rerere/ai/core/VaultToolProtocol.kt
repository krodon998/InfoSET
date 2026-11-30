package me.rerere.ai.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

// Local OkHttp tag. Never sent as an HTTP header.
object VaultToolRequest

private val successStatuses = mapOf(
    "infoset_vault_read" to "已阅读",
    "infoset_vault_append" to "已写入",
    "infoset_vault_organize" to "已整理",
)
private val protectedTools = successStatuses.keys + setOf(
    "archive_ciphertext", "read_decrypted_by_source_tag", "list_vault_entries",
    "list_vault_categories", "revise_entry_metadata",
)
internal const val VAULT_UNAVAILABLE = "私密操作暂不可用"

fun isPrivateVaultTool(name: String) = name.substringAfterLast("__") in protectedTools

fun safeVaultStatus(part: UIMessagePart): String {
    if (part is UIMessagePart.Tool && part.toolName in successStatuses) {
        val text = (part.output.singleOrNull() as? UIMessagePart.Text)?.text
        if (text == VAULT_UNAVAILABLE || text != null && text == successStatuses[part.toolName]) return text
    }
    return "受保护的私密操作"
}

// Keep only the native trigger's finite control values while it is pending. An invalid or
// inherited MCP call must never become a valid empty-argument read when a run resumes.
private fun UIMessagePart.Tool.validControlInput(): JsonObject? {
    val obj = runCatching { Json.parseToJsonElement(input.ifBlank { "{}" }) }.getOrNull() as? JsonObject ?: return null
    return when (toolName) {
        "infoset_vault_read" -> obj.takeIf { it.isEmpty() }
        "infoset_vault_append" -> obj.controls("kind", setOf("journal", "handoff", "intent"), "use_authorized_record")
        "infoset_vault_organize" -> obj.controls("change", setOf("title", "category", "both", "clear_title"), "use_authorized_body")
        else -> null
    }
}

private fun JsonObject.controls(key: String, choices: Set<String>, flag: String): JsonObject? {
    val choice = this[key] as? JsonPrimitive ?: return null
    val option = this[flag]
    return takeIf {
        choice.isString && choice.content in choices && keys.all { it == key || it == flag } &&
            (option == null || option == JsonPrimitive(true) || option == JsonPrimitive(false))
    }
}

internal fun UIMessage.protectVaultToolProtocol(): UIMessage {
    if (parts.none { it is UIMessagePart.Tool && isPrivateVaultTool(it.toolName) }) return this
    return copy(translation = null, parts = parts.map { part ->
        if (part !is UIMessagePart.Tool || !isPrivateVaultTool(part.toolName)) return@map part
        val state = when (part.approvalState) {
            is ToolApprovalState.Denied -> ToolApprovalState.Denied()
            is ToolApprovalState.Answered -> ToolApprovalState.Answered("")
            else -> part.approvalState
        }
        val controls = if (part.isExecuted) null else part.validControlInput()
        val output = if (part.isExecuted) listOf(UIMessagePart.Text(safeVaultStatus(part))) else emptyList()
        val safeInput = if (part.isExecuted) "{}" else controls?.toString() ?: "null"
        part.copy(input = safeInput, output = output,
            approvalState = state, metadata = null)
    })
}
