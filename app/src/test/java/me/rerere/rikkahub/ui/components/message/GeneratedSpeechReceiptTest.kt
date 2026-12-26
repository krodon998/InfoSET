package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.files.pcmHeader
import me.rerere.rikkahub.data.files.validGeneratedSpeechId
import org.junit.Assert.*
import org.junit.Test

class GeneratedSpeechReceiptTest {
    private val id = "dc1e54c4-3333-4261-8863-94aea21b1111"
    private fun tool(name: String, input: String, receipt: String) =
        UIMessagePart.Tool("id", name, input, output = listOf(UIMessagePart.Text(receipt)))

    @Test fun onlyActualSpeechReceiptProvidesReplay() {
        val receipt = """{"success":true,"audio_id":"$id"}"""
        assertEquals(id, generatedSpeechId(tool("text_to_speech", """{"text":"hello"}""", receipt)))
        assertEquals(id, generatedSpeechId(tool(DIRECTORY, """{"action":"execute","tool_name":"text_to_speech","arguments":{"text":"hello"}}""", receipt)))
        assertNull(generatedSpeechId(tool("text_to_speech", "{}", """{"success":true}""")))
        assertNull(generatedSpeechId(tool("search_web", "{}", receipt)))
        assertNull(generatedSpeechId(tool("text_to_speech", "{}", """{"success":false,"audio_id":"$id"}""")))
        assertFalse(validGeneratedSpeechId("../private"))
        assertFalse(validGeneratedSpeechId("https://example.com/audio.mp3"))
    }

    @Test fun seekUsesActualDurationAndClampsDragRange() {
        assertEquals(2500L, generatedSpeechSeekPosition(.25f, 10000L))
        assertEquals(0L, generatedSpeechSeekPosition(-.2f, 10000L))
        assertEquals(10000L, generatedSpeechSeekPosition(1.4f, 10000L))
        assertEquals(0L, generatedSpeechSeekPosition(Float.NaN, 10000L))
        assertEquals(0L, generatedSpeechSeekPosition(.5f, 0L))
    }

    @Test fun pcmStoredWithRealWavHeader() {
        val header = pcmHeader(48000, 24000)
        assertEquals(44, header.size)
        assertEquals("RIFF", header.copyOfRange(0, 4).decodeToString())
        assertEquals("WAVE", header.copyOfRange(8, 12).decodeToString())
        val data = java.nio.ByteBuffer.wrap(header).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(24000, data.getInt(24))
        assertEquals(48000, data.getInt(40))
    }
}
