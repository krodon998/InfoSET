package me.rerere.rikkahub.data.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.MemoryGalaxyToolNames
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus
import me.rerere.rikkahub.data.runtime.RuntimeTaskExecution

/**
 * One instance per stage invocation. A previous failure must not poison a manual retry, but
 * re-entering prepareStep for provider fallback must stay inside the same finite candidate pool.
 */
internal class MemoryConsolidationRetry {
    private val visited = mutableSetOf<String>()

    fun shouldRestart(taskId: String, current: RuntimeTaskExecution?): Boolean {
        if (!visited.add(taskId)) return false
        return current?.taskId == taskId &&
            current.checkpointRef == taskId &&
            current.status == RuntimeExecutionStatus.WAITING_MODEL &&
            current.waitingReason in setOf("all_candidates_exhausted", "no_available_candidate")
    }
}

// AtomQueue owns extraction and review. A full review can still organize its committed atoms.
internal val Assistant.dreamExtractsChat: Boolean
    get() = enableMemory && !atomizationEnabled

/**
 * A galaxy assignment may be the only change of a full review. Count only receipts with an actual
 * change ID, never a failed assignment, a no-op or model-supplied input.
 */
internal fun UIMessagePart.Tool.assignedAtomIds(): List<String> {
    return driftAssignedIds(toolName, output)
}

internal fun driftAssignedIds(toolName: String, output: List<UIMessagePart>): List<String> {
    if (toolName != MemoryGalaxyToolNames.ASSIGN) return emptyList()
    val raw = (output.singleOrNull() as? UIMessagePart.Text)?.text ?: return emptyList()
    val result =
        runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject
            ?: return emptyList()
    fun ids(key: String) =
        (result[key] as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonPrimitive)
                ?.takeIf { field -> field.isString }
                ?.content
                ?.takeIf(String::isNotBlank)
        }
    if (result["status"] != JsonPrimitive("assigned") || ids("change_ids").isEmpty())
        return emptyList()
    return ids("atom_ids").distinct()
}
