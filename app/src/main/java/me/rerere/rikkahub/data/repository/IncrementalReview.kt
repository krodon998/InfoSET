package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable

/** Contains only version evidence. No quotes, grants or executable model suggestions. */
@Serializable
internal data class ReviewIndex(val policy: String = "", val stamps: Map<String, String> = emptyMap())

internal data class ReviewIdentity(val id: String, val stamp: String, val keys: List<String>)

/** Build a local reverse index once. The selection never escapes the user-selected page. */
internal fun incrementalReview(rows: List<ReviewIdentity>, previous: ReviewIndex, policy: String): Set<String> {
    val old = if (previous.policy == policy) previous.stamps else emptyMap()
    val dirty = rows.filter { old[it.id] != it.stamp }
    val selected = dirty.mapTo(linkedSetOf()) { it.id }
    if (selected.size == rows.size || selected.isEmpty()) return selected
    val prior = HashMap<String, MutableList<String>>()
    for (row in rows) if (row.id !in selected) {
        for (key in row.keys) if (key.isNotBlank()) {
            val bucket = prior.getOrPut(key) { mutableListOf() }
            if (bucket.size < 3) bucket += row.id
        }
    }
    for (row in dirty) {
        // Exact/near-equivalent text first, then a bounded number of topic or relation peers.
        row.keys.asSequence().flatMap { prior[it].orEmpty().asSequence() }
            .filter { it !in selected }.distinct().take(2).toList().forEach { selected += it }
    }
    return selected
}

internal fun ReviewIndex.committed(
    policy: String, members: Set<String>, attempted: Collection<String>, validated: Map<String, String>,
    unresolved: Set<String>,
): ReviewIndex {
    val kept = if (this.policy == policy) stamps.filterKeys { it in members }.toMutableMap() else mutableMapOf()
    attempted.forEach { kept.remove(it) }
    for ((id, stamp) in validated) if (id in members && id !in unresolved) kept[id] = stamp
    return ReviewIndex(policy, kept)
}

/**
 * Only a strict extension may reuse a previous decision. For edits/removals an old runner-up
 * could become important, so re-evaluate the current eligible set. Never recover text from disk.
 */
internal fun addedLedgerInputs(
    old: Set<String>, current: List<String>, kept: Set<String>,
): List<Int>? {
    if (old.isEmpty() || current.size <= old.size || !old.containsAll(kept)) return null
    val currentSet = current.toHashSet()
    if (currentSet.size != current.size || !currentSet.containsAll(old)) return null
    return current.indices.filter { current[it] in kept || current[it] !in old }
}


/** Only new/changed evidence plus valid prior winners is re-read. A removed winner
 * requires bounded replacement candidates, not an unbounded replay of its whole galaxy. */
internal fun changedLedgerInputs(
    old: Set<String>, current: List<String>, kept: Set<String>, removedWinners: Int,
): List<Int>? {
    if (current.distinct().size != current.size || !old.containsAll(kept) || removedWinners < 0) return null
    val delta = current.indices.filter { current[it] in kept || current[it] !in old }
    if (removedWinners == 0) return delta
    val backfill = current.indices.asSequence().filter { current[it] in old && current[it] !in kept }
        .take((removedWinners * 4).coerceAtMost(24)).toList()
    return (delta + backfill).distinct()
}
