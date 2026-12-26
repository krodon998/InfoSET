package me.rerere.ai.ui

private val itemStart = Regex("""^(?:[-+*]|\d{1,9}[.)])(?:[ \t]+|$)""")
private val unfinishedItem = Regex("""(?:\d{1,9}[.)]?|[-+*])""")
private val htmlBlock = Regex("""^<(pre|details|table|code|script|style|textarea)(?:\s|>|$)""", RegexOption.IGNORE_CASE)

/**
 * A boundary is the gap between two nonblank source lines. Keep the gap inside a
 * container, or while the first line after it could still continue that container.
 * Only the open tail can change as tokens arrive. No source text is normalized.
 */
internal fun parseNaturalParagraphs(raw: String, streaming: Boolean = false): MessageBreakParseResult {
    val ranges = ArrayList<IntRange>()
    var start = -1
    var end = 0
    var gap = false
    var inList = false
    var inQuote = false
    var inTable = false
    var indentedCode = false
    var fence: MessageBreakFence? = null
    var literalEnd: String? = null
    var standaloneFence = false

    fun finish() {
        if (start >= 0) ranges += start until end
        start = -1
        gap = false
        inList = false
        inQuote = false
        inTable = false
        indentedCode = false
    }

    var cursor = 0
    while (cursor < raw.length) {
        val lineStart = cursor
        while (cursor < raw.length && raw[cursor] != '\n' && raw[cursor] != '\r') cursor++
        val lineEnd = cursor
        if (raw.getOrNull(cursor) == '\r') cursor++
        if (raw.getOrNull(cursor) == '\n') cursor++
        val line = raw.substring(lineStart, lineEnd)
        val trimmed = line.trimStart()
        val quoted = trimmed.startsWith('>')
        val body = if (quoted) trimmed.trimStart('>', ' ', '\t') else trimmed
        val activeFence = fence
        val close = literalEnd
        if (activeFence != null || close != null) {
            end = lineEnd
            if (activeFence != null && activeFence.closes(if (inQuote) body else line)) {
                fence = null
                if (standaloneFence) finish()
                standaloneFence = false
            }
            if (close != null && body.contains(close, ignoreCase = true)) literalEnd = null
            continue
        }
        if (trimmed.isEmpty()) {
            gap = start >= 0
            continue
        }

        val item = itemStart.find(body)
        val indented = line.length > trimmed.length
        val code = line.startsWith("    ") || line.startsWith('\t')
        val pipe = '|' in body
        // A top-level fence can interrupt prose without an empty line on either side.
        // Keep quoted and indented list examples inside their Markdown container.
        val opening = if (!quoted && !code && !(inList && indented)) MessageBreakFence.opening(line) else null
        if (opening != null) {
            finish()
            start = lineStart
            end = lineEnd
            fence = opening
            standaloneFence = true
            continue
        }
        if (gap) {
            val continuation = (inList && (indented || item != null)) ||
                (inQuote && quoted) || (inTable && pipe) || (indentedCode && code)
            val pending = streaming && lineEnd == raw.length &&
                (inTable || unfinishedItem.matches(body) || body == "`" || body == "``" ||
                    body == "~" || body == "~~" || body == "|")
            // The authored-mode budget never applies to natural paragraphs.
            if (!continuation && !pending) finish()
        }
        gap = false
        if (start < 0) start = lineStart
        end = lineEnd
        inList = inList || item != null
        inQuote = inQuote || quoted
        indentedCode = indentedCode || code
        val content = if (item == null) body else body.substring(item.value.length).trimStart()
        fence = if (quoted || item != null || (inList && indented)) MessageBreakFence.opening(content) else null
        if (fence == null) {
            inTable = inTable || pipe
            literalEnd = when {
                content.trimEnd() == "$$" -> "$$"
                content.trimEnd() == "\\[" -> "\\]"
                content.startsWith("<!--") && "-->" !in content -> "-->"
                content.startsWith('<') -> htmlBlock.find(content)?.let {
                    val closing = "</${it.groupValues[1]}>"
                    closing.takeUnless { tag -> content.contains(tag, ignoreCase = true) }
                }
                else -> null
            }
        }
    }
    finish()
    return MessageBreakParseResult(segments = ranges.map { raw.substring(it) }, sourceRanges = ranges)
}

private val markdownTableRule = Regex("""^\s*\|?\s*:?-{3,}:?\s*(?:\|\s*:?-{3,}:?\s*)+\|?\s*$""")

/** Only a block with its own frame can replace the bubble. Prose around it still needs a background. */
fun hasFramedMarkdown(content: String): Boolean {
    if ('|' !in content && "```" !in content && "~~~" !in content) return false
    val lines = content.lineSequence().filterNot { it.isBlank() }.iterator()
    if (!lines.hasNext()) return false
    val first = lines.next()
    val fence = MessageBreakFence.opening(first)
    if (fence != null) {
        while (lines.hasNext()) {
            if (fence.closes(lines.next())) return !lines.hasNext()
        }
        return true // Still receiving the code block.
    }
    if ('|' !in first || !lines.hasNext() || !markdownTableRule.matches(lines.next())) return false
    while (lines.hasNext()) {
        if ('|' !in lines.next()) return false
    }
    return true
}
