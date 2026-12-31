package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState

/** Aggregate-only startup receipt. Excluded IDs, text and provenance never
 * enter the frozen model scope, a prompt, or a reviewable candidate. */
@Serializable
internal data class ReviewStartBreakdown(
    val requested: Int = 0,
    val outsideScope: Int = 0,
    val unauthorized: Int = 0,
    val protectedCount: Int = 0,
    val ineligible: Int = 0,
    val tombstoned: Int = 0,
    val unsupportedSource: Int = 0,
    val textFiltered: Int = 0,
    val markdownProjection: Int = 0,
) {
    val excluded: Int get() = outsideScope + unauthorized + protectedCount + ineligible
}

internal data class ReviewStartSelection(val candidates: List<MemoryAtom>, val breakdown: ReviewStartBreakdown)

/** Exactly one disposition per unique row. Scope/authorization wins before
 * operational metadata so a protected private row cannot appear eligible. */
internal fun fullReviewStartSelection(page: List<MemoryAtom>, library: String, source: String, whole: Boolean,
    memberships: Map<String, Collection<String>>, openHomes: Set<String>, scoped: Set<String>, archived: Set<String>,
    guard: RecallIntent): ReviewStartSelection {
    val rows = page.distinctBy { it.id }
    val candidates = mutableListOf<MemoryAtom>()
    var outside = 0; var unauthorized = 0; var protectedCount = 0; var ineligible = 0
    var tombstoned = 0; var unsupportedSource = 0; var textFiltered = 0; var markdownProjection = 0
    for (atom in rows) {
        val homes = memberships[atom.id].orEmpty()
        when {
            atom.memoryId != library || !whole && source !in homes -> outside++
            atom.id in scoped || atom.id in archived || guard.personal(atom) || guard.maintenanceRestricted(atom) -> unauthorized++
            homes.any { it !in openHomes } || atom.pinned || atom.negativeFeedbackCount > atom.positiveFeedbackCount -> protectedCount++
            atom.state == MemoryAtomState.TOMBSTONED -> { tombstoned++; ineligible++ }
            atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE -> { markdownProjection++; ineligible++ }
            atom.sourceKind !in setOf(AtomicMemoryRepository.CHAT_SOURCE, "MANUAL") -> { unsupportedSource++; ineligible++ }
            !atom.reviewable() -> { textFiltered++; ineligible++ }
            else -> candidates += atom
        }
    }
    val counts = ReviewStartBreakdown(rows.size, outside, unauthorized, protectedCount, ineligible,
        tombstoned, unsupportedSource, textFiltered, markdownProjection)
    check(counts.excluded + candidates.size == counts.requested)
    return ReviewStartSelection(candidates, counts)
}
