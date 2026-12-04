package me.rerere.ai.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

// Local OkHttp tag. Never sent as an HTTP header.
object VaultToolRequest

private val successStatuses = mapOf(
    "infoset_vault_read" to "已阅读",
    "infoset_vault_recall" to "已阅读",
    "infoset_vault_append" to "已写入",
    "infoset_vault_organize" to "已整理",
    "infoset_vault_delete" to "已删除",
)
private const val VAULT_SOURCES = "infoset_vault_sources"
private const val TOOL_DIRECTORY = "infoset_tool_directory"
private val sourceActions = setOf("match", "sources", "check", "link", "unlink")
private val safeSourceStatuses = setOf("已匹配获准的记录", "获准的记录未匹配", "已关联来源", "未关联来源", "已解除关联", "私密操作暂不可用")
private val chatSourcePattern = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private val protectedTools = successStatuses.keys + setOf(VAULT_SOURCES,
    "archive_ciphertext", "read_decrypted_by_source_tag", "list_vault_entries",
    "list_vault_categories", "revise_entry_metadata",
)
internal const val VAULT_UNAVAILABLE = "私密操作暂不可用"

fun isPrivateVaultTool(name: String) = name.substringAfterLast("__") in protectedTools

private fun UIMessagePart.Tool.directoryPrivateTarget(): String? {
    if (toolName != TOOL_DIRECTORY) return null
    val obj = runCatching { Json.parseToJsonElement(input.ifBlank { "{}" }) }.getOrNull() as? JsonObject
        ?: return null
    if ((obj["action"] as? JsonPrimitive)?.content != "execute") return null
    val target = (obj["tool_name"] as? JsonPrimitive)?.content ?: return null
    return target.takeIf(::isPrivateVaultTool)
}

private fun UIMessagePart.Tool.isProtectedVaultInvocation(): Boolean =
    isPrivateVaultTool(toolName) || directoryPrivateTarget() != null

fun safeVaultStatus(part: UIMessagePart): String {
    if (part !is UIMessagePart.Tool) return "受保护的私密操作"
    val effectiveName = part.directoryPrivateTarget() ?: part.toolName
    if (effectiveName == VAULT_SOURCES) {
        val result = (part.output.singleOrNull() as? UIMessagePart.Text)?.text
        return result?.takeIf { it in safeSourceStatuses } ?: "受保护的私密操作"
    }
    if (effectiveName in successStatuses) {
        val text = (part.output.singleOrNull() as? UIMessagePart.Text)?.text
        if (text == VAULT_UNAVAILABLE || text != null && text == successStatuses[effectiveName]) return text
    }
    return "受保护的私密操作"
}

// Keep only the native trigger's finite control values while it is pending. An invalid or
// inherited MCP call must never become a valid empty-argument read when a run resumes.
private fun validVaultControlInput(toolName: String, obj: JsonObject): JsonObject? = when (toolName) {
        VAULT_SOURCES -> {
            val action = (obj["action"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val source = (obj["source"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            obj.takeIf {
                action in sourceActions && if (action in setOf("link", "unlink", "check")) {
                    obj.keys == setOf("action", "source") && source?.split('#')?.let { parts ->
                        parts.size == 2 && parts.all(chatSourcePattern::matches)
                    } == true
                } else obj.keys == setOf("action")
            }
        }
        "infoset_vault_read", "infoset_vault_delete" -> obj.takeIf { it.isEmpty() }
        "infoset_vault_recall" -> obj.takeIf {
            obj.keys == setOf("ref") &&
                (obj["ref"] as? JsonPrimitive)?.takeIf { value -> value.isString }?.content
                    ?.matches(Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) == true
        }
        "infoset_vault_append" -> obj.controls("kind", setOf("journal", "handoff", "intent"), "use_authorized_record")
        "infoset_vault_organize" -> obj.controls("change", setOf("title", "category", "both", "clear_title", "rollback"), "use_authorized_body")
    else -> null
}

private fun UIMessagePart.Tool.validControlInput(): JsonObject? {
    val obj = runCatching { Json.parseToJsonElement(input.ifBlank { "{}" }) }.getOrNull() as? JsonObject ?: return null
    if (toolName != TOOL_DIRECTORY) return validVaultControlInput(toolName, obj)
    val target = directoryPrivateTarget() ?: return null
    val arguments = obj["arguments"] as? JsonObject ?: JsonObject(emptyMap())
    val safeArguments = validVaultControlInput(target, arguments) ?: return null
    return buildJsonObject {
        put("action", "execute")
        put("tool_name", target)
        put("arguments", safeArguments)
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
    if (parts.none { it is UIMessagePart.Tool && it.isProtectedVaultInvocation() }) return this
    return copy(translation = null, parts = parts.map { part ->
        if (part !is UIMessagePart.Tool || !part.isProtectedVaultInvocation()) return@map part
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
