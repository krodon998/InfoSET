package me.rerere.rikkahub.data.memory.universe.analyzer

import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

/** Background analysis has no active chat scope. Verify the complete statement
 * before shortening provider input, including changes outside the visible prefix. */
internal fun embeddingIds(
    library: String,
    snapshot: Map<String, String>,
    rows: List<MemoryAtom>,
    blocked: Set<String>,
    guard: RecallIntent,
): Set<String> = rows.asSequence().filter { row ->
    row.memoryId == library && row.id !in blocked && row.state != MemoryAtomState.TOMBSTONED &&
        row.statement.isNotBlank() && snapshot[row.id] == row.statement && !guard.personal(row)
}.map { it.id }.toSet()
