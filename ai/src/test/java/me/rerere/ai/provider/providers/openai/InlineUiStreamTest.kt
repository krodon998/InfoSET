package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.*
import me.rerere.ai.provider.providers.claude.ClaudeStreamDecoder
import me.rerere.ai.provider.providers.google.GoogleStreamDecoder
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.provider.stream.StreamChunkDecoder
import me.rerere.ai.ui.StreamChunk
import org.junit.Assert.assertEquals
import org.junit.Test

class InlineUiStreamTest {
    private val answer = "开始\n```infoset-ui\n" +
        """{"id":"lab","state":{"a":1}}""" + "\n" +
        """{"type":"slider","bind":"a"}""" + "\n```\n结束"

    @Test fun responsesAndCodexPreserveFencesAcrossDeltas() {
        for (model in listOf("codex", "openai-responses")) {
            val decoder = ResponseApiStreamDecoder()
            val replay = replay(decoder, if (model == "codex") 3 else 11) { delta ->
                buildJsonObject {
                    put("type", "response.output_text.delta")
                    put("item_id", "assistant-$model")
                    put("output_index", 0)
                    put("content_index", 0)
                    put("delta", delta)
                }
            }
            assertEquals(answer, replay)
        }
    }

    @Test fun completionTextAndTypedContentDoNotMixInReasoning() {
        for (typed in listOf(false, true)) {
            val replay = replay(ChatCompletionsStreamDecoder(), 7) { delta ->
                val payload = buildJsonObject {
                    put("role", "assistant")
                    put("reasoning_content", "private")
                    if (!typed) put("content", delta)
                    else put("content", buildJsonArray { add(buildJsonObject { put("type", "text"); put("text", delta) }) })
                }
                buildJsonObject {
                    put("id", "fixture")
                    put("choices", buildJsonArray { add(buildJsonObject { put("index", 0); put("delta", payload) }) })
                }
            }
            assertEquals(answer, replay)
        }
    }

    @Test fun geminiKeepsControlsOutOfThoughtPartsAndPreservesInlineOrder() {
        replay(GoogleStreamDecoder("ui", "gemini"), 5) { delta ->
            buildJsonObject {
                putJsonArray("candidates") {
                    addJsonObject {
                        putJsonObject("content") {
                            putJsonArray("parts") {
                                addJsonObject { put("thought", true); put("text", "internal") }
                                addJsonObject { put("text", delta) }
                            }
                        }
                    }
                }
            }
        }
    }

    @Test fun anthropicPreservesTextOnBlockStartAndFollowingDeltas() {
        val decoder = ClaudeStreamDecoder()
        fun packet(name: String, part: JsonObject) = decoder.accept(SseEvent(event = name, data = part.toString()))
            .chunks.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text }
        val output = buildString {
            append(packet("content_block_start", buildJsonObject {
                put("index", 0)
                putJsonObject("content_block") { put("type", "text"); put("text", answer.take(10)) }
            }))
            for (part in answer.drop(10).chunked(3)) {
                append(packet("content_block_delta", buildJsonObject {
                    put("index", 0)
                    putJsonObject("delta") { put("type", "text_delta"); put("text", part) }
                }))
            }
            append(packet("content_block_stop", buildJsonObject { put("index", 0) }))
        }
        assertEquals(answer, output)
    }

    private fun replay(decoder: StreamChunkDecoder, size: Int, packet: (String) -> JsonObject): String {
        val text = answer.chunked(size).flatMap { delta ->
            decoder.accept(SseEvent(data = packet(delta).toString())).chunks
        }.filterIsInstance<StreamChunk.TextDelta>().joinToString("") { it.text }
        assertEquals(answer, text)
        return text
    }
}
