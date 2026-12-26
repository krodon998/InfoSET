package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable

/** Owned formal task references only. A task edit invalidates its disclosure consent. */
@Serializable
internal data class WakeRef(val id: String, val created: Long, val revision: String)

@Serializable
internal data class WakePins(val refs: List<WakeRef> = emptyList()) {
    fun live(visible: Collection<WakeRef>): List<WakeRef> {
        val allowed = visible.toHashSet()
        return refs.distinctBy { it.id }.filter { it in allowed }.take(6)
    }

    /** Once observed withdrawn, a restored task needs a new explicit pin. */
    fun prune(visible: Collection<WakeRef>): WakePins {
        val current = live(visible)
        return if (current == refs) this else WakePins(current)
    }

    fun toggle(target: WakeRef, include: Boolean, visible: Collection<WakeRef>): WakePins {
        val current = live(visible)
        if (!include) return WakePins(current.filterNot { it.id == target.id })
        require(target in visible) { "这条待办已变动或不适合带入叙说" }
        if (target in current) return WakePins(current)
        require(current.size < 6) { "常亮位置已满，先撤下一条" }
        return WakePins(listOf(target) + current)
    }
}

/** Projection pins are frozen per stable context segment, except revoked references. */
@Serializable
internal data class WakeProjection(val segment: String = "", val refs: List<WakeRef> = emptyList()) {
    fun advance(segmentId: String, selected: List<WakeRef>): WakeProjection =
        if (segment != segmentId) WakeProjection(segmentId, selected.take(6))
        else copy(refs = refs.filter { it in selected }.take(6))
}
