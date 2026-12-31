package me.rerere.rikkahub.data.repository

internal fun ReviewChange.historyAffectedAtomIds(): Set<String> =
    priorProofs.keys + atomId + splitChildIds

/** Do not invalidate a report merely because it shares a library or a galaxy
 * title: only exact previously selected/verified/ledger member IDs count. */
internal fun ReviewProgress.historyOverlap(affected: Set<String>): Set<String> {
    val owned = ids.toSet() + frozenMembers.keys + versions.keys + ledgerIds +
        notes.flatMap { it.allIds } + prepared.orEmpty().flatMap { it.allIds }
    return affected.intersect(owned)
}

internal fun ReviewProgress.invalidateFromPastUndo(affected: Set<String>): ReviewProgress {
    val changed = historyOverlap(affected) - historyInvalidatedIds
    if (changed.isEmpty()) return this
    val keptLedger = ledgerIds.filterNot { it in changed }
    val cursor = ledgerIds.take(ledgerCursor).count { it !in changed }
    val lostVerified = ledgerIds.take(ledgerCursor).count { it in changed }
    val intact = if (pendingNoChange?.retained?.keys?.any(changed::contains) == true) invalidatePendingNoChange() else this
    return intact.copy(
        historyInvalidatedIds = historyInvalidatedIds + changed,
        verified = intact.verified - changed,
        versions = versions - changed,
        stamps = stamps - changed,
        originalStamps = originalStamps - changed,
        provenOrigins = provenOrigins - changed,
        retainedReasons = intact.retainedReasons - changed,
        notes = notes.filterNot { note -> note.allIds.any(changed::contains) },
        prepared = intact.prepared?.filterNot { note -> note.allIds.any(changed::contains) },
        carryIds = intact.carryIds.filterNot(changed::contains),
        nextPassAnchors = nextPassAnchors - changed,
        humanPages = humanPages.filterNot { page -> page.ids.any(changed::contains) },
        ledgerIds = keptLedger,
        ledgerCursor = cursor,
        ledgerVerifiedCount = (ledgerVerifiedCount - lostVerified).coerceIn(0, keptLedger.size),
        globalDecisionDeferred = true,
        // A paused run remains paused; a completed run remains historical.
        // No queued work or new authorization follows this local undo.
        generation = generation + 1,
        editGeneration = editGeneration + 1,
    )
}
