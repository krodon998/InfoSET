package me.rerere.rikkahub.service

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
