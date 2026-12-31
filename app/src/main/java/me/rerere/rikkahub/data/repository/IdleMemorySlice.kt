package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

/** Local-only checkpoint: an unchanged categorized atom is not sampled again just because
 * another source turn arrived. Legacy libraries retain their existing classification as
 * the initial baseline; explicit galaxy review remains the route for a first full audit. */
internal data class IdleDelta(val baseline: Map<String, String>, val selected: Set<String>, val dirtyCount: Int)

internal fun idleMemoryDelta(
    rows: List<MemoryAtom>, assigned: Set<String>, fixed: Set<String>, sources: Set<String>,
    keys: List<ReviewIdentity>, previous: Map<String, String>?,
    evidence: Map<String, Set<Pair<String, String>>> = emptyMap(),
): IdleDelta {
    val live = rows.filter { it.state != MemoryAtomState.TOMBSTONED && it.id !in fixed }.associateBy { it.id }
    val identities = keys.filter { it.id in live }
    val fresh = live.values.filter { atom ->
        atom.sourceRef in sources || evidence[atom.id].orEmpty().any { (_, ref) -> ref in sources }
    }.mapTo(hashSetOf()) { it.id }.let { sourceIds ->
        identities.filter { it.id in sourceIds && previous?.get(it.id) != it.stamp }
            .mapTo(linkedSetOf()) { it.id }
    }
    val baseline = if (previous == null) identities.filter { it.id in assigned && it.id !in fresh }
        .associate { it.id to it.stamp } else previous.filterKeys { it in live }
    val changed = identities.filter { baseline[it.id] != it.stamp && it.id !in fresh }.sortedBy { it.id }
    val selected = fresh + changed.take(16).map { it.id }
    // Only high-related exact/topic/event matches from the same eligible scope may join.
    // Bound peer selection to two per explicitly dirty fact, never rotate all old atoms.
    val neighbors = linkedSetOf<String>()
    val byKey = identities.filter { it.id !in selected }.flatMap { identity ->
        identity.keys.filter(String::isNotBlank).map { key -> key to identity.id }
    }.groupBy({ it.first }, { it.second })
    for (row in identities.filter { it.id in selected }) {
        if (neighbors.size >= 16) break
        row.keys.asSequence().flatMap { byKey[it].orEmpty().asSequence() }.distinct()
            .filter { it !in neighbors }.take(minOf(2, 16 - neighbors.size)).toList().forEach { neighbors += it }
    }
    return IdleDelta(baseline, selected.toCollection(linkedSetOf()).apply { addAll(neighbors) }, fresh.size + changed.size)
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
    // A synthetic retry may inspect changed atoms/decision even if new extraction is deferred.
    val deferExtraction: Boolean = false,
    // Null means not planned; empty means this authorized phase has finished.
    // A frozen stamp prevents a changed or newly restricted row from being replayed.
    val driftPending: Map<String, String>? = null,
    val driftInFlight: Boolean = false,
    val driftRuntimeTask: String? = null,
) {
    fun remaining(atoms: List<MemoryAtom>, assigned: Set<String>, fixed: Set<String>, orbit: Int): Set<String> {
        val live = atoms.filter { it.id !in fixed && it.state != MemoryAtomState.TOMBSTONED }
        selected?.let { return it.intersect(live.mapTo(hashSetOf()) { atom -> atom.id }) }
        // Compatibility for a saved pre-delta worker; the actual worker computes the
        // versioned delta before persisting selected. Never rotate unrelated old facts.
        return live.filter { it.sourceRef in sources }.mapTo(linkedSetOf()) { it.id }
    }
}

/** Night tasks have their own business identity, independent of manual drift
 * even when both selections happen to contain the same atom IDs. */
internal fun nightDriftTaskOwnedBy(taskId: String?, library: String, owner: String): Boolean =
    taskId != null && taskId.startsWith("memory:$library:$owner:") &&
        taskId.removePrefix("memory:$library:$owner:").matches(Regex("-?\\d+:2:night:MEMORY_ORGANIZE:\\d+:0"))

/** All unassigned, unchanged-evidence drifters that have no trusted nightly receipt.
 * Old generic dream review stamps are NOT proof of an explicit keep/assign outcome. */
internal fun pendingNightDrifters(live: Map<String, String>, receipts: Map<String, String>?): Map<String, String> =
    live.filter { (id, stamp) -> receipts?.get(id) != stamp }

internal fun IdleReviewBatch.liveNightDrifters(live: Map<String, String>): Map<String, String> =
    driftPending.orEmpty().filter { (id, stamp) -> live[id] == stamp }

/** A request has completed before this transition. Only independently confirmed local
 * assignments/keeps leave the frozen page; changed inputs are not blessed with a stamp. */
internal fun AtomCursor.confirmNightDriftPage(
    key: String, confirmed: Set<String>, completedStamps: Map<String, String>,
    reviewStamps: Map<String, String>,
): AtomCursor {
    val batch = idleBatch ?: return this
    if (batch.key != key || paused || !batch.driftInFlight) return this
    val done = confirmed.intersect(batch.driftPending.orEmpty().keys)
    return copy(
        idleBatch = batch.copy(driftPending = batch.driftPending.orEmpty() - done,
            selected = batch.selected?.minus(done), driftInFlight = false, driftRuntimeTask = null),
        nightDriftStamps = nightDriftStamps.orEmpty() + completedStamps.filterKeys { it in done },
        idleReviewStamps = idleReviewStamps.orEmpty() + reviewStamps.filterKeys { it in done },
    )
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


/** Durable, local-only automatic trigger clock. Explicit manual actions do not use it. */
@Serializable
internal data class AutoMemoryClock(val pendingSince: Long? = null, val lastSuccess: Long? = null) {
    fun success(now: Long) = AutoMemoryClock(lastSuccess = now)
}
internal data class MemoryTriggerResult(val ready: Boolean, val clock: AutoMemoryClock, val timePending: Boolean)

internal fun memoryTrigger(
    policy: me.rerere.rikkahub.data.model.MemoryAutoTrigger, prior: AutoMemoryClock,
    changes: Int, now: Long,
): MemoryTriggerResult {
    if (changes <= 0) return MemoryTriggerResult(false, prior.copy(pendingSince = null), false)
    val since = prior.pendingSince?.coerceAtMost(now) ?: now
    val clock = prior.copy(pendingSince = since)
    val minimum = policy.minimumChanges?.takeIf { it > 0 }
    val cooldown = policy.cooldownMinutes?.takeIf { it > 0 }
    val maxWait = policy.maxWaitMinutes?.takeIf { it > 0 }
    val anchor = prior.lastSuccess?.coerceAtMost(now) ?: since
    val ready = minimum == null && cooldown == null && maxWait == null ||
        (minimum != null && changes >= minimum) ||
        (cooldown != null && now - anchor >= cooldown.toLong() * 60_000L) ||
        (maxWait != null && now - since >= maxWait.toLong() * 60_000L)
    return MemoryTriggerResult(ready, clock, !ready && (cooldown != null || maxWait != null))
}

internal fun changedDecisionInputs(previous: Map<String, String>?, live: Map<String, String>): Int =
    (previous.orEmpty().keys + live.keys).count { previous?.get(it) != live[it] }
