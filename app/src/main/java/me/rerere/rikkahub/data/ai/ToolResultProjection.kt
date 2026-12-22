package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

private data class ResponseKey(val tool: String, val input: String, val text: String)

/**
 * Compress only exact, large repeats inside one reply. A reference never depends on an older turn
 * surviving context selection. Keep call identity, protocol order, the first response and any
 * distinct versions or receipts. Never change the source message.
 */
internal fun UIMessage.projectToolResults(): UIMessage {
    if (role != MessageRole.ASSISTANT) return this
    val local = if (turnTiming != null) copy(turnTiming = null) else this
    if (parts.size < 2 || parts.none { it is UIMessagePart.Tool }) return local
    val sent = HashMap<ResponseKey, String>()
    var changed = false
    val reduced =
        parts.map { part ->
            if (part !is UIMessagePart.Tool || part.toolCallId.isBlank()) return@map part
            val raw = part.output.singleOrNull() as? UIMessagePart.Text ?: return@map part
            if (
                raw.text.length < 384 || raw.metadata != null || part.isProtectedVaultInvocation()
            ) {
                return@map part
            }
            val key = ResponseKey(part.toolName, part.input, raw.text)
            val original = sent.getOrPut(key) { part.toolCallId }
            if (original == part.toolCallId || original.length > 128) return@map part
            changed = true
            val reference = buildJsonObject { put("identical_result_to_call", original) }
            part.copy(output = listOf(raw.copy(text = reference.toString())))
        }
    return if (changed) local.copy(parts = reduced) else local
}

private val readOnlyHistoryTools = setOf(
    "memory_atom_read", "memory_atom_find", "memory_read", "memory_atom_receipt", "mailbox_query",
)

private fun UIMessagePart.Tool.isRepeatedReadCandidate(): Boolean {
    if (toolName in readOnlyHistoryTools) return true
    if (toolName != "infoset_tool_directory" || input.length > 16384) return false
    val request = runCatching { Json.parseToJsonElement(input) as? JsonObject }.getOrNull() ?: return false
    val target = (request["tool_name"] as? JsonPrimitive)?.content ?: return false
    return when ((request["action"] as? JsonPrimitive)?.content) {
        "execute" -> target in readOnlyHistoryTools
        "describe" -> !target.startsWith("infoset_vault_") && !target.startsWith("mcp__")
        else -> false
    }
}

/** Run on the final selected projection only: every reference has a surviving anchor. */
internal fun List<UIMessage>.projectRepeatedResults(): List<UIMessage> {
    val seen = HashMap<ResponseKey, String>()
    return map { message ->
        if (message.role != MessageRole.ASSISTANT) return@map message
        var changed = false
        val parts = message.parts.map part@{ part ->
            if (part !is UIMessagePart.Tool || part.isProtectedVaultInvocation() ||
                !part.isRepeatedReadCandidate() || part.toolCallId.isBlank() ||
                part.toolCallId.length > 128 || part.metadata != null) return@part part
            val raw = part.output.singleOrNull() as? UIMessagePart.Text ?: return@part part
            if (raw.text.length < 512 || raw.metadata != null) return@part part
            val key = ResponseKey(part.toolName, part.input, raw.text)
            val anchor = seen[key]
            if (anchor == null) {
                if (seen.size < 256) seen[key] = part.toolCallId
                return@part part
            }
            if (anchor == part.toolCallId) return@part part
            changed = true
            val ref = buildJsonObject { put("identical_result_to_call", anchor) }
            part.copy(output = listOf(raw.copy(text = ref.toString())))
        }
        if (changed) message.copy(parts = parts) else message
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
        if (args["action"] != JsonPrimitive("read_partner") || value.text == current) return@map part
        changed = true
        part.copy(output = listOf(value.copy(text = current)))
    }
    return if (changed) copy(parts = safe) else this
}
