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

fun UIMessagePart.Tool.argumentsComplete() =
    toolName.isNotBlank() && toolCallId.isNotBlank() &&
        runCatching { Json.parseToJsonElement(input) is JsonObject }.getOrDefault(false)

private val closedPhases = setOf(TurnPhase.INTERRUPTED,TurnPhase.CANCELLED,TurnPhase.COMPLETED)

private fun UIMessagePart.Tool.receiptPhase(): TurnPhase {
    // Only parse small status envelopes. Large and protected results are already terminal.
    val raw = (output.singleOrNull() as? UIMessagePart.Text)?.text
    val status = raw?.takeIf { it.length <= 2048 }?.let { value ->
        runCatching { ((Json.parseToJsonElement(value) as? JsonObject)?.get("status") as? JsonPrimitive)?.content }.getOrNull()
    }
    return when(status) {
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
            tool.startedAt != null -> TurnPhase.TOOL_IN_FLIGHT
            tool.finishedAt != null -> TurnPhase.INTERRUPTED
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

/** Called without a live job. Orphans never become executable on a later send. A real
 * approval object or an interrupted write explicitly owned by Runtime can be restored. */
fun UIMessage.reconcileTools(
    conversationId: Uuid,
    isTail: Boolean,
    waitingForConfirmation: Boolean,
    resumable: Boolean,
): UIMessage {
    if(role != MessageRole.ASSISTANT || isPermanentlyDeleted) return this
    val state = toolLifecycle
    val open = getTools().filterNot { it.isExecuted }
    if(open.isEmpty() && (state==null || state.phase in closedPhases && state.calls.values.all { it in closedPhases })) return this
    // A boolean in a legacy row is not itself an approval object after a cold start.
    val valid = if(isTail && (state != null || waitingForConfirmation || (resumable && runtimeTaskId != null)))
        activeApprovalTools(conversationId) else emptyList()
    val interrupted = mutableSetOf<String>()
    var partial = false
    val updated = parts.mapNotNull { part ->
        if(part !is UIMessagePart.Tool || part.isExecuted || part in valid) return@mapNotNull part
        if (!part.argumentsComplete()) {
            partial=true
            interrupted += part.toolCallId
            return@mapNotNull null
        }
        if (isTail && !isHiddenFromTimeline && state?.phase !in closedPhases && (
            waitingForConfirmation || (resumable && part.startedAt==null && part.canResumeExecution) ||
                (valid.isNotEmpty() && !part.isPending && part.startedAt==null)
        )) return@mapNotNull part
        interrupted += part.toolCallId
        part.copy(output=listOf(UIMessagePart.Text("""{"status":"interrupted"}""")))
    }
    val interruptedTurn = valid.isEmpty() && (!isTail || (!resumable && !waitingForConfirmation))
    val reason = when {
        partial || (state?.phase == TurnPhase.BUILDING_TOOL_CALL && open.isEmpty()) -> "interrupted_before_dispatch"
        interruptedTurn && interrupted.isNotEmpty() -> interruption ?: "interrupted"
        else -> interruption
    }
    val next = if(updated==parts && interruption==reason) this else copy(parts=updated,interruption=reason)
    val phase = when {
        valid.isNotEmpty() -> TurnPhase.AWAITING_APPROVAL
        interruptedTurn -> TurnPhase.INTERRUPTED
        else -> state?.phase ?: TurnPhase.APPLYING_RESULT
    }
    val result=next.withToolLifecycle(conversationId,phase)
    val snapshot=result.toolLifecycle ?: return result
    if(interrupted.isEmpty()) return result
    return result.copy(toolLifecycle=snapshot.copy(calls=snapshot.calls + interrupted.associateWith { TurnPhase.INTERRUPTED }))
}
