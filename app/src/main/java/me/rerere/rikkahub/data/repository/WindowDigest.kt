package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*

internal val storyMaterial = Regex(
    """(?i)世界观|人设|角色卡|人机(?:互换|交换)|身份互换|交换身份|扮演游戏|小游戏|游戏里|游戏中|角色扮演|文游|虚构剧情|小说设定|剧本|同人|跑团|设定集|我的角色|(?<![a-z])oc(?![a-z])"""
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
internal data class EvidenceLabel(val topic: String, val confidence: Double)
internal class WindowDigest(
    val summary: String, val quotes: Map<Int, List<String>>,
    val labels: Map<Pair<Int, String>, EvidenceLabel> = emptyMap(),
    val localOnly: Boolean = false,
)
internal val evidenceTopics = setOf("偏好", "约定", "共同经历", "计划", "个人资料", "日常", "聊天上下文", "创作设定", "助手", "其他人事物")
internal fun contextQuote(text: String, previous: String): Boolean =
    storyMaterial.containsMatchIn(text) || (storyMaterial.containsMatchIn(previous) &&
        Regex("我叫|我是|你叫|扮演|角色|设定|我的名字|我的身份|我的职业|我的年龄").containsMatchIn(text))

// Only accepted, independent creations can increase the review budget.
internal fun reviewRoom(accepted: Int, offered: Int): Int = (accepted / 19 - offered).coerceAtLeast(0)

internal fun parseWindowDigest(answer: String, evidence: Map<Int, String>): WindowDigest {
    val parsed = Json.parseToJsonElement(answer.trim().removePrefix("```json").removeSuffix("```").trim())
    val summary = (parsed as? JsonObject)?.get("summary")?.jsonPrimitive?.contentOrNull.orEmpty().take(900)
    val rows = if (parsed is JsonArray) parsed else parsed.jsonObject.getValue("quotes").jsonArray
    val labels = mutableMapOf<Pair<Int, String>, EvidenceLabel>()
    val quotes = rows.mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val i = (row["n"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
        val text = evidence[i] ?: return@mapNotNull null
        val quote = (row["quote"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        if ((quote.length !in 4..240 && quote != "我爱你") || !text.contains(quote)) return@mapNotNull null
        val topic = (row["topic"] as? JsonPrimitive)?.contentOrNull?.takeIf { it in evidenceTopics }
        if (storyMaterial.containsMatchIn(text) && topic !in setOf("聊天上下文", "创作设定")) return@mapNotNull null
        val score = (row["confidence"] as? JsonPrimitive)?.doubleOrNull
            ?.takeIf { it in 0.0..1.0 } ?: .0
        if (topic != null) labels[i to quote] = EvidenceLabel(topic, score)
        i to quote
    }.distinct().take(40).groupBy({ it.first }, { it.second })
    return WindowDigest(summary, quotes, labels)
}

// Local ordinals are the only identifiers the reviewer receives. Each star can be changed once.
internal data class ReviewChoice(
    val index: Int,
    val destination: Int? = null,
    val tags: List<String>? = null,
    val duplicate: Int? = null,
    val rewrite: String? = null,
    val retireReason: String? = null,
)

internal fun parseGalaxyReview(reply: String, count: Int, destinations: Int): List<ReviewChoice> {
    val raw = Json.parseToJsonElement(reply.trim().removePrefix("```json").removeSuffix("```").trim()).jsonObject
    val used = mutableSetOf<Int>()
    return raw.getValue("changes").jsonArray.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val index = (obj["n"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
        if (index !in 0 until count || index in used || obj.size != 2) return@mapNotNull null
        fun safeText(key: String, limit: Int) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }
            ?.content?.trim()?.takeIf { it.length in 1..limit && extractableMemory(it) }
        val rewrite = safeText("rewrite", 800)
        val retire = safeText("retire_reason", 160)
        val dest = (obj["move"] as? JsonPrimitive)?.intOrNull
        val other = (obj["merge"] as? JsonPrimitive)?.intOrNull
        val tags = (obj["tags"] as? JsonArray)?.map {
            val text = (it as? JsonPrimitive)?.takeIf { part -> part.isString }?.content?.trim() ?: return@mapNotNull null
            if (text.length !in 1..32 || !extractableMemory(text) || '\n' in text) return@mapNotNull null
            text
        }?.distinct()
        val choice = when {
            rewrite != null -> ReviewChoice(index, rewrite = rewrite)
            retire != null -> ReviewChoice(index, retireReason = retire)
            dest != null && dest in 0 until destinations -> ReviewChoice(index, destination = dest)
            other != null && other in 0 until count && other != index && other !in used -> {
                used.add(other)
                ReviewChoice(index, duplicate = other)
            }
            tags != null && tags.size in 1..12 -> ReviewChoice(index, tags = tags)
            else -> return@mapNotNull null
        }
        used.add(index)
        choice
    }
}

/** Selection only. A generated summary or arbitrary object ID cannot become a ledger entry. */
internal fun reviewLedgerOrdinals(reply: String, count: Int): List<Int> {
    val raw = Json.parseToJsonElement(reply.trim().removePrefix("```json").removeSuffix("```").trim()).jsonObject
    return (raw["ledger"] as? JsonArray).orEmpty().mapNotNull { element ->
        (element as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in 0 until count }
    }.distinct().take(4)
}
