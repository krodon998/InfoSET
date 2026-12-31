package me.rerere.rikkahub.data.repository

/** A paused MODEL_DISPATCH fence concerns its current, not-yet-prepared page. Completed
 * proposals outside that exact page can still be resolved locally. Never infer the scope
 * of an uncertain Room write or a ledger attempt; those remain indivisible. */
internal fun ReviewProgress.allowsLocalPendingAction(atomIds: Set<String>, completedOnly: Boolean = true): Boolean {
    if (atomIds.isEmpty() || !(done || paused) || pauseRequested || scopedLedgerHold != null ||
        atomIds.any { it in uncertainRoomIds || it in outputDeferredIds }) return false
    if (uncertainWork == null) return true
    if (uncertainWork != ReviewUncertainWork.MODEL_DISPATCH || !paused || prepared != null) return false
    val unresolved = batch.toSet()
    if (unresolved.isEmpty() || atomIds.any { it in unresolved || it in carryIds }) return false
    return !completedOnly || atomIds.all { it in ids.take(processedStart) }
}

internal fun GalaxyReviews.allowsLocalPendingAction(report: ReviewProgress, atomIds: Set<String>,
    completedOnly: Boolean = true): Boolean =
    report.allowsLocalPendingAction(atomIds, completedOnly) &&
        GalaxyReviews.activity.value.keys.none { it.startsWith(name + "/") }
