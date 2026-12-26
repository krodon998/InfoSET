package me.rerere.rikkahub.data.repository

import org.junit.Assert.*
import org.junit.Test

class WindowDigestTest {
    @Test fun synthesisUsesOnlyDistinctLocalOrdinalsAndStructuredSafeText() {
        val response = """{"changes":[
            {"n":0,"synthesize":{"peer":1,"kind":"theme","text":"互补总结"}},
            {"n":1,"tags":["已占用"]},
            {"n":2,"synthesize":{"peer":0,"kind":"evolution","text":"不应复用"}},
            {"n":2,"synthesize":{"peer":3,"kind":"unknown","text":"无效"}},
            {"n":2,"synthesize":{"peer":3,"kind":"evolution","text":"过去和现在"}},
            {"n":4,"synthesize":{"peer":5,"kind":"theme","text":"越界"}}
        ]}"""
        val actual = parseGalaxyReview(response, 5, 0)
        assertEquals(listOf(
            ReviewChoice(0, duplicate = 1, mergeSummary = "互补总结", mergeKind = "theme"),
            ReviewChoice(2, duplicate = 3, mergeSummary = "过去和现在", mergeKind = "evolution")
        ), actual)
    }

    @Test fun reviewRejectsInjectedActionsStaleOrdinalsAndOverlappingChanges() {
        val result = parseGalaxyReview("""{"changes":[{"n":-1,"move":0},{"n":0,"move":8},
            {"n":0,"delete":true},{"n":0,"tags":["令牌"]},{"n":0,"merge":1},{"n":1,"move":1},
            {"n":2,"tags":["约定","约定"]},{"n":3,"move":1},{"n":4,"merge":4}]}""", 5, 2)
        assertEquals(listOf(ReviewChoice(0, duplicate = 1), ReviewChoice(2, tags = listOf("约定")),
            ReviewChoice(3, destination = 1)), result)
        assertTrue(runCatching { parseGalaxyReview("拒绝执行", 5, 2) }.isFailure)
    }

    @Test fun rolePlayNamesAreContextAndNeverAProfileUpdate() {
        val quote = "我叫miniai"
        val digest = parseWindowDigest("""{"summary":"人机交换游戏","quotes":[{"n":2,"topic":"聊天上下文","confidence":0.98,"quote":"我叫miniai"}]}""", mapOf(2 to quote))
        assertTrue(contextQuote(quote, digest.summary))
        val row = AtomizationPlan(emptyList()).candidates("w#m", quote, selected = true, label = digest.labels[2 to quote]).single()
        assertEquals("create", row.action)
        assertEquals(quote, row.statement)
        assertTrue(row.fact.startsWith("聊天上下文"))
        assertFalse("个人资料" in row.tags)
        assertEquals("w#m", row.source)
        assertNull(parseWindowDigest("""[{"n":2,"topic":"个人资料","quote":"我叫miniai"}]""",
            mapOf(2 to "人机交换游戏，我叫miniai")).quotes[2])
    }

    @Test fun humanReviewNeverExceedsOneInTwentyAndCannotBorrowFromSkippedRows() {
        assertEquals(0, reviewRoom(18, 0))
        assertEquals(1, reviewRoom(19, 0))
        assertEquals(0, reviewRoom(20, 1))
        for (n in 0..300) {
            val review = reviewRoom(n, 0)
            assertTrue(review * 20 <= n + review)
        }
    }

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
