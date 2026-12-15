package me.rerere.ai.agent

import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class TurnControlTest {
    private fun interrupted(at: TurnPhase, reason: String) {
        val original = TurnControl("a")
        original.enter(at)
        assertEquals(reason, original.interrupt())
        assertEquals(reason, original.interrupt())
        for (target in TurnPhase.entries) {
            val error = runCatching { original.enter(target) }.exceptionOrNull()
            assertTrue(error is CancellationException)
        }
        val newTurn = TurnControl("b")
        assertNotEquals(newTurn.generationId, original.generationId)
        assertEquals(TurnPhase.STREAMING_TEXT, newTurn.phase)
    }
    @Test fun stopStreaming() = interrupted(TurnPhase.STREAMING_TEXT, "interrupted")
    @Test fun discardPartialCall() = interrupted(TurnPhase.BUILDING_TOOL_CALL, "interrupted_before_dispatch")
    @Test fun revokeApproval() = interrupted(TurnPhase.AWAITING_APPROVAL, "interrupted_before_dispatch")
    @Test fun rejectLateResult() = interrupted(TurnPhase.TOOL_IN_FLIGHT, "cancel_requested")
    @Test fun preserveSubmission() = interrupted(TurnPhase.APPLYING_RESULT, "submitted")
}
