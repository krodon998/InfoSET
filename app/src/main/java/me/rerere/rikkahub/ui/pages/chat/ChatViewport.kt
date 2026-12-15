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
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import kotlinx.coroutines.flow.first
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
    initialKey: Int?,
    pageOf: suspend (Uuid, Uuid) -> Int?,
    loadPage: (Int?) -> Unit,
    initialized: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val nodes by rememberUpdatedState(live)
    var message by rememberSaveable(chatId.toString()) { mutableStateOf(memory.message) }
    var origin by rememberSaveable(chatId.toString()) { mutableStateOf(memory.source) }
    var offset by rememberSaveable(chatId.toString()) { mutableStateOf(memory.offset) }

    var followJump by remember(chatId) { mutableStateOf(false) }
    LaunchedEffect(lifecycle, chatId, owner, state, archive, explicitJump) {
        if (explicitJump) {
            followJump = true
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val intentionalDrag = state.isScrollInProgress
            if (!followJump && message == null && !state.isScrollInProgress) {
                state.requestScrollToItem((state.layoutInfo.totalItemsCount - 1).takeIf { it > 0 } ?: Int.MAX_VALUE / 2)
            }
            // The footer exists even before the first DB page. Never use it as proof of readiness.
            snapshotFlow {
                val rows = archive?.itemCount ?: nodes.size
                val ready = archive == null || archive.loadState.refresh is LoadState.NotLoading
                ready && (rows > 0 || nodes.isNotEmpty()) &&
                    state.layoutInfo.totalItemsCount > rows && state.layoutInfo.visibleItemsInfo.isNotEmpty()
            }.first { it }
            val skipRestore = followJump
            followJump = false
            val id = if (skipRestore) null else message?.let { Uuid.parse(it) }
            if (!skipRestore && id == null && initialKey != null) {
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
                if (key != null && key != initialKey && !state.isScrollInProgress) {
                    loadPage(key)
                    return@repeatOnLifecycle
                }
            }
            if (!skipRestore && !state.isScrollInProgress) {
                val index = timelinePosition(page.size, historyIndex, tailIndex, state.layoutInfo.totalItemsCount)
                if (!intentionalDrag) state.scrollToItem(index, if (found) offset else 0)
            }
            initialized()
            var intentional = found || skipRestore
            var lastCount = state.layoutInfo.totalItemsCount
            snapshotFlow<Triple<String?, String?, Int>?> {
                if (state.isScrollInProgress) {
                    intentional = true
                    return@snapshotFlow null
                }
                if (archive?.loadState?.refresh is LoadState.Loading) return@snapshotFlow null
                if (!intentional && state.canScrollForward) {
                    if (lastCount != state.layoutInfo.totalItemsCount) return@snapshotFlow Triple(null, null, -1)
                    return@snapshotFlow null
                }
                val view = state.layoutInfo
                val visible = view.visibleItemsInfo.firstOrNull { it.index >= state.firstVisibleItemIndex && it.size > 0 } ?: return@snapshotFlow null
                if (!state.canScrollForward) {
                    // A transient empty layout or placeholder must not overwrite a reading anchor.
                    if (view.visibleItemsInfo.lastOrNull()?.key != "ScrollBottomKey") return@snapshotFlow null
                    return@snapshotFlow Triple(null, null, 0)
                }
                val history = archive?.itemSnapshotList?.items.orEmpty()
                val first = visible.index
                val row = if (archive == null) {
                    nodes.getOrNull(first)
                } else {
                    history.getOrNull(first) ?: unifiedTail(history, nodes).getOrNull(first - history.size)
                } ?: return@snapshotFlow null
                if (visible.key != row.id && visible.key != "archive-${row.sourceConversationId}-${row.id}") {
                    return@snapshotFlow null
                }
                Triple(row.currentMessage.id.toString(), (row.sourceConversationId ?: chatId).toString(), -visible.offset)
            }.collect { position ->
                if (position == null) return@collect
                lastCount = state.layoutInfo.totalItemsCount
                if (position.first == null) {
                    intentional = false
                    if (position.third == -1 && !state.isScrollInProgress) {
                        state.scrollToItem((lastCount - 1).coerceAtLeast(0))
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
