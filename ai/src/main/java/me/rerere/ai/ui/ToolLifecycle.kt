package me.rerere.ai.ui

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import kotlin.uuid.Uuid

/** The snapshot lives in the same encoded message as the text and receipts. Call keys are
 * local to (conversationId, turnId). Neither arguments nor tool results are duplicated. */
@Serializable
data class ToolTurnSnapshot(
    val conversationId: String,
    val turnId: String,
    val phase: TurnPhase,
    val calls: Map<String,TurnPhase>,
)

/** A complete outer object is not sufficient for an interrupted directory call. */
fun UIMessagePart.Tool.argumentsComplete(): Boolean {
    if (toolName.isBlank() || toolCallId.isBlank()) return false
    val obj = runCatching { Json.parseToJsonElement(input) }.getOrNull() as? JsonObject ?: return false
    if (toolName != "infoset_tool_directory") return true
    val action = (obj["action"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    return when (action) {
        "execute" -> (obj["tool_name"] as? JsonPrimitive)?.let { it.isString && it.content.isNotBlank() } == true &&
            ("arguments" !in obj || obj["arguments"] is JsonObject)
        "catalog", "search", "describe" -> true
        else -> false
    }
}

private val closedPhases = setOf(TurnPhase.INTERRUPTED,TurnPhase.CANCELLED,TurnPhase.COMPLETED)

private fun UIMessagePart.Tool.receiptPhase(): TurnPhase {
    // Only parse small status envelopes. Large and protected results are already terminal.
    val raw = (output.singleOrNull() as? UIMessagePart.Text)?.text
    val status = raw?.takeIf { it.length <= 65_536 }?.let { value ->
        runCatching { ((Json.parseToJsonElement(value) as? JsonObject)?.get("status") as? JsonPrimitive)?.content }.getOrNull()
    }
    return when(status?.trim()?.lowercase()) {
        "cancelled","cancel_requested","canceled" -> TurnPhase.CANCELLED
        "interrupted","interrupted_before_dispatch" -> TurnPhase.INTERRUPTED
        else -> TurnPhase.COMPLETED
    }
}

fun UIMessage.withToolLifecycle(conversationId: Uuid, phase: TurnPhase): UIMessage {
    if (role != MessageRole.ASSISTANT || isPermanentlyDeleted) return this
    val calls = getTools().associate { tool ->
        tool.toolCallId to when {
            tool.isExecuted -> tool.receiptPhase()
            phase == TurnPhase.INTERRUPTED || phase == TurnPhase.CANCELLED -> phase
            phase == TurnPhase.COMPLETED || tool.finishedAt != null -> TurnPhase.INTERRUPTED
            tool.startedAt != null -> TurnPhase.TOOL_IN_FLIGHT
            tool.isPending && tool.argumentsComplete() -> TurnPhase.AWAITING_APPROVAL
            tool.canResumeExecution -> TurnPhase.APPLYING_RESULT
            else -> TurnPhase.BUILDING_TOOL_CALL
        }
    }
    val effective = when {
        phase in closedPhases -> phase
        TurnPhase.AWAITING_APPROVAL in calls.values -> TurnPhase.AWAITING_APPROVAL
        TurnPhase.TOOL_IN_FLIGHT in calls.values -> TurnPhase.TOOL_IN_FLIGHT
        phase == TurnPhase.AWAITING_APPROVAL -> TurnPhase.APPLYING_RESULT
        else -> phase
    }
    val state=ToolTurnSnapshot(conversationId.toString(),runtimeTaskId ?: id.toString(),effective,calls)
    return if (state == toolLifecycle) this else copy(toolLifecycle=state)
}

/** The badge, queue barrier, batch approvals and individual actions share this predicate. */
fun UIMessage.activeApprovalTools(conversationId: Uuid? = null): List<UIMessagePart.Tool> {
    if (role != MessageRole.ASSISTANT || isPermanentlyDeleted || isHiddenFromTimeline) return emptyList()
    val snapshot = toolLifecycle
    if (snapshot != null && (snapshot.phase != TurnPhase.AWAITING_APPROVAL ||
        snapshot.turnId != (runtimeTaskId ?: id.toString()) ||
        (conversationId != null && snapshot.conversationId != conversationId.toString()))) return emptyList()
    if (interruption != null && interruption != "interrupted_before_dispatch") return emptyList()
    val tools=getTools()
    val pending=tools.filter { it.isPending && it.startedAt == null && it.finishedAt == null }
    if (pending.isEmpty()) return emptyList()
    val counts = tools.groupingBy { it.toolCallId }.eachCount()
    return pending.filter { call ->
        counts[call.toolCallId] == 1 && call.argumentsComplete() &&
            (snapshot == null || snapshot.calls[call.toolCallId] == TurnPhase.AWAITING_APPROVAL)
    }
}

/** Called without a live job. Keep only a real approval or a matching, not-yet-started
 * runtime continuation. A started write without a receipt cannot be safely replayed. */
fun UIMessage.reconcileTools(
    conversationId: Uuid,
    isTail: Boolean,
    waitingForConfirmation: Boolean,
    resumable: Boolean,
    terminalTask: Boolean = false,
    retryableTool: String? = null,
): UIMessage {
    if(role != MessageRole.ASSISTANT || isPermanentlyDeleted) return this
    val state = toolLifecycle
    val open = getTools().filterNot { it.isExecuted }
    if(open.isEmpty() && (state==null || state.phase in closedPhases && state.calls.values.all { it in closedPhases })) return this
    // A waiting flag belongs to a specific generation. Never use a task-wide flag to
    // resurrect a cancelled sibling, a copied message, or a write with unknown outcome.
    val owned = isTail && !terminalTask && !isHiddenFromTimeline &&
        (interruption == null || interruption == "interrupted_before_dispatch") &&
        (state == null || (state.phase !in closedPhases &&
            state.turnId == (runtimeTaskId ?: id.toString()) && state.conversationId == conversationId.toString()))
    val confirming = owned && waitingForConfirmation && runtimeTaskId != null
    val resuming = owned && resumable && runtimeTaskId != null
    val valid = if (owned && (state != null || confirming)) activeApprovalTools(conversationId) else emptyList()
    val counts = getTools().groupingBy { it.toolCallId }.eachCount()
    val interrupted = mutableSetOf<String>()
    var partial = false
    var kept = false
    val updated = parts.mapNotNull { part ->
        if (part !is UIMessagePart.Tool || part.isExecuted || part in valid) return@mapNotNull part
        val id = part.toolCallId
        if (!part.argumentsComplete() || counts[id] != 1) {
            partial = true
            interrupted += id
            return@mapNotNull null
        }
        val available = state == null || state.calls[id] == TurnPhase.BUILDING_TOOL_CALL ||
            state.calls[id] == TurnPhase.APPLYING_RESULT
        val isolatedRead = open.size == 1 && retryableTool == part.toolName
        if (available && !part.isPending && part.startedAt == null && part.finishedAt == null &&
            (confirming || (resuming && (part.canResumeExecution || isolatedRead)) || valid.isNotEmpty())) {
            kept = true
            return@mapNotNull part
        }
        interrupted += id
        val status = if (part.startedAt == null) """{"status":"interrupted"}"""
            else """{"status":"interrupted","outcome":"unknown","next":"verify_before_retry"}"""
        part.copy(output = listOf(UIMessagePart.Text(status)))
    }
    val interruptedTurn = valid.isEmpty() && !kept && (open.isNotEmpty() || !resuming)
    val reason = when {
        partial || (state?.phase == TurnPhase.BUILDING_TOOL_CALL && open.isEmpty()) -> "interrupted_before_dispatch"
        interruptedTurn && interrupted.isNotEmpty() -> interruption ?: "interrupted"
        else -> interruption
    }
    val next = if(updated==parts && interruption==reason) this else copy(parts=updated,interruption=reason)
    val phase = when {
        valid.isNotEmpty() -> TurnPhase.AWAITING_APPROVAL
        interruptedTurn -> TurnPhase.INTERRUPTED
        else -> TurnPhase.APPLYING_RESULT
    }
    val result=next.withToolLifecycle(conversationId,phase)
    val snapshot=result.toolLifecycle ?: return result
    if(interrupted.isEmpty()) return result
    return result.copy(toolLifecycle=snapshot.copy(calls=snapshot.calls + interrupted.associateWith { TurnPhase.INTERRUPTED }))
}
