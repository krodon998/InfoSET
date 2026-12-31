package me.rerere.ai.ui

import me.rerere.ai.core.MessageRole
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class MessageBreakParserTest {
    private val tag = MessageBreakConfig.TAG

    @Test
    fun `editing the second identical bubble preserves surrounding raw text and CRLF`() {
        val raw = "$tag\r\n同文\r\n$tag\r\n同文\r\n$tag"
        val result = parseMessageBreaks(raw, includeSourceRanges = true)
        assertEquals(listOf("同文", "同文"), result.sourceRanges.map { raw.substring(it) })
        assertEquals("$tag\r\n同文\r\n$tag\r\n改后\r\n$tag", raw.replaceRange(result.sourceRanges[1], "改后"))
    }

    @Test
    fun `normal marker creates two bubbles and no marker creates one`() {
        assertEquals(listOf("第一段", "第二段"), parseMessageBreaks("第一段\n$tag\n第二段").segments)
        assertEquals(listOf("普通回复"), parseMessageBreaks("普通回复").segments)
    }

    @Test
    fun `consecutive and edge markers never create empty bubbles`() {
        val parsed = parseMessageBreaks("$tag\n第一段\n$tag\n$tag\n$tag\n第二段\n$tag")

        assertEquals(listOf("第一段", "第二段"), parsed.segments)
        assertTrue(parsed.segments.none(String::isBlank))
    }

    @Test
    fun `marker split across chunks is withheld then recognized`() {
        val first = "第一段\n<message_br"
        val second = "eak/>\n第二段"
        val tracker = MessageBreakChunkTracker()

        assertFalse(tracker.append(first))
        assertEquals(listOf("第一段"), parseMessageBreaks(first, streaming = true).segments)
        assertTrue(tracker.append(second))
        assertEquals(listOf("第一段", "第二段"), parseMessageBreaks(first + second, streaming = true).segments)
    }

    @Test
    fun `literal marker in fenced code remains visible`() {
        val raw = """
            ```xml
            $tag
            ```
            完成
        """.trimIndent()
        val parsed = parseMessageBreaks(raw)

        assertEquals(listOf(raw), parsed.segments)
        assertEquals(1, parsed.fenceLiteralCount)
    }

    @Test
    fun `escaped literal is unescaped without splitting`() {
        val parsed = parseMessageBreaks("字面量：\\$tag")

        assertEquals(listOf("字面量：$tag"), parsed.segments)
        assertFalse(parsed.fallback)
    }

    @Test
    fun `invalid inline marker falls back to one raw bubble`() {
        val raw = "前文 $tag 后文"
        val parsed = parseMessageBreaks(raw)

        assertTrue(parsed.fallback)
        assertEquals(listOf(raw), parsed.segments)
        assertEquals(MessageBreakWarningCode.INVALID_TAG, parsed.warnings.single().code)
    }

    @Test
    fun `marker interrupting a list is ignored with warning`() {
        val raw = "1. 第一项\n$tag\n2. 第二项"
        val parsed = parseMessageBreaks(raw)

        assertEquals(listOf("1. 第一项\n2. 第二项"), parsed.segments)
        assertEquals(MessageBreakWarningCode.STRUCTURE_INTERRUPTED, parsed.warnings.single().code)
    }

    @Test
    fun `user-authored marker never splits`() {
        val message = UIMessage.user("第一段\n$tag\n第二段")

        assertEquals(
            listOf("第一段\n$tag\n第二段"),
            message.derivedMessageSegments(enabled = true).map(DerivedMessageSegment::text),
        )
    }

    @Test
    fun `derived ids remain stable after recomputation`() {
        val message = UIMessage(
            id = Uuid.parse("00000000-0000-0000-0000-000000000123"),
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("一\n$tag\n二")),
        )

        val first = message.derivedMessageSegments(enabled = true)
        val refreshed = message.copy().derivedMessageSegments(enabled = true)

        assertEquals(listOf("${message.id}:0", "${message.id}:1"), first.map(DerivedMessageSegment::id))
        assertEquals(first, refreshed)
    }

    @Test
    fun `streaming preserves already committed bubble content`() {
        val states = listOf(
            "第一段\n<message_br",
            "第一段\n$tag\n第",
            "第一段\n$tag\n第二段",
        ).map { parseMessageBreaks(it, streaming = true).segments }

        assertEquals("第一段", states[0].first())
        assertEquals("第一段", states[1].first())
        assertEquals("第一段", states[2].first())
        assertEquals("第二段", states[2][1])
    }

    @Test
    fun `segment limit keeps remaining content in final bubble`() {
        val parsed = parseMessageBreaks("一\n$tag\n二\n$tag\n三\n$tag\n四", maxSegments = 3)

        assertEquals(listOf("一", "二", "三\n四"), parsed.segments)
        assertEquals(MessageBreakWarningCode.SEGMENT_LIMIT_EXCEEDED, parsed.warnings.single().code)
    }

    @Test
    fun `modes reproject one unchanged raw assistant message`() {
        val raw = "甲\n\n乙\n$tag\n丙"
        val message = UIMessage.assistant(raw)
        val id = message.id
        val parts = message.parts
        fun texts(mode: AssistantMessageBreakMode) = message.derivedMessageSegments(mode).map { it.text }
        assertEquals(listOf(raw), texts(AssistantMessageBreakMode.OFF))
        assertEquals(listOf("甲", "乙\n$tag\n丙"), texts(AssistantMessageBreakMode.FRONTEND_AUTO))
        assertEquals(listOf("甲\n\n乙", "丙"), texts(AssistantMessageBreakMode.MODEL_AUTHORED))
        assertEquals(listOf(raw), texts(AssistantMessageBreakMode.OFF))
        assertEquals(raw, message.toText())
        assertEquals(parts, message.parts)
        assertEquals(id, message.id)
        assertEquals(listOf(raw), UIMessage.user(raw).derivedMessageSegments(auto).map { it.text })
        assertEquals("<message_br", UIMessage.assistant("<message_br").derivedMessageSegments(
            AssistantMessageBreakMode.OFF,
            streaming = true,
        ).single().text)
    }

    @Test
    fun `auto keeps soft line breaks and skips whitespace only paragraphs`() {
        val raw = "\r\n第一行  \r\n第二行\r\n \t\r\n\r\n下一段\r\n"
        assertEquals(listOf("第一行  \r\n第二行", "下一段"), autoTexts(raw))
        assertEquals(listOf("甲", "乙"), autoTexts("甲\n\n乙"))
        assertEquals(listOf("甲", "乙"), autoTexts("甲\r\r乙"))
        assertTrue(autoTexts("\t\n\n \r\n").isEmpty())
        assertEquals(raw, UIMessage.assistant(raw).messageBreakDisplayText(auto))
    }

    @Test
    fun `auto keeps complete top level Markdown blocks and blank lines inside them`() {
        val blocks = listOf(
            "```kotlin\nval a = 1\n\nval b = 2\n```",
            "~~~~lang\nfoo\n\n~~~\n\nbar\n~~~~",
            "| A | B |\n| :--- | ---: |\n\n| 1 | 2 |\n\n| 3 | 4 |",
            "A | B\n--- | ---\nx | y\n\nz | w",
            "1. 一级\n\n   续行\n\n   - 嵌套\n\n     子项续行\n\n2. 第二项",
            "- 第一项\n第二行\n\n  - 子项\n\n  后续正文\n\n- 末项",
            "- 代码\n\n  ```txt\n  a\n\n  b\n  ```\n\n- 结束",
            "> 引用\n>\n> 第二段\n\n> 引用续篇\n> > 内层",
            "> ```txt\n> 一\n\n> 二\n> ```",
            "    one\n\n    two",
            "$$\na\n\nb\n$$",
            "<details>\n<summary>说明</summary>\n\n细节\n</details>",
        )
        blocks.forEach { block ->
            val raw = "开头\n\n$block\n\n结尾"
            assertEquals(block, listOf("开头", block, "结尾"), autoTexts(raw))
            assertEquals(raw, UIMessage.assistant(raw).toText())
        }
    }

    @Test
    fun `auto does not open a new bubble for unfinished syntax inside a structure`() {
        for (block in listOf(
            "```kotlin\n一\n\n二\n\n``",
            "~~~\n一\n\n二",
            "1. 第一项\n\n2",
            "- 一\n\n  续行\n\n  - 子项",
            "> 引用\n\n> 下一句",
            "A | B\n--- | ---\n\n未完行",
        )) {
            assertEquals(block, listOf(block), autoTexts(block, streaming = true))
        }
        assertEquals(listOf("前文\n\n``"), autoTexts("前文\n\n``", streaming = true))
        assertEquals(listOf("前文", "```\n正文\n\n未闭合"), autoTexts("前文\n\n```\n正文\n\n未闭合"))
        val table = "A | B\n--- | ---"
        assertEquals(listOf(table, "完"), autoTexts("$table\n\n完"))
    }

    @Test
    fun `auto completed prefixes never change across chunk or finish boundaries`() {
        val raw = "第一段\n\n第二段\n\n```js\nx\n\ny\n```\n\n1. 列表\n\n2. 后文\n\n尾声"
        val message = UIMessage.assistant(raw)
        var committed = emptyList<DerivedMessageSegment>()
        for (end in 1..raw.length) {
            val current = message.copy(parts = listOf(UIMessagePart.Text(raw.take(end))))
                .derivedMessageSegments(auto, streaming = true)
            assertEquals("prefix $end", committed, current.take(committed.size))
            committed = current.dropLast(1)
        }
        val final = message.derivedMessageSegments(auto)
        assertEquals(committed, final.take(committed.size))
        assertEquals(5, final.size)
        assertEquals(listOf("第一段", "第二"), autoTexts("第一段\n\n第二", streaming = true))
        assertEquals(listOf("第一段", "第二段"), autoTexts("第一段\n\n第二段", streaming = true))
        assertEquals(final, message.copy().derivedMessageSegments(auto))
    }

    @Test
    fun `auto uses raw offsets for repeated text and later source parts`() {
        val raw = "  同文\r\n \r\n  同文\r\n"
        val message = UIMessage(
            role = MessageRole.ASSISTANT,
            parts = listOf(UIMessagePart.Text("先说"), UIMessagePart.Text(raw)),
        )
        val segments = message.derivedMessageSegments(auto)
        assertEquals(listOf(0, 1, 1), segments.map { it.sourcePartIndex })
        assertEquals(listOf(0, 1, 2), segments.map { it.index })
        assertEquals("  同文\r\n \r\n改后\r\n", raw.replaceRange(segments[2].sourceRange, "改后"))
        assertEquals("同文", message.replyPreview(partIndex = 1, segmentIndex = 2, mode = auto))
        assertEquals(raw, (message.parts.last() as UIMessagePart.Text).text)
    }

    @Test
    fun `automatic paragraphs stay independent beyond the old packing and tail limits`() {
        val raw = (0 until 120).joinToString("\n\n") { "第${it}段" }
        val message = UIMessage.assistant(raw)
        val autoSegments = message.derivedMessageSegments(auto, maxSegments = 1)
        assertEquals(120, autoSegments.size)
        assertEquals(raw, autoSegments.joinToString("\n\n") { it.text })
        assertEquals(autoSegments, message.derivedMessageSegments(auto, maxSegments = 5))
        assertEquals(listOf(raw), message.derivedMessageSegments(AssistantMessageBreakMode.OFF).map { it.text })
    }

    @Test
    fun `long answers keep each paragraph and each framed block targetable through the last line`() {
        val lead = (1..15).map { "第 $it 段" }
        val code = "```text\r\nCore Identity\r\n\r\n当前消息\r\n```"
        val json = "~~~json\r\n{\r\n\r\n}\r\n~~~"
        val quote = "> 申请说明\r\n>\r\n> 1. 阅读申请\r\n> 2. 确认"
        val list = "- 点赞\r\n- 评论\r\n\r\n  续行"
        val blocks = lead + listOf("顺序可以是：", code, "下面继续", list, "至少要带：", json, quote, "相同", "相同")
        val raw = blocks.joinToString("\r\n\r\n")
        val message = UIMessage.assistant(raw)
        val segments = message.derivedMessageSegments(auto)
        assertEquals(blocks, segments.map { it.text })
        assertEquals(blocks, segments.map { raw.substring(it.sourceRange) })
        assertEquals(listOf(code, json), segments.filter { hasFramedMarkdown(it.text) }.map { it.text })
        assertEquals("相同", message.replyPreview(segmentIndex = segments.lastIndex, mode = auto))
        assertEquals(raw.dropLast(2) + "末段", raw.replaceRange(segments.last().sourceRange, "末段"))
        assertEquals(segments, message.copy().derivedMessageSegments(auto))
        assertEquals(raw, message.messageBreakDisplayText(auto))
    }

    @Test
    fun `top level fences interrupt prose even without empty lines and do not absorb following prose`() {
        val code = "````text\n```\n\n内容\n````"
        val raw = "引子\n$code\n结论"
        assertEquals(listOf("引子", code, "结论"), autoTexts(raw))
        assertEquals(listOf("引子", code, "结论"), autoTexts(raw, streaming = true))
        assertEquals(listOf(raw), UIMessage.assistant(raw).derivedMessageSegments(AssistantMessageBreakMode.OFF).map { it.text })
        assertEquals(listOf(raw), UIMessage.assistant(raw).derivedMessageSegments(AssistantMessageBreakMode.MODEL_AUTHORED).map { it.text })
        assertFalse(hasFramedMarkdown(raw))
        assertFalse(hasFramedMarkdown("$code\n结论"))
        assertFalse(hasFramedMarkdown("引子\n$code"))
        assertTrue(hasFramedMarkdown(code))
        assertTrue(hasFramedMarkdown("```json\n{"))
        assertFalse(hasFramedMarkdown("> ```json\n> {}\n> ```"))
        val table = "| 字段 | 含义 |\n| --- | --- |\n| key | 值 |"
        assertTrue(hasFramedMarkdown(table))
        assertFalse(hasFramedMarkdown("开头\n\n$table"))
        assertFalse(hasFramedMarkdown("$table\n\n结尾"))
        assertFalse(hasFramedMarkdown("普通 `代码` 与 a | b"))
    }

    @Test
    fun `streaming a late code example never changes finished segment ids or ranges`() {
        val lead = (1..18).joinToString("\n\n") { "短句 $it" }
        val raw = "$lead\n\n示例：\n```json\n{\n\n}\n```\n然后\n\n最后"
        val base = UIMessage.assistant(raw)
        var committed = emptyList<DerivedMessageSegment>()
        for (end in 1..raw.length) {
            val current = base.copy(parts = listOf(UIMessagePart.Text(raw.take(end))))
                .derivedMessageSegments(auto, streaming = true)
            assertEquals("prefix $end", committed, current.take(committed.size))
            committed = current.dropLast(1)
        }
        val final = base.derivedMessageSegments(auto)
        assertEquals(committed, final.dropLast(1))
        assertEquals(22, final.size)
        assertEquals("最后", final.last().text)
    }

    @Test
    fun `authored mode still protects tables quotes and lists and obeys its own limit`() {
        for (block in listOf("> 甲\n$tag\n> 乙", "| 左 | 右 |\n$tag\n| --- | --- |", "- a\n$tag\n- b")) {
            val result = parseMessageBreaks(block)
            assertEquals(1, result.segments.size)
            assertEquals(MessageBreakWarningCode.STRUCTURE_INTERRUPTED, result.warnings.single().code)
        }
        val mode = AssistantMessageBreakMode.MODEL_AUTHORED
        val message = UIMessage.assistant("一\n$tag\n二\n$tag\n三\n$tag\n四")
        assertEquals(2, message.derivedMessageSegments(mode, maxSegments = 2).size)
        assertEquals("四", message.replyPreview(segmentIndex = 3, mode = mode, maxSegments = 4))
    }

    private val auto = AssistantMessageBreakMode.FRONTEND_AUTO

    private fun autoTexts(raw: String, streaming: Boolean = false) =
        UIMessage.assistant(raw).derivedMessageSegments(auto, streaming = streaming).map { it.text }
}
