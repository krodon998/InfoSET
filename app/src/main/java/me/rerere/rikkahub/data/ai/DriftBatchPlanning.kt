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
) {
    companion object {
        // No route metadata: keep the old sixteen-row ceiling. A configured route
        // may use a larger page, but never rely on the assignment tool's 500-ID maximum.
        fun fromModels(models: List<Pair<Int, Int?>>, fixedInputTokens: Int): DriftBatchLimits {
            val contexts = models.map { (context, _) -> context.takeIf { it > 0 } ?: 32_768 }
            val outputs = models.map { (_, output) -> output?.takeIf { it > 0 } ?: 4_096 }
            val context = contexts.minOrNull() ?: 32_768
            val output = minOf(outputs.minOrNull() ?: 4_096, 8_192, context / 2)
            val knownOutput = models.isNotEmpty() && models.all { it.second != null && it.second!! > 0 }
            return DriftBatchLimits(context, output, if (knownOutput) 64 else 16,
                fixedInputTokens.coerceAtLeast(0))
        }
    }
}

internal data class DriftAtomDemand(
    val inputTokens: Int,
    // Reserve output for individual tool arguments even where the model can group IDs.
    val outputTokens: Int = 128,
    // A follow-up must also fit the tool result and the previous tool arguments.
    val receiptTokens: Int = 96,
    val legacyMaterial: Int = 0,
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
    var legacy = 0L
    fun fits(i: Long, o: Long, r: Long, m: Long, n: Int): Boolean =
        n <= limits.maxAtoms && o + outputOverhead <= limits.outputTokens &&
            // A huge advertised context is not a license to send one enormous
            // expensive evidence page. Keep a bounded variable material envelope.
            i <= minOf(32_768L, limits.contextTokens.toLong() / 2) &&
            limits.fixedInputTokens.toLong() + i + r + o + limits.outputTokens + 256L <= limits.contextTokens &&
            (limits.maxAtoms > 16 || m <= 12_500L)
    fun flush() {
        if (pending.isEmpty()) return
        pages += DriftPage(pending, limits.fixedInputTokens.toLong() + input,
            output + outputOverhead, receipt, fits(input, output, receipt, legacy, pending.size))
        pending = mutableListOf()
        input = 0L; output = 0L; receipt = 0L; legacy = 0L
    }
    for (row in rows) {
        val next = demand(row)
        require(next.inputTokens >= 0 && next.outputTokens >= 0 && next.receiptTokens >= 0 && next.legacyMaterial >= 0)
        if (pending.isNotEmpty() && !fits(input + next.inputTokens, output + next.outputTokens,
                receipt + next.receiptTokens, legacy + next.legacyMaterial, pending.size + 1)) flush()
        pending += row
        input += next.inputTokens; output += next.outputTokens; receipt += next.receiptTokens; legacy += next.legacyMaterial
        if (!fits(input, output, receipt, legacy, pending.size)) flush()
    }
    flush()
    return DriftBatchPlan(pages, limits)
}
