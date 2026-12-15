package me.rerere.ai.ui

import kotlin.uuid.Uuid
import kotlin.time.Clock
import me.rerere.ai.agent.TurnPhase
import me.rerere.ai.core.MessageRole
import org.junit.Assert.*
import org.junit.Test

class ToolLifecycleTest {
    private val chat=Uuid.random()
    private val pending=UIMessagePart.Tool("call","historical_import_github","{}",approvalState=ToolApprovalState.Pending)
    private fun reply(vararg parts:UIMessagePart)=UIMessage(role=MessageRole.ASSISTANT,runtimeTaskId="task",parts=parts.toList())
    private fun output(tool:UIMessagePart.Tool,status:String)=tool.copy(output=listOf(UIMessagePart.Text("""{"status":"$status"}""")))
    private fun UIMessage.restart()=reconcileTools(chat,true,false,false)

    @Test fun completeApprovalIsBoundToOneMessageScope() {
        val m=reply(pending).withToolLifecycle(chat,TurnPhase.AWAITING_APPROVAL)
        assertEquals(listOf(pending),m.activeApprovalTools(chat))
        assertTrue(m.activeApprovalTools(Uuid.random()).isEmpty())
        assertTrue(m.copy(runtimeTaskId="new").activeApprovalTools(chat).isEmpty())
        assertTrue(m.copy(parts=listOf(pending,pending)).activeApprovalTools().isEmpty())
        assertEquals(listOf(pending),m.restart().activeApprovalTools(chat))
    }
    @Test fun bothCancellationReceiptsRetireBeforeTheNextFrame() {
        for(status in listOf("cancelled","cancel_requested")){
            val m=reply(output(pending,status)).withToolLifecycle(chat,TurnPhase.APPLYING_RESULT)
            assertEquals(TurnPhase.CANCELLED,m.toolLifecycle?.calls?.get("call"))
            assertTrue(m.activeApprovalTools(chat).isEmpty())
            assertTrue(m.restart().activeApprovalTools(chat).isEmpty())
        }
    }
    @Test fun independentOutcomesNeverResurrectSettledCalls() {
        val ready=reply(output(pending,"ok"),output(pending.copy(toolCallId="b"),"failed"),
            output(pending.copy(toolCallId="c"),"cancel_requested"),pending.copy(toolCallId="d"))
            .withToolLifecycle(chat,TurnPhase.AWAITING_APPROVAL)
        assertEquals(listOf("d"),ready.activeApprovalTools().map { it.toolCallId })
        val final=ready.copy(parts=ready.parts.dropLast(1)+output(pending.copy(toolCallId="d"),"ok"))
            .withToolLifecycle(chat,TurnPhase.COMPLETED)
        assertTrue(final.activeApprovalTools().isEmpty())
        assertEquals(4,final.toolLifecycle!!.calls.size)
    }
    @Test fun noJobOrApprovalObjectLeavesNoBlockerAfterRestart() {
        val a=reply(pending).restart()
        assertTrue(a.activeApprovalTools().isEmpty())
        assertEquals(TurnPhase.INTERRUPTED,a.toolLifecycle?.phase)
        val started=pending.copy(startedAt=Clock.System.now(),approvalState=ToolApprovalState.Approved)
        val b=reply(started).withToolLifecycle(chat,TurnPhase.TOOL_IN_FLIGHT).restart()
        assertTrue(b.activeApprovalTools().isEmpty())
        assertEquals(TurnPhase.INTERRUPTED,b.toolLifecycle?.calls?.get("call"))
        assertTrue(b.getTools().single().isExecuted)
        assertEquals(b,b.restart())
    }
    @Test fun idsSurviveEvenWhenTheToolWasDiscarded() {
        val body=UIMessagePart.Text("saved")
        for(arg in listOf("null","{","[1]","")){
            val m=reply(body,pending.copy(input=arg)).withToolLifecycle(chat,TurnPhase.BUILDING_TOOL_CALL)
            assertTrue(m.activeApprovalTools().isEmpty())
            val cleaned=m.restart()
            assertEquals(listOf(body),cleaned.parts)
            assertEquals("interrupted_before_dispatch",cleaned.interruption)
            assertEquals(TurnPhase.INTERRUPTED,cleaned.toolLifecycle?.calls?.get("call"))
        }
    }
    @Test fun interruptedBodyKeepsItsOwnReceiptOnRecovery() {
        val first=output(pending,"ok")
        val m=reply(UIMessagePart.Text("A"),first,pending.copy(toolCallId="b"))
            .withToolLifecycle(chat,TurnPhase.INTERRUPTED).restart()
        assertEquals(first,m.parts[1])
        assertTrue(m.activeApprovalTools().isEmpty())
    }
}
