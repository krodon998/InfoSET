package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Local projection comparison, not a wire trace or cache receipt.
 * Only numeric lengths and fixed reason codes leave this class. Digests/keys stay
 * in this process, bounded and cleared on process restart. Never persist or log a
 * digest (even of short predictable text), message ID, schema, URL, or content.
 */
internal data class RequestPrefixEvidence(
    val relation: String,
    val sameSegment: Boolean?,
    val commonTextChars: Int?,
    val previousTextChars: Int?,
    val currentTextChars: Int,
    val changeKind: String?,
    val sameToolSchema: Boolean?,
    val projectedOnly: Boolean = true,
    val limited: Boolean,
)

internal class RequestPrefixTracker {
    private val key = ByteArray(32).also(SecureRandom()::nextBytes)
    private val history = object : LinkedHashMap<String, Snapshot>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Snapshot>?): Boolean = size > 16
    }
    private data class UnitDigest(val digest: ByteArray, val chars: Int, val kind: String)
    private data class Snapshot(
        val route: String, val segment: String?, val turn: String?,
        val units: List<UnitDigest>, val textChars: Int, val schema: ByteArray?, val limited: Boolean,
        val customBody: Boolean,
    )

    @Synchronized
    fun observe(conversation: String, provider: ProviderSetting, params: TextGenerationParams,
        messages: List<UIMessage>): RequestPrefixEvidence {
        val next = snapshot(provider, params, messages)
        val prior = history.put(conversation, next)
        val comparable = prior != null && prior.route == next.route
        val relation = when {
            prior == null -> "FIRST_OR_PROCESS_RESTART"
            !comparable -> "ROUTE_CHANGED"
            prior.turn == null || next.turn == null -> "UNKNOWN_TURN"
            prior.turn == next.turn -> "SAME_TURN"
            else -> "CROSS_TURN"
        }
        val sameSegment = if (prior?.segment != null && next.segment != null) prior.segment == next.segment else null
        if (!comparable || prior == null) return RequestPrefixEvidence(
            relation, sameSegment, null, prior?.textChars, next.textChars, null, null,
            limited = next.limited,
        )
        val common = prior.units.zip(next.units).takeWhile { (a, b) -> a.digest.contentEquals(b.digest) }
        val firstChanged = common.size
        val sameTools = if (prior.schema == null || next.schema == null) null
            else prior.schema.contentEquals(next.schema)
        val kind = when {
            firstChanged == prior.units.size && firstChanged == next.units.size ->
                if (prior.limited || next.limited) "LIMIT_REACHED" else "IDENTICAL"
            firstChanged == prior.units.size -> "APPENDED"
            firstChanged == next.units.size -> "REMOVED_SUFFIX"
            else -> next.units[firstChanged].kind
        }
        return RequestPrefixEvidence(
            relation, sameSegment, common.sumOf { it.first.chars }, prior.textChars, next.textChars,
            kind, sameTools, limited = prior.limited || next.limited || prior.customBody || next.customBody,
        )
    }

    private fun snapshot(provider: ProviderSetting, params: TextGenerationParams, messages: List<UIMessage>): Snapshot {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        fun hash(value: String): ByteArray = mac.doFinal(value.toByteArray(Charsets.UTF_8))
        val units = mutableListOf<UnitDigest>()
        var chars = 0
        var limited = false
        fun field(value: String, kind: String, countText: Boolean = false) {
            if (limited) return
            // Fixed per-field boundaries prevent concatenation collisions. Text blocks
            // smaller than the cutoff give a conservative common projected character count.
            if (units.size >= 4096) { limited = true; return }
            units += UnitDigest(hash("field:" + kind), 0, kind)
            var start = 0
            while (start < value.length) {
                if (units.size >= 4096 || chars >= 1_048_576) { limited = true; return }
                val end = minOf(value.length, start + 256)
                val count = if (countText) end - start else 0
                units += UnitDigest(hash(value.substring(start, end)), count, kind)
                chars += count
                start = end
            }
            if (units.size >= 4096) { limited = true; return }
            units += UnitDigest(hash("end:" + kind), 0, kind)
        }
        fun part(value: UIMessagePart, kind: String, depth: Int = 0) {
            if (depth > 8) { limited = true; return }
            when (value) {
                is UIMessagePart.Text -> {
                    field("text:" + value.promptCacheDirective?.name, kind)
                    field(value.text, kind, true)
                }
                is UIMessagePart.Image -> field(value.url, "ATTACHMENT")
                is UIMessagePart.Video -> field(value.url, "ATTACHMENT")
                is UIMessagePart.Audio -> field(value.url, "ATTACHMENT")
                is UIMessagePart.Document -> {
                    field(value.url, "ATTACHMENT"); field(value.fileName, "ATTACHMENT"); field(value.mime, "ATTACHMENT")
                }
                is UIMessagePart.Reasoning -> {
                    field(value.reasoningType.name, "REASONING")
                    field(value.reasoning, "REASONING", true)
                    field(value.metadata?.toString().orEmpty(), "REASONING")
                }
                is UIMessagePart.Tool -> {
                    field(value.toolCallId, "TOOL_HISTORY")
                    field(value.toolName, "TOOL_HISTORY")
                    field(value.input, "TOOL_HISTORY", true)
                    value.output.forEach { part(it, "TOOL_HISTORY", depth + 1) }
                    field(value.metadata?.toString().orEmpty(), "TOOL_HISTORY")
                }
                is UIMessagePart.ServerTool -> {
                    field(value.toolCallId, "TOOL_HISTORY"); field(value.toolName, "TOOL_HISTORY")
                    field(value.status.name, "TOOL_HISTORY")
                    field(value.input?.toString().orEmpty(), "TOOL_HISTORY", true)
                    field(value.output?.toString().orEmpty(), "TOOL_HISTORY", true)
                    field(value.metadata?.toString().orEmpty(), "TOOL_HISTORY")
                }
                is UIMessagePart.Notice -> field(value.text, "RUNTIME_STATE", true)
                else -> field("legacy:" + value::class.simpleName, "LEGACY_PART")
            }
        }
        for (message in messages) {
            val kind = when {
                message.developerInstruction -> "DEVELOPER"
                message.role == MessageRole.SYSTEM -> "SYSTEM"
                message.isContextCheckpoint -> "CHECKPOINT"
                message.isSynthetic -> "SYNTHETIC_CONTEXT"
                message.role == MessageRole.USER -> "USER_HISTORY"
                else -> "ASSISTANT_HISTORY"
            }
            field(message.role.name + ":" + message.developerInstruction, kind)
            message.parts.forEach { part(it, kind) }
            if (limited) break
        }
        // Tools are transmitted beside the projected dialogue; compare their actual
        // ordered schemas separately instead of claiming a provider's wire token order.
        val schema = runCatching {
            val toolHashes = params.tools.map { tool ->
                val schemaText = tool.parameters()?.let { Json.encodeToString(InputSchema.serializer(), it) }.orEmpty()
                hash(tool.name + "\u0000" + tool.description + "\u0000" + schemaText)
            }
            hash(toolHashes.joinToString(":") { it.joinToString("") { b -> "%02x".format(b.toInt() and 255) } })
        }.getOrNull()
        return Snapshot(
            route = provider.id.toString() + ":" + params.model.modelId,
            segment = params.contextSegmentId,
            turn = messages.lastOrNull { it.role == MessageRole.USER && !it.isSynthetic && !it.developerInstruction }
                ?.id?.toString(),
            units = units, textChars = chars, schema = schema,
            limited = limited, customBody = params.customBody.isNotEmpty(),
        )
    }
}
