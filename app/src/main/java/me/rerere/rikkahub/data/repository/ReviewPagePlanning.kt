package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.JsonPrimitive
import me.rerere.rikkahub.data.ai.ContextComposer
import me.rerere.rikkahub.data.ai.MAX_ATOM_EVIDENCE
import me.rerere.rikkahub.data.ai.reviewEvidence
import me.rerere.rikkahub.data.model.MemoryAtom

private const val LEGACY_REVIEW_ROWS = 16
private const val LEGACY_REVIEW_MATERIAL = 12_500L
private const val REVIEW_MAX_ROWS = 64
private const val REVIEW_VARIABLE_INPUT_LIMIT = 32_768L
private const val REVIEW_SAFETY_TOKENS = 1_024L
// Reserve one long action (synthesis/rewrite) beyond the per-row kept/ledger/action envelope.
private const val REVIEW_ACTION_RESERVE = 1_536L
private const val REVIEW_ROW_OUTPUT = 192L

internal class ReviewPagePlanningException : IllegalStateException(
    "当前复核模型的上下文或输出预算不足，无法完整核对这一页。已保留原子与原话，请调整模型或复核配置后继续。"
)

/** All counts are conservative local estimates, never provider billing or exact tokenizer data. */
internal data class ReviewPageDemand(
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val legacyMaterial: Long = 0,
    val atoms: Int = 0,
) {
    operator fun plus(other: ReviewPageDemand) = ReviewPageDemand(inputTokens + other.inputTokens,
        outputTokens + other.outputTokens, legacyMaterial + other.legacyMaterial, atoms + other.atoms)
}

/** Actual eligible route limits, using the weakest reachable candidate. The old no-argument
 * planner remains compatible. Route-aware callers reserve fixed prompt/catalog/reference input
 * and the full planned visible output ahead of sending, never discard an atom to fit.
 */
internal data class ReviewPageBudget private constructor(
    val contextTokens: Int?,
    val outputTokens: Int?,
    val fixedInputTokens: Int,
    val maxAtoms: Int,
    val legacyMaterialLimit: Long?,
) {
    companion object {
        fun legacy() = ReviewPageBudget(null, null, 0, LEGACY_REVIEW_ROWS, LEGACY_REVIEW_MATERIAL)

        fun fromModels(models: List<Pair<Int, Int?>>, fixedInputTokens: Int): ReviewPageBudget {
            // Unknown metadata must not be used to enlarge a page; conservatively
            // fall back to the legacy row and character ceiling as well.
            val known = models.isNotEmpty() && models.all { it.first > 0 && (it.second ?: 0) > 0 }
            val context = models.minOfOrNull { it.first.takeIf { n -> n > 0 } ?: 32_768 } ?: 32_768
            val output = minOf(models.minOfOrNull { it.second?.takeIf { n -> n > 0 } ?: 4_096 } ?: 4_096,
                16_384, context / 2)
            return ReviewPageBudget(context, output, fixedInputTokens.coerceAtLeast(0),
                if (known) REVIEW_MAX_ROWS else LEGACY_REVIEW_ROWS, if (known) null else LEGACY_REVIEW_MATERIAL)
        }
    }

    fun fits(demand: ReviewPageDemand): Boolean {
        if (demand.atoms !in 0..maxAtoms || demand.inputTokens < 0 || demand.outputTokens < 0 ||
            demand.legacyMaterial < 0 || legacyMaterialLimit?.let { demand.legacyMaterial > it } == true) return false
        val context = contextTokens ?: return true
        val output = outputTokens ?: return false
        return demand.inputTokens <= minOf(REVIEW_VARIABLE_INPUT_LIMIT, context.toLong() / 2) &&
            demand.outputTokens + REVIEW_ACTION_RESERVE <= output &&
            fixedInputTokens.toLong() + demand.inputTokens + output + REVIEW_SAFETY_TOKENS <= context
    }

    fun requireFits(demand: ReviewPageDemand) {
        if (!fits(demand)) throw ReviewPagePlanningException()
    }

    /** Recheck the actual assembled messages on the actual runtime route; the preplan
     * fixed estimate may have changed because reference, lineage or prompt changed.
     */
    fun requireOutboundFits(actualInputTokens: Int, demand: ReviewPageDemand) {
        requireFits(demand)
        val context = contextTokens ?: return
        val output = outputTokens ?: throw ReviewPagePlanningException()
        if (actualInputTokens < 0 || actualInputTokens.toLong() + output + REVIEW_SAFETY_TOKENS > context)
            throw ReviewPagePlanningException()
    }
}

internal fun reviewPageDemand(atom: MemoryAtom, recoveredEvidence: String? = null, evidenceClock: kotlinx.serialization.json.JsonArray? = null): ReviewPageDemand {
    // Match galaxyAuditInput's complete statement and other bounded fields. Count JSON escaping rather than
    // relying on the plain-text length; fixed skeleton accounts for field names/ordinals.
    val tokens = listOf(atom.statement, recoveredEvidence ?: atom.reviewEvidence().orEmpty(), atom.topic.orEmpty().take(60),
        atom.tags.joinToString().take(160), atom.event.orEmpty().take(80), atom.people.joinToString("、").take(160),
        atom.place.orEmpty().take(80), evidenceClock?.toString().orEmpty()).sumOf { ContextComposer.estimateTextTokens(JsonPrimitive(it).toString()).toLong() }
    return ReviewPageDemand(tokens + 128L, REVIEW_ROW_OUTPUT,
        atom.statement.length.toLong() + (recoveredEvidence?.length ?: minOf(MAX_ATOM_EVIDENCE, atom.sourceExcerpt.orEmpty().length)) + (evidenceClock?.toString()?.length ?: 0) + 640L, 1)
}

internal fun reviewPageDemand(rows: Iterable<MemoryAtom>, recoveredEvidence: Map<String, String> = emptyMap(), evidenceClocks: Map<String, kotlinx.serialization.json.JsonArray> = emptyMap()): ReviewPageDemand =
    rows.fold(ReviewPageDemand()) { total, atom -> total + reviewPageDemand(atom, recoveredEvidence[atom.id], evidenceClocks[atom.id]) }

/** Consecutive page validation preserves order and eligible neighbour pairs, within
 * the same shared per-row demand and per-route budget. No source splitting or silent skip.
 */
internal fun planConsecutiveReviewPages(rows: List<MemoryAtom>, budget: ReviewPageBudget = ReviewPageBudget.legacy(),
    keepPair: (MemoryAtom, MemoryAtom) -> Boolean = { _, _ -> false }): List<List<MemoryAtom>> {
    val selected = rows.distinctBy { it.id }
    val demands = selected.map { reviewPageDemand(it) }
    demands.forEach(budget::requireFits)
    return buildList {
        var page = mutableListOf<MemoryAtom>()
        var cost = ReviewPageDemand()
        var index = 0
        fun flush() {
            if (page.isNotEmpty()) add(page)
            page = mutableListOf()
            cost = ReviewPageDemand()
        }
        while (index < selected.size) {
            val first = selected[index]
            var demand = demands[index++]
            val group = mutableListOf(first)
            if (index < selected.size && first.memoryId == selected[index].memoryId &&
                budget.fits(demand + demands[index]) && keepPair(first, selected[index])) {
                group += selected[index]
                demand += demands[index++]
            }
            if (page.isNotEmpty() && (page.first().memoryId != first.memoryId || !budget.fits(cost + demand))) flush()
            page += group
            cost += demand
        }
        flush()
    }
}
