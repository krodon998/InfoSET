package me.rerere.rikkahub.data.repository

/** Only bounded local reason codes and counts are exposed; no atom IDs, statements or proposals. */
internal data class ReviewRetentionCategory(val label: String, val count: Int, val needsAttention: Boolean = false)

internal data class ReviewRetentionAudit(
    val categories: List<ReviewRetentionCategory>,
    val retainedAtoms: Int,
    val missingOriginals: Int,
    val pendingProposals: Int,
    val legacyAttempts: Int,
) {
    val visible: Boolean get() = categories.isNotEmpty() || retainedAtoms > 0 || missingOriginals > 0 || pendingProposals > 0 || legacyAttempts > 0
}

/** The persisted map contains the latest reason per atom, unlike stayedIndependent (attempts).
 * Unknown historical codes are counted without displaying arbitrary stored/model text.
 * No reason code confers permission to revisit or apply a rejected change.
 */
internal fun ReviewProgress.retentionAudit(): ReviewRetentionAudit? {
    if (!fullReview) return null
    val reasons = retainedReasons.values.groupingBy { it }.eachCount()
    val categories = buildList<ReviewRetentionCategory> {
        fun category(code: String, label: String, attention: Boolean = false) {
            reasons[code]?.takeIf { it > 0 }?.let { add(ReviewRetentionCategory(label, it, attention)) }
        }
        category("independent", "独立事件")
        category("different_subject", "主题不同")
        category("no_change", "无需修改")
        category("insufficient_evidence", "现有证据不足", true)
        category("conflict", "存在分歧", true)
        category("local_guard", "本机未执行（校验拦截或无实际变化）", true)
        val unknown = retainedReasons.size - sumOf { it.count }
        if (unknown > 0) add(ReviewRetentionCategory("未识别的保留原因", unknown, true))
        fun startup(count: Int, label: String) { if (count > 0) add(ReviewRetentionCategory(label, count, true)) }
        startup(startBreakdown.outsideScope, "初始范围外")
        startup(startBreakdown.unauthorized, "初始无权或私密")
        startup(startBreakdown.protectedCount, "初始受保护")
        startup(startBreakdown.ineligible, "初始不适合复核")
        startup(legacyLocatorOnlyCount, "来源可定位，但旧摘录不足以证实正文")
    }
    return ReviewRetentionAudit(categories, retainedReasons.size, unverifiableOriginals, notes.size,
        stayedIndependent.takeIf { retainedReasons.isEmpty() } ?: 0)
}
