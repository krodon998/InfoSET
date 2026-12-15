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
            if (activeFence != null && activeFence.closes(if (inQuote) body else line)) fence = null
            if (close != null && body.contains(close, ignoreCase = true)) literalEnd = null
            end = lineEnd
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
        if (gap) {
            val continuation = (inList && (indented || item != null)) ||
                (inQuote && quoted) || (inTable && pipe) || (indentedCode && code)
            val pending = streaming && lineEnd == raw.length &&
                (inTable || unfinishedItem.matches(body) || body == "`" || body == "``" ||
                    body == "~" || body == "~~" || body == "|")
            if (!continuation && !pending) {
                // Keep early beats stable. Near the cap, pack short neighbouring paragraphs
                // into the open bubble before letting the last bubble absorb the remainder.
                val compact = ranges.size >= MessageBreakConfig.AUTO_MAX_SEGMENTS / 2 &&
                    end - start < 48 && !inList && !inQuote && !inTable && !indentedCode &&
                    item == null && !quoted && !pipe && !code
                if (!compact && ranges.size < MessageBreakConfig.AUTO_MAX_SEGMENTS - 1) {
                    ranges += start until end
                    start = lineStart
                }
                inList = false
                inQuote = false
                inTable = false
                indentedCode = false
            }
        }
        gap = false
        if (start < 0) start = lineStart
        end = lineEnd
        inList = inList || item != null
        inQuote = inQuote || quoted
        indentedCode = indentedCode || code
        val content = if (item == null) body else body.substring(item.value.length).trimStart()
        fence = MessageBreakFence.opening(content)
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
    if (start >= 0) ranges += start until end
    return MessageBreakParseResult(segments = ranges.map { raw.substring(it) }, sourceRanges = ranges)
}
