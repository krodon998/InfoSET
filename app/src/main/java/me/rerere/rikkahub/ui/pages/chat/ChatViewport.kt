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

/** Remember a message, never the index of a page that might be evicted while paused. */
@Composable
internal fun RestoreChatViewport(
    chatId: Uuid,
    owner: Uuid,
    state: LazyListState,
    archive: LazyPagingItems<MessageNode>?,
    live: List<MessageNode>,
    explicitJump: Boolean,
    initialKey: Int?,
    pageOf: suspend (Uuid, Uuid) -> Int?,
    loadPage: (Int) -> Unit,
    initialized: () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val nodes by rememberUpdatedState(live)
    var message by rememberSaveable(chatId.toString()) { mutableStateOf<String?>(null) }
    var origin by rememberSaveable(chatId.toString()) { mutableStateOf<String?>(null) }
    var offset by rememberSaveable(chatId.toString()) { mutableStateOf(0) }

    var followJump by remember(chatId) { mutableStateOf(false) }
    LaunchedEffect(lifecycle, chatId, owner, state, archive, explicitJump) {
        if (explicitJump) {
            followJump = true
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // The footer exists even before the first DB page. Never use it as proof of readiness.
            snapshotFlow {
                val pageReady = archive == null || archive.loadState.refresh is LoadState.NotLoading
                pageReady && ((archive?.itemCount ?: 0) > 0 || nodes.isNotEmpty()) &&
                    state.layoutInfo.totalItemsCount > (archive?.itemCount ?: 0)
            }.first { it }
            withFrameNanos { }
            val skipRestore = followJump
            followJump = false
            val id = if (skipRestore) null else message?.let { Uuid.parse(it) }
            val source = origin?.let { Uuid.parse(it) } ?: chatId
            val page = archive?.itemSnapshotList?.items.orEmpty()
            val index = when {
                id == null -> -1
                archive == null -> nodes.indexOfFirst { it.currentMessage.id == id }
                else -> page.indexOfFirst { it.currentMessage.id == id }
            }
            if (id != null && index < 0 && archive != null) {
                val key = pageOf(source, id)
                if (key != null && key != initialKey && !state.isScrollInProgress) {
                    loadPage(key)
                    return@repeatOnLifecycle
                }
            }
            if (!skipRestore && !state.isScrollInProgress) {
                if (index >= 0) {
                    state.scrollToItem(index, offset)
                } else if (id == null) {
                    state.scrollToItem((state.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
                }
            }
            initialized()
            snapshotFlow {
                if (state.isScrollInProgress || state.layoutInfo.visibleItemsInfo.isEmpty() ||
                    archive?.loadState?.refresh is LoadState.Loading) {
                    null
                } else {
                    Triple(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset, state.canScrollForward)
                }
            }.collect { position ->
                if (position == null) return@collect
                val (first, pixels, reading) = position
                if (!reading) {
                    message = null
                    origin = null
                    offset = 0
                } else {
                    val row = if (archive ==
                        null) {
                        nodes.getOrNull(first)
                    } else {
                        archive.itemSnapshotList.items.getOrNull(first)
                    }
                    if (row != null) {
                        message = row.currentMessage.id.toString()
                        origin = (row.sourceConversationId ?: chatId).toString()
                        offset = pixels
                    }
                }
            }
        }
    }
}
