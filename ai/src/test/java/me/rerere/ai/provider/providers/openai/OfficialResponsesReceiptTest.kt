package me.rerere.ai.provider.providers.openai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import me.rerere.ai.provider.stream.SseEvent
import me.rerere.ai.util.HttpException
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class OfficialResponsesReceiptTest {
    private val failure = """{"status":"failed","usage":null,"output":[],"error":{"code":"invalid_encrypted_content","param":"input[401].encrypted_content","message":"secret-fixture"}}"""

    @Test fun failedStreamRetainsOnlyProtocolFieldsAndNeverFinishes() {
        val decoder = ResponseApiStreamDecoder(directOfficial = true)
        val event = SseEvent(data = """{"type":"response.failed","response":$failure}""")
        val failed = assertThrows(OfficialResponsesFailure::class.java) { decoder.accept(event) }
        assertEquals("response.failed", failed.event)
        assertEquals("invalid_encrypted_content", failed.safeErrorCode)
        assertEquals("input[401].encrypted_content", failed.safeParam)
        assertFalse(failed.message!!.contains("secret-fixture"))
        assertFalse(failed.message!!.contains("HTTP"))
        assertTrue(decoder.onClosed().isEmpty())
        assertTrue(decoder.accept(SseEvent(data = "[DONE]")).chunks.isEmpty())
        val gateway = assertThrows(HttpException::class.java) { ResponseApiStreamDecoder().accept(event) }
        assertEquals("secret-fixture", gateway.message)
    }

    @Test fun flatAndNestedErrorAreSafeEvenWithoutRecognizedCode() {
        for (data in listOf(
            """{"type":"error","code":"unsupported_parameter","param":"top_p","message":"secret-fixture"}""",
            """{"type":"error","error":{"code":"unsupported_parameter","param":"top_p","message":"secret-fixture"}}""",
        )) {
            val e = assertThrows(OfficialResponsesFailure::class.java) {
                ResponseApiStreamDecoder(directOfficial = true).accept(SseEvent(data = data))
            }
            assertEquals("error", e.event)
            assertEquals("unsupported_parameter", e.safeErrorCode)
            assertEquals("top_p", e.safeParam)
            assertFalse(e.message!!.contains("secret-fixture"))
        }
        val bad = officialResponsesFailure(Json.parseToJsonElement(
            """{"code":"secret","param":"tools[1].parameters.properties.secret","message":"secret"}"""
        ).jsonObject)
        assertNull(bad.safeParam)
        assertNull(bad.safeErrorCode)
        assertFalse(bad.message!!.contains("secret"))
    }

    @Test fun nonStreamingFailedBodyDoesNotBecomeEmptySuccessOrUsageParseError() {
        val e = assertThrows(OfficialResponsesFailure::class.java) {
            Json.parseToJsonElement(failure).jsonObject.checkOfficialResponseStatus()
        }
        assertEquals("invalid_encrypted_content", e.safeErrorCode)
        for (status in listOf("completed", "incomplete"))
            Json.parseToJsonElement("""{"status":"$status","error":null}""").jsonObject.checkOfficialResponseStatus()
    }

    @Test fun httpRejectionKeepsParameterEvenWithNullCode() {
        val response = Response.Builder().request(Request.Builder().url("https://api.openai.com/v1/responses").build())
            .protocol(Protocol.HTTP_1_1).code(400).message("fixture")
            .body("""{"error":{"code":null,"param":"reasoning.effort","message":"secret-fixture"}}""".toResponseBody())
            .build()
        val failure = response.use { it.officialTextHttpFailure() }
        assertNull(failure.safeErrorCode)
        assertEquals("reasoning.effort", failure.safeParam)
        assertFalse(failure.message!!.contains("secret-fixture"))
    }
}
