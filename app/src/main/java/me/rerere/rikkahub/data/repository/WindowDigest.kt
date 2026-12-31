package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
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
@Serializable
internal data class EvidenceLabel(val topic: String, val confidence: Double)
internal class WindowDigest(
    val summary: String, val quotes: Map<Int, List<String>>,
    val labels: Map<Pair<Int, String>, EvidenceLabel> = emptyMap(),
    val localOnly: Boolean = false,
    val bundles: Map<Pair<Int, String>, EvidenceBundle> = emptyMap(),
    val entries: List<WindowEvidenceEntry> = emptyList(),
    val verifiedSemanticKeys: Set<String> = emptySet(),
) {
    fun evidenceEntries(n: Int): List<WindowEvidenceEntry> = if (entries.isNotEmpty()) entries.filter { it.n == n }
        else quotes[n].orEmpty().map { WindowEvidenceEntry(n, it, labels[n to it], bundles[n to it]) }
}
internal val evidenceTopics = setOf("偏好", "约定", "共同经历", "计划", "个人资料", "日常", "聊天上下文", "创作设定", "助手", "其他人事物")
internal fun contextQuote(text: String, previous: String): Boolean =
    storyMaterial.containsMatchIn(text) || (storyMaterial.containsMatchIn(previous) &&
        Regex("我叫|我是|你叫|扮演|角色|设定|我的名字|我的身份|我的职业|我的年龄").containsMatchIn(text))

internal enum class AtomStoryScope { REAL, FICTION, UNCERTAIN }
private val fictionFrame = Regex("(?i)(?:剧本|跑团|游戏|小说|故事|设定|虚构世界)(?:里|中|内)|(?:我的|你的|扮演的)角色|角色(?:说|叫|是)|(?:人设|角色卡|虚构剧情|小说设定|跑团|剧本|OC)\\s*[:：]|人机(?:互换|交换)|身份互换|交换身份|角色扮演")
private val realityFrame = Regex("现实(?:中|里|生活|安排)|回到现实|说回(?:现实|正事)|(?:跑团|游戏|角色扮演)结束|剧本之外|退出角色")

/** Scope the selected complete sentence, not a keyword anywhere in the turn.
 * Unknown continuation of an explicit fiction frame is reviewable, never a
 * real automatic fact. Generated digest text does not establish a frame. */
internal fun atomStoryScope(text: String, quote: String, previous: String = "", support: List<String> = emptyList()): AtomStoryScope {
    if (fictionFrame.containsMatchIn(quote)) return AtomStoryScope.FICTION
    if (realityFrame.containsMatchIn(quote)) return AtomStoryScope.REAL
    val position = text.indexOf(quote)
    if (position < 0) return AtomStoryScope.UNCERTAIN
    val preceding = previous + "\n" + text.substring(0, position)
    val fiction = fictionFrame.findAll(preceding).lastOrNull()?.range?.first ?: -1
    val reality = realityFrame.findAll(preceding).lastOrNull()?.range?.first ?: -1
    if (fiction > reality || support.any { fictionFrame.containsMatchIn(it) }) return AtomStoryScope.UNCERTAIN
    return AtomStoryScope.REAL
}

// Only accepted, independent creations can increase the review budget.
internal fun reviewRoom(accepted: Int, offered: Int): Int = (accepted / 19 - offered).coerceAtLeast(0)

internal fun parseWindowDigest(answer: String, evidence: Map<Int, String>): WindowDigest {
    val parsed = Json.parseToJsonElement(answer.trim().removePrefix("```json").removeSuffix("```").trim())
    val summary = (parsed as? JsonObject)?.get("summary")?.jsonPrimitive?.contentOrNull.orEmpty().take(900)
    val rows = if (parsed is JsonArray) parsed else parsed.jsonObject.getValue("quotes").jsonArray
    val labels = mutableMapOf<Pair<Int, String>, EvidenceLabel>()
    val bundles = mutableMapOf<Pair<Int, String>, EvidenceBundle>()
    val entries = rows.asSequence().mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val i = (row["n"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
        if (i < 0) return@mapNotNull null // Prior turns can support this page, never become new anchors.
        val text = evidence[i] ?: return@mapNotNull null
        val quote = (row["quote"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        if (!primaryQuoteLength(quote) || !text.contains(quote)) return@mapNotNull null
        if (!extractableMemory(quote)) return@mapNotNull null
        val extra = row["context"] ?: JsonArray(emptyList())
        if (extra !is JsonArray || extra.size > 4) return@mapNotNull null
        val context = extra.map { item ->
            val span = item as? JsonObject ?: return@mapNotNull null
            val n = (span["n"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
            val passage = (span["quote"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
            val original = evidence[n] ?: return@mapNotNull null
            if (passage.length !in 1..360 || passage.isBlank() || passage !in original ||
                !extractableMemory(passage) || n == i && passage == quote) return@mapNotNull null
            QuotedSpan(n, passage)
        }.distinct()
        val interpretation = (row["interpretation"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val topic = (row["topic"] as? JsonPrimitive)?.contentOrNull?.takeIf { it in evidenceTopics }
        if (storyMaterial.containsMatchIn(text) && !quoteContextIntact(text, quote)) return@mapNotNull null
        val score = (row["confidence"] as? JsonPrimitive)?.doubleOrNull
            ?.takeIf { it in 0.0..1.0 } ?: .0
        if (topic != null) labels[i to quote] = EvidenceLabel(topic, score)
        if (context.isNotEmpty() || interpretation != null) bundles[i to quote] = EvidenceBundle(context, interpretation)
        WindowEvidenceEntry(i, quote, topic?.let { EvidenceLabel(it, score) },
            if (context.isNotEmpty() || interpretation != null) EvidenceBundle(context, interpretation) else null)
    }.distinctBy { it.key }.toList()
    val quotes = entries.groupBy({ it.n }, { it.quote }).mapValues { (_, values) -> values.distinct() }
    return WindowDigest(summary, quotes, labels, bundles = bundles, entries = entries)
}

// Local ordinals are the only identifiers the reviewer receives. Each star can be changed once.
internal data class ReviewChoice(
    val index: Int,
    val destination: Int? = null,
    val tags: List<String>? = null,
    val duplicate: Int? = null,
    val rewrite: String? = null,
    val retireReason: String? = null,
    val mergeSummary: String? = null,
    val mergeKind: String? = null,
    // Extra donors; duplicate remains the first donor for old callers.
    val donors: List<Int> = emptyList(),
    val moveFrom: Int? = null,
    val splitPieces: List<AtomSplitPart> = emptyList(),
    val firstHome: Boolean = false,
)

internal fun parseGalaxyReview(reply: String, count: Int, destinations: Int): List<ReviewChoice> {
    val raw = Json.parseToJsonElement(reply.trim().removePrefix("```json").removeSuffix("```").trim()).jsonObject
    val used = mutableSetOf<Int>()
    return raw.getValue("changes").jsonArray.mapNotNull { element ->
        val envelope = element as? JsonObject ?: return@mapNotNull null
        val index = (envelope["n"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return@mapNotNull null
        if (index !in 0 until count || index in used || envelope.size != 2) return@mapNotNull null
        val compound = "edit" in envelope
        val obj = if (compound) (envelope["edit"] as? JsonObject)?.takeIf {
            it.size in 2..3 && it.keys.all { key -> key in setOf("rewrite", "tags", "move") }
        } ?: return@mapNotNull null else envelope
        fun safeText(key: String, limit: Int) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }
            ?.content?.trim()?.takeIf { it.length in 1..limit && extractableMemory(it) }
        // Accept the storage/editor's complete statement limit; never clip a
        // trailing qualification or silently lose an otherwise reviewable edit.
        val rewrite = safeText("rewrite", 2000)
        val retire = safeText("retire_reason", 160)
        val transfer = obj["move"] as? JsonObject
        val origin = (transfer?.get("from") as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        val dest = if (transfer == null) (obj["move"] as? JsonPrimitive)?.intOrNull else {
            if (transfer.keys != setOf("from", "to") || origin == null || origin !in 0 until destinations) return@mapNotNull null
            (transfer["to"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        }
        val other = (obj["merge"] as? JsonPrimitive)?.intOrNull
        val synth = obj["synthesize"] as? JsonObject
        val peer = (synth?.get("peer") as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        val members = (synth?.get("members") as? JsonArray)?.map { entry ->
            (entry as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return@mapNotNull null
        }
        val summary = (synth?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.length in 1..1200 && extractableMemory(it) }
        val kind = (synth?.get("kind") as? JsonPrimitive)?.takeIf { it.isString }?.content
        val tags = (obj["tags"] as? JsonArray)?.map {
            val text = (it as? JsonPrimitive)?.takeIf { part -> part.isString }?.content?.trim() ?: return@mapNotNull null
            if (text.length !in 1..32 || !extractableMemory(text) || '\n' in text) return@mapNotNull null
            text
        }?.distinct()
        val choice = when {
            "split" in obj && !compound -> ReviewChoice(index, splitPieces = parseVerifiedSplitParts(obj["split"])
                ?: return@mapNotNull null)
            compound -> {
                // Never silently apply only half of a compound proposal.
                if (("rewrite" in obj && rewrite == null) ||
                    ("tags" in obj && (tags == null || tags.size !in 1..12)) ||
                    ("move" in obj && (dest == null || dest !in 0 until destinations || dest == origin)))
                    return@mapNotNull null
                ReviewChoice(index, destination = dest, tags = tags, rewrite = rewrite, moveFrom = origin)
            }
            synth != null && synth.keys == setOf("members", "text", "kind") &&
                members != null && members.isNotEmpty() && members.distinct().size == members.size &&
                members.all { it in 0 until count && it != index && it !in used } &&
                summary != null && kind in setOf("theme", "evolution") -> {
                used.addAll(members)
                ReviewChoice(index, duplicate = members.first(), mergeSummary = summary,
                    mergeKind = kind, donors = members.drop(1))
            }
            synth != null && synth.keys == setOf("peer", "text", "kind") && peer != null &&
                peer in 0 until count && peer != index && peer !in used && summary != null &&
                kind in setOf("theme", "evolution") -> {
                used.add(peer)
                ReviewChoice(index, duplicate = peer, mergeSummary = summary, mergeKind = kind)
            }
            "assign" in obj && !compound -> {
                val target = (obj["assign"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
                    ?.takeIf { it in 0 until destinations } ?: return@mapNotNull null
                ReviewChoice(index, destination = target, firstHome = true)
            }
            rewrite != null -> ReviewChoice(index, rewrite = rewrite)
            retire != null -> ReviewChoice(index, retireReason = retire)
            dest != null && dest in 0 until destinations && dest != origin -> ReviewChoice(index, destination = dest, moveFrom = origin)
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

/** The full sweep must account for every selected item, not claim a whole page
 * was reviewed on the strength of an empty or malformed model answer. */
internal fun fullReviewKeeps(reply: String, count: Int, changes: List<ReviewChoice>): Map<Int, String> {
    val raw = Json.parseToJsonElement(reply.trim().removePrefix("```json").removeSuffix("```").trim()).jsonObject
    require(raw.getValue("changes").jsonArray.size == changes.size) { "复核建议格式不完整" }
    val seen = mutableSetOf<Int>()
    changes.forEach { c ->
        (listOfNotNull(c.index, c.duplicate) + c.donors).forEach { require(it in 0 until count && seen.add(it)) }
    }
    val result = mutableMapOf<Int, String>()
    val kept = raw["kept"] as? JsonArray ?: JsonArray(emptyList())
    val reasons = setOf("independent", "insufficient_evidence", "different_subject", "no_change", "conflict")
    for (entry in kept) {
        val row = entry.jsonObject
        val n = row.getValue("n").jsonPrimitive.takeUnless { it.isString }?.intOrNull
        val reason = row.getValue("reason").jsonPrimitive.content
        require(n != null && n in 0 until count && seen.add(n) && reason in reasons) { "保留理由无效或重叠" }
        result[n] = reason
    }
    require(seen.size == count) { "没有逐项核对全部候选" }
    return result
}

/** Selection only. A generated summary or arbitrary object ID cannot become a ledger entry. */
internal fun reviewLedgerOrdinals(reply: String, count: Int): List<Int> {
    val raw = Json.parseToJsonElement(reply.trim().removePrefix("```json").removeSuffix("```").trim()).jsonObject
    return (raw["ledger"] as? JsonArray).orEmpty().mapNotNull { element ->
        (element as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull?.takeIf { it in 0 until count }
    }.distinct()
}
