package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class WindowDigestTest {
    @Test fun windowIsBoundedByCountAndPayload() {
        assertEquals(300, windowSize(generateSequence { 12 }, 300))
        assertEquals(50, windowSize(generateSequence { 12 }, 50))
        assertEquals(14, windowSize(generateSequence { 1700 }, 300))
        assertEquals(0, windowSize(emptySequence(), 300))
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
