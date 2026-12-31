package me.rerere.ai.provider.stream

import me.rerere.ai.provider.providers.openai.ChatCompletionsStreamDecoder
import me.rerere.ai.ui.StreamChunk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolStreamCompletionTest {
    private fun openCall() = ChatCompletionsStreamDecoder().also { decoder ->
        val call = """{"id":"a","index":0,"function":{"name":"read","arguments":"{}"}}"""
        val event = SseEvent(data = """{"choices":[{"delta":{"tool_calls":[$call]}}]}""")
        assertTrue(decoder.accept(event).chunks.any { it is StreamChunk.ToolCallStart })
    }

    @Test fun socketClosureDoesNotInventAToolEnd() {
        val final = openCall().onClosed()
        assertTrue(final.none { it is StreamChunk.ToolCallEnd })
        assertTrue(final.last() is StreamChunk.Finish)
    }

    @Test fun doneAndExplicitFinishReasonsStillCloseCallsExactlyOnce() {
        for (event in listOf("[DONE]", """{"choices":[{"delta":{},"finish_reason":"tool_calls"}]}""")) {
            val decoder = openCall()
            val chunks = decoder.accept(SseEvent(data = event)).chunks + decoder.onClosed()
            assertEquals(listOf(StreamChunk.ToolCallEnd("a")), chunks.filterIsInstance<StreamChunk.ToolCallEnd>())
            assertEquals(1, chunks.count { it is StreamChunk.Finish })
        }
    }
}
