package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

/** Frozen rank/selection is not authority to disclose stale text or metadata. */
internal fun unchangedDisclosureRows(
    frozen: List<MemoryAtom>, current: List<MemoryAtom>, library: String, blocked: Set<String>, guard: RecallIntent,
): List<MemoryAtom> {
    val live = current.associateBy { it.id }
    return frozen.filter { row ->
        val now = live[row.id]
        now == row && row.memoryId == library && row.state != MemoryAtomState.TOMBSTONED &&
            row.id !in blocked && !guard.maintenanceRestricted(row)
    }
}
