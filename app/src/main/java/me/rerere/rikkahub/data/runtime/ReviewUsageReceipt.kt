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

// Copy only the already selected receipt(s): never raw bodies, model/provider IDs,
// task/run IDs, account, timestamps, or unknown arbitrary status strings.
internal fun memoryRequestDiagnostics(rows: List<MemoryCharge>): String? {
    if (rows.isEmpty()) return null
    val ordered = rows.takeLast(100)
    fun stage(value: String) = value.takeIf { it in setOf("星系复核", "星系账本", "总决策", "做梦",
        "漂流归类", "原子提取", "对话批量提取", "提取", "整理", "向量", "星系命名", "记忆片段重写") } ?: "其他记忆任务"
    fun tokens(n: Int?) = n?.takeIf { it >= 0 }?.toString() ?: "未报告"
    return buildString {
        appendLine("InfoSET 记忆请求诊断（仅收据与本地前缀比较，不含正文、账户、请求头或 ID）")
        if (rows.size > ordered.size) appendLine("最近 ${ordered.size}/${rows.size} 笔")
        ordered.forEachIndexed { index, row ->
            if (index > 0) appendLine()
            val read = row.cacheReadReported ?: row.cacheEvidenceComplete
            val hits = row.hits?.takeIf { read == true && row.input != null && it in 0..row.input }
            val writes = row.writeTotal?.takeIf { row.cacheWriteReported == true && it >= 0 }
            val split = writes != null && row.writes30m != null && row.writes12h != null &&
                row.writes30m >= 0 && row.writes12h >= 0 && row.writes30m.toLong() + row.writes12h == writes.toLong()
            appendLine("${rows.size - ordered.size + index + 1}. ${stage(row.stage)}")
            appendLine("输入/输出：${tokens(row.input)}/${tokens(row.output)}；Cache read: ${tokens(hits)}；Cache write: ${tokens(writes)}")
            if (split) appendLine("30m 写入：${row.writes30m}；12h 写入：${row.writes12h}")
            val tier = row.serviceTier?.takeIf { it in setOf("default", "standard", "flex", "priority", "batch", "auto") }
            if (tier != null) appendLine("实际服务层级：$tier")
            val wire = row.wireDiagnostic?.safe()
            if (wire == null) appendLine("前缀：未观测（旧记录或不支持的路由）")
            else {
                appendLine("接口/缓存选项/关系：${wire.route}/${wire.cacheMode}/${wire.relation}")
                appendLine("相同字符/前次/本次：${tokens(wire.commonChars)}/${tokens(wire.priorChars)}/${tokens(wire.currentChars)}")
                appendLine("首差：${wire.firstDifference ?: "未观测"}；工具相同：${wire.sameTools?.toString() ?: "未观测"}；采样上限：${wire.sampleLimited}；边界：${wire.boundary}")
            }
        }
    }.trimEnd()
}

internal fun scopedReviewRequestDiagnostic(state: MemorySpending, verifiedRun: String): String? {
    val key = reviewChargeKey(verifiedRun) ?: return null
    return memoryRequestDiagnostics(state.charges.filter { it.task == key })
}
