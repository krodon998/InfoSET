package me.rerere.rikkahub.ui.components.ai

/**
 * Each slot is one original node after the latest checkpoint. The service takes that node count.
 */
internal class CompressionWindow(val slots: Int, pendingAt: Int, private val omitted: IntArray) {
    val requiredTail = if (pendingAt in 0 until slots) slots - pendingAt else 0
    val firstLive = (0 until slots).firstOrNull { omitted.binarySearch(it) < 0 } ?: slots
    val maximum = (slots - firstLive - 1).coerceAtLeast(0)
    val ready
        get() = firstLive < slots && requiredTail <= maximum

    val count
        get() = slots - omitted.size

    fun plan(tail: Int): CompressionPlan {
        val end = (slots - tail.coerceIn(0, slots))
        val insertion = omitted.binarySearch(end)
        val skipped = if (insertion >= 0) insertion else -insertion - 1
        val summarized = end - skipped
        return CompressionPlan(
            summarized,
            count - summarized,
            ready && tail in requiredTail..maximum,
        )
    }

    // Translate the visible "keep N" setting back to the node count expected by the repository.
    fun rawTail(visible: Int): Int {
        if (visible <= 0) return requiredTail
        var low = requiredTail
        var high = slots
        while (low < high) {
            val mid = low + (high - low) / 2
            if (plan(mid).kept < visible) low = mid + 1 else high = mid
        }
        return low
    }
}

internal data class CompressionPlan(val summarized: Int, val kept: Int, val enabled: Boolean)
