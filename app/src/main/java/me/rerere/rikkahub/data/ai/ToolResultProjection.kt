package me.rerere.rikkahub.data.ai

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
