package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable

/** Encrypted cursor marker; contains no raw conversation text or model response. */
@Serializable
internal data class AtomDispatchFence(val token: String, val basis: String, val reason: String = "")

internal fun AtomRead.dispatchBasis(cursor: AtomCursor): String = atomDigest(buildString {
    append(cursor.inputEpoch).append('/').append(from).append('/').append(page.end)
        .append('/').append(page.offset).append('/').append(page.batchEnd).append('/').append(page.partialStamp)
    marks.toSortedMap().forEach { (i, mark) ->
        append('\n').append(i).append('/').append(mark.id).append('/').append(mark.role)
            .append('/').append(mark.millis).append('/').append(mark.stamp)
    }
})

internal fun AtomCursor.pauseUncertainExtraction(): AtomCursor {
    check(extractionDispatch != null)
    return copy(paused = true, pauseRequested = false,
        status = if (semanticReceipt?.token == extractionDispatch.token)
            "首次提取已保存，语义核对可能中断；继续只恢复已有结果，不重复发送。"
        else (extractionDispatch.reason.ifBlank { "上次模型请求可能已经发送或计费，未保存完整结果。" }) + "不会自动重发。")
}

internal fun AtomCursor.confirmExtractionRetry(): AtomCursor {
    check(paused && extractionDispatch != null)
    semanticReceipt?.takeIf { it.token == extractionDispatch.token && it.basis == extractionDispatch.basis }?.let {
        return copy(paused = false, pauseRequested = false, semanticReceipt = it.copy(checking = false,
            checkIncomplete = it.checkIncomplete || it.checking), status = "恢复已返回结果")
    }
    return copy(paused = false, pauseRequested = false, extractionDispatch = null, semanticReceipt = null, confirmedResendBasis = extractionDispatch.basis, status = "等待开始")
}

internal fun AtomCursor.skipUncertainExtraction(read: AtomRead, anchor: String?): AtomCursor {
    check(paused && extractionDispatch?.basis == read.dispatchBasis(this))
    val page = read.page
    val fence = requireNotNull(extractionDispatch)
    val known = semanticReceipt
    if (known != null && known.token == fence.token && known.basis == fence.basis)
        return confirmExtractionRetry()
    // If the explicitly selected retry failed, leave its original page in
    // quarantine; never redirect the user's regular cursor back to this page.
    if (deferredReplay != null) return restoreDeferred(success = false)
    val frozen = AtomDeferredPage(fence.token, fence.basis, pagePosition().copy(batchEnd = page.batchEnd),
        read.from, page.examined, fence.reason)
    return copy(position = page.end, offset = page.offset, partialStamp = page.partialStamp,
        batchEnd = if (page.finishedBatch) 0 else page.batchEnd,
        batchNumber = batchNumber + if (page.finishedBatch) 1 else 0, anchor = anchor,
        paused = false, pauseRequested = false, extractionDispatch = null, semanticReceipt = null, confirmedResendBasis = null,
        workHandoff = null, suppressPrior = true, deferredPages = deferredPages + frozen,
        deferredExtractionPages = deferredExtractionPages + 1,
        status = "本批留待复核")
}

/** Only positions, proof fingerprints, failure category. Never store the raw page again. */
@Serializable internal data class AtomPagePosition(val position: Int, val anchor: String?, val offset: Int,
    val partialStamp: String?, val batchEnd: Int, val batchNumber: Int, val windowLimit: Int, val epoch: String)
@Serializable internal data class AtomDeferredPage(val id: String, val basis: String, val start: AtomPagePosition,
    val from: Int, val until: Int, val reason: String = "")
@Serializable internal data class AtomDeferredReplay(val pageId: String, val resume: AtomPagePosition,
    val originalStatus: String, val prepared: Boolean = false, val newPendingKeys: Set<String> = emptySet(),
    val countAuto: Int = 0, val countReview: Int = 0, val countInterpretation: Int = 0, val countSkipped: Int = 0)
internal fun AtomCursor.pagePosition() = AtomPagePosition(position, anchor, offset, partialStamp, batchEnd,
    batchNumber, windowLimit, inputEpoch)
private fun AtomCursor.at(p: AtomPagePosition) = copy(position = p.position, anchor = p.anchor,
    offset = p.offset, partialStamp = p.partialStamp, batchEnd = p.batchEnd, batchNumber = p.batchNumber,
    windowLimit = p.windowLimit, inputEpoch = p.epoch)
internal fun AtomCursor.beginDeferred(pageId: String): AtomCursor {
    check(paused && extractionDispatch == null && writing.isEmpty() && batchKey == null && idleBatch == null &&
        deferredReplay == null && !pauseRequested)
    val page = deferredPages.single { it.id == pageId }
    check(page.start.epoch == inputEpoch) { "来源版本已变化，不能重发这页旧内容" }
    return at(page.start).copy(paused = false, confirmedResendBasis = null, workHandoff = null, suppressPrior = true,
        deferredReplay = AtomDeferredReplay(pageId, pagePosition(), status), status = "等待复核所选页")
}
internal fun AtomCursor.restoreDeferred(success: Boolean): AtomCursor {
    val replay = requireNotNull(deferredReplay)
    check(writing.isEmpty() && batchKey == null)
    return at(replay.resume).copy(deferredReplay = null, paused = true, pauseRequested = false,
        extractionDispatch = null, semanticReceipt = null, confirmedResendBasis = null, workHandoff = null, suppressPrior = true, status = replay.originalStatus,
        deferredPages = if (success) deferredPages.filterNot { it.id == replay.pageId } else deferredPages,
        deferredExtractionPages = if (success) (deferredExtractionPages - 1).coerceAtLeast(0) else deferredExtractionPages)
}
internal class AtomExtractionIncomplete(val detail: String) : IllegalStateException(detail)

internal fun AtomCandidate.deferredKey() = proposalKey()
internal class AtomPreparedSourceRevoked : IllegalStateException("来源或读取权限已变化")
internal fun AtomCursor.rollbackDeferredInputs(): AtomCursor {
    val r = requireNotNull(deferredReplay)
    check(r.prepared)
    return copy(writing = emptyList(), batchKey = null, pending = pending.filterNot { it.deferredKey() in r.newPendingKeys },
        acceptedCount = (acceptedCount - r.countAuto).coerceAtLeast(0), reviewCount = (reviewCount - r.countReview).coerceAtLeast(0),
        interpretationReviewCount = (interpretationReviewCount - r.countInterpretation).coerceAtLeast(0),
        skipped = (skipped - r.countSkipped).coerceAtLeast(0)).restoreDeferred(false)
}
