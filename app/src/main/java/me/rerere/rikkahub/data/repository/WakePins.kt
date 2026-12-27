package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable

/** Owned formal task references only. A task edit invalidates its disclosure consent. */
@Serializable
internal data class WakeRef(val id: String, val created: Long, val revision: String)

@Serializable
internal data class WakePins(
    val refs: List<WakeRef> = emptyList(),
    // Both maps describe the pinned reference, not the underlying task.
    val expiresAt: Map<String, Long> = emptyMap(),
    val grants: Map<String, String> = emptyMap(),
) {
    fun live(visible: Collection<WakeRef>, now: Long = System.currentTimeMillis()): List<WakeRef> {
        val allowed = visible.toHashSet()
        return refs.distinctBy { it.id }.filter { ref ->
            ref in allowed && expiresAt[ref.id]?.let { it > now } != false
        }.take(6)
    }

    private fun keeping(next: List<WakeRef>): WakePins {
        val ids = next.mapTo(hashSetOf()) { it.id }
        val book = copy(refs = next, expiresAt = expiresAt.filterKeys { it in ids }, grants = grants.filterKeys { it in ids })
        return if (book == this) this else book
    }

    fun prune(visible: Collection<WakeRef>, now: Long = System.currentTimeMillis()): WakePins = keeping(live(visible, now))

    fun toggle(target: WakeRef, include: Boolean, visible: Collection<WakeRef>, now: Long = System.currentTimeMillis()): WakePins {
        val book = prune(visible, now)
        if (!include) return book.keeping(book.refs.filterNot { it.id == target.id })
        require(target in visible) { "这条待办已变动或不适合带入叙说" }
        if (target in book.refs) return book
        require(book.refs.size < 6) { "常亮位置已满，先撤下一条" }
        return book.copy(refs = listOf(target) + book.refs, grants = book.grants + (target.id to java.util.UUID.randomUUID().toString()))
    }

    fun setExpiry(ref: WakeRef, until: Long?, now: Long): WakePins {
        require(ref in refs && (until == null || until > now)) { "便签须仍被选中，且截止时间必须在未来" }
        return copy(expiresAt = if (until == null) expiresAt - ref.id else expiresAt + (ref.id to until))
    }
}

/** Freeze additions until the next checkpoint; revocation/expiry is immediate.
 * Re-pinning before an intervening model call must not resurrect an old grant. */
@Serializable
internal data class WakeProjection(val segment: String = "", val refs: List<WakeRef> = emptyList(),
    val grants: Map<String, String> = emptyMap()) {
    fun advance(segmentId: String, selected: List<WakeRef>, latestGrants: Map<String, String> = emptyMap()): WakeProjection {
        val next = if (segment != segmentId) selected.take(6)
            else refs.filter { it in selected && grants[it.id] == latestGrants[it.id] }.take(6)
        val ids = next.mapTo(hashSetOf()) { it.id }
        return WakeProjection(segmentId, next, latestGrants.filterKeys { it in ids })
    }
}
