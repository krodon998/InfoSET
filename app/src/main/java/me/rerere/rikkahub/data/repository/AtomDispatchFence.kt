package me.rerere.rikkahub.data.repository

import kotlinx.serialization.Serializable

/** Encrypted cursor marker; contains no raw conversation text or model response. */
@Serializable
internal data class AtomDispatchFence(val token: String, val basis: String)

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
        status = "上次模型请求可能已经发送或计费，未保存完整结果。不会自动重发。")
}

internal fun AtomCursor.confirmExtractionRetry(): AtomCursor {
    check(paused && extractionDispatch != null)
    return copy(paused = false, pauseRequested = false, extractionDispatch = null, status = "等待开始")
}

internal fun AtomCursor.skipUncertainExtraction(read: AtomRead, anchor: String?): AtomCursor {
    check(paused && extractionDispatch?.basis == read.dispatchBasis(this))
    val page = read.page
    return copy(position = page.end, offset = page.offset, partialStamp = page.partialStamp,
        batchEnd = if (page.finishedBatch) 0 else page.batchEnd,
        batchNumber = batchNumber + if (page.finishedBatch) 1 else 0, anchor = anchor,
        paused = false, pauseRequested = false, extractionDispatch = null,
        workHandoff = null, suppressPrior = true, deferredExtractionPages = deferredExtractionPages + 1,
        status = "本批留待复核")
}
