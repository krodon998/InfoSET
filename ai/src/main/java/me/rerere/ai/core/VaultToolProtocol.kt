package me.rerere.ai.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.argumentsComplete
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
private const val VAULT_SEARCH = "infoset_vault_search"
private const val TOOL_DIRECTORY = "infoset_tool_directory"
private val directoryVersion = Regex("[0-9a-f]{32}")
private val sourceActions = setOf("match", "sources", "check", "link", "unlink")
private val safeSourceStatuses = setOf("已匹配获准的记录", "获准的记录未匹配", "已关联来源", "未关联来源", "已解除关联", "私密操作暂不可用")
private val chatSourcePattern = Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
private val protectedTools = successStatuses.keys + setOf(
    VAULT_SOURCES,
    VAULT_SEARCH,
    VAULT_INTENT,
    "archive_ciphertext",
    "read_decrypted_by_source_tag",
    "list_vault_entries",
    "list_vault_categories",
    "revise_entry_metadata",
)
internal const val VAULT_UNAVAILABLE = "私密操作暂不可用"

// A directory can carry private controls in the first streamed response, even before its target is known.
internal fun List<Tool>.hasDirectory() = any { it.name == TOOL_DIRECTORY }

internal fun carriesVaultTools(tools: List<Tool>, messages: List<UIMessage>) =
    tools.any { isPrivateVaultTool(it.name) } ||
        messages.any { message -> message.getTools().any { it.isProtectedVaultInvocation() } }

fun isPrivateVaultTool(name: String) = name.substringAfterLast("__") in protectedTools

internal fun UIMessagePart.Tool.directoryInput(): JsonObject? =
    runCatching { Json.parseToJsonElement(input) }.getOrNull() as? JsonObject

internal fun UIMessagePart.Tool.directoryPrivateTarget(): String? {
    if (toolName != TOOL_DIRECTORY) return null
    val obj = directoryInput() ?: return null
    if ((obj["action"] as? JsonPrimitive)?.content != "execute") return null
    val target = (obj["tool_name"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    return target.takeIf(::isPrivateVaultTool)
}

/** Includes incomplete Directory envelopes: a streaming fragment must not expose a
 * protected argument before its target has been parsed. */
fun UIMessagePart.Tool.isProtectedVaultInvocation(): Boolean {
    if (isPrivateVaultTool(toolName)) return true
    if (toolName != TOOL_DIRECTORY) return false
    val obj = directoryInput() ?: return true
    return when ((obj["action"] as? JsonPrimitive)?.content) {
        "catalog", "search", "describe" -> false
        "execute" -> {
            val target = (obj["tool_name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            target.isNullOrBlank() || isPrivateVaultTool(target)
        }
        // Secretary delegation is an ordinary bounded directory operation.
        // Preserve actual arguments and receipts, but never unseal a nested
        // private target, recursive directory, or ambiguous envelope.
        "delegate_execute" -> obj.keys.any {
            it !in setOf("action", "tool_name", "arguments", "schema_version", "secretary_id", "task_ref")
        } || !obj.hasOrdinaryDelegatedTarget()
        "delegate_read" -> {
            val keys = setOf("action", "calls", "secretary_id", "task_ref", "question")
            val calls = obj["calls"] as? JsonArray
            obj.keys.any { it !in keys } || if (calls == null) {
                // A complete action-only historical/failed receipt contains no target.
                obj.keys != setOf("action")
            } else {
                calls.size !in 1..3 || calls.any {
                    val call = it as? JsonObject ?: return@any true
                    call.keys.any { key -> key !in setOf("tool_name", "arguments", "schema_version") } ||
                        !call.hasOrdinaryDelegatedTarget()
                }
            }
        }
        else -> true
    }
}

private fun JsonObject.hasOrdinaryDelegatedTarget(): Boolean {
    val name = (this["tool_name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?.takeIf { it.isNotBlank() } ?: return false
    return name != TOOL_DIRECTORY && !isPrivateVaultTool(name) &&
        this["arguments"] is JsonObject
}

internal fun UIMessagePart.Tool.isVaultMetadataSearch(): Boolean =
    (directoryPrivateTarget() ?: toolName) == VAULT_SEARCH

/** Only the narrow reference protocol can cross into the next live Provider step.
 * This payload is never written into MessageUpdated, checkpoints or history. */
internal fun UIMessagePart.Tool.transientVaultSearchOutput(output: List<UIMessagePart>): List<UIMessagePart>? {
    val text = (output.singleOrNull() as? UIMessagePart.Text)?.text ?: return null
    if ((directoryPrivateTarget() ?: toolName) == VAULT_INTENT) {
        val obj = validControlInput() ?: return null
        val args = if (toolName == TOOL_DIRECTORY) obj["arguments"] as? JsonObject ?: return null else obj
        val receipt = checkedIntentReceipt(args, text) ?: return null
        return listOf(UIMessagePart.Text(receipt.toString()))
    }
    if (!isVaultMetadataSearch()) return null
    val obj = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
    if (obj.keys != setOf("count", "matches")) return null
    val matches = obj["matches"] as? JsonArray ?: return null
    if (matches.size > 10 || (obj["count"] as? JsonPrimitive)?.content?.toIntOrNull() != matches.size) return null
    if (matches.any { value ->
            val entry = value as? JsonObject ?: return@any true
            val ref = (entry["ref"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            val kind = (entry["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            entry.keys != setOf("ref", "kind") || ref == null || !chatSourcePattern.matches(ref) ||
                kind !in setOf("journal", "handoff", "intent", "record")
        }) {
        return null
    }
    return listOf(UIMessagePart.Text(obj.toString()))
}

fun safeVaultStatus(part: UIMessagePart): String {
    if (part !is UIMessagePart.Tool) return "受保护的私密操作"
    val effectiveName = part.directoryPrivateTarget() ?: part.toolName
    if (effectiveName == VAULT_SEARCH || effectiveName == VAULT_INTENT) {
        val result = (part.output.singleOrNull() as? UIMessagePart.Text)?.text
        return if (result == VAULT_UNAVAILABLE) VAULT_UNAVAILABLE else "受保护的私密操作"
    }
    if (effectiveName == VAULT_SOURCES) {
        val result = (part.output.singleOrNull() as? UIMessagePart.Text)?.text
        return result?.takeIf { it in safeSourceStatuses } ?: "受保护的私密操作"
    }
    if (effectiveName == VAULT_APPEND) {
        if (!part.isExecuted) return "正在处理私密写入"
        val text = (part.output.singleOrNull() as? UIMessagePart.Text)?.text
        checkedWriteError(text)?.let { return "${it.name} · ${it.reason}" }
        if (checkedReceipt(text) != null) return "已写入"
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
            } else {
                obj.keys == setOf("action")
            }
        }
    }
    VAULT_SEARCH -> obj.takeIf {
        obj.keys.all { key -> key == "limit" } &&
            (obj["limit"] == null || (obj["limit"] as? JsonPrimitive)
                ?.takeUnless { value ->
                    value.isString
                }?.content?.toIntOrNull()?.let { limit -> limit in 1..100 } ==
                true)
    }
    "infoset_vault_read", "infoset_vault_delete" -> obj.takeIf { it.isEmpty() }
    "infoset_vault_recall" -> obj.takeIf {
        obj.keys == setOf("ref") &&
            (obj["ref"] as? JsonPrimitive)?.takeIf { value -> value.isString }?.content
                ?.matches(Regex("[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")) == true
    }
    VAULT_INTENT -> obj.takeIf(::validIntentArguments)
    VAULT_APPEND -> obj.takeIf(::validAppendArguments)
    "infoset_vault_organize" -> obj.controls(
        "change",
        setOf("title", "category", "both", "clear_title", "rollback"),
        "use_authorized_body"
    )
    else -> null
}

private fun UIMessagePart.Tool.validControlInput(): JsonObject? {
    val obj = runCatching { Json.parseToJsonElement(input.ifBlank { "{}" }) }.getOrNull() as? JsonObject ?: return null
    if (toolName != TOOL_DIRECTORY) return validVaultControlInput(toolName, obj)
    val target = directoryPrivateTarget() ?: return null
    if (obj.keys.any { it !in setOf("action", "tool_name", "arguments", "schema_version") }) return null
    val version = obj["schema_version"]?.let {
        (it as? JsonPrimitive)?.takeIf { v -> v.isString && directoryVersion.matches(v.content) } ?: return null
    }
    val arguments = if ("arguments" in obj) obj["arguments"] as? JsonObject ?: return null else JsonObject(emptyMap())
    val safeArguments = validVaultControlInput(target, arguments) ?: return null
    return buildJsonObject {
        put("action", "execute")
        put("tool_name", target)
        put("arguments", safeArguments)
        if (version != null) put("schema_version", version)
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

fun UIMessage.protectVaultToolProtocol(): UIMessage {
    if (parts.none { it is UIMessagePart.Tool && it.isProtectedVaultInvocation() }) return this
    return copy(translation = null, parts = parts.map { part ->
        if (part !is UIMessagePart.Tool || !part.isProtectedVaultInvocation()) return@map part
        val state = when (part.approvalState) {
            is ToolApprovalState.Denied -> ToolApprovalState.Denied()
            is ToolApprovalState.Answered -> ToolApprovalState.Answered("")
            else -> part.approvalState
        }
        val controls = if (part.isExecuted) null else part.validControlInput()
        val badAppend = part.isVaultAppend() && !part.isExecuted && controls == null
        val output = when {
            !part.isExecuted -> emptyList()
            else -> {
                val raw = (part.output.singleOrNull() as? UIMessagePart.Text)?.text
                val error = if (part.isVaultAppend()) checkedWriteError(raw) else null
                listOf(UIMessagePart.Text(error?.json() ?: safeVaultStatus(part)))
            }
        }
        val safeInput = if (part.isExecuted || badAppend) {
            // Keep only the target identity so repeated sealing/export still recognizes a
            // Directory-wrapped Vault receipt; never retain arguments or opaque refs.
            if (part.toolName == TOOL_DIRECTORY) {
                part.directoryPrivateTarget()?.let { target ->
                    buildJsonObject {
                        put("action", "execute")
                        put("tool_name", target)
                    }.toString()
                } ?: "null"
            } else {
                "{}"
            }
        } else {
            controls?.toString() ?: "null"
        }
        part.copy(
            input = safeInput,
            output = output,
            approvalState = state,
            metadata = null
        )
    })
}

internal const val INTERRUPTED_BEFORE_DISPATCH = "interrupted_before_dispatch"

/** Streaming fragments never become callable history or enter the private routing protocol.
 * Keep the interruption in message metadata, never as assistant text in the next request. */
fun UIMessage.discardUnfinishedTools(
    streamingFrom: Int = Int.MAX_VALUE,
    checkReceipts: Boolean = false,
): UIMessage {
    val tools = getTools()
    if (tools.isEmpty()) return this
    // Resuming two unresolved calls with the same id would apply one receipt to both.
    val counts = tools.groupingBy { it.toolCallId }.eachCount()
    val safe = parts.filterIndexed { index, part ->
        if (part !is UIMessagePart.Tool) return@filterIndexed true
        if (index >= streamingFrom) return@filterIndexed false
        // Preserve existing local receipts, but never send malformed arguments back
        // over the wire just because a provider already attached an output.
        if (part.isExecuted) return@filterIndexed !checkReceipts || part.argumentsComplete()
        counts[part.toolCallId] == 1 && part.argumentsComplete()
    }
    return if (safe.size == parts.size) this else copy(
        parts = safe,
        interruption = interruption ?: INTERRUPTED_BEFORE_DISPATCH,
        translation = null,
    )
}
