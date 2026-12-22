package me.rerere.rikkahub.ui.pages.setting

import me.rerere.rikkahub.data.ai.ContextConfiguration
import me.rerere.rikkahub.data.ai.ContextSlot
import me.rerere.rikkahub.data.ai.ContextSlotSourceType
import me.rerere.rikkahub.data.ai.applySlotEdits
import me.rerere.rikkahub.data.ai.previewSlots
import me.rerere.rikkahub.ui.components.ui.previewLiftOrder

/** The target is the original visible position, just as in the floating preview. */
internal fun ContextConfiguration.moveSlot(id: String, target: String): ContextConfiguration {
    val displayed = previewSlots()
    val ordered = displayed.sortedBy(ContextSlot::order)
    val from = ordered.indexOfFirst { it.id == id }
    val to = ordered.indexOfFirst { it.id == target }
    if (from < 0 || to < 0 || from == to || ordered[from].locked) return this

    val preview = previewLiftOrder(ordered, from, to)
    val changes = preview.ordersAt(to) ?: return this
    return applySlotEdits(displayed.map { slot ->
        changes[slot.id]?.let { slot.copy(order = it) } ?: slot
    })
}

// Preserve sparse and user-assigned numbers. In a tie, make room on the cheaper
// side without renumbering locked slots or either of the built-in core prompts.
private fun List<ContextSlot>.ordersAt(index: Int): Map<String, Int>? {
    val lower = getOrNull(index - 1)?.order ?: -10_001
    val upper = getOrNull(index + 1)?.order ?: 10_001
    if (upper - lower > 1) {
        val order = when (index) {
            0 -> (upper - 10).coerceAtLeast(-10_000)
            lastIndex -> (lower + 10).coerceAtMost(10_000)
            else -> (lower + upper) / 2
        }
        return mapOf(get(index).id to order)
    }

    fun makeRoom(step: Int): Map<String, Int>? {
        val changes = mutableMapOf<String, Int>()
        var next = if (step > 0) lower + 1 else upper - 1
        var i = index
        while (i in indices) {
            val slot = get(i)
            if (i != index) {
                val fits = if (step > 0) slot.order >= next else slot.order <= next
                if (fits) break
                if (slot.locked || slot.sourceType == ContextSlotSourceType.CORE_IDENTITY ||
                    slot.sourceType == ContextSlotSourceType.ADULT_PERMISSION
                ) return null
            }
            if (next !in -10_000..10_000) return null
            changes[slot.id] = next
            i += step
            next += step
        }
        return changes
    }

    return listOfNotNull(makeRoom(1), makeRoom(-1)).minByOrNull { it.size }
}
