package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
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

internal class ReadingPosition {
    var message: String? = null
    var source: String? = null
    var offset = 0
    var recorded = false

    // A reader's explicit scroll can start and finish in one Compose snapshot.
    // Retain its intent across lifecycle/refresh until a real layout is recorded.
    var scrollIntentVersion by mutableStateOf(0L)
        private set
    var recordedIntentVersion = 0L
        private set
    var pendingReaderScrolls by mutableStateOf(0)
        private set
    fun beginReaderScroll() {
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
    val nodes by rememberUpdatedState(live)
    val follow by rememberUpdatedState(followReflow)
    var message by rememberSaveable(chatId.toString()) { mutableStateOf(memory.message) }
    var origin by rememberSaveable(chatId.toString()) { mutableStateOf(memory.source) }
    var offset by rememberSaveable(chatId.toString()) { mutableStateOf(memory.offset) }

    var followJump by remember(chatId) { mutableStateOf(false) }
    LaunchedEffect(lifecycle, chatId, owner, state, archive, explicitJump, routeActive) {
        // NavDisplay retains an outgoing entry during its transition. Its lifecycle can
        // still be STARTED while another axis is active; a transient layout must not
        // overwrite the saved viewport of the inactive chat.
        if (!routeActive) return@LaunchedEffect
        // A retained route may carry an older saveable than the conversation's host.
        if (memory.recorded) {
            message = memory.message
            origin = memory.source
            offset = memory.offset
        }
        if (explicitJump) {
            followJump = true
            return@LaunchedEffect
        }
        // Start during the incoming route transition, before RESUMED reveals a stale first page.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var intentionalDrag by mutableStateOf(state.isScrollInProgress || memory.hasReaderIntent())
            fun readerMoved() = intentionalDrag || memory.hasReaderIntent() || state.isScrollInProgress
            // A complete swipe can start and end between Room's refresh and its first layout.
            val watchDrag = launch(start = CoroutineStart.UNDISPATCHED) {
                state.interactionSource.interactions.collect {
                    if (it is DragInteraction.Start) intentionalDrag = true
                }
            }
            // New timeline states already start at the tail. Do not post an eager
            // second jump before Paging has published the matching measured rows:
            // that pending request can overtake the reader's own first scroll.
            // The footer exists even before the first DB page. Never use it as proof of readiness.
            snapshotFlow {
                val rows = archive?.itemCount ?: nodes.size
                val ready = archive == null || archive.loadState.refresh is LoadState.NotLoading
                ready && (rows > 0 || nodes.isNotEmpty()) &&
                    state.layoutInfo.totalItemsCount > rows && state.layoutInfo.visibleItemsInfo.isNotEmpty()
            }.first { it }
            val skipRestore = followJump || readerMoved()
            followJump = false
            val id = if (skipRestore) null else message?.let { Uuid.parse(it) }
            if (!skipRestore && id == null && initialKey != null) {
                watchDrag.cancel()
                loadPage(null)
                return@repeatOnLifecycle
            }
            val source = origin?.let { Uuid.parse(it) } ?: chatId
            var found = false
            while (!skipRestore && !readerMoved()) {
                val snapshot = archive?.itemSnapshotList
                val page = snapshot?.items.orEmpty()
                val tail = if (archive == null) nodes else unifiedTail(page, nodes)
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
                    layoutBeforeRequest.visibleItemsInfo.lastOrNull()?.key == "ScrollBottomKey"
                ) break // Already measured at the live end. No deferred jump remains to steal a scroll.
                state.requestScrollToItem(if (found) index else Int.MAX_VALUE / 2, if (found) offset else 0)
                // A prepend or same-size refresh can move the target between resolving
                // it and measuring it. Re-resolve on a new snapshot, not on a timer.
                snapshotFlow {
                    val layout = state.layoutInfo
                    when {
                        readerMoved() -> true
                        archive != null && archive.loadState.refresh !is LoadState.NotLoading -> false
                        snapshot !== archive?.itemSnapshotList -> true
                        layout === layoutBeforeRequest -> false
                        row != null -> layout.visibleItemsInfo.any {
                            it.size > 0 && (it.key == row.id || it.key == "archive-${row.sourceConversationId}-${row.id}")
                        }
                        else -> !state.canScrollForward && layout.visibleItemsInfo.lastOrNull()?.key == "ScrollBottomKey"
                    }
                }.first { it }
                if (snapshot === archive?.itemSnapshotList) break
            }
            initialized()
            var intentional = found || skipRestore || readerMoved()
            var lastCount = state.layoutInfo.totalItemsCount
            var lastPage = archive?.itemSnapshotList?.items?.let { it.firstOrNull()?.id to it.lastOrNull()?.id }
            var parkedRow: MessageNode? = null
            var parkedIndex = state.firstVisibleItemIndex
            var parkedOffset = state.firstVisibleItemScrollOffset
            snapshotFlow<Triple<String?, String?, Int>?> {
                if (readerMoved()) intentional = true
                if (state.isScrollInProgress || memory.pendingReaderScrolls > 0) return@snapshotFlow null
                if (archive?.loadState?.refresh is LoadState.Loading) return@snapshotFlow null
                // requestScrollToItem publishes its new anchor before the next layout.
                // Never overwrite a bottom anchor with that request and the old footer.
                val view = state.layoutInfo
                val anchor = view.visibleItemsInfo.firstOrNull { it.index == state.firstVisibleItemIndex }
                if (anchor == null || anchor.offset != -state.firstVisibleItemScrollOffset) return@snapshotFlow null
                val history = archive?.itemSnapshotList?.items.orEmpty()
                val row = if (archive == null) nodes.getOrNull(anchor.index) else
                    history.getOrNull(anchor.index) ?: unifiedTail(history, nodes).getOrNull(anchor.index - history.size)
                if (row != null && anchor.key != row.id &&
                    anchor.key != "archive-${row.sourceConversationId}-${row.id}") return@snapshotFlow null
                if (!intentional && state.canScrollForward) {
                    // A Paging refresh can replace a 64-row page with another 64-row
                    // page. Item count alone cannot distinguish it from a deliberate jump.
                    val page = archive?.itemSnapshotList?.items?.let { it.firstOrNull()?.id to it.lastOrNull()?.id }
                    val changed = lastCount != state.layoutInfo.totalItemsCount || lastPage != page
                    // Prepending (or a Room invalidation) and a backwards scroll can
                    // arrive in one frame. Only a genuinely displaced tail should
                    // follow; keep a deliberate move above the same stable message.
                    val relocated = if (!changed) null else parkedRow?.let { old ->
                        timelineAnchorIndex(
                            chatId, old.sourceConversationId ?: chatId, old.currentMessage.id,
                            history, if (archive == null) nodes else unifiedTail(history, nodes),
                        ).takeIf { it >= 0 }
                    }
                    if ((changed || follow) && shouldRepinTimeline(
                            changed, parkedIndex, parkedOffset,
                            state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, relocated,
                        )) return@snapshotFlow Triple(null, null, -1)
                    intentional = true
                }
                val visible = view.visibleItemsInfo.firstOrNull { it.index >= state.firstVisibleItemIndex && it.size > 0 } ?: return@snapshotFlow null
                if (!state.canScrollForward) {
                    // A transient empty layout or placeholder must not overwrite a reading anchor.
                    if (view.visibleItemsInfo.lastOrNull()?.key != "ScrollBottomKey") return@snapshotFlow null
                    parkedRow = row
                    parkedIndex = state.firstVisibleItemIndex
                    parkedOffset = state.firstVisibleItemScrollOffset
                    return@snapshotFlow Triple(null, null, 0)
                }
                val first = visible.index
                val visibleRow = if (archive == null) {
                    nodes.getOrNull(first)
                } else {
                    history.getOrNull(first) ?: unifiedTail(history, nodes).getOrNull(first - history.size)
                } ?: return@snapshotFlow null
                if (visible.key != visibleRow.id && visible.key != "archive-${visibleRow.sourceConversationId}-${visibleRow.id}") {
                    return@snapshotFlow null
                }
                Triple(visibleRow.currentMessage.id.toString(), (visibleRow.sourceConversationId ?: chatId).toString(), -visible.offset)
            }.collect { position ->
                if (position == null) return@collect
                lastCount = state.layoutInfo.totalItemsCount
                lastPage = archive?.itemSnapshotList?.items?.let { it.firstOrNull()?.id to it.lastOrNull()?.id }
                if (position.first == null) {
                    intentional = false
                    if (position.third == 0 && !state.isScrollInProgress && memory.pendingReaderScrolls == 0) {
                        intentionalDrag = false
                    }
                    if (position.third == -1) {
                        // Reflow can notify during measure. Queue the next pass instead of forcing a nested measure.
                        if (!readerMoved()) state.requestScrollToItem((lastCount - 1).coerceAtLeast(0))
                        return@collect
                    }
                }
                message = position.first
                origin = position.second
                offset = position.third
                memory.message = message
                memory.source = origin
                memory.offset = offset
                memory.recorded = true
                memory.recordReaderIntent()
            }
        }
    }
}
