package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom

/** This is a local write-candidate chooser, not the paid review bridge planner.
 * Group by exact fact metadata, then use only independently proven duplicates.
 * A relation/similarity hint is never allowed to occupy a limited write slot. */
internal fun executableCrossPairs(rows: List<MemoryAtom>, reports: Map<String, Set<String>>,
    claims: Map<String, ReviewClaimAttribution>, limit: Int = 8, allowPair: (MemoryAtom, MemoryAtom) -> Boolean = { _,_ -> true }): List<List<MemoryAtom>> {
    if (limit <= 0) return emptyList()
    val buckets = rows.filter { claims[it.id]?.let { c -> c.exactPrimary || c.stableFacts != null } == true && it.relations.isEmpty() }
        .sortedBy { it.id }.groupBy { row ->
            listOf(claims[row.id]?.stableFacts ?: "literal:"+row.reviewText(), claims[row.id]?.authorKey,
                if (claims[row.id]?.timelessFacts == true) null else row.occurredAt, row.people.sorted(),
                row.place, row.event, row.topic, row.change, row.reflection,
                storyMaterial.containsMatchIn(row.tags.joinToString()))
        }
    val result = mutableListOf<List<MemoryAtom>>()
    for (bucket in buckets.values) {
        // Report-set buckets avoid quadratic walks through thousands of exact
        // duplicates in a single already-compared galaxy.
        val available = bucket.groupBy { reports[it.id].orEmpty() }.filterKeys { it.isNotEmpty() }
            .mapValues { ArrayDeque(it.value) }.toMutableMap()
        if (available.size < 2) continue
        val entries = available.entries.toList()
        val used = hashSetOf<String>()
        for ((i, entry) in entries.withIndex()) {
            for (a in entry.value) {
                if (a.id in used) continue
                var match: MemoryAtom? = null
                for (j in i + 1 until entries.size) {
                    val other = entries[j]
                    if (entry.key.any(other.key::contains)) continue
                    match = other.value.firstOrNull { b -> b.id !in used && verifiedCrossGalaxyFact(a, b, claims) && allowPair(a,b) }
                    if (match != null) break
                }
                if (match == null) continue
                used += a.id
                used += match.id
                result += listOf(a, match)
                if (result.size >= limit) return result
            }
        }
    }
    return result
}

// Local discovery only. A generic label such as “偏好” is not a topic in
// itself. Require a shared content anchor (e.g. 批注, 小说); the anchor is
// never used to claim equivalence/contradiction or to invent a synthesis.
private val topicFiller = Regex("电子版|纸质版|我经常|我一般|我通常|我喜欢|我偏好|我习惯|我会|我想|隐希望|隐喜欢|隐偏好|经常|一般|通常|喜欢|偏好|习惯|希望|倾向|需要|约定|可以|常常|进行|有时|时候|自己|我的|我们|比较|这种|内容|会|时|的|我|隐|Aire", RegexOption.IGNORE_CASE)
private fun themeAnchors(row: MemoryAtom): Set<String> {
    val text = topicFiller.replace(row.statement.lowercase(), " ")
    val anchors = linkedSetOf<String>()
    for (word in Regex("[\\p{IsHan}]{2,}|[a-z]{4,}").findAll(text)) {
        val token = word.value
        if (token[0] in 'a'..'z') {
            if (token !in setOf("always","would","like","likes","prefer","usually","often","with","that","this","when","want","before","after","from")) anchors += token
        } else for (n in 0 until token.length - 1) {
            anchors += token.substring(n,n+2)
            if (anchors.size >= 24) break
        }
        if (anchors.size >= 24) break
    }
    return anchors
}

/** A topical pairing does not establish the same proposition. Only display two
 * independently grounded statements in the same explicit topic. Consolidation
 * requires preview and a separate human confirmation; never paraphrase or drop
 * one side as if it were a duplicate. */
private val themeEpisode = Regex("以前|曾经|上次|这次|那天|今天|昨天|明天|目前|现在|后来|不再|取消|改为|之前|之后|周[一二三四五六日天]|[0-9]|yesterday|today|formerly|no longer", RegexOption.IGNORE_CASE)
private fun reusableThemeDate(row: MemoryAtom): Long? =
    if (row.tags.any { it in setOf("偏好","长期偏好","约定","长期约定") } &&
        row.event == null && row.place == null && row.change == null && row.reflection == null &&
        !themeEpisode.containsMatchIn(row.statement)) null else row.occurredAt

internal fun crossThemeText(a: MemoryAtom, b: MemoryAtom, claims: Map<String, ReviewClaimAttribution>): String? {
    val topic = a.topic?.trim()?.takeIf { it.length in 2..100 && it !in setOf("其他", "其他人事物", "未分类", "通用", "无") }
        ?: return null
    if (topic != b.topic?.trim() || themeAnchors(a).intersect(themeAnchors(b)).isEmpty() || (!themeEligible(a,b) || reusableThemeDate(a) != reusableThemeDate(b)) || a.sourceKind != AtomicMemoryRepository.CHAT_SOURCE ||
        a.sourceRef == b.sourceRef || !sameVerifiedAuthor(listOf(a,b), claims) ||
        a.reviewText() == b.reviewText() || verifiedCrossGalaxyFact(a,b,claims)) return null
    val sorted = listOf(a,b).sortedBy { it.id }
    if (sorted.any { row ->
        val proof = claims[row.id]
        row.sourceRef.isNullOrBlank() || row.sourceExcerpt.isNullOrBlank() || proof == null ||
            !proof.exactPrimary && proof.stableFacts == null || row.relations.isNotEmpty() ||
            row.event != null || row.change != null || row.reflection != null ||
            row.statement.isBlank() || row.statement.length > 900
    }) return null
    return sorted.joinToString("\n") { it.statement.trim() }
}

/** A line locator authorizes local inspection only. It cannot prove a paraphrase
 * or create a write receipt. Keep the speaker, current full evidence, local
 * declared topic and multiple content anchors distinct from literal equivalence. */
internal fun relatedCrossHint(a: MemoryAtom, b: MemoryAtom, claims: Map<String, ReviewClaimAttribution>): Boolean {
    if (a.topic.isNullOrBlank() || a.topic != b.topic || !themeEligible(a,b) ||
        reusableThemeDate(a) != reusableThemeDate(b) || !sameVerifiedAuthor(listOf(a,b), claims) ||
        a.sourceRef == b.sourceRef || a.relations.isNotEmpty() || b.relations.isNotEmpty()) return false
    if (verifiedCrossGalaxyFact(a,b,claims) || crossThemeText(a,b,claims) != null) return false
    val common = themeAnchors(a).intersect(themeAnchors(b))
    return common.isNotEmpty() && (a.reviewText() == b.reviewText() || common.size >= 2)
}

/** Duplicate groups take priority. Inspect a bounded number of comparisons
 * per explicit theme and ownership bucket; never send another provider call. */
internal fun complementaryCrossPairs(rows: List<MemoryAtom>, reports: Map<String, Set<String>>,
    claims: Map<String, ReviewClaimAttribution>, excluded: Set<String>, limit: Int, allowPair: (MemoryAtom, MemoryAtom) -> Boolean = { _,_ -> true },
    hintsOnly: Boolean = false): List<List<MemoryAtom>> {
    if (limit <= 0) return emptyList()
    val buckets = rows.asSequence().filter { row ->
        row.id !in excluded && !row.topic.isNullOrBlank() && reports[row.id].orEmpty().isNotEmpty() &&
            claims[row.id]?.let { hintsOnly || it.exactPrimary || it.stableFacts != null } == true && row.relations.isEmpty()
    }.sortedBy { it.id }.flatMap { row -> themeAnchors(row).asSequence().map { anchor -> anchor to row } }
        .groupBy({ (anchor,row) -> listOf(row.topic, anchor, claims.getValue(row.id).authorKey,
            reusableThemeDate(row), row.people.sorted(), row.place, row.event, row.change, row.reflection,
            storyMaterial.containsMatchIn(row.tags.joinToString())) }, { (_,row) -> row })
    val result = mutableListOf<List<MemoryAtom>>()
    val used = hashSetOf<String>()
    for (bucket in buckets.values) {
        val homes = bucket.groupBy { reports.getValue(it.id) }.entries.toList()
        if (homes.size < 2) continue
        var comparisons = 0
        candidate@ for ((i, home) in homes.withIndex()) for (a in home.value) {
            if (a.id in used) continue
            for (j in i + 1 until homes.size) {
                val other = homes[j]
                if (home.key.any(other.key::contains)) continue
                for (b in other.value) {
                    if (b.id in used) continue
                    if (++comparisons > 256) break@candidate
                    if (!allowPair(a,b)) continue
                    if (hintsOnly) { if (!relatedCrossHint(a,b,claims)) continue }
                    else if (crossThemeText(a,b,claims) == null) continue
                    used += a.id; used += b.id; result += listOf(a,b)
                    if (result.size >= limit) return result
                    break
                }
                if (a.id in used) break
            }
        }
    }
    return result
}
