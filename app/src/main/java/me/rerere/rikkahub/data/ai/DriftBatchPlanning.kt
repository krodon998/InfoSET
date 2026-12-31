package me.rerere.rikkahub.data.ai

internal fun useDynamicDriftBatching(driftOnly: Boolean, deferDecision: Boolean,
    orderedIds: Collection<String>, driftingIds: Set<String>): Boolean =
    driftOnly && !deferDecision && orderedIds.isNotEmpty() && orderedIds.all { it in driftingIds }

/** Assignment-only request planning. Counts are estimates, not provider receipts. */
internal data class DriftBatchLimits(
    val contextTokens: Int,
    val outputTokens: Int,
    val maxAtoms: Int,
    val fixedInputTokens: Int,
    val inputBudget: Int? = null,
) {
    companion object {
        fun fromModels(models: List<Pair<Int, Int?>>, fixedInputTokens: Int,
                       inputBudget: Int? = null): DriftBatchLimits {
            val context = models.map { (size, _) -> size.takeIf { it > 0 } ?: 32_768 }
                .minOrNull() ?: 32_768
            val declared = models.mapNotNull { (_, output) -> output?.takeIf { it > 0 } }.minOrNull()
            // Missing metadata is a planning estimate, never a max_tokens request.
            // Declared limits can exceed 8192; the actual remaining context is evaluated per dispatch.
            val output = minOf(declared ?: (context / 4).coerceAtLeast(1), context)
            // The assignment tool's actual protocol accepts 1..500 distinct atom IDs.
            return DriftBatchLimits(context, output, 500, fixedInputTokens.coerceAtLeast(0),
                inputBudget?.takeIf { it > 0 })
        }
    }
}

internal data class DriftAtomDemand(
    val inputTokens: Int,
    // Reserve output for individual tool arguments even where the model can group IDs.
    val outputTokens: Int = 128,
    // A follow-up must also fit the tool result and the previous tool arguments.
    val receiptTokens: Int = 96,
)

internal data class DriftPage<T>(
    val rows: List<T>, val inputTokens: Long, val outputTokens: Long, val receiptTokens: Long,
    val fits: Boolean,
)

internal data class DriftBatchPlan<T>(val pages: List<DriftPage<T>>, val limits: DriftBatchLimits) {
    val blockedPages: Int get() = pages.count { !it.fits }
    val estimatedRequests: Int get() = pages.count { it.fits }
    val atomCount: Int get() = pages.sumOf { it.rows.size }
}

/** O(n), stable traversal. Never drop an atom, and never split its source evidence.
 * An oversized singleton is explicitly blocked so the caller can stop before traffic.
 */
internal fun <T> planDriftBatches(rows: List<T>, limits: DriftBatchLimits,
    demand: (T) -> DriftAtomDemand): DriftBatchPlan<T> {
    // Completion usage may include hidden reasoning; even a very short JSON reply
    // needs room for that overhead. Never change the user's task/model effort or cap.
    val reasoningHeadroom = minOf(1024L, limits.outputTokens.toLong() / 4)
    val outputOverhead = 192L + reasoningHeadroom
    val pages = mutableListOf<DriftPage<T>>()
    var pending = mutableListOf<T>()
    var input = 0L
    var output = 0L
    var receipt = 0L
    fun fits(i: Long, o: Long, r: Long, n: Int): Boolean =
        n <= limits.maxAtoms && o + outputOverhead <= limits.outputTokens &&
            (limits.inputBudget == null || limits.fixedInputTokens.toLong() + i <= limits.inputBudget) &&
            // This is a single compact classification response followed by local writes.
            // Reserve the estimated response and conservative local receipt headroom once.
            limits.fixedInputTokens.toLong() + i + r + o + outputOverhead + 256L <= limits.contextTokens
    fun flush() {
        if (pending.isEmpty()) return
        pages += DriftPage(pending, limits.fixedInputTokens.toLong() + input,
            output + outputOverhead, receipt, fits(input, output, receipt, pending.size))
        pending = mutableListOf()
        input = 0L; output = 0L; receipt = 0L
    }
    for (row in rows) {
        val next = demand(row)
        require(next.inputTokens >= 0 && next.outputTokens >= 0 && next.receiptTokens >= 0)
        if (pending.isNotEmpty() && !fits(input + next.inputTokens, output + next.outputTokens,
                receipt + next.receiptTokens, pending.size + 1)) flush()
        pending += row
        input += next.inputTokens; output += next.outputTokens; receipt += next.receiptTokens
        if (!fits(input, output, receipt, pending.size)) flush()
    }
    flush()
    return DriftBatchPlan(pages, limits)
}
