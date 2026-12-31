package me.rerere.rikkahub.data.repository

import java.util.Locale
import java.util.PriorityQueue
import me.rerere.rikkahub.data.model.MemoryAtom

private const val POSTING_WINDOW = 64
private const val CANDIDATE_LINK_DEPTH = 2

// Generic labels are poor retrieval signals. A shared label such as "生活" must not
// turn the entire library into a single group or imply that separate events coincide.
private val genericCandidateTerms = setOf(
    "偏好", "长期偏好", "约定", "长期约定", "生活", "日常", "记忆", "事件", "聊天", "聊天上下文",
    "助手", "用户", "重要", "其他", "故事", "记录", "默认", "以前", "现在", "喜欢", "不喜欢",
    "preference", "preferences", "memory", "daily", "life", "event", "chat", "assistant",
    "user", "important", "other", "story", "today", "before", "after", "now", "like",
    "with", "from", "that", "this", "have", "were", "will", "about", "when", "they",
    "their", "would", "could", "should", "some", "then", "into", "been", "more",
    "used", "prefer", "prefers", "always", "never", "want", "wanted", "using", "every",
    "an", "as", "at", "be", "by", "do", "for", "he", "in", "is", "it", "me", "my",
    "of", "on", "or", "so", "to", "up", "us", "we", "you", "the", "and", "she", "was"
)
private val candidateSpaces = Regex("\\s+")
private val candidateWords = Regex("[\\p{L}\\p{N}]+")
private val candidateHan = Regex("[\\p{IsHan}]+")
private val candidateNonHan = Regex("[\\p{L}\\p{N}&&[^\\p{IsHan}]]+")

private fun normalizedCandidateText(value: String): String =
    value.trim().lowercase(Locale.ROOT).replace(candidateSpaces, " ")

private fun significantCandidateTerm(value: String): Boolean =
    value.length >= 2 && value !in genericCandidateTerms && value.any(Char::isLetter)

/**
 * Local retrieval hints only. Deliberately do not include source excerpts or provenance,
 * and never infer identity, merge validity, or truth from shared keys.
 *
 * The IDs of a relation and its target share a key to support directed hints without
 * fetching a single extra atom. A caller must scope the input (and any retained keys)
 * to its authorized library and selection; these keys confer no authority.
 */
internal fun candidateRetrievalKeys(atom: MemoryAtom): Set<String> = buildSet {
    val words = LinkedHashSet<String>()
    fun addTerms(value: String, limit: Int) {
        var contributed = 0
        val normalized = normalizedCandidateText(value.take(1800))
        fun accept(term: String) {
            if (contributed < limit && significantCandidateTerm(term) && words.add("word/$term")) {
                contributed++
            }
        }
        candidateNonHan.findAll(normalized).forEach { accept(it.value) }
        for (match in candidateHan.findAll(normalized)) {
            val text = match.value
            // Include trigrams as well as bigrams because Chinese has no word spacing.
            // Keep punctuation boundaries and cap work on arbitrarily long statements.
            text.windowed(3).forEach(::accept)
            text.windowed(2).forEach(::accept)
        }
    }
    fun explicit(value: String?, prefix: String) {
        val text = normalizedCandidateText(value.orEmpty().take(160))
        if (!significantCandidateTerm(text)) return
        // Avoid punctuation-only or numeric labels even if their serialized value is long.
        if (candidateWords.findAll(text).none { significantCandidateTerm(it.value) }) return
        add("$prefix/$text")
        addTerms(text, 12)
    }
    explicit(atom.topic, "topic")
    atom.tags.take(12).forEach { explicit(it, "tag") }
    // Exact wording is a strong retrieval hint even when all its words are frequent.
    // It remains only a hint: event clocks, people, source and confirmation determine identity.
    if (atom.statement.isNotBlank()) add("exact/" + atomDigest(normalizedCandidateText(atom.statement)))
    // Prioritize metadata, then use a bounded statement index.
    addTerms(atom.statement, 64)
    addAll(words.take(96))
    add("relation/${atom.id}")
    atom.relations.take(32).forEach { add("relation/$it") }
}

/** Whole-selection local retrieval before paging, with bounded postings and stable scoring.
 * Selection order breaks ties and unrelated rows retain their relative order. Each unique ID
 * occurs exactly once. Retrieval is not an identity check or a synthesis recommendation.
 * Very large themes necessarily span pages; candidateRetrievalKeys is also available for
 * bounded follow-up/carry-forward of related selected IDs.
 */
internal fun reviewCandidatePages(
    authorized: List<MemoryAtom>,
    semantic: Map<String, List<String>> = emptyMap(),
    budget: ReviewPageBudget = ReviewPageBudget.legacy(),
    recoveredEvidence: Map<String, String> = emptyMap(),
    evidenceClocks: Map<String, kotlinx.serialization.json.JsonArray> = emptyMap(),
): List<List<String>> {
    val rows = authorized.distinctBy { it.id }
    if (rows.isEmpty()) return emptyList()
    val costs = rows.map { reviewPageDemand(it, recoveredEvidence[it.id], evidenceClocks[it.id]) }
    // Fail locally before returning any partial plan if even one frozen member
    // cannot fit. The caller can preserve the selection for another route.
    costs.forEach(budget::requireFits)
    val retrieval = rows.map(::candidateRetrievalKeys)
    val positions = rows.withIndex().associate { it.value.id to it.index }
    // Reverse a bounded number of incoming cached hints as well; the changed atom
    // might occur after its earlier peer in selection order.
    val semanticHints = Array(rows.size) { LinkedHashMap<Int, Int>() }
    for ((index, row) in rows.withIndex()) {
        semantic[row.id].orEmpty().take(32).distinct().forEachIndexed { rank, id ->
            val peer = positions[id] ?: return@forEachIndexed
            if (peer != index && row.memoryId == rows[peer].memoryId) {
                val score = if (rank < 4) 6 else 4
                semanticHints[index][peer] = maxOf(score, semanticHints[index][peer] ?: 0)
                if (semanticHints[peer].size < POSTING_WINDOW || index in semanticHints[peer]) {
                    semanticHints[peer][index] = maxOf(score, semanticHints[peer][index] ?: 0)
                }
            }
        }
    }
    // Each posting is naturally sorted by selection position. A bounded neighbourhood
    // of a long posting still reaches its late members; no all-pairs scan or head-only cap.
    val postings = HashMap<Pair<String, String>, MutableList<Int>>()
    for ((index, row) in rows.withIndex()) {
        for (key in retrieval[index]) {
            postings.getOrPut(row.memoryId to key) { ArrayList() }.add(index)
        }
    }
    val used = BooleanArray(rows.size)
    val result = ArrayList<List<String>>()
    var page = ArrayList<String>()
    var cost = ReviewPageDemand()
    var pageLibrary: String? = null
    fun flush() {
        if (page.isNotEmpty()) result.add(page)
        page = ArrayList()
        cost = ReviewPageDemand()
        pageLibrary = null
    }
    fun signalWeight(key: String, frequency: Int): Int = when {
        key.startsWith("exact/") -> 32
        key.startsWith("relation/") -> 8
        key.startsWith("topic/") -> 5
        key.startsWith("tag/") -> if (frequency > POSTING_WINDOW) 1 else 3
        // High-frequency incidental words cannot bridge a large selection.
        frequency > POSTING_WINDOW -> 0
        else -> 2
    }
    fun candidateScores(index: Int): Map<Int, Int> {
        val scores = HashMap<Int, Int>()
        // Cached semantic neighbours, if supplied, are local hints only. Never
        // expand to an ID outside the authorized selection (or another library).
        semanticHints[index].forEach { (candidate, score) ->
            if (!used[candidate]) scores[candidate] = score
        }
        for (key in retrieval[index]) {
            val posting = postings[rows[index].memoryId to key] ?: continue
            if (posting.size < 2) continue
            val weight = signalWeight(key, posting.size)
            if (weight == 0) continue
            val pos = posting.binarySearch(index)
            val start = maxOf(0, pos - POSTING_WINDOW / 2)
            val end = minOf(posting.size, pos + POSTING_WINDOW / 2 + 1)
            for (p in start until end) {
                val candidate = posting[p]
                if (candidate == index || used[candidate]) continue
                scores[candidate] = (scores[candidate] ?: 0) + weight
            }
        }
        return scores.filterValues { it >= 4 }
    }
    for (index in rows.indices) {
        if (used[index]) continue
        used[index] = true
        val group = arrayListOf(index)
        var groupCost = costs[index]
        // A seed-only neighbourhood strands complementary statements when only an
        // intermediate selected atom links them. Expand a bounded two-hop frontier
        // inside this page, never enqueue a new ID or treat the path as equivalence.
        // Each admitted row expands at most once; a candidate that cannot fit does
        // not consume its ID and can still seed a later page.
        data class Hint(val score: Int, val depth: Int)
        val frontier = HashMap<Int, Hint>()
        val rejected = HashSet<Int>()
        data class RankedHint(val index: Int, val hint: Hint)
        val ordered = PriorityQueue(compareByDescending<RankedHint> { it.hint.score }
            .thenBy { it.hint.depth }.thenBy { it.index })
        fun expand(member: Int, depth: Int) {
            if (depth > CANDIDATE_LINK_DEPTH) return
            for ((candidate, score) in candidateScores(member)) {
                if (candidate in rejected) continue
                val prior = frontier[candidate]
                val next = Hint(maxOf(score, prior?.score ?: 0), minOf(depth, prior?.depth ?: depth))
                if (prior != next) {
                    frontier[candidate] = next
                    ordered.add(RankedHint(candidate, next))
                }
            }
        }
        expand(index, 1)
        while (group.size < budget.maxAtoms && ordered.isNotEmpty()) {
            val (candidate, hint) = ordered.remove()
            // An improved score/depth supersedes earlier heap entries.
            if (frontier[candidate] != hint) continue
            frontier.remove(candidate)
            if (used[candidate]) continue
            if (!budget.fits(groupCost + costs[candidate])) {
                rejected.add(candidate)
                continue
            }
            group.add(candidate)
            groupCost += costs[candidate]
            used[candidate] = true
            expand(candidate, hint.depth + 1)
        }
        // Even unrelated groups must never end up in the same model page if a
        // caller accidentally supplies selections from multiple libraries.
        if (pageLibrary != rows[index].memoryId || !budget.fits(cost + groupCost)) flush()
        pageLibrary = rows[index].memoryId
        page.addAll(group.map { rows[it].id })
        cost += groupCost
    }
    flush()
    return result
}
