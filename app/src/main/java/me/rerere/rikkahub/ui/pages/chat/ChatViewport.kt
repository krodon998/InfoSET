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
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import androidx.compose.foundation.interaction.DragInteraction
import me.rerere.rikkahub.data.model.MessageNode
import kotlin.uuid.Uuid

internal class ReadingPosition {
    var message: String? = null
    var source: String? = null
    var offset = 0
}

internal fun timelinePosition(historySize: Int, historyIndex: Int, tailIndex: Int, itemCount: Int): Int = when {
    historyIndex >= 0 -> historyIndex
    tailIndex >= 0 -> historySize + tailIndex
    else -> (itemCount - 1).coerceAtLeast(0)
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
): Boolean = countChanged || firstIndex > parkedIndex ||
    (firstIndex == parkedIndex && firstOffset >= parkedOffset)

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
        if (explicitJump) {
            followJump = true
            return@LaunchedEffect
        }
        // Start during the incoming route transition, before RESUMED reveals a stale first page.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var intentionalDrag by mutableStateOf(state.isScrollInProgress)
            // A complete swipe can start and end between Room's refresh and its first layout.
            val watchDrag = launch(start = CoroutineStart.UNDISPATCHED) {
                state.interactionSource.interactions.first { it is DragInteraction.Start }
                intentionalDrag = true
            }
            if (!followJump && message == null && !state.isScrollInProgress) {
                state.requestScrollToItem(Int.MAX_VALUE / 2)
            }
            // Room paging can replace an entire page between STARTED and first layout.
            // Keep following the footer while refresh is pending, but yield to an explicit scroll.
            if (!followJump && message == null && !intentionalDrag && archive != null) {
                snapshotFlow {
                    Triple(archive.loadState.refresh, state.layoutInfo.totalItemsCount, state.isScrollInProgress)
                }.first { (refresh, count, moving) ->
                    if (!moving && !intentionalDrag && count > 0 && state.canScrollForward) state.requestScrollToItem(Int.MAX_VALUE / 2)
                    moving || refresh !is LoadState.Loading
                }
            }
            // The footer exists even before the first DB page. Never use it as proof of readiness.
            snapshotFlow {
                val rows = archive?.itemCount ?: nodes.size
                val ready = archive == null || archive.loadState.refresh is LoadState.NotLoading
                ready && (rows > 0 || nodes.isNotEmpty()) &&
                    state.layoutInfo.totalItemsCount > rows && state.layoutInfo.visibleItemsInfo.isNotEmpty()
            }.first { it }
            val skipRestore = followJump || intentionalDrag || state.isScrollInProgress
            followJump = false
            val id = if (skipRestore) null else message?.let { Uuid.parse(it) }
            if (!skipRestore && id == null && initialKey != null) {
                watchDrag.cancel()
                loadPage(null)
                return@repeatOnLifecycle
            }
            val source = origin?.let { Uuid.parse(it) } ?: chatId
            val page = archive?.itemSnapshotList?.items.orEmpty()
            val tail = if (archive == null) nodes else unifiedTail(page, nodes)
            val historyIndex = if (id == null) -1 else page.indexOfFirst {
                it.currentMessage.id == id && (it.sourceConversationId ?: chatId) == source
            }
            val tailIndex = if (id == null || source != chatId) -1 else tail.indexOfFirst { it.currentMessage.id == id }
            val found = historyIndex >= 0 || tailIndex >= 0
            if (id != null && !found && archive != null) {
                val key = pageOf(source, id)
                if (key != null && key != initialKey && !intentionalDrag && !state.isScrollInProgress) {
                    watchDrag.cancel()
                    loadPage(key)
                    return@repeatOnLifecycle
                }
            }
            if (!skipRestore && !state.isScrollInProgress && !intentionalDrag) {
                val index = timelinePosition(page.size, historyIndex, tailIndex, state.layoutInfo.totalItemsCount)
                // A route's saved LazyListState may have been restored against a different
                // Paging generation. Scroll to the stable target and wait for its actual
                // layout before recording another reading position. In particular, never
                // interpret the first row of a briefly restored archive page as a user scroll.
                state.scrollToItem(if (found) index else Int.MAX_VALUE / 2, if (found) offset else 0)
                snapshotFlow {
                    val layout = state.layoutInfo
                    val ready = archive == null || archive.loadState.refresh is LoadState.NotLoading
                    val target = if (found) {
                        val row = if (historyIndex >= 0) page[historyIndex] else tail[tailIndex]
                        layout.visibleItemsInfo.any {
                            it.size > 0 && (it.key == row.id || it.key == "archive-${row.sourceConversationId}-${row.id}")
                        }
                    } else {
                        !state.canScrollForward && layout.visibleItemsInfo.lastOrNull()?.key == "ScrollBottomKey"
                    }
                    when {
                        intentionalDrag || state.isScrollInProgress -> true
                        !ready -> false
                        target -> true
                        else -> false
                    }
                }.first { it }
            }
            watchDrag.cancel()
            initialized()
            var intentional = found || skipRestore || intentionalDrag
            var lastCount = state.layoutInfo.totalItemsCount
            var lastPage = archive?.itemSnapshotList?.items?.let { it.firstOrNull()?.id to it.lastOrNull()?.id }
            var parkedIndex = state.firstVisibleItemIndex
            var parkedOffset = state.firstVisibleItemScrollOffset
            snapshotFlow<Triple<String?, String?, Int>?> {
                if (state.isScrollInProgress) {
                    intentional = true
                    return@snapshotFlow null
                }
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
                    if ((changed || follow) && shouldRepinTimeline(
                            changed, parkedIndex, parkedOffset,
                            state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset,
                        )) return@snapshotFlow Triple(null, null, -1)
                    intentional = true
                }
                val visible = view.visibleItemsInfo.firstOrNull { it.index >= state.firstVisibleItemIndex && it.size > 0 } ?: return@snapshotFlow null
                if (!state.canScrollForward) {
                    // A transient empty layout or placeholder must not overwrite a reading anchor.
                    if (view.visibleItemsInfo.lastOrNull()?.key != "ScrollBottomKey") return@snapshotFlow null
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
                    if (position.third == -1 && !state.isScrollInProgress) {
                        // Reflow can notify during measure. Queue the next pass instead of forcing a nested measure.
                        state.requestScrollToItem((lastCount - 1).coerceAtLeast(0))
                        return@collect
                    }
                }
                message = position.first
                origin = position.second
                offset = position.third
                memory.message = message
                memory.source = origin
                memory.offset = offset
            }
        }
    }
}
