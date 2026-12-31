package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import androidx.compose.foundation.interaction.DragInteraction
import me.rerere.rikkahub.data.model.MessageNode
import kotlin.uuid.Uuid

internal class ReadingPosition(
    private val persist: (String?, String?, Int, Int?) -> Unit = { _, _, _, _ -> },
) {
    var message: String? = null
        private set
    var source: String? = null
        private set
    var offset = 0
        private set
    /** Absolute Y within the visible list rectangle, not its movable content padding. */
    var viewportY: Int? = null
        private set
    var recorded = false
        private set
    var lastRepair: String? = null
        private set

    // Read by PagingSource while its generation is invalidated off the UI thread.
    @Volatile
    var preferLatestRefresh: Boolean = true
        private set
    var motionGeneration by mutableStateOf(0L)
        private set
    fun markReading() {
        preferLatestRefresh = false
        motionGeneration++
    }
    var latestIntent by mutableStateOf(0L)
        private set
    fun requestLatest() {
        // An explicit new send / latest command supersedes any older
        // accessibility or gesture intent still awaiting a measured frame.
        pendingReaderScrolls = 0
        recordedIntentVersion = scrollIntentVersion
        record(null, null, 0)
        latestIntent++
        motionGeneration++
    }

    fun noteRepair(value: String) {
        lastRepair = value
    }

    fun record(message: String?, source: String?, offset: Int, viewportY: Int? = null) {
        preferLatestRefresh = message == null
        if (!recorded || this.message != message || this.source != source || this.offset != offset || this.viewportY != viewportY) {
            this.message = message
            this.source = source
            this.offset = offset
            this.viewportY = viewportY
            recorded = true
            persist(message, source, offset, viewportY)
        }
    }

    // A reader's explicit scroll can start and finish in one Compose snapshot.
    // Retain its intent across lifecycle/refresh until a real layout is recorded.
    var scrollIntentVersion by mutableStateOf(0L)
        private set
    var recordedIntentVersion = 0L
        private set
    var pendingReaderScrolls by mutableStateOf(0)
        private set
    fun beginReaderScroll() {
        markReading()
        scrollIntentVersion++
        pendingReaderScrolls++
    }
    fun endReaderScroll() {
        pendingReaderScrolls = (pendingReaderScrolls - 1).coerceAtLeast(0)
    }
    fun hasReaderIntent(): Boolean = pendingReaderScrolls > 0 ||
        scrollIntentVersion != recordedIntentVersion
    fun recordReaderIntent() {
        if (pendingReaderScrolls == 0) recordedIntentVersion = scrollIntentVersion
    }
}

// Lazy row offsets use the padded content origin. The reader sees the
// physical viewport, whose origin stays put even when the top bar remeasures.
internal fun readingViewportY(itemOffset: Int, viewportStartOffset: Int): Int =
    itemOffset - viewportStartOffset

internal fun readingScrollOffset(oldOffset: Int, viewportY: Int?, viewportStartOffset: Int): Int =
    viewportY?.let { -it - viewportStartOffset } ?: oldOffset

/** Numeric indices are valid only for the page projection in which they were
 * resolved. A later prepend can move a saved row by an entire page. */
internal data class ReadingRepairTarget(
    val firstPageRow: Uuid?,
    val lastPageRow: Uuid?,
    val index: Int,
    val viewportStartOffset: Int,
    val expectedOffset: Int,
)

/** snapshotFlow deduplicates equal values. Distinguish a newly measured layout
 * (or Paging generation) even when the intended saved message has not changed. */
internal class ReadingMeasurement(private val value: Any?) {
    override fun equals(other: Any?): Boolean =
        other is ReadingMeasurement && value === other.value
    override fun hashCode(): Int = System.identityHashCode(value)
}

internal data class ReadingRepairEvidence(
    val target: ReadingRepairTarget,
    val page: ReadingMeasurement,
    val layout: ReadingMeasurement,
    val firstIndex: Int,
    val firstOffset: Int,
    val measuredTargetOffset: Int?,
)

internal fun readingRepairEvidence(
    target: ReadingRepairTarget,
    page: Any?,
    layout: Any,
    firstIndex: Int,
    firstOffset: Int,
    measuredTargetOffset: Int?,
): ReadingRepairEvidence? =
    if (target.index >= 0 && measuredTargetOffset == target.expectedOffset) null
    else ReadingRepairEvidence(target, ReadingMeasurement(page), ReadingMeasurement(layout),
        firstIndex, firstOffset, measuredTargetOffset)

/** Bound repeated attempts for an unchanged page and geometry, not for the
 * whole route. A genuinely relocated target has a new per-projection budget,
 * with a hard ceiling for consecutive restoration attempts. */
internal class ReadingRepairBudget(private val maxRequests: Int = 3) {
    private var target: ReadingRepairTarget? = null
    private var requests = 0
    private var totalRequests = 0

    fun take(next: ReadingRepairTarget): Boolean {
        if (target != next) {
            target = next
            requests = 0
        }
        if (requests >= maxRequests || totalRequests >= maxRequests * 4) return false
        requests++
        totalRequests++
        return true
    }

    fun reset() {
        target = null
        requests = 0
        totalRequests = 0
    }
}

internal fun readingAnchorClamped(
    measured: Int?,
    expected: Int,
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
): Boolean = measured != null &&
    ((measured > expected && !canScrollForward) || (measured < expected && !canScrollBackward))

private data class ViewportUpdate(
    val message: String?,
    val source: String?,
    val offset: Int,
    val viewportY: Int? = null,
    val repair: ReadingRepairEvidence? = null,
)

internal val ReadingViewportEvidenceKey =
    androidx.compose.ui.semantics.SemanticsPropertyKey<() -> String>("ReadingViewportEvidence")

internal fun ReadingPosition.evidence(state: LazyListState): String {
    val view = state.layoutInfo
    return "savedMessage=$message savedSource=$source savedOffset=$offset savedY=$viewportY " +
        "firstIndex=${state.firstVisibleItemIndex} firstOffset=${state.firstVisibleItemScrollOffset} totalItems=${view.totalItemsCount} " +
        "viewportStart=${view.viewportStartOffset} beforePadding=${view.beforeContentPadding} repair=$lastRepair " +
        "visible=${view.visibleItemsInfo.map { it.key to it.offset }}"
}

/** A loaded page's footer is not the latest message unless Paging has reached
 * the chronological end of the archive. Empty/refreshing/failed pages never prove it. */
internal fun LazyPagingItems<MessageNode>?.hasNewestPage(): Boolean =
    this == null || (loadState.refresh is LoadState.NotLoading &&
        (loadState.append as? LoadState.NotLoading)?.endOfPaginationReached == true)

internal const val TimelineBottomKey = "ScrollBottomKey"
internal const val TimelinePageBoundaryKey = "TimelinePageBoundaryKey"
internal const val TimelineProvisionalTailKey = "TimelineProvisionalTailKey"

internal fun timelinePosition(historySize: Int, historyIndex: Int, tailIndex: Int, itemCount: Int): Int = when {
    historyIndex >= 0 -> historyIndex
    tailIndex >= 0 -> historySize + tailIndex
    else -> (itemCount - 1).coerceAtLeast(0)
}

internal fun timelineAnchorIndex(
    chatId: Uuid,
    source: Uuid,
    message: Uuid,
    history: List<MessageNode>,
    tail: List<MessageNode>,
): Int {
    val historyIndex = history.indexOfFirst {
        it.currentMessage.id == message && (it.sourceConversationId ?: chatId) == source
    }
    val tailIndex = if (historyIndex >= 0 || source != chatId) -1 else tail.indexOfFirst {
        it.currentMessage.id == message
    }
    if (historyIndex < 0 && tailIndex < 0) return -1
    return timelinePosition(history.size, historyIndex, tailIndex, history.size + tail.size)
}

/** A late layout of the same bubble can grow beyond the viewport without adding a row.
 * Preserve an explicit jump backwards (including accessibility scrollToItem) instead of
 * mistaking it for a resize. A different first row after a page load is expected. */
internal fun shouldRepinTimeline(
    countChanged: Boolean,
    parkedIndex: Int,
    parkedOffset: Int,
    firstIndex: Int,
    firstOffset: Int,
    // Index of the previously parked *message* in the new page. Index numbers
    // from different Paging generations cannot be compared directly.
    relocatedParkedIndex: Int? = null,
): Boolean {
    val reference = if (countChanged) relocatedParkedIndex ?: return true else parkedIndex
    return firstIndex > reference || (firstIndex == reference && firstOffset >= parkedOffset)
}

/** Remember a message, never the index of a page that might be evicted while paused. */
@Composable
internal fun RestoreChatViewport(
    chatId: Uuid,
    owner: Uuid,
    state: LazyListState,
    archive: LazyPagingItems<MessageNode>?,
    live: List<MessageNode>,
    memory: ReadingPosition,
    explicitJump: Boolean,
    routeActive: Boolean,
    followReflow: Boolean,
    initialKey: Int?,
    pageOf: suspend (Uuid, Uuid) -> Int?,
    loadPage: (Int?) -> Unit,
    initialized: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activityLifecycle = (androidx.activity.compose.LocalActivity.current as? androidx.lifecycle.LifecycleOwner)
        ?.lifecycle ?: lifecycle
    val entryState by lifecycle.currentStateFlow.collectAsState()
    val activityState by activityLifecycle.currentStateFlow.collectAsState()
    val active by rememberUpdatedState(routeActive)
    val nodes by rememberUpdatedState(live)
    val follow by rememberUpdatedState(followReflow)
    var message by rememberSaveable(chatId.toString()) { mutableStateOf(memory.message) }
    var origin by rememberSaveable(chatId.toString()) { mutableStateOf(memory.source) }
    var offset by rememberSaveable(chatId.toString()) { mutableStateOf(memory.offset) }
    var viewportY by rememberSaveable(chatId.toString()) { mutableStateOf(memory.viewportY) }

    var followJump by remember(chatId) { mutableStateOf(false) }
    LaunchedEffect(lifecycle, chatId, owner, state, archive, explicitJump, routeActive, memory.latestIntent) {
        // NavDisplay retains an outgoing entry during its transition. Its lifecycle can
        // still be STARTED while another axis is active; a transient layout must not
        // overwrite the saved viewport of the inactive chat.
        if (!routeActive) return@LaunchedEffect
        // A retained route may carry an older saveable than the conversation's host.
        if (memory.recorded) {
            message = memory.message
            origin = memory.source
            offset = memory.offset
            viewportY = memory.viewportY
        }
        if (explicitJump) {
            memory.markReading()
            followJump = true
            return@LaunchedEffect
        }
        // Start during the incoming route transition, before RESUMED reveals a stale first page.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Compose reports programmatic follow, IME and repair scrolls as
            // isScrollInProgress too. Only a real reader interaction may turn a
            // default latest opening into a remembered older-page anchor.
            var intentionalDrag by mutableStateOf(memory.hasReaderIntent())
            var readerMotionSinceRecord = memory.hasReaderIntent()
            fun readerMoved() = intentionalDrag || memory.hasReaderIntent()
            // A complete swipe can start and end between Room's refresh and its first layout.
            val watchDrag = launch(start = CoroutineStart.UNDISPATCHED) {
                state.interactionSource.interactions.collect {
                    if (it is DragInteraction.Start &&
                        (archive == null || archive.hasNewestPage() || !memory.preferLatestRefresh)) {
                        memory.markReading()
                        intentionalDrag = true
                        readerMotionSinceRecord = true
                    }
                }
            }
            // New timeline states already start at the tail. Do not post an eager
            // second jump before Paging has published the matching measured rows:
            // that pending request can overtake the reader's own first scroll.
            // The footer exists even before the first DB page. Never use it as proof of readiness.
            snapshotFlow {
                val rows = archive?.itemCount ?: nodes.size
                val ready = archive == null || archive.loadState.refresh is LoadState.NotLoading
                val newest = archive.hasNewestPage()
                memory.motionGeneration
                if (ready && archive != null && memory.preferLatestRefresh && !newest) {
                    // The provisional current window may be much smaller than
                    // the old Paging snapshot. Don't wait for those hidden old
                    // rows to measure before requesting the actual newest page.
                    rows > 0 && initialKey != Int.MAX_VALUE
                } else ready && (rows > 0 || nodes.isNotEmpty() || newest) &&
                    state.layoutInfo.totalItemsCount > rows && state.layoutInfo.visibleItemsInfo.isNotEmpty()
            }.first { it }
            val skipRestore = followJump || readerMoved()
            followJump = false
            val id = if (skipRestore) null else message?.let { Uuid.parse(it) }
            if (!skipRestore && id == null && !archive.hasNewestPage() && initialKey != Int.MAX_VALUE) {
                watchDrag.cancel()
                loadPage(Int.MAX_VALUE)
                return@repeatOnLifecycle
            }
            val source = origin?.let { Uuid.parse(it) } ?: chatId
            var found = false
            val initialBudget = ReadingRepairBudget()
            while (!skipRestore && !readerMoved()) {
                val snapshot = archive?.itemSnapshotList
                val page = snapshot?.items.orEmpty()
                val tail = if (archive == null) nodes else unifiedTail(page, nodes, archive.hasNewestPage())
                val index = if (id == null) -1 else timelineAnchorIndex(chatId, source, id, page, tail)
                found = index >= 0
                if (id != null && !found && archive != null) {
                    val key = pageOf(source, id)
                    if (readerMoved()) break
                    if (snapshot !== archive.itemSnapshotList) continue
                    // A deleted or hidden target must not strand the reader at the end
                    // of an old page. A null key opens the actual latest page.
                    if (key != initialKey) {
                        watchDrag.cancel()
                        loadPage(key)
                        return@repeatOnLifecycle
                    }
                }
                val row = if (found) page.getOrNull(index) ?: tail[index - page.size] else null
                // Snapshot readiness can resume synchronously while NavDisplay/IME is
                // still measuring. scrollToItem forces a nested measure in that case.
                // Schedule a position for the next lazy-list measure instead, then
                // acknowledge only a measured layout, never the requested index alone.
                val layoutBeforeRequest = state.layoutInfo
                if (row == null && !state.canScrollForward &&
                    archive.hasNewestPage() && layoutBeforeRequest.visibleItemsInfo.lastOrNull()?.key == TimelineBottomKey
                ) break // Already measured at the live end. No deferred jump remains to steal a scroll.
                val desiredOffset = readingScrollOffset(offset, viewportY, layoutBeforeRequest.viewportStartOffset)
                val measuredBefore = layoutBeforeRequest.visibleItemsInfo.firstOrNull {
                    it.size > 0 && row != null && (it.key == row.id || it.key == "archive-${row.sourceConversationId}-${row.id}")
                }
                if (found && measuredBefore?.offset == -desiredOffset) break
                val projection = ReadingRepairTarget(page.firstOrNull()?.id, page.lastOrNull()?.id,
                    if (found) index else -1, layoutBeforeRequest.viewportStartOffset, if (found) -desiredOffset else 0)
                if (!initialBudget.take(projection)) break
                memory.noteRepair("initial target=$projection first=${state.firstVisibleItemIndex}")
                state.requestScrollToItem(if (found) index else Int.MAX_VALUE / 2, if (found) desiredOffset else 0)
                // A prepend or same-size refresh can move the target between resolving
                // it and measuring it. Wake on any new nonempty measured layout; if
                // the requested key is absent, re-resolve instead of waiting forever.
                snapshotFlow {
                    val layout = state.layoutInfo
                    when {
                        readerMoved() -> true
                        archive != null && archive.loadState.refresh !is LoadState.NotLoading -> false
                        snapshot !== archive?.itemSnapshotList -> true
                        layout === layoutBeforeRequest -> false
                        else -> layout.visibleItemsInfo.any { it.size > 0 }
                    }
                }.first { it }
                if (snapshot === archive?.itemSnapshotList) {
                    val view = state.layoutInfo
                    val measured = view.visibleItemsInfo.firstOrNull {
                        it.size > 0 && row != null && (it.key == row.id || it.key == "archive-${row.sourceConversationId}-${row.id}")
                    }
                    if (!found) {
                        if (!state.canScrollForward && archive.hasNewestPage() && view.visibleItemsInfo.lastOrNull()?.key == TimelineBottomKey) break
                    } else {
                        val expected = -readingScrollOffset(offset, viewportY, view.viewportStartOffset)
                        if (measured?.offset == expected ||
                            readingAnchorClamped(measured?.offset, expected, state.canScrollBackward, state.canScrollForward)
                        ) break
                    }
                    // A new measure is only acknowledgement when it contains the
                    // saved key at the requested physical Y (or legitimate edge clamp).
                    continue
                }
            }
            initialized()
            if (skipRestore) readerMotionSinceRecord = true
            var intentional = found || skipRestore || readerMoved()
            var lastCount = state.layoutInfo.totalItemsCount
            var lastViewportStart = state.layoutInfo.viewportStartOffset
            var lastPage = archive?.itemSnapshotList?.items?.let { it.firstOrNull()?.id to it.lastOrNull()?.id }
            var lastNewest = archive.hasNewestPage()
            var lastSnapshot = archive?.itemSnapshotList
            var lastLive = nodes
            var waitingForReaderPage = false
            var verifyRestoredAnchor = found && id != null && !skipRestore
            val repairBudget = ReadingRepairBudget()
            snapshotFlow<ViewportUpdate?> {
                // The outgoing Activity can still measure after ON_PAUSE, and a
                // restored NavEntry can briefly START before its actual window.
                // Neither intermediate layout is a user's new reading position.
                if (!active || !activityState.isAtLeast(Lifecycle.State.RESUMED) ||
                    !entryState.isAtLeast(Lifecycle.State.RESUMED) || waitingForReaderPage
                ) return@snapshotFlow null
                memory.motionGeneration
                if (readerMoved()) intentional = true
                if (memory.hasReaderIntent()) readerMotionSinceRecord = true
                if (readerMotionSinceRecord) verifyRestoredAnchor = false
                if (state.isScrollInProgress || memory.pendingReaderScrolls > 0) return@snapshotFlow null
                if (archive?.loadState?.refresh is LoadState.Loading) return@snapshotFlow null
                // The provisional tail is readable, but it is not global paging
                // evidence. Never replace the user's persisted anchor with the
                // old numeric index or the temporary footer during that handoff.
                if (archive != null && memory.preferLatestRefresh && !archive.hasNewestPage()) {
                    if (!readerMoved() && !readerMotionSinceRecord && initialKey != Int.MAX_VALUE &&
                        archive.itemCount > 0 && archive.loadState.refresh is LoadState.NotLoading)
                        return@snapshotFlow ViewportUpdate(null, null, -2)
                    return@snapshotFlow null
                }
                // requestScrollToItem publishes its new anchor before the next layout.
                // Never overwrite a bottom anchor with that request and the old footer.
                val view = state.layoutInfo
                val anchor = view.visibleItemsInfo.firstOrNull { it.index == state.firstVisibleItemIndex }
                if (anchor == null || anchor.offset != -state.firstVisibleItemScrollOffset) return@snapshotFlow null
                val snapshot = archive?.itemSnapshotList
                val history = snapshot?.items.orEmpty()
                val row = if (archive == null) nodes.getOrNull(anchor.index) else
                    history.getOrNull(anchor.index) ?: unifiedTail(history, nodes, archive.hasNewestPage()).getOrNull(anchor.index - history.size)
                if (row != null && anchor.key != row.id &&
                    anchor.key != "archive-${row.sourceConversationId}-${row.id}") return@snapshotFlow null
                val page = archive?.itemSnapshotList?.items?.let { it.firstOrNull()?.id to it.lastOrNull()?.id }
                val newest = archive.hasNewestPage()
                val changed = lastCount != state.layoutInfo.totalItemsCount || lastPage != page || newest != lastNewest ||
                    lastSnapshot !== snapshot || lastLive !== nodes
                // Room may refresh AGAIN after Activity recreation has already
                // restored its first page. Compose cannot keep a lazy row key
                // that is absent from this new generation. Re-resolve the saved
                // message before recording the replacement viewport.
                val saved = message
                val savedSource = origin
                val viewportChanged = view.viewportStartOffset != lastViewportStart
                if ((changed || viewportChanged || verifyRestoredAnchor) &&
                    saved != null && !readerMotionSinceRecord
                ) {
                    // A different row can become firstVisible when padding changes,
                    // even with an identical physical picture. Verify the saved
                    // key anywhere it appears in the actual measured viewport.
                    val tail = if (archive == null) nodes else unifiedTail(history, nodes, archive.hasNewestPage())
                    val savedIndex = timelineAnchorIndex(chatId, savedSource?.let { Uuid.parse(it) } ?: chatId,
                        Uuid.parse(saved), history, tail)
                    val savedRow = history.getOrNull(savedIndex) ?: tail.getOrNull(savedIndex - history.size)
                    val measured = view.visibleItemsInfo.firstOrNull {
                        it.size > 0 && savedRow != null && (it.key == savedRow.id || it.key == "archive-${savedRow.sourceConversationId}-${savedRow.id}")
                    }
                    val expected = -readingScrollOffset(offset, viewportY, view.viewportStartOffset)
                    val projection = ReadingRepairTarget(history.firstOrNull()?.id, history.lastOrNull()?.id,
                        savedIndex, view.viewportStartOffset, expected)
                    val repair = readingRepairEvidence(projection, snapshot, view,
                        state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, measured?.offset)
                    if (repair != null &&
                        !readingAnchorClamped(measured?.offset, expected, state.canScrollBackward, state.canScrollForward)
                    ) {
                        return@snapshotFlow ViewportUpdate(saved, savedSource, Int.MIN_VALUE, repair = repair)
                    }
                }
                if (!intentional && !newest && !readerMotionSinceRecord && memory.preferLatestRefresh) {
                    if (initialKey != Int.MAX_VALUE) return@snapshotFlow ViewportUpdate(null, null, -2)
                    return@snapshotFlow null
                }
                if (!intentional && state.canScrollForward && newest) {
                    // A Paging refresh can replace a 64-row page with another 64-row
                    // page. Item count alone cannot distinguish it from a deliberate jump.
                    // Prepending (or a Room invalidation) and a backwards scroll can
                    // arrive in one frame. Only a genuinely displaced tail should
                    // follow; keep a deliberate move above the same stable message.
                    // A real reader action is already recorded by the drag/semantics/
                    // volume/compass paths. A changed page's numeric index cannot
                    // by itself mean that a previously pinned reader moved upward.
                    if ((changed || follow) && memory.preferLatestRefresh && !readerMotionSinceRecord)
                        return@snapshotFlow ViewportUpdate(null, null, -1)
                    intentional = true
                }
                val visible = view.visibleItemsInfo.firstOrNull { it.index >= state.firstVisibleItemIndex && it.size > 0 } ?: return@snapshotFlow null
                if (!state.canScrollForward && newest) {
                    // A transient empty layout or placeholder must not overwrite a reading anchor.
                    if (view.visibleItemsInfo.lastOrNull()?.key != TimelineBottomKey) return@snapshotFlow null
                    return@snapshotFlow ViewportUpdate(null, null, 0)
                }
                val first = visible.index
                val visibleRow = if (archive == null) {
                    nodes.getOrNull(first)
                } else {
                    history.getOrNull(first) ?: unifiedTail(history, nodes, archive.hasNewestPage()).getOrNull(first - history.size)
                } ?: return@snapshotFlow null
                if (visible.key != visibleRow.id && visible.key != "archive-${visibleRow.sourceConversationId}-${visibleRow.id}") {
                    return@snapshotFlow null
                }
                ViewportUpdate(visibleRow.currentMessage.id.toString(),
                    (visibleRow.sourceConversationId ?: chatId).toString(), -visible.offset,
                    readingViewportY(visible.offset, view.viewportStartOffset))
            }.collect { position ->
                if (position == null || !active || !activityLifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) ||
                    !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                ) return@collect
                lastCount = state.layoutInfo.totalItemsCount
                lastViewportStart = state.layoutInfo.viewportStartOffset
                lastPage = archive?.itemSnapshotList?.items?.let { it.firstOrNull()?.id to it.lastOrNull()?.id }
                lastNewest = archive.hasNewestPage()
                lastSnapshot = archive?.itemSnapshotList
                lastLive = nodes
                if (position.offset == -2) {
                    if (!readerMoved() && !readerMotionSinceRecord && memory.preferLatestRefresh) {
                        waitingForReaderPage = true
                        loadPage(Int.MAX_VALUE)
                    }
                    return@collect
                }
                if (position.offset == Int.MIN_VALUE) {
                    val id = Uuid.parse(requireNotNull(position.message))
                    val source = position.source?.let { Uuid.parse(it) } ?: chatId
                    val snapshot = archive?.itemSnapshotList
                    val page = snapshot?.items.orEmpty()
                    val tail = if (archive == null) nodes else unifiedTail(page, nodes, archive.hasNewestPage())
                    val index = timelineAnchorIndex(chatId, source, id, page, tail)
                    if (index >= 0) {
                        if (!readerMotionSinceRecord && !state.isScrollInProgress && !memory.hasReaderIntent()) {
                            val view = state.layoutInfo
                            val row = page.getOrNull(index) ?: tail.getOrNull(index - page.size)
                            val measured = view.visibleItemsInfo.firstOrNull {
                                it.size > 0 && row != null && (it.key == row.id || it.key == "archive-${row.sourceConversationId}-${row.id}")
                            }
                            val desired = readingScrollOffset(offset, viewportY, view.viewportStartOffset)
                            val target = ReadingRepairTarget(page.firstOrNull()?.id, page.lastOrNull()?.id,
                                index, view.viewportStartOffset, -desired)
                            // Keep verifying the saved key across generations. A queued
                            // numerical request is not an acknowledgement of restoration.
                            // An unchanged projection gets bounded retries; a relocated
                            // row has a fresh budget. While the anchor is not measured,
                            // preserve it instead of persisting a replacement row.
                            verifyRestoredAnchor = true
                            if (measured?.offset != target.expectedOffset &&
                                !readingAnchorClamped(measured?.offset, target.expectedOffset,
                                    state.canScrollBackward, state.canScrollForward) &&
                                repairBudget.take(target)
                            ) {
                                memory.noteRepair("resumed target=$target observed=${position.repair} first=${state.firstVisibleItemIndex}")
                                state.requestScrollToItem(index, desired)
                            }
                        }
                    } else if (archive != null) {
                        val key = pageOf(source, id)
                        if (!readerMotionSinceRecord && !state.isScrollInProgress && !memory.hasReaderIntent() &&
                            active && activityLifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                            key != initialKey
                        ) {
                            waitingForReaderPage = true
                            loadPage(key)
                        }
                    }
                    return@collect
                }
                if (position.message == null) {
                    intentional = false
                    if (position.offset == 0 && !state.isScrollInProgress && memory.pendingReaderScrolls == 0) {
                        intentionalDrag = false
                    }
                    if (position.offset == -1) {
                        // Reflow can notify during measure. Queue the next pass instead of forcing a nested measure.
                        if (!readerMoved()) state.requestScrollToItem((lastCount - 1).coerceAtLeast(0))
                        return@collect
                    }
                }
                message = position.message
                origin = position.source
                offset = position.offset
                viewportY = position.viewportY
                memory.record(message, origin, offset, viewportY)
                memory.recordReaderIntent()
                verifyRestoredAnchor = false
                repairBudget.reset()
                readerMotionSinceRecord = false
            }
        }
    }
}
