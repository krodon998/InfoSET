package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode

internal class RequestFocus(val target: RequestTarget, val name: String) {
    var marker by mutableStateOf<LayoutCoordinates?>(null)
}

internal val LocalRequestFocus = compositionLocalOf<RequestFocus?> { null }

/** A sealed letter may have become text. Match the part identity, never the rendered label. */
@Composable
internal fun RequestMarker(focus: RequestFocus) {
    Surface(
        Modifier.fillMaxWidth().testTag("chat.requestMarker").onGloballyPositioned {
            focus.marker = it
        },
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Text(
            focus.name,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/** Wait for the actual message key, not the footer or an archive row at an outdated index. */
@Composable
internal fun LocatePendingReply(
    focus: RequestFocus,
    conversation: Conversation,
    state: LazyListState,
    archive: LazyPagingItems<MessageNode>?,
    initialKey: Int?,
    hidden: Boolean,
    pageOf: suspend (Uuid) -> Int?,
    loadPage: (Int) -> Unit,
    finished: (String?) -> Unit,
) {
    val chat by rememberUpdatedState(conversation)
    val target = focus.target
    val owner = conversation.messageNodes.lastOrNull()?.takeIf { target.isActive(conversation) }
    LaunchedEffect(focus, owner?.id, hidden, state, archive, initialKey) {
        if (owner == null) {
            finished("请求已处理或原消息已移除。")
            return@LaunchedEffect
        }
        if (hidden) {
            finished("原会话已隐藏。")
            return@LaunchedEffect
        }
        fun index() = pendingIndex(chat, target, archive?.itemSnapshotList?.items, archive.hasNewestPage())
        if (archive != null && index() == null) {
            val page =
                try {
                    pageOf(target.message)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
            if (page != null && page != initialKey) {
                loadPage(page)
                return@LaunchedEffect
            }
        }
        try {
            val found =
                withTimeoutOrNull(3500L) {
                    snapshotFlow { index() }.first { it != null }
                    // Closing the controls and swapping a page both invalidate the list
                    // measurement.
                    withFrameNanos {}
                    repeat(3) {
                        val position = index() ?: return@withTimeoutOrNull false
                        state.scrollToItem(position)
                        withFrameNanos {}
                        if (
                            state.layoutInfo.visibleItemsInfo.any {
                                it.key == owner.id && it.size > 0
                            }
                        ) {
                            // A single reply can span many screens. Align the matching tool above
                            // the composer.
                            val marker =
                                snapshotFlow { focus.marker }.first { it?.isAttached == true }
                            if (marker?.isAttached == true) {
                                state.scrollBy(
                                    marker.positionInRoot().y -
                                        state.layoutInfo.beforeContentPadding
                                )
                                return@withTimeoutOrNull true
                            }
                        }
                    }
                    false
                } == true
            if (found) delay(2200L)
            finished(if (found) null else "原消息暂时不可见，可在工具请求中处理。")
        } catch (cancel: CancellationException) {
            currentCoroutineContext().ensureActive()
            // A drag can take over the list while the target is being positioned.
            finished("定位被滑动打断，请再点一次回到消息。")
        }
    }
}
