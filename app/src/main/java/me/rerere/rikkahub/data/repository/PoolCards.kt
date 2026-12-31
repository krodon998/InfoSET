package me.rerere.rikkahub.data.repository

/** Preserve the source snapshot. A pool selection addresses a card within that version. */
internal fun poolCards(raw: String): List<String> {
    val lines = raw.removePrefix("\uFEFF").lines()
    val start = if (lines.firstOrNull()?.trim() == "---") {
        val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
        if (end < 0) return listOf(raw)
        end + 2
    } else 0
    val content = lines.drop(start).dropWhile {
        it.isBlank() || it.trimStart().startsWith('#') || it.trimStart().startsWith('>')
    }
    val marker = Regex("""^\s*(?:\d+[.、)）]|[-*+•])\s*(\S.*)$""")
    val cards = mutableListOf<String>()
    val buffer = mutableListOf<String>()
    fun flush() {
        val body = buffer.joinToString("\n").trim()
        if (body.isNotEmpty()) cards.add(body)
        buffer.clear()
    }
    val list = content.count { marker.matches(it) } >= 2
    val dividers = content.any { it.trim() in setOf("---", "***", "___") }
    for (line in content) {
        val item = if (list) marker.matchEntire(line) else null
        when {
            line.trim() in setOf("---", "***", "___") || line.trimStart().startsWith("## ") -> flush()
            item != null -> { flush(); buffer.add(item.groupValues[1]) }
            list && buffer.isEmpty() -> Unit
            !list && !dividers && line.isBlank() -> flush()
            else -> buffer.add(line)
        }
    }
    flush()
    return cards.ifEmpty { listOf(raw) }
}
