package me.rerere.rikkahub.service

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.model.Conversation

// A queued user message has priority at either automatic compression boundary.
internal fun canAutoCompress(
    paused: Boolean,
    hasQueuedMessages: Boolean,
    awaitingApproval: Boolean,
    continuingTools: Boolean = false,
    alreadyCompressed: Boolean = false,
): Boolean = !paused && !hasQueuedMessages && !awaitingApproval && !continuingTools && !alreadyCompressed

internal fun shouldCompressHistory(
    hot: Int,
    actual: Int?,
    window: Int?,
    budget: Int?,
    manualLimit: Int? = null,
): Boolean {
    if (hot <= 0) return false
    // The economy trigger and model percentage are defaults for automatic sizing only.
    // A raw tool transcript can be much larger than the request that was actually sent.
    if (manualLimit == null && budget != null && hot >= budget) return true
    val threshold = manualLimit ?: window ?: return false
    val used = actual?.takeIf { it > 0 } ?: hot
    // Rewriting a tiny dialogue cannot reduce a large stable prefix, schemas or retrieved evidence.
    return used >= threshold && hot >= threshold / 4
}

/** Same hard window/output reservation and task cap as the actual chat composer. */
internal fun compressionContextLimit(
    requestedBudget: Int,
    modelContext: Int,
    outputLimit: Int?,
    taskInputLimit: Int?,
): Int {
    val hard = me.rerere.rikkahub.data.model.availableContextTokens(requestedBudget, modelContext, outputLimit)
    return minOf(hard, taskInputLimit ?: hard)
}

/** Start a manual-window checkpoint with room for the next live turns. */
internal fun proactiveCompressionThreshold(limit: Int, headroomTokens: Int? = null): Int =
    if (headroomTokens == null) (limit.toLong() * 3L / 4L).toInt()
    else (limit - headroomTokens.coerceAtLeast(0)).coerceAtLeast(minOf(limit, 1_024))

/** Zero compresses the entire committed old segment; positive values retain whole user turns. */
internal fun proactiveCompressionKeepRecent(messages: List<UIMessage>, requested: Int = 6): Int? {
    val checkpoint = messages.indexOfLast { it.isContextCheckpoint && !it.isPermanentlyDeleted }
    if (requested == 0) {
        // The compression lease binds this source snapshot, not future messages.
        // Pending tools are still blocked at execution and new tail nodes stay untouched.
        return 0.takeIf { messages.drop(checkpoint + 1).any { !it.isPermanentlyDeleted && !it.isContextCheckpoint } }
    }
    val boundary = (messages.size - requested.coerceAtLeast(2) downTo checkpoint + 2)
        .firstOrNull { messages.getOrNull(it)?.let { message -> message.role == MessageRole.USER && !message.isContextCheckpoint && !message.isPermanentlyDeleted } == true } ?: return null
    return messages.size - boundary
}

/** Snapshot comparison covers original nodes, selected variants, owner, segment, and old checkpoint. */
internal fun compressionPrefixMatches(source: Conversation, current: Conversation, end: Int): Boolean =
    source.id == current.id &&
        source.assistantId == current.assistantId &&
        source.config?.activeSegmentId == current.config?.activeSegmentId &&
        source.config?.chatModelId == current.config?.chatModelId &&
        source.config?.windowTokenBudget == current.config?.windowTokenBudget &&
        source.config?.contextMode == current.config?.contextMode &&
        source.config?.timelineId == current.config?.timelineId &&
        source.config?.forkOrigin == current.config?.forkOrigin &&
        source.config?.branchJoin == current.config?.branchJoin &&
        source.config?.projectContext == current.config?.projectContext &&
        source.config?.workspaceId == current.config?.workspaceId &&
        source.config?.mcpServers == current.config?.mcpServers &&
        source.modeInjectionIds == current.modeInjectionIds &&
        source.lorebookIds == current.lorebookIds &&
        current.messageNodes.size >= end &&
        current.messageNodes.take(end) == source.messageNodes.take(end)
