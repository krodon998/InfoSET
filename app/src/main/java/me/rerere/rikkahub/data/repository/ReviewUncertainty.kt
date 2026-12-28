package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable

@Serializable
internal enum class ReviewUncertainWork { MODEL_DISPATCH, ROOM_APPLY }

internal fun ReviewProgress.markUncertain(work: ReviewUncertainWork): ReviewProgress {
    check(!paused && !done && uncertainWork == null && completed < total)
    return copy(uncertainWork = work)
}

internal fun ReviewProgress.pauseForUncertain(): ReviewProgress {
    val message = when (requireNotNull(uncertainWork)) {
        ReviewUncertainWork.MODEL_DISPATCH -> "上次模型请求可能已经发送或计费，未保存完整候选。不会自动重发。"
        ReviewUncertainWork.ROOM_APPLY -> "上次本地写入的回执未能确认，可能已有改动。不会自动再次写入。"
    }
    return pauseWith(message)
}

/** Only a deliberate user choice may re-dispatch an ambiguously paid request. */
internal fun ReviewProgress.confirmUncertainModelRetry(): ReviewProgress {
    check(paused && uncertainWork == ReviewUncertainWork.MODEL_DISPATCH && prepared == null)
    return copy(paused = false, failure = "", pauseRequested = false, uncertainWork = null,
        generation = generation + 1)
}

/** User deliberately leaves this ambiguous page unresolved. No automatic replay,
 * no claim of success, no ledger publication from that uncertain scope. */
internal fun ReviewProgress.deferUncertainPage(): ReviewProgress {
    check(paused && uncertainWork != null && completed < total && batch.isNotEmpty())
    val ids = batch.toSet()
    val live = copy(paused = false, failure = "", pauseRequested = false,
        uncertainWork = null, pendingPreparationMillis = null, generation = generation + 1)
    return live.advance(completed, emptyList(), batch.size).copy(
        outputDeferredIds = outputDeferredIds + ids,
        uncertainRoomIds = if (uncertainWork == ReviewUncertainWork.ROOM_APPLY) uncertainRoomIds + ids else uncertainRoomIds,
        verified = verified - ids,
        retainedReasons = retainedReasons - ids,
        ledgerIds = ledgerIds.take(ledgerCursor) + ledgerIds.drop(ledgerCursor).filterNot(ids::contains),
        globalDecisionDeferred = true,
    )
}


// A FULL page has exactly one generateText. Only typed local preflight/budget
// exceptions raised before provider I/O may release its pre-dispatch fence.
// Never infer this from timeout text or an HTTP/network exception. Older
// incremental implementations can already have charged a prior subrequest.
internal fun ReviewProgress.pauseAfterDispatchFailure(reason: String, definitelyUnsent: Boolean): ReviewProgress =
    if (fullReview && definitelyUnsent && uncertainWork == ReviewUncertainWork.MODEL_DISPATCH && prepared == null)
        copy(uncertainWork = null).pauseWith(reason)
    else if (uncertainWork != null) pauseForUncertain() else pauseWith(reason)

// Ephemeral, strictly local to one execute(page). A revision changed by
// another writer never becomes a new grant; act still compares to live Room.
internal class ReviewTransferRevisions {
    private val own = mutableMapOf<String, Pair<Int,Int>>()
    fun afterCommit(id: String, from: Int, to: Int) {
        val previous = own[id]
        if (to > from && (previous == null || previous.second == from))
            own[id] = (previous?.first ?: from) to to
    }
    fun rebase(note: ReviewNote): ReviewNote {
        fun advance(id: String?, expected: Int?): Int? = id?.let(own::get)
            ?.takeIf { it.first == expected }?.second ?: expected
        return note.copy(destinationVersion = advance(note.destination, note.destinationVersion),
            moveFromRevision = advance(note.moveFromId, note.moveFromRevision))
    }
}
