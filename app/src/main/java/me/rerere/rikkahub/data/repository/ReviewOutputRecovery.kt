package me.rerere.rikkahub.data.repository

/** Only an explicit provider length receipt with positive reported completion usage
 * can authorize a new smaller paid page. No inferred limit, empty successful response,
 * rejection, unknown finish reason or failed parser permits automatic redispatch. */
internal fun reviewLengthMaySplit(reason: String?, completionTokens: Int?): Boolean =
    (completionTokens ?: 0) > 0 && reason?.trim()?.lowercase()?.removePrefix("incomplete:") in
        setOf("length", "max_tokens", "max_output_tokens")

/** Recover only an unprepared FULL page whose immutable consent covers every entry.
 * No other failure should use this helper. Never replay a completed prefix. */
internal fun ReviewProgress.recoverOutputPage(): ReviewProgress? {
    if (!fullReview || paused || done || uncertainWork != null || prepared != null || pendingPreparationMillis != null ||
        bindingLedger || readyForDecision || completed >= total) return null
    val page = batch
    if (page.isEmpty() || page.any { it !in frozenMembers }) return null
    // Every retry strictly reduces the active page, or defers a singleton.
    // The finite frozen split tree, not a library-wide fixed counter, bounds work.
    // Normal per-request and round spending limits still apply.
    val attempted = copy(outputRecoveryAttempts = outputRecoveryAttempts + 1,
        // Invalidate every stale WorkManager invocation for the former page,
        // even when completed and the ledger/decision cursors did not move.
        generation = generation + 1)
    if (page.size > 1) {
        val midpoint = processedStart + page.size / 2
        val boundaries = pageEnds.toMutableList().apply { add(completed, midpoint) }
        return attempted.copy(pageEnds = boundaries)
    }
    val id = page.single()
    // A singleton without a valid output has no disposition to apply.
    // Leave the memory and source proofs untouched; only retire this queue
    // item into an explicit deferred set, never claim it was verified.
    return attempted.advance(completed, emptyList(), 1).copy(
        outputDeferredIds = outputDeferredIds + id,
        verified = verified - id,
        retainedReasons = retainedReasons - id,
        ledgerIds = ledgerIds.take(ledgerCursor) + ledgerIds.drop(ledgerCursor).filterNot { it == id },
        // Do not publish a global or partial ledger as though this review was complete.
        globalDecisionDeferred = true,
    )
}
