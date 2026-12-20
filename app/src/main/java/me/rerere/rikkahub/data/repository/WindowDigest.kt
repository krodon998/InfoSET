package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*

internal val storyMaterial = Regex(
    """(?i)世界观|人设|角色卡|角色扮演|文游|虚构剧情|小说设定|剧本|同人|跑团|设定集|我的角色|(?<![a-z])oc(?![a-z])"""
)

internal fun windowSize(lengths: Sequence<Int>, maxRows: Int): Int {
    var used = 0
    var count = 0
    for (length in lengths.take(maxRows.coerceIn(1, 300))) {
        val cost = length.coerceIn(0, 23952) + 48
        if (used + cost > 24000) break
        used += cost
        count++
    }
    return count
}

// A single oversized message occupies its own batch. Preserve its original
// index in each piece, including the tail, without cutting a surrogate pair.
internal fun evidencePieces(text: String): Sequence<String> = sequence {
    var start = 0
    while (start < text.length) {
        var end = start + minOf(23952, text.length - start)
        if (end < text.length && text[end - 1].isHighSurrogate()) end--
        yield(text.substring(start, end))
        start = end
    }
}

// A digest guides interpretation only. Every candidate still needs a verbatim
// occurrence in the current slice. Older array-only responses remain usable.
internal class WindowDigest(val summary: String, val quotes: Map<Int, List<String>>)

internal fun parseWindowDigest(answer: String, evidence: Map<Int, String>): WindowDigest {
    val parsed = Json.parseToJsonElement(answer.trim().removePrefix("```json").removeSuffix("```").trim())
    val summary = (parsed as? JsonObject)?.get("summary")?.jsonPrimitive?.contentOrNull.orEmpty().take(900)
    val rows = if (parsed is JsonArray) parsed else parsed.jsonObject.getValue("quotes").jsonArray
    val quotes = rows.mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val i = (row["n"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
        val text = evidence[i] ?: return@mapNotNull null
        val quote = (row["quote"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        if ((quote.length !in 4..240 && quote != "我爱你") || !text.contains(quote) ||
            storyMaterial.containsMatchIn(text)) null else i to quote
    }.distinct().take(40).groupBy({ it.first }, { it.second })
    return WindowDigest(summary, quotes)
}
