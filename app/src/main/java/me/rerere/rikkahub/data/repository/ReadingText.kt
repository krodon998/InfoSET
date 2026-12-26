package me.rerere.rikkahub.data.repository

import java.nio.charset.CharacterCodingException
import me.rerere.rikkahub.data.db.entity.ReadingAnnotationEntity

internal const val MAX_CHAPTER_UNITS = 200_000
internal const val DEFAULT_ORIGINAL_PAGE = 4096
internal const val MAX_ORIGINAL_PAGE = 16_384

/** Only authoring tools have a per-call size limit. Editing a local import keeps its old scope. */
internal fun readingTextBytes(text: String, chapterTool: Boolean): ByteArray {
    require(text.isNotBlank()) { "正文不能为空" }
    require(!chapterTool || text.length <= MAX_CHAPTER_UNITS) {
        "正文共 " + text.length + " 个 UTF-16 代码单元，超过单次写入上限 " + MAX_CHAPTER_UNITS + "，本次未写入"
    }
    return try {
        text.encodeToByteArray(throwOnInvalidSequence = true)
    } catch (e: CharacterCodingException) {
        throw IllegalArgumentException("正文含不完整的 Unicode 字符，本次未写入", e)
    }
}

internal fun decodeReadingText(bytes: ByteArray): String = try {
    bytes.decodeToString(throwOnInvalidSequence = true)
} catch (e: CharacterCodingException) {
    throw IllegalArgumentException("原文含无效的 UTF-8 字节，请核对来源和版本", e)
}

internal data class ReadingOriginalPage(
    val itemId: String,
    val version: Int,
    val offset: Int,
    val text: String,
    val totalLength: Int,
    val byteCount: Long,
    val contentSha256: String,
) {
    val nextOffset: Int? get() = (offset + text.length).takeIf { it < totalLength }
}

private fun String.insidePair(at: Int): Boolean = at in 1 until length &&
    ((this[at].isLowSurrogate() && this[at - 1].isHighSurrogate()) ||
        (this[at] == '\n' && this[at - 1] == '\r'))

/** Use the same UTF-16 offsets as quotes and progress. Never split a code point or CRLF. */
internal fun String.readingSlice(offset: Int, maxChars: Int): String {
    require(maxChars in 2..MAX_ORIGINAL_PAGE) { "max_chars 应在 2 到 " + MAX_ORIGINAL_PAGE + " 之间" }
    require(offset in 0..length && !insidePair(offset)) { "原文偏移无效，请沿用上页 next_offset" }
    val end = offset + minOf(maxChars, length - offset)
    return substring(offset, if (insidePair(end)) end - 1 else end)
}

private val heading = Regex("^#{1,6}\\s+.+")
private val nonWord = Regex("[^\\p{L}\\p{N}]+")

/** End of the metadata range hidden by the old importer. Retain its exact bytes for authored work. */
private fun headerEnd(text: String): Int {
    val start = if (text.startsWith('\uFEFF')) 1 else 0
    if (!text.startsWith("---", start)) return 0
    var pos = start
    for (line in text.substring(start).lineSequence()) {
        val closing = pos != start && line.trim() == "---"
        pos = text.afterLine(pos + line.length)
        if (closing) return pos
    }
    return 0
}

private fun String.afterLine(at: Int): Int = when {
    at == length -> at
    this[at] == '\r' && getOrNull(at + 1) == '\n' -> at + 2
    else -> at + 1
}

internal fun readingMarkdownBody(text: String): String {
    val end = headerEnd(text)
    return if (end == 0) text.removePrefix("\uFEFF") else text.substring(end).legacyLines()
}

private fun String.legacyLines() = replace("\r\n", "\n").replace('\r', '\n')

/** Slice authored sections from the source. Only the ID uses the historical normalized spelling. */
internal fun markdownSections(text: String, authored: Boolean = false): List<ReadingSection> {
    val out = mutableListOf<ReadingSection>()
    val counts = mutableMapOf<String, Int>()
    val prefix = if (authored) headerEnd(text) else 0
    val body = if (authored) text.substring(prefix) else readingMarkdownBody(text)
    if (prefix > 0) {
        if (body.isBlank()) return listOf(ReadingSection("md:section:0", null, text, 0))
        // Old readers hid these lines. A separate ID keeps following IDs and offsets stable.
        out += ReadingSection("md:literal-prefix", null, text.substring(0, prefix), 0)
    }
    var start = 0
    var title: String? = null
    fun flush(end: Int) {
        if (start == end) return
        val raw = body.substring(start, end)
        val legacy = raw.removePrefix("\uFEFF").legacyLines().trim()
        if (legacy.isBlank()) return
        val slug = (title ?: legacy.take(64)).lowercase().replace(nonWord, "-").trim('-')
            .take(48).dropLastWhile { it.isHighSurrogate() }.ifBlank { "section" }
        val number = counts.getOrDefault(slug, 0)
        counts[slug] = number + 1
        out += ReadingSection("md:$slug:$number", title, if (authored) raw else legacy, out.size)
        start = end
    }
    var cursor = 0
    for (line in body.lineSequence()) {
        val label = if (cursor == 0) line.removePrefix("\uFEFF") else line
        if (heading.matches(label)) {
            flush(cursor)
            title = label.substringAfter(' ').trim()
        }
        cursor = body.afterLine(cursor + line.length)
    }
    flush(body.length)
    if (start < body.length && authored) {
        out += ReadingSection("md:section:0", null, body.substring(start), out.size)
    }
    return out.ifEmpty { listOf(ReadingSection("md:section:0", null, body, 0)) }
}

/** Reconcile a stored quote only if its exact old normalized range can be reproduced. */
internal fun ReadingAnnotationEntity.onOriginalText(text: String): ReadingAnnotationEntity {
    if (startOffset < 0 || endOffset <= startOffset || endOffset > text.length ||
        endOffset - startOffset != quote.length || text.startsWith(quote, startOffset)
    ) return this
    var cursor = if (text.startsWith('\uFEFF')) 1 else 0
    while (cursor < text.length && text[cursor].isWhitespace()) cursor++
    fun advance(length: Int) {
        repeat(length) {
            if (cursor >= text.length) return
            if (text[cursor++] == '\r' && text.getOrNull(cursor) == '\n') cursor++
        }
    }
    advance(startOffset)
    val start = cursor
    advance(quote.length)
    return if (text.substring(start, cursor).legacyLines() == quote) {
        copy(startOffset = start, endOffset = cursor)
    } else this
}
