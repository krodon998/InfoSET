package me.rerere.rikkahub.data.runtime

import java.math.BigDecimal

/** Preview only. MemoryMeter.reserve is the authoritative, locked check before every send. */
internal data class FullReviewBudget(val label: String, val canStart: Boolean)

internal fun fullReviewBudget(spending: MemorySpending?, day: String, configuredRoutes: Set<String>): FullReviewBudget {
    val state = spending ?: return FullReviewBudget("正在读取本机记忆费用记录，尚未发出请求。", false)
    val limits = state.limits
    if (limits.paused) return FullReviewBudget("记忆模型请求已暂停，未发出请求。", false)
    if (!limits.anyCeiling) return FullReviewBudget("未设置每日或本轮跨日上限。本轮会使用模型，费用不会按金额自动停发。", true)
    val lanes = buildList {
        if (limits.enabled) add(Triple("今日预算", limits.daily, state.charges.filter { it.day == day || it.unresolved }))
        limits.roundId?.let { round -> add(Triple("本轮跨日总预算", limits.roundCeiling, state.charges.filter { it.roundId == round || it.unresolved })) }
    }
    if (lanes.any { (_, _, rows) -> rows.any { it.counted == null } }) return FullReviewBudget(
        "有未定价的记忆请求，暂不能算剩余额度。请先在费用设置核账。", false)
    fun yuan(value: Long) = BigDecimal.valueOf(value, 6).stripTrailingZeros().toPlainString()
    var remaining = Long.MAX_VALUE
    val balance = lanes.joinToString("；") { (label, ceiling, rows) ->
        val net = rows.fold(ceiling) { left, row -> left - minOf(left, requireNotNull(row.counted).coerceAtLeast(0)) }
        remaining = minOf(remaining, net)
        label + "尚余 ¥" + yuan(net) + " / ¥" + yuan(ceiling)
    } + "（含未结预留）。"
    return when {
        remaining <= 0 -> FullReviewBudget(balance + "额度已用完，不发送。", false)
        configuredRoutes.isEmpty() -> FullReviewBudget(balance + "未找到可用的星系整理模型。", false)
        configuredRoutes.any { key -> limits.prices[key]?.valid() != true } ->
            FullReviewBudget(balance + "星系整理有未定价的候选模型，请先核对单价。", false)
        else -> FullReviewBudget(balance + "下一次预留不足时会停止，不是整轮报价。", true)
    }
}
