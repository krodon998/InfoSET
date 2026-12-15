package me.rerere.rikkahub.service

// A queued user message has priority at either automatic compression boundary.
internal fun canAutoCompress(
    paused: Boolean,
    hasQueuedMessages: Boolean,
    awaitingApproval: Boolean,
    continuingTools: Boolean = false,
    alreadyCompressed: Boolean = false,
): Boolean = !paused && !hasQueuedMessages && !awaitingApproval && !continuingTools && !alreadyCompressed

internal fun shouldCompressHistory(hot: Int, actual: Int?, window: Int?, budget: Int?): Boolean {
    if (hot <= 0) return false
    if (budget != null && hot >= budget) return true
    // The provider also bills the stable prefix, schemas and retrieved evidence.
    // Rewriting a tiny dialogue cannot bring that prefix under the threshold.
    return window != null && (actual ?: hot) >= window && hot >= window / 4
}
