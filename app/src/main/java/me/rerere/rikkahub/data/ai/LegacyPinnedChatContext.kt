package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.RecallPreferences
import me.rerere.rikkahub.data.repository.memoryId

/** Legacy markdown remains stored; automatic prompt exposure is controlled by recall and slot settings. */
internal fun selectLegacyChatFiles(
    files: List<MemoryFile>,
    recall: RecallPreferences,
    budget: Int,
    intent: RecallIntent,
    minimalMode: Boolean,
    isProjection: (String) -> Boolean,
): List<MemoryFile> {
    if (!recall.includeSegments || budget <= 0 || minimalMode || intent.declinesMemory) return emptyList()
    return files.filter { file ->
        !isProjection(file.path) &&
            !intent.sensitive(file.path) && !intent.sensitive(file.content) &&
            (file.path == MemoryFile.PROFILE_PATH || file.path == MemoryFile.PREFERENCES_PATH ||
                (!intent.quiet && !intent.short && intent.relevance(file.description) > 0.0))
    }
}

internal data class PinnedContextExcerpt(
    val content: String,
    val trimmedFromTokens: Int?,
)

/** Preserve complete paragraphs or omit them; do not chop a condition/negation in half. */
internal fun MemoryFile.pinnedChatExcerpt(
    recallBudget: Int,
    slotLimit: Int?,
    wrapper: String,
): PinnedContextExcerpt? {
    // Two pinned files share the budget. Explicit slot limits can lower the default or
    // deliberately increase it within the overall authorized recall budget.
    val limit = minOf(recallBudget / 2, slotLimit ?: 1024)
    val available = limit - ContextComposer.estimateTextTokens("<$wrapper>\n\n</$wrapper>") - 4
    if (available <= 0) return null
    val original = ContextComposer.estimateTextTokens(content)
    if (original <= available) return PinnedContextExcerpt(content, null)
    val marker = "\n\n[Only a local-file excerpt; omitted content remains in the source file.]"
    val candidates = editableBody.split(Regex("\\r?\\n[ \\t]*\\r?\\n")).map(String::trim)
    val chosen = mutableListOf<String>()
    // Take a prefix of complete blocks rather than selecting unrelated trailing clauses.
    for (paragraph in candidates) {
        if (paragraph.isBlank()) continue
        val proposed = (chosen + paragraph).joinToString("\n\n") + marker
        if (ContextComposer.estimateTextTokens(proposed) > available) break
        chosen += paragraph
    }
    if (chosen.isEmpty()) return null
    return PinnedContextExcerpt(chosen.joinToString("\n\n") + marker, original)
}

/** Cached/selected evidence has no authority of its own. Any changed recall choice
 * starts a fresh selection on the next user turn rather than leaking a stale one. */
internal fun permitsCapturedRecall(snapshot: Assistant, live: Assistant?, minimal: Boolean): Boolean =
    !minimal && snapshot.enableMemory && live != null && live.enableMemory &&
        live.memoryId == snapshot.memoryId && live.recallPolicy == snapshot.recallPolicy &&
        live.contextRecallTokenBudget == snapshot.contextRecallTokenBudget &&
        live.recallPolicy.current.budget(live.contextRecallTokenBudget) > 0
