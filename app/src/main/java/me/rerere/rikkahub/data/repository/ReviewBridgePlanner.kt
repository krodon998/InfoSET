package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom

internal const val MAX_REVIEW_BRIDGE_ATOMS = 48
internal const val MAX_REVIEW_BRIDGE_PAGES = 8
private const val MAX_BRIDGE_POSTING = 32
private const val MAX_BRIDGE_PROPOSALS_PER_MEMBER = 8

internal data class ReviewBridgePlan(
    val pages: List<List<String>>,
    /** Bounded locally retained proposals, not an exhaustive count of possible similarities. */
    val candidatePairs: Int,
    val scheduledPairs: Int,
)

/** A second lexical clue must not merely duplicate an overlapping subgram of the
 * first Chinese/English phrase. Local retrieval is only a hint, never approval. */
private fun independentBridgeClues(a: String, b: String): Boolean {
    if (a == b || a.contains(b) || b.contains(a)) return false
    val han = a.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN } &&
        b.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.HAN }
    if (!han) return true
    return (1 until minOf(a.length, b.length)).none {
        a.takeLast(it) == b.take(it) || b.takeLast(it) == a.take(it)
    }
}

/** Bounded cross-page discovery using only the already-authorized, verified,
 * retained live members. No embeddings or provider calls are made here. */
internal fun reviewBridgePlan(
    authorized: List<MemoryAtom>,
    previousPages: List<List<String>>,
    semantic: Map<String, List<String>> = emptyMap(),
    budget: ReviewPageBudget = ReviewPageBudget.legacy(),
    recoveredEvidence: Map<String, String> = emptyMap(),
    evidenceClocks: Map<String, kotlinx.serialization.json.JsonArray> = emptyMap(),
): ReviewBridgePlan {
    val rows = authorized.distinctBy { it.id }
    if (rows.size < 2) return ReviewBridgePlan(emptyList(), 0, 0)
    val positions = rows.withIndex().associate { it.value.id to it.index }
    val oldPages = Array(rows.size) { mutableSetOf<Int>() }
    previousPages.forEachIndexed { page, ids ->
        ids.forEach { id -> positions[id]?.let { oldPages[it] += page } }
    }
    // A candidate must have a real prior reviewed page; unrelated externally
    // supplied IDs and pairs that have already been compared are not eligible.
    fun cross(a: Int, b: Int) = a != b && rows[a].memoryId == rows[b].memoryId &&
        oldPages[a].isNotEmpty() && oldPages[b].isNotEmpty() &&
        oldPages[a].none(oldPages[b]::contains)

    val words = rows.map { atom -> candidateRetrievalKeys(atom)
        .filterTo(linkedSetOf()) { it.startsWith("word/") }.mapTo(linkedSetOf()) { it.removePrefix("word/") } }
    val postings = hashMapOf<Pair<String, String>, MutableList<Int>>()
    rows.indices.forEach { i -> words[i].forEach { term ->
        val posting = postings.getOrPut(rows[i].memoryId to term) { mutableListOf() }
        if (posting.size <= MAX_BRIDGE_POSTING) posting += i
    } }
    val rareLimit = minOf(MAX_BRIDGE_POSTING, maxOf(2, rows.size / 50))
    val rare = rows.indices.map { i -> words[i].filterTo(hashSetOf()) {
        (postings[rows[i].memoryId to it]?.size ?: 0) in 2..rareLimit
    } }
    val neighbours = rows.indices.map { i ->
        semantic[rows[i].id].orEmpty().take(12).mapNotNullTo(hashSetOf()) { positions[it] }
    }
    val relations = rows.indices.map { i ->
        rows[i].relations.take(32).mapNotNullTo(hashSetOf()) { positions[it] }
    }
    data class Proposal(val a: Int, val b: Int, val score: Int)
    val retained = hashMapOf<Pair<Int, Int>, Proposal>()
    fun order() = compareByDescending<Proposal> { it.score }.thenBy { it.a }.thenBy { it.b }
    for (i in rows.indices) {
        if (oldPages[i].isEmpty()) continue
        val candidates = hashSetOf<Int>()
        rare[i].forEach { term -> candidates += postings[rows[i].memoryId to term].orEmpty() }
        candidates += neighbours[i]
        candidates += relations[i]
        val best = candidates.asSequence().filter { cross(i, it) }.mapNotNull { j ->
            val shared = rare[i].intersect(rare[j]).sortedWith(compareByDescending<String> { it.length }.thenBy { it })
                .take(16)
            val explicit = j in relations[i] || i in relations[j]
            val semanticAndWord = shared.isNotEmpty() && (j in neighbours[i] || i in neighbours[j])
            val strength = when {
                explicit -> 100
                semanticAndWord -> 60
                shared.indices.any { a ->
                    (a + 1 until shared.size).any { b -> independentBridgeClues(shared[a], shared[b]) }
                } -> 30
                else -> return@mapNotNull null
            }
            Proposal(minOf(i, j), maxOf(i, j), strength + shared.size.coerceAtMost(8))
        }.sortedWith(order()).take(MAX_BRIDGE_PROPOSALS_PER_MEMBER).toList()
        best.forEach { proposal ->
            val key = proposal.a to proposal.b
            if ((retained[key]?.score ?: 0) < proposal.score) retained[key] = proposal
        }
    }
    if (retained.isEmpty()) return ReviewBridgePlan(emptyList(), 0, 0)
    val used = hashSetOf<Int>()
    val demands = hashMapOf<Int, ReviewPageDemand>()
    fun costOf(index: Int) = demands.getOrPut(index) { reviewPageDemand(rows[index], recoveredEvidence[rows[index].id], evidenceClocks[rows[index].id]) }
    val pages = mutableListOf<MutableList<Int>>()
    val costs = mutableListOf<ReviewPageDemand>()
    var scheduled = 0
    for ((a, b) in retained.values.sortedWith(order())) {
        if (used.size + 2 > MAX_REVIEW_BRIDGE_ATOMS) break
        if (a in used || b in used) continue
        val demand = costOf(a) + costOf(b)
        if (!budget.fits(demand)) continue
        // Pack disjoint pairs into a route-fitting page only when every cross
        // pair is also new. Prefer a page with related rare clues over arbitrary
        // packing; never re-compare a member of the same prior page.
        val destination = pages.indices.filter { page ->
            budget.fits(costs[page] + demand) && pages[page].all { cross(a, it) && cross(b, it) }
        }.maxByOrNull { page -> pages[page].sumOf {
            rare[it].count(rare[a]::contains) + rare[it].count(rare[b]::contains) +
                (if (it in neighbours[a] || it in neighbours[b]) 2 else 0)
        } }
        if (destination == null) {
            if (pages.size >= MAX_REVIEW_BRIDGE_PAGES) continue
            pages += mutableListOf(a, b)
            costs += demand
        } else {
            pages[destination].add(a); pages[destination].add(b)
            costs[destination] = costs[destination] + demand
        }
        used += a; used += b
        scheduled++
    }
    return ReviewBridgePlan(pages.map { page -> page.map { rows[it].id } }, retained.size, scheduled)
}
