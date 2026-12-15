package me.rerere.ai.agent

import java.util.UUID
import kotlinx.coroutines.CancellationException

enum class TurnPhase {
    STREAMING_TEXT, BUILDING_TOOL_CALL, AWAITING_APPROVAL, TOOL_IN_FLIGHT,
    APPLYING_RESULT, COMPLETED, INTERRUPTED
}

/** A generation owns its publication and dispatch rights. Neither survives interruption. */
class TurnControl(val turnId: String, val onLate: (String, String) -> Unit = { _, _ -> }) {
    val generationId = UUID.randomUUID().toString()
    @Volatile var phase = TurnPhase.STREAMING_TEXT
        private set
    @Volatile var interruption: String? = null
        private set

    @Synchronized fun requireOpen() {
        if (phase == TurnPhase.INTERRUPTED || phase == TurnPhase.COMPLETED)
            throw CancellationException("Closed generation")
    }

    @Synchronized fun enter(next: TurnPhase) {
        requireOpen()
        phase = next
    }

    @Synchronized fun interrupt(): String? {
        if (phase == TurnPhase.COMPLETED || phase == TurnPhase.INTERRUPTED) return interruption
        interruption = when (phase) {
            TurnPhase.BUILDING_TOOL_CALL, TurnPhase.AWAITING_APPROVAL -> "interrupted_before_dispatch"
            TurnPhase.TOOL_IN_FLIGHT -> "cancel_requested"
            TurnPhase.APPLYING_RESULT -> "submitted"
            else -> "interrupted"
        }
        phase = TurnPhase.INTERRUPTED
        return interruption
    }
}
