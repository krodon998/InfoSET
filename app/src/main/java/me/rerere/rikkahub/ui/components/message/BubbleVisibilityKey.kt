package me.rerere.rikkahub.ui.components.message

import me.rerere.ai.ui.DerivedMessageSegment
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.partIdAt

/** Use the same identity before and after save. Old clients used the index until the
 * repository persisted a part id. Keep those markers addressable for in-place restore. */
internal fun DerivedMessageSegment.visibilityKey(message: UIMessage): String {
    val suffix = "/${sourceRange.first}/${sourceRange.last}/${text.hashCode()}"
    val stable = "${message.id}/${message.partIdAt(sourcePartIndex)}$suffix"
    if (message.hiddenSegments.isEmpty() || stable in message.hiddenSegments) return stable
    val legacy = "${message.id}/$sourcePartIndex$suffix"
    return if (legacy in message.hiddenSegments) legacy else stable
}

/**
 * Old auto bubbles could contain several paragraphs or the entire tail. A hidden parent still
 * covers its children after a re-split. Match the original part, both endpoints and the source
 * fingerprint before reusing its restore key. Never match a repeated sentence by text alone.
 */
internal fun UIMessage.hiddenBubbleKeys(segments: List<DerivedMessageSegment>): Map<Int, String> {
    if (hiddenSegments.isEmpty() || segments.isEmpty()) return emptyMap()
    val matches = mutableMapOf<Int, String>()
    for (segment in segments) {
        val key = segment.visibilityKey(this)
        if (key in hiddenSegments) matches[segment.index] = key
    }
    if (matches.size == hiddenSegments.size) return matches

    val byPart = segments.groupBy { it.sourcePartIndex }
    for (key in hiddenSegments - matches.values.toSet()) {
        val fields = key.split('/', limit = 5)
        if (fields.size != 5 || fields[0] != id.toString()) continue
        val partIndex = fields[1].toIntOrNull()
            ?: byPart.keys.firstOrNull { partIdAt(it).toString() == fields[1] } ?: continue
        val candidates = byPart[partIndex] ?: continue
        val raw = (parts.getOrNull(partIndex) as? UIMessagePart.Text)?.text ?: continue
        val start = fields[2].toIntOrNull() ?: continue
        val end = fields[3].toIntOrNull() ?: continue
        val first = candidates.indexOfFirst { it.sourceRange.first == start }
        val last = candidates.indexOfLast { it.sourceRange.last == end }
        if (first < 0 || last <= first || end !in raw.indices || start !in 0..end) continue
        if (raw.substring(start, end + 1).hashCode() != fields[4].toIntOrNull()) continue
        for (i in first..last) matches.putIfAbsent(candidates[i].index, key)
    }
    return matches
}
