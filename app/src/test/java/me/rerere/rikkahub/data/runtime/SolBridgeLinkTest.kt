package me.rerere.rikkahub.data.runtime

import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class SolBridgeLinkTest {
    @Test fun rejectsBrokenFramesWithoutEchoingInputs() {
        for (input in listOf(
            "private text\n".toByteArray(), "{}".toByteArray(), "[]\n".toByteArray(),
            byteArrayOf(0xc0.toByte(), 10), ByteArray(524288) { 32 } + byteArrayOf(10),
        )) {
            var closed = 0
            val link = SolBridgeLink(input.inputStream(), ByteArrayOutputStream()) { closed++ }
            val error = assertThrows(IOException::class.java) { link.read() }
            assertFalse(error.message.orEmpty().contains("private"))
            link.close()
            assertEquals(1, closed)
        }
    }

    @Test fun refusesOversizeWritesBeforeAnyBytesLeave() {
        val sink = ByteArrayOutputStream()
        val link = SolBridgeLink(byteArrayOf().inputStream(), sink) {}
        val request = buildJsonObject { put("text", "文".repeat(180000)) }
        assertThrows(IllegalArgumentException::class.java) { link.write(request) }
        assertEquals(0, sink.size())
    }
}
