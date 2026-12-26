package me.rerere.ai.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.json
import java.security.MessageDigest

/** A local, per-run progress guard, never an authorization or result cache.
 * Every invocation must execute against its live source before being observed.
 * A changed result, argument, scope, mutation or approved operation is not a repeat.
 */
internal class RepeatedReadProgress {
    private data class Key(val name: String, val arguments: JsonObject)
    private val latest = LinkedHashMap<Key, String>()
    private var unchangedBatches = 0

    fun observe(batch: List<UIMessagePart.Tool>): Boolean {
        if (batch.isEmpty()) return false
        val samples = batch.map(::sample)
        if (samples.any { it == null }) {
            // Mutation, approval, failure, unknown target or malformed data invalidates
            // our progress comparison; never infer a read-only loop across that boundary.
            latest.clear()
            unchangedBatches = 0
            return false
        }
        var unchanged = true
        for ((key, digest) in samples.filterNotNull()) {
            if (latest[key] != digest) unchanged = false
            if (latest.size >= MAX_KEYS && key !in latest) latest.remove(latest.keys.first())
            latest[key] = digest
        }
        unchangedBatches = if (unchanged) unchangedBatches + 1 else 0
        return unchangedBatches >= MAX_UNCHANGED_BATCHES
    }

    private fun sample(tool: UIMessagePart.Tool): Pair<Key, String>? {
        if (tool.approvalState != ToolApprovalState.Auto || tool.metadata != null ||
            tool.startedAt == null || tool.finishedAt == null) return null
        val args = tool.inputAsJson() as? JsonObject ?: return null
        val target = if (tool.toolName == DIRECTORY) {
            when (args.str("action")) {
                "search", "describe", "catalog" -> DIRECTORY
                "execute" -> args.str("tool_name") ?: return null
                else -> return null
            }
        } else tool.toolName
        val raw = (tool.output.singleOrNull() as? UIMessagePart.Text)?.takeIf { it.metadata == null }?.text
            ?: return null
        val result = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return null
        val successful = when (target) {
            "conversation_search" -> result is JsonArray && result.all { it is JsonObject && it.str("conversation_id") != null }
            "conversation_read" -> result is JsonObject && result["messages"] is JsonArray &&
                result["total"] is JsonPrimitive && result.str("title") != null && "error" !in result
            DIRECTORY -> result is JsonObject && "error" !in result && "status" !in result &&
                when (args.str("action")) {
                    "search" -> result["matches"] is JsonArray
                    "describe" -> result.str("tool_name") != null && result.str("schema_version") != null
                    "catalog" -> false // catalog formats may vary; no inference
                    else -> false
                }
            else -> false // explicit narrow read allow-list; never infer by name/action alone
        }
        if (!successful) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
        return Key(tool.toolName, args) to digest
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        private const val DIRECTORY = "infoset_tool_directory"
        private const val MAX_KEYS = 256
        private const val MAX_UNCHANGED_BATCHES = 3
    }
}
