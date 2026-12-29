package me.rerere.rikkahub.data.runtime

import java.math.BigDecimal
import java.util.UUID
import me.rerere.rikkahub.data.ai.memoryStamp

/** Only use the run read from its actor/library/source-scoped GalaxyReviews snapshot.
 * Every charged call under GalaxyReviewWorker inherits the same MemoryWork("review/" + run).
 * Never infer a run from a matching galaxy title/task, model, timestamp, or price. */
internal fun reviewChargeKey(run: String): String? =
    run.takeIf { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }
        ?.let { memoryStamp("review/$it").take(32) }

internal data class ReviewUsageReceipt(
    val calls: Int,
    val input: Long?,
    val inputReports: Int,
    val hits: Long?,
    val hitReports: Int,
    val hitRate: Double?,
    val settledMicros: BigDecimal?,
    val settled: Int,
    val unpriced: Int,
    val pending: Int,
)

internal fun scopedReviewUsage(state: MemorySpending, verifiedRun: String): Map<String, ReviewUsageReceipt> {
    val key = reviewChargeKey(verifiedRun) ?: return emptyMap()
    val rows = state.charges.filter { it.task == key }
    return rows.groupBy {
        when (it.stage) {
            "星系复核", "星系账本", "总决策" -> it.stage
            else -> "其他同轮请求"
        }
    }.mapValues { (_, group) -> reviewUsageReceipt(group) }
}

private fun reviewUsageReceipt(group: List<MemoryCharge>): ReviewUsageReceipt {
    val inputs = group.mapNotNull { it.input?.takeIf { input -> input > 0 } }
    val cache = group.mapNotNull { row ->
        val input = row.input?.takeIf { it > 0 } ?: return@mapNotNull null
        // Legacy rows with combined, explicitly complete cache evidence also prove read receipt.
        val reported = row.cacheReadReported ?: row.cacheEvidenceComplete
        val hits = row.hits?.takeIf { it in 0..input } ?: return@mapNotNull null
        if (reported == true) input to hits else null
    }
    val estimates = group.filter { !it.unresolved && it.estimate != null }
    val hits = cache.takeIf { it.isNotEmpty() }?.sumOf { it.second.toLong() }
    val eligibleInput = cache.sumOf { it.first.toLong() }
    return ReviewUsageReceipt(
        calls = group.size,
        input = inputs.takeIf { it.isNotEmpty() }?.sumOf { it.toLong() },
        inputReports = inputs.size,
        hits = hits,
        hitReports = cache.size,
        // A mixed receipt is useful as a known subtotal, not proof of the whole group's hit rate.
        hitRate = if (cache.size == group.size && eligibleInput > 0 && hits != null)
            hits.toDouble() / eligibleInput else null,
        settledMicros = estimates.takeIf { it.isNotEmpty() }
            ?.fold(BigDecimal.ZERO) { total, row -> total + BigDecimal.valueOf(requireNotNull(row.estimate)) },
        settled = estimates.size,
        unpriced = group.count { it.status == "未定价" || it.status == "费率待核" || (it.unresolved && it.price == null) },
        pending = group.size - estimates.size,
    )
}
