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

    @Test fun staleOrClosedSiblingsCannotBeReapprovedByATaskWideFlag() {
        val active = reply(pending,pending.copy(toolCallId="b")).withToolLifecycle(chat, TurnPhase.AWAITING_APPROVAL)
        val state = active.toolLifecycle!!
        val split = active.copy(toolLifecycle=state.copy(calls=state.calls+("b" to TurnPhase.CANCELLED)))
        val result = split.reconcileTools(chat, true, true, true)
        assertEquals(listOf("call"), result.activeApprovalTools(chat).map { it.toolCallId })
        assertTrue(result.getTools().last().isExecuted)
        for (orphan in listOf(active.copy(runtimeTaskId="different"),active.copy(toolLifecycle=state.copy(conversationId="other")))){
            val checked = orphan.reconcileTools(chat,true,true,true)
            assertTrue(checked.activeApprovalTools(chat).isEmpty())
            assertEquals(TurnPhase.INTERRUPTED,checked.toolLifecycle?.phase)
            assertTrue(checked.getTools().all { it.isExecuted })
        }
        val ended = active.reconcileTools(chat,true,true,true,terminalTask=true)
        assertTrue(ended.activeApprovalTools(chat).isEmpty())
        assertTrue(ended.getTools().all { it.isExecuted })
    }

    @Test fun confirmationCannotReplayAStartedWriteAfterProcessDeath() {
        val started = pending.copy(approvalState=ToolApprovalState.Approved,startedAt=Clock.System.now())
        val active = reply(started).withToolLifecycle(chat,TurnPhase.TOOL_IN_FLIGHT)
        val result = active.reconcileTools(chat,true,true,true)
        assertEquals(TurnPhase.INTERRUPTED,result.toolLifecycle?.phase)
        assertTrue(result.activeApprovalTools(chat).isEmpty())
        assertTrue(result.getTools().single().output.toString().contains("verify_before_retry"))
        assertEquals(result,result.reconcileTools(chat,true,true,true))
    }

    @Test fun directoryEnvelopeCannotBecomeAnApprovalWithNullArguments() {
        val malformed = pending.copy(toolName="infoset_tool_directory",
            input="""{"action":"execute","tool_name":"historical_import_github","arguments":null}""")
        val active=reply(malformed).withToolLifecycle(chat, TurnPhase.AWAITING_APPROVAL)
        assertTrue(active.activeApprovalTools(chat).isEmpty())
        val result=active.reconcileTools(chat,true,true,true)
        assertEquals("interrupted_before_dispatch",result.interruption)
        assertTrue(result.parts.isEmpty())
    }

    @Test fun onlyTheSingleUnstartedRuntimeReadMayResumeAutomatically() {
        val read = pending.copy(toolName="lookup", approvalState=ToolApprovalState.Auto)
        fun UIMessage.restore(target:String="lookup") =
            withToolLifecycle(chat, TurnPhase.APPLYING_RESULT)
                .reconcileTools(chat, true, false, true, retryableTool = target)
        val result = reply(read).restore()
        assertEquals(read, result.getTools().single())
        assertTrue(result.activeApprovalTools(chat).isEmpty())
        assertTrue(reply(read).restore("different").getTools().single().isExecuted)
        assertTrue(reply(read.copy(startedAt=Clock.System.now())).restore().getTools().single().isExecuted)
        assertTrue(reply(read, read.copy(toolCallId="second")).restore().getTools().all { it.isExecuted })
    }
}
