package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class WindowDigestTest {
    @Test fun windowIsBoundedByCountAndPayload() {
        assertEquals(300, windowSize(generateSequence { 12 }, 300))
        assertEquals(50, windowSize(generateSequence { 12 }, 50))
        assertEquals(13, windowSize(generateSequence { 1700 }, 300))
        assertEquals(1, windowSize(sequenceOf(60000, 4), 300))
        assertEquals(0, windowSize(emptySequence(), 300))
    }

    @Test fun keepsLongMessageTailAndUnicode() {
        val text = "开".repeat(23951) + "🦭" + "a".repeat(30000) + "我喜欢冰茶"
        val pieces = evidencePieces(text).toList()
        assertEquals(3, pieces.size)
        assertEquals(text, pieces.joinToString(""))
        assertTrue(pieces.none { it.last().isHighSurrogate() || it.length > 23952 })
        val tail = parseWindowDigest("""[{"n":0,"quote":"我喜欢冰茶"}]""", mapOf(0 to pieces.last()))
        assertEquals(listOf("我喜欢冰茶"), tail.quotes[0])
    }

    @Test fun onlyCitedRealFactsSurvive() {
        val result = parseWindowDigest("""{"summary":"只供下一批理解","quotes":[
            {"n":0,"quote":"我喜欢月亮"},{"n":1,"quote":"我喜欢红茶"},
            {"n":1,"quote":"我喜欢红茶"},{"n":1,"quote":"我喜欢咖啡"},
            {"n":9,"quote":"只供下一批理解"}]}""",
            mapOf(0 to "OC 人设，我喜欢月亮", 1 to "我喜欢红茶"))
        assertEquals(mapOf(1 to listOf("我喜欢红茶")), result.quotes)
        assertEquals("只供下一批理解", result.summary)
        assertTrue(parseWindowDigest("[]", emptyMap()).quotes.isEmpty())
        assertTrue(runCatching { parseWindowDigest("拒绝处理", emptyMap()) }.isFailure)
    }
}
