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
