package me.rerere.rikkahub.data.ai

import kotlin.uuid.Uuid
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.TurnTiming
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withStablePartIds
import org.junit.Assert.*
import org.junit.Test

class ApprovalContinuationTest {
    private val prompt = UIMessage.user("start")
    private val call =
        UIMessagePart.Tool("a", "tool", "{}", output = listOf(UIMessagePart.Text("ok")))
    private val result = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(call))

    @Test
    fun resumedStepsUseOneCompilationAndNoApprovalHistory() {
        val cache = ApprovalContinuation<Int>()
        val system = UIMessage.system("prefix")
        var compilations = 0
        cache.retain("task", listOf(prompt), listOf(system, prompt), ++compilations)
        val resumed =
            cache.resume("task", listOf(prompt, result), result.id) ?: error("compiled again")
        assertEquals(listOf(system, prompt, result), resumed.first)
        val next = result.copy(parts = result.parts + call.copy(toolCallId = "b"))
        val again = cache.resume("task", listOf(prompt, next), result.id) ?: error("compiled again")
        assertEquals(listOf(system, prompt, next), again.first)
        assertEquals(1, again.second)
        assertEquals(1, compilations)
    }

    @Test
    fun elapsedApprovalCannotReuseStaleRuntimeClock() {
        val cache = ApprovalContinuation<String>()
        val zone = java.time.ZoneId.of("Asia/Shanghai")
        val before = me.rerere.rikkahub.data.ai.transformers.runtimeTimeReminder(emptyList(), 60,
            kotlin.time.Instant.parse("2026-12-23T15:54:00Z"), zone)
        val after = me.rerere.rikkahub.data.ai.transformers.runtimeTimeReminder(emptyList(), 60,
            kotlin.time.Instant.parse("2026-12-23T17:51:00Z"), zone)
        cache.retain(listOf("task", before), listOf(prompt), listOf(UIMessage.system(before), prompt), "compiled")
        assertNull(cache.resume(listOf("task", after), listOf(prompt, result), result.id))
        assertNotNull(cache.resume(listOf("task", before), listOf(prompt, result), result.id))
    }

    @Test
    fun changedModelTaskHistoryOrReplyRejectsReuse() {
        val cache = ApprovalContinuation<String>()
        cache.retain("key", listOf(prompt), listOf(prompt), "params")
        val history = listOf(prompt, result)
        assertNull(cache.resume("changed", history, result.id))
        assertNull(cache.resume("key", history, Uuid.random()))
        assertNull(cache.resume("key", listOf(UIMessage.user("edited"), result), result.id))
        assertNull(
            cache.resume(
                "key",
                listOf(prompt, result.copy(parts = listOf(call.copy(output = emptyList())))),
                result.id,
            )
        )
    }

    @Test
    fun latePartIdentityAssignmentDoesNotRecompileTheSamePrompt() {
        val saved = prompt.withStablePartIds()
        val cache = ApprovalContinuation<String>()
        cache.retain("turn", listOf(prompt), listOf(prompt), "compiled")
        val step = cache.resume("turn", listOf(saved, result), result.id)
        assertEquals("compiled", step?.second)
        val changed = saved.copy(parts = listOf(UIMessagePart.Text("edited")))
        assertNull(cache.resume("turn", listOf(changed, result), result.id))
    }

    @Test
    fun repeatedPayloadsAreCompactOnlyInTheProjectionIncludingAfterApproval() {
        val body = "schema".repeat(120)
        val original = call.copy(output = listOf(UIMessagePart.Text(body)))
        val repeated = original.copy(toolCallId = "b")
        val different = original.copy(toolCallId = "c", input = """{"revision":"other"}""")
        val other = original.copy(toolCallId = "d", output = listOf(UIMessagePart.Text(body + "!")))
        val input =
            result.copy(
                parts = listOf(original, repeated, different, other),
                turnTiming = TurnTiming(),
            )
        val projected = input.projectToolResults()
        assertEquals(listOf("a", "b", "c", "d"), projected.getTools().map { it.toolCallId })
        val outputs = projected.getTools().map { (it.output.single() as UIMessagePart.Text).text }
        assertEquals(
            listOf(body, """{"identical_result_to_call":"a"}""", body, body + "!"),
            outputs,
        )
        assertNull(projected.turnTiming)
        assertNotNull(input.turnTiming)
        assertEquals(body, (input.getTools()[1].output.single() as UIMessagePart.Text).text)
        val cache = ApprovalContinuation<String>()
        cache.retain("task", listOf(prompt), listOf(prompt), "compiled")
        assertEquals(
            projected,
            cache.resume("task", listOf(prompt, input), input.id)?.first?.last(),
        )
    }
}
