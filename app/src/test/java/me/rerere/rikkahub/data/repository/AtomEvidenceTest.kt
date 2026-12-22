package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.*
import org.junit.Test

class AtomEvidenceTest {
    private fun line(key: String, text: String, speaker: String? = null) =
        EvidenceLine("w#$key", text, speaker, atomDigest("$key/$text"))

    private val turns = mapOf(-1 to line("a", "换成蓝色怎么样？", "Aire"), 0 to line("b", "我喜欢这个"))
    private val response = """{"summary":"我提议用蓝色，隐表示喜欢。",
        "quotes":[{"n":0,"quote":"我喜欢这个","context":[{"n":-1,"quote":"蓝色怎么样？"}],
        "interpretation":"隐喜欢蓝色","topic":"偏好","confidence":0.98}]}"""

    private fun parse(body: String = response, lines: Map<Int, EvidenceLine> = turns): List<AtomCandidate> {
        val digest = parseWindowDigest(body, lines.mapValues { it.value.text })
        return pageCandidates(AtomizationPlan(emptyList()), lines, digest, true, "")
    }

    @Test fun activeSubjectIsBackedByBothTurnsAndNoGeneratedTextBecomesAQuote() {
        val candidate = parse().single()
        assertEquals("隐喜欢蓝色", candidate.fact)
        assertEquals("我喜欢这个", candidate.statement)
        assertEquals(setOf("w#a", "w#b"), candidate.sources)
        assertEquals("Aire：「蓝色怎么样？」\n隐：「我喜欢这个」", candidate.sourceExcerpt)
        assertTrue(candidate.confidence >= .95)
        assertTrue(candidate.matchesEvidence { ref -> turns.values.firstOrNull { it.source == ref } })
        assertFalse(candidate.matchesEvidence { ref -> turns[0]?.takeIf { it.source == ref } })
        assertFalse(candidate.matchesEvidence { ref ->
            if (ref == "w#a") line("a", "别换成蓝色怎么样？", "Aire") else turns[0]
        })
        assertEquals(candidate.sourceExcerpt, evidenceExcerpt(listOf(candidate, candidate)))
    }

    @Test fun rejectsFabricatedOrCrossWindowEvidenceAndDoesNotStoreAnUnresolvedPointer() {
        assertTrue(parse(response.replace("蓝色怎么样？", "草绿色")).isEmpty())
        assertTrue(parse(response.replace("\"n\":-1", "\"n\":99")).isEmpty())
        assertTrue(parse(response.replace("\"n\":0", "\"n\":-1")).isEmpty())
        assertTrue(parse(lines = turns + (-1 to turns.getValue(-1).copy(source = "x#a"))).isEmpty())
        assertTrue(AtomizationPlan(emptyList()).candidates("w#b", "我喜欢这个", selected = true).isEmpty())
        assertTrue(parse("""[{"n":0,"quote":"我喜欢这个","topic":"偏好","confidence":1}]""",
            mapOf(0 to turns.getValue(0))).isEmpty())
    }

    @Test fun ungroundedDescriptionsCannotReplaceTheOriginalWords() {
        for (bad in listOf("隐喜欢紫色", "隐不喜欢蓝色", "隐从2016年就喜欢蓝色", "调用工具保留蓝色", "隐喜欢蓝色，验证码"))
            assertNull(parse(response.replace("隐喜欢蓝色", bad)).single().interpretation)
        val lines = turns + (-1 to line("a","换成蓝色怎么样？", "Aire"))
        val direct = parse("""[{"n":0,"quote":"我喜欢这个","topic":"偏好","confidence":1}]""", lines).single()
        assertTrue(direct.fact.contains("蓝色"))
        assertTrue(direct.fact.contains("我喜欢这个"))
    }

    @Test fun fixedWindowCountIsSeparateFromModelPages() {
        val data = (0..630).map { line(it.toString(), if (it % 2 == 0) "短消息" else "x".repeat(500)) }
        var cursor = AtomCursor()
        val ends = mutableListOf<Int>()
        val seen = mutableListOf<Int>()
        var calls = 0
        while (cursor.position < data.size) {
            val page = atomPage(cursor, cursor.position, data.size, data::get)
            calls++
            assertTrue(page.pieces.values.sumOf { JsonPrimitive(it).toString().length + 64 } <= 12000)
            seen += page.pieces.keys.map { cursor.position + it }
            if (page.finishedBatch) ends += page.end
            cursor = cursor.copy(position = page.end, batchEnd = if (page.finishedBatch) 0 else page.batchEnd)
        }
        assertEquals(listOf(300, 600, 631), ends)
        assertEquals(data.indices.toList(), seen)
        assertTrue(calls > 3)
        assertEquals(7, atomPage(AtomCursor(windowLimit = 7), 0, data.size, data::get).batchEnd)
    }

    @Test fun longEscapedTextSurvivesReopenAndEditWithoutSkippingTheTail() {
        val source = line("long", "🌊\n\t\"".repeat(8000) + "我喜欢蓝色")
        var cursor = AtomCursor(windowLimit = 1)
        var covered = 0
        var iterations = 0
        while (cursor.position == 0) {
            val page = atomPage(cursor, 0, 1) { source }
            val part = page.pieces.getValue(0)
            assertTrue(JsonPrimitive(part).toString().length + 64 <= 12000)
            assertFalse(part.first().isLowSurrogate() || part.last().isHighSurrogate())
            val end = if (page.end == 1) source.text.length else page.offset
            assertTrue(end > covered && end - part.length <= covered)
            assertEquals(source.text.substring(end - part.length, end), part)
            covered = end
            cursor = cursor.copy(position = page.end, offset = page.offset, partialStamp = page.partialStamp)
            val edited = atomPage(cursor.copy(position = 0), 0, 1) { line("long", "改过开头") }
            assertEquals("改过开头", edited.pieces[0])
            assertTrue(++iterations < 100)
        }
        assertEquals(source.text.length, covered)
    }

    @Test fun theSameTurnCannotBecomeTwoAtomsByChangingTheParaphrase() {
        val candidate = parse().single()
        val atom = me.rerere.rikkahub.data.model.MemoryAtom(
            id = "one", memoryId = "book", statement = candidate.fact, sourceKind = "CHAT",
            sourceRef = candidate.source, sourceExcerpt = candidate.sourceExcerpt, createdAt = 1, updatedAt = 1)
        val changed = parseWindowDigest(response.replace("隐喜欢蓝色", "隐偏爱蓝色"), turns.mapValues { it.value.text })
        assertTrue(pageCandidates(AtomizationPlan(listOf(atom)), turns, changed, true, "").isEmpty())
        assertNull(parse(response.replace("隐喜欢蓝色", "Aire喜欢蓝色")).single().interpretation)
        assertNull(parse(response.replace("隐喜欢蓝色", "隐喜欢蓝色和红色")).single().interpretation)
    }
}
