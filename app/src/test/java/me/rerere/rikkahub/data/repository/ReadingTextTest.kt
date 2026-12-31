package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.ai.tools.chapterBody
import me.rerere.rikkahub.data.ai.tools.readingActions
import me.rerere.rikkahub.data.ai.tools.toReadingReceipt
import me.rerere.rikkahub.data.db.entity.ReadingAnnotationEntity
import org.junit.Assert.*
import org.junit.Test

class ReadingTextTest {
    @Test fun authoredSectionsReassembleWithoutDroppingFrontMatterLookalikesOrWhitespace() {
        val prefix = "\uFEFF---\r\nseries_id: 这行是正文\r\n---\r\n"
        val text = prefix + "\t  \r\n# 潮汐\r\n  **句子**  \r\n\r\n\r\n# 潮汐\n　中文，标点！\t\n\n"
        val sections = markdownSections(text, authored = true)
        assertEquals(text, sections.joinToString("") { it.text })
        assertEquals(listOf("md:literal-prefix", "md:潮汐:0", "md:潮汐:1"), sections.map { it.id })
        assertEquals(sections.indices.toList(), sections.map { it.index })
        val imported = markdownSections(text)
        assertEquals(sections.drop(1).map { it.id }, imported.map { it.id })
        assertEquals(listOf("# 潮汐\n  **句子**", "# 潮汐\n　中文，标点！"), imported.map { it.text })
    }

    @Test fun separatorsFollowedOnlyByBlankLinesKeepTheOldImportAnchor() {
        val raw = "---\r\n开头\r\n---\r \r\n\t  \r"
        val old = markdownSections(raw).single()
        val authored = markdownSections(raw, authored = true).single()
        assertEquals("md:section:0", old.id)
        assertEquals(" \n\t  \n", old.text)
        assertEquals(old.id, authored.id)
        assertEquals(raw, authored.text)
    }

    @Test fun markdownPreservesBoundaryCasesIncludingLoneCarriageReturns() {
        val cases = listOf(
            "  缩进  \n\t\n", "\uFEFF# 开始\r文字\r# 另一节\r", "🌙", "---\n原文\n---",
            "---\n未闭合\n# 正文\r\n", "\n\n# 标题\n\n# 标题\n\n", "  \r\n## 🔭\t\r\n",
            "# 题\n\n\n### 题\n  \t", "第一行\r\n第二行\n第三行\r", "\uFEFF---\n---\n\n",
            "普通小说，甲。", "明确成年的虚构小说，乙。", "   # 缩进保留\n\n\t末尾   ",
        )
        for (text in cases) {
            val sections = markdownSections(text, authored = true)
            assertEquals(text, sections.joinToString("") { it.text })
            assertEquals(sections.size, sections.map { it.id }.distinct().size)
        }
    }

    @Test fun fullSizeChapterSurvivesUtf8SectionAndPagedJsonRoundTrips() {
        assertTrue("read_original" in readingActions)
        val tail = "\r\n**末尾**　𠮷🌙\t  \r\n"
        val line = "  中文「原文」**标记**，e\u0301 👩‍💻\r\n"
        val body = line.repeat((MAX_CHAPTER_UNITS - tail.length) / line.length)
            .padEnd(MAX_CHAPTER_UNITS - tail.length, '文') + tail
        val bytes = readingTextBytes(body, chapterTool = true)
        assertEquals(200_000, body.length)
        assertEquals(body, decodeReadingText(bytes))
        assertEquals(body, markdownSections(body, authored = true).joinToString("") { it.text })
        val out = StringBuilder()
        var offset = 0
        do {
            val slice = body.readingSlice(offset, 4096)
            val page = ReadingOriginalPage("read:a", 2, offset, slice, body.length, bytes.size.toLong(), "fingerprint")
            val json = Json.parseToJsonElement(page.toReadingReceipt().toString()).jsonObject
            assertEquals(2, json.getValue("document_version").jsonPrimitive.int)
            assertEquals(body.length, json.getValue("total_utf16_length").jsonPrimitive.int)
            assertEquals(bytes.size, json.getValue("byte_count").jsonPrimitive.int)
            assertEquals(out.length, json.getValue("offset").jsonPrimitive.int)
            out.append(json.getValue("text").jsonPrimitive.content)
            if (!json.getValue("has_more").jsonPrimitive.boolean) {
                assertFalse("next_offset" in json)
                break
            }
            val next = json.getValue("next_offset").jsonPrimitive.int
            assertTrue(next > offset)
            offset = next
        } while (true)
        assertEquals(body, out.toString())
        assertArrayEquals(bytes, out.toString().toByteArray())
        assertTrue(runCatching { readingTextBytes(body + "超", chapterTool = true) }.isFailure)
        assertEquals(body + "超", decodeReadingText(readingTextBytes(body + "超", chapterTool = false)))
    }

    @Test fun pageCutsDoNotSplitCodePointsOrCrLf() {
        val body = "a🌙b\r\n𠮷\r\nc"
        for (size in 2..body.length) {
            val result = StringBuilder()
            while (result.length < body.length) {
                val slice = body.readingSlice(result.length, size)
                assertTrue(slice.isNotEmpty() && slice.length <= size)
                assertFalse(slice.first().isLowSurrogate() || slice.last().isHighSurrogate())
                assertFalse(slice.first() == '\n' || slice.last() == '\r')
                result.append(slice)
            }
            assertEquals(body, result.toString())
        }
        for (offset in listOf(-1, 2, 5, body.length + 1, Int.MAX_VALUE)) {
            assertTrue(runCatching { body.readingSlice(offset, 2) }.isFailure)
        }
        for (limit in listOf(-1, 0, 1, MAX_ORIGINAL_PAGE + 1)) {
            assertTrue(runCatching { body.readingSlice(0, limit) }.isFailure)
        }
    }

    @Test fun invalidInputNeverTurnsIntoReplacementCharactersOrLiteralNull() {
        for (body in listOf("", " \n　\t", "\uD83C", "文\uDC00字")) {
            assertTrue(runCatching { readingTextBytes(body, true) }.exceptionOrNull() is IllegalArgumentException)
        }
        assertTrue(runCatching { decodeReadingText(byteArrayOf(0xc0.toByte())) }.isFailure)
        assertNull(buildJsonObject { put("title", "只改题目") }.chapterBody())
        for (value in listOf("null", "42", "true", "{}", "[]")) {
            val args = Json.parseToJsonElement("""{"body":$value}""").jsonObject
            assertTrue(runCatching { args.chapterBody() }.isFailure)
        }
        assertEquals("null", buildJsonObject { put("body", "null") }.chapterBody())
    }

    @Test fun oldQuoteOffsetsMapOnlyWhenOriginalMatches() {
        val text = "  \r\n甲\r\n乙\r\n丙  \r\n"
        val note = ReadingAnnotationEntity("n", "reader", "book", 1, "md:旧:0", 2, 5, "乙\n丙",
            createdAt = 1, updatedAt = 1)
        val aligned = note.onOriginalText(text)
        assertEquals("乙\r\n丙", text.substring(aligned.startOffset, aligned.endOffset))
        assertEquals(note.annotationId, aligned.annotationId)
        assertEquals(note, note.onOriginalText("甲\n乙\n丙"))
        assertEquals(note, note.onOriginalText("  甲\r\n新\r\n版"))
    }
}
