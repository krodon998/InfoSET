package me.rerere.rikkahub.data.repository

import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

/** Keep a bounded sample moving even when a drifter is deliberately left unassigned. */
internal fun idleMemorySlice(
    atoms: List<MemoryAtom>, assigned: Set<String>, fixed: Set<String>, sources: Set<String>, orbit: Int,
): Set<String> {
    val live = atoms.filter { it.state != MemoryAtomState.TOMBSTONED && it.id !in fixed }.sortedBy { it.id }
    val result = linkedSetOf<String>()
    fun visit(list: List<MemoryAtom>, count: Int, offset: Long) {
        repeat(minOf(count, list.size)) { i -> result += list[((offset + i) % list.size).toInt()].id }
    }
    val turn = orbit.coerceAtLeast(0).toLong()
    visit(live.filter { it.sourceRef in sources }, 16, 0)
    visit(live.filter { it.id !in assigned }, 8, turn * 8)
    visit(live.filter { it.id in assigned }, 8, turn * 8)
    return result
}
