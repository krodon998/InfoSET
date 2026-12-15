package me.rerere.rikkahub.data.ai

import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class ApprovalContinuationTest {
    private val prompt=UIMessage.user("start")
    private val call=UIMessagePart.Tool("a","tool","{}",output=listOf(UIMessagePart.Text("ok")))
    private val result=UIMessage(role=MessageRole.ASSISTANT,parts=listOf(call))
    @Test fun resumedStepsUseOneCompilationAndNoApprovalHistory() {
        val cache=ApprovalContinuation<Int>()
        val system=UIMessage.system("prefix")
        var compilations=0
        cache.retain("task",listOf(prompt),listOf(system,prompt),++compilations)
        val resumed=cache.resume("task",listOf(prompt,result),result.id) ?: error("compiled again")
        assertEquals(listOf(system,prompt,result),resumed.first)
        val next=result.copy(parts=result.parts+call.copy(toolCallId="b"))
        val again=cache.resume("task",listOf(prompt,next),result.id) ?: error("compiled again")
        assertEquals(listOf(system,prompt,next),again.first)
        assertEquals(1,again.second)
        assertEquals(1,compilations)
    }
    @Test fun changedModelTaskHistoryOrReplyRejectsReuse() {
        val cache=ApprovalContinuation<String>()
        cache.retain("key",listOf(prompt),listOf(prompt),"params")
        val history=listOf(prompt,result)
        assertNull(cache.resume("changed",history,result.id))
        assertNull(cache.resume("key",history,Uuid.random()))
        assertNull(cache.resume("key",listOf(UIMessage.user("edited"),result),result.id))
        assertNull(cache.resume("key",listOf(prompt,result.copy(parts=listOf(call.copy(output=emptyList())))),result.id))
    }
}
