package me.rerere.ai.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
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
    @Test fun applyingAloneIsNotProofOfSubmission() = interrupted(TurnPhase.APPLYING_RESULT, "interrupted")

    @Test fun stopBetweenReturnAndPublicationAuditsOnlyEvidence() {
        for ((raw, label) in listOf(
            """{"committed":true,"secret":"payload"}""" to "已提交",
            """{"committed":"true","ok":true}""" to "工具报告成功",
            """{"ok":false}""" to "工具报告失败",
            """{"error":"payload"}""" to "工具报告失败",
            """{"status":"cancel_requested","ok":true}""" to "结果已返回，请核对",
            """{"status":"CANCELLED","ok":true}""" to "结果已返回，请核对",
            """{"status":"failed","ok":true}""" to "工具报告失败",
            """{"outcome":"unknown","error":"tool_unavailable"}""" to "结果已返回，请核对",
            "payload" to "结果已返回，请核对",
        )) {
            val audit = mutableListOf<Pair<String, String>>()
            val control = TurnControl("task") { id, status -> audit.add(id to status) }
            control.enter(TurnPhase.TOOL_IN_FLIGHT)
            control.applyResult(ToolReceipt.fromOutput(raw))
            assertEquals(if (label == "已提交") "submitted" else "interrupted", control.interrupt())
            control.interrupt()
            assertEquals(listOf(control.generationId to label), audit)
        }
    }

    @Test fun aLateBatchRequiresProofOfANewVerifiedWrite() {
        val batch = """{"status":"committed","operationId":"batch","total":12,"inserted":1,"existing":11,"verified":12,"failed":0}"""
        assertEquals(ToolReceipt.COMMITTED, ToolReceipt.fromOutput(batch))
        assertEquals(ToolReceipt.UNKNOWN, ToolReceipt.fromOutput(batch.replace("\"verified\":12", "\"verified\":11")))
        assertEquals(ToolReceipt.UNKNOWN, ToolReceipt.fromOutput(batch.replace("batch", "")))
        val repeat = batch.replace("\"inserted\":1", "\"inserted\":0").replace("\"existing\":11", "\"existing\":12")
        assertEquals(ToolReceipt.UNKNOWN, ToolReceipt.fromOutput(repeat))
        assertEquals(ToolReceipt.FAILED, ToolReceipt.fromOutput(batch.dropLast(1) + ""","ok":false}"""))
    }

    @Test fun completedReadNeverAppearsAsALateWrite() {
        val control = TurnControl("task") { _, _ -> fail("published result is not late") }
        control.applyResult(ToolReceipt.COMMITTED)
        control.enter(TurnPhase.STREAMING_TEXT)
        assertEquals("interrupted", control.interrupt())
    }

    @Test fun blockingToolMayFinishAfterCancellationWithoutResumingTheChain() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        val audit = CompletableDeferred<Pair<String, String>>()
        val control = TurnControl("task") { id, status -> audit.complete(id to status) }
        var continued = false
        val turn = launch {
            awaitTurnOperation {
                control.enter(TurnPhase.TOOL_IN_FLIGHT)
                started.complete(Unit)
                check(release.await(5, TimeUnit.SECONDS))
                control.applyResult(ToolReceipt.COMMITTED)
            }
            continued = true
        }
        try {
            withTimeout(3000) { started.await() }
            assertEquals("cancel_requested", control.interrupt())
            withTimeout(3000) { turn.cancelAndJoin() }
        } finally {
            release.countDown()
        }
        assertEquals(control.generationId to "已提交", withTimeout(3000) { audit.await() })
        assertFalse(continued)
        assertEquals(TurnPhase.INTERRUPTED, control.phase)
    }
}
