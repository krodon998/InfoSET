package me.rerere.ai.agent

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.util.UUID

@kotlinx.serialization.Serializable
enum class TurnPhase {
    STREAMING_TEXT, BUILDING_TOOL_CALL, AWAITING_APPROVAL, TOOL_IN_FLIGHT,
    APPLYING_RESULT, COMPLETED, INTERRUPTED, CANCELLED
}

// Only these labels may leave an interrupted generation. Never retain tool output in TurnControl.
internal enum class ToolReceipt(val label: String) {
    COMMITTED("已提交"), FAILED("工具报告失败"), SUCCEEDED("工具报告成功"),
    PRIVATE("私密工具已返回，请核对"), UNKNOWN("结果已返回，请核对");

    companion object {
        fun fromOutput(text: String?): ToolReceipt {
            if (text == null || !text.trimStart().startsWith('{')) return UNKNOWN
            val response = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
                ?: return UNKNOWN
            val status = (response["status"] as? JsonPrimitive)?.content?.trim()?.lowercase()
            return when {
                response["committed"] == JsonPrimitive(true) -> COMMITTED
                status in setOf("cancel_requested", "cancelled", "canceled", "interrupted", "interrupted_before_dispatch") ||
                    response["outcome"] == JsonPrimitive("unknown") -> UNKNOWN
                status in setOf("failed", "failure", "error", "denied", "timeout") -> FAILED
                response["ok"] == JsonPrimitive(false) -> FAILED
                response["error"]?.let { it != JsonNull && it != JsonPrimitive(false) } == true -> FAILED
                status == "committed" && response.hasVerifiedBatchWrite() -> COMMITTED
                response["ok"] == JsonPrimitive(true) -> SUCCEEDED
                else -> UNKNOWN
            }
        }

        // A completed scan or a fully duplicate batch did not insert any letters.
        private fun JsonObject.hasVerifiedBatchWrite(): Boolean {
            fun count(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            val operation = get("operationId") as? JsonPrimitive ?: return false
            val total = count("total") ?: return false
            val added = count("inserted") ?: return false
            return operation.isString && operation.content.isNotBlank() && added in 1..total &&
                count("existing") == total - added && count("verified") == total && count("failed") == 0
        }
    }
}

/** A generation owns its publication and dispatch rights. Neither survives interruption. */
class TurnControl(val turnId: String, private val onLate: (String, String) -> Unit = { _, _ -> }) {
    val generationId = UUID.randomUUID().toString()
    @Volatile var phase = TurnPhase.STREAMING_TEXT
        private set
    @Volatile var interruption: String? = null
        private set

    private var pendingReceipt: ToolReceipt? = null

    @Synchronized fun requireOpen() {
        if (phase == TurnPhase.INTERRUPTED || phase == TurnPhase.CANCELLED || phase == TurnPhase.COMPLETED)
            throw CancellationException("Closed generation")
    }

    @Synchronized fun enter(next: TurnPhase) {
        requireOpen()
        pendingReceipt = null
        phase = next
    }

    // Interruption can win before the SDK returns or between its return and message publication.
    // In both cases publish the same redacted receipt once and keep the generation closed.
    internal fun applyResult(receipt: ToolReceipt) {
        synchronized(this) {
            if (phase != TurnPhase.INTERRUPTED) {
                enter(TurnPhase.APPLYING_RESULT)
                pendingReceipt = receipt
                return
            }
        }
        onLate(generationId, receipt.label)
        throw CancellationException("Closed generation")
    }

    fun interrupt(): String? {
        val receipt = synchronized(this) {
            if (phase == TurnPhase.COMPLETED || phase == TurnPhase.INTERRUPTED || phase == TurnPhase.CANCELLED)
                return interruption
            interruption = when (phase) {
                TurnPhase.BUILDING_TOOL_CALL, TurnPhase.AWAITING_APPROVAL -> "interrupted_before_dispatch"
                TurnPhase.TOOL_IN_FLIGHT -> "cancel_requested"
                TurnPhase.APPLYING_RESULT -> if (pendingReceipt == ToolReceipt.COMMITTED) "submitted" else "interrupted"
                else -> "interrupted"
            }
            phase = TurnPhase.INTERRUPTED
            pendingReceipt.also { pendingReceipt = null }
        }
        if (receipt != null) onLate(generationId, receipt.label)
        return interruption
    }
}
