package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom

/** This is a local write-candidate chooser, not the paid review bridge planner.
 * Group by exact fact metadata, then use only independently proven duplicates.
 * A relation/similarity hint is never allowed to occupy a limited write slot. */
internal fun executableCrossPairs(rows: List<MemoryAtom>, reports: Map<String, Set<String>>,
    claims: Map<String, ReviewClaimAttribution>, limit: Int = 8): List<List<MemoryAtom>> {
    if (limit <= 0) return emptyList()
    val buckets = rows.filter { claims[it.id]?.let { c -> c.exactPrimary || c.stableFacts != null } == true && it.relations.isEmpty() }
        .sortedBy { it.id }.groupBy { row ->
            listOf(claims[row.id]?.stableFacts ?: "literal:"+row.reviewText(), claims[row.id]?.authorKey, row.occurredAt, row.people.sorted(),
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
                    match = other.value.firstOrNull { b -> b.id !in used && verifiedCrossGalaxyFact(a, b, claims) }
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
