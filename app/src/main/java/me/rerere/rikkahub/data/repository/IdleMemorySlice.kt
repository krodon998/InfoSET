package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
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

internal fun retryIdleFailure(reason: String): Boolean {
    val text = reason.lowercase()
    if (listOf("quota", "usage limit", "insufficient", "额度", "配额", "401", "403").any(text::contains)) return false
    return listOf("timeout", "timed out", "connection reset", "temporarily unavailable", "502", "503", "504",
        "网络", "超时", "连接中断").any(text::contains)
}

/** Checkpointed with the source cursor. Reopening a failed pass never samples a different batch. */
@Serializable
internal data class IdleReviewBatch(
    val key: String,
    val sources: Set<String>,
    val selected: Set<String>? = null,
) {
    fun remaining(atoms: List<MemoryAtom>, assigned: Set<String>, fixed: Set<String>, orbit: Int): Set<String> {
        val live = atoms.filter { it.id !in fixed && it.state != MemoryAtomState.TOMBSTONED }
        selected?.let { return it.intersect(live.mapTo(hashSetOf()) { atom -> atom.id }) }
        // Always review every newly extracted atom before rotating through historical material.
        val fresh = live.filter { it.sourceRef in sources }.map { it.id }.sorted()
        return fresh.toCollection(linkedSetOf()).apply {
            addAll(idleMemorySlice(live, assigned, fixed, sources, orbit))
        }
    }
}

internal fun AtomCursor.finishIdle(
    batch: IdleReviewBatch, success: Boolean, more: Boolean,
    processed: Set<String> = batch.selected.orEmpty(), retry: Boolean = false,
): AtomCursor {
    // An old model result cannot advance a reset window or override an explicit pause.
    if (paused || idleBatch != batch) return this
    if (!success) return if (retry) copy(status = "原文已读 · 等待重试整理")
        else copy(status = "原文已读 · 整理未完成，点击继续", paused = true)
    val remaining = batch.selected.orEmpty() - processed
    if (remaining.isNotEmpty()) return copy(
        idleBatch = batch.copy(selected = remaining), status = "整理中 · 剩余 ${remaining.size} 颗星",
    )
    return copy(
        idleBatch = null,
        orbit = if (orbit == Int.MAX_VALUE) 0 else orbit + 1,
        paused = !more,
        status = if (!more) "已读完 · 已暂停" else if (pending.isEmpty()) "已处理" else "待审阅",
    )
}
