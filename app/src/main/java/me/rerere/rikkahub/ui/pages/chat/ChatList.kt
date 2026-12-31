package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.components.message.LocalBubbleMotion
import me.rerere.rikkahub.ui.components.message.ReplySeed
import me.rerere.rikkahub.ui.components.message.ChatMessageAssistantAvatar
import me.rerere.rikkahub.ui.components.message.branchBubbleFill
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.scrollToIndex
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalScrollCaptureInProgress
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemKey
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.pendingToolCalls
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.partIndexOf
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.vault.forOrdinaryChat
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.ui.components.message.ChatBubbleGap
import me.rerere.rikkahub.ui.components.message.ChatMessage
import me.rerere.rikkahub.ui.components.message.ChatMessageBranchSelector
import me.rerere.rikkahub.ui.components.message.ChatSpeakerGap
import me.rerere.rikkahub.ui.hooks.ImeLazyListAutoScroller
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.theme.ChatFontProvider
import me.rerere.rikkahub.utils.plus
import me.rerere.ui.components.ListSelectableItem
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

private const val TAG = "ChatList"
private const val LoadingIndicatorKey = "LoadingIndicator"
private const val ScrollBottomKey = TimelineBottomKey

@Composable
internal fun ChatList(
    archive: LazyPagingItems<MessageNode>? = null,
    innerPadding: PaddingValues,
    conversation: Conversation,
    assistant: Assistant,
    state: LazyListState,
    selectionState: ChatSelectionState,

    loading: Boolean,
    compressing: Boolean = false,
    processingStatus: String? = null,
    settings: Settings,
    hazeState: HazeState,
    errors: List<ChatError> = emptyList(),
    focusMessageId: Uuid? = null,
    focusPartId: Uuid? = null,
    onDismissError: (Uuid) -> Unit = {},
    onClearAllErrors: () -> Unit = {},
    onRegenerate: (UIMessage) -> Unit = {},
    onEdit: (UIMessage) -> Unit = {},
    onCorrectText: (suspend (Uuid, Int, UIMessagePart.Text, String) -> Boolean)? = null,
    onForkMessage: (UIMessage, Uuid?) -> Unit = { _, _ -> },
    onDelete: (UIMessage) -> Unit = {},
    onHideSelected: (List<UIMessage>) -> Unit = {},
    onDeleteSelected: (List<UIMessage>) -> Unit = {},
    onRestoreHidden: (UIMessage) -> Unit = {},
    onBubbleVisibility: (Uuid, Uuid, String, Boolean) -> Unit = { _, _, _, _ -> },
    onReply: (UIMessage, partIndex: Int?, segmentIndex: Int?) -> Unit = { _, _, _ -> },
    onOpenReplyReference: (UIMessageAnnotation.ReplyReference) -> Unit = {},
    onUpdateMessage: (MessageNode) -> Unit = {},
    onClickSuggestion: (String) -> Unit = {},
    onTranslate: ((UIMessage, java.util.Locale) -> Unit)? = null,
    onClearTranslation: (UIMessage) -> Unit = {},
    onToolApproval: ((toolCallId: String, approved: Boolean, reason: String, messageId: Uuid) -> Unit)? = null,
    onToolAnswer: ((toolCallId: String, answer: String, messageId: Uuid) -> Unit)? = null,
    onToggleFavorite: ((MessageNode) -> Unit)? = null,
    onToggleReaction: ((MessageNode, Uuid?, Int?, String) -> Unit)? = null,
    onTimelineRegenerate: (Uuid, UIMessage) -> Unit = { _, _ -> },
    onTimelineEdit: (Uuid, UIMessage) -> Unit = { _, _ -> },
    onTimelineFork: (Uuid, UIMessage, Uuid?) -> Unit = { _, _, _ -> },
    onTimelineDelete: (Uuid, UIMessage) -> Unit = { _, _ -> },
    onTimelineHideSelected: (Map<Uuid, List<UIMessage>>) -> Unit = {},
    onTimelineDeleteSelected: (Map<Uuid, List<UIMessage>>) -> Unit = {},
    onTimelineToggleFavorite: ((Uuid, MessageNode) -> Unit)? = null,
    onTimelineToggleReaction: ((Uuid, MessageNode, Uuid?, Int?, String) -> Unit)? = null,
    onTapAssistant: (() -> Unit)? = null,
    onConversationSystemPromptChange: ((String?) -> Unit)? = null,
    restoreHistory: Boolean = false,
    readingPosition: ReadingPosition,
    onLatest: () -> Unit,
) {
    ChatListNormal(
        restoreHistory = restoreHistory,
        readingPosition = readingPosition,
        onLatest = onLatest,
        archive = archive,
        assistant = assistant,
        innerPadding = innerPadding,
        conversation = conversation,
        state = state,
        loading = loading,
        compressing = compressing,
        processingStatus = processingStatus,
        settings = settings,
        hazeState = hazeState,
        errors = errors,
        focusMessageId = focusMessageId,
        focusPartId = focusPartId,
        onDismissError = onDismissError,
        onClearAllErrors = onClearAllErrors,
        onRegenerate = onRegenerate,
        onEdit = onEdit,
        onCorrectText = onCorrectText,
        onForkMessage = onForkMessage,
        onDelete = onDelete,
        onHideSelected = onHideSelected,
        onDeleteSelected = onDeleteSelected,
        onRestoreHidden = onRestoreHidden,
        onBubbleVisibility = onBubbleVisibility,
        onReply = onReply,
        onOpenReplyReference = onOpenReplyReference,
        onUpdateMessage = onUpdateMessage,
        onClickSuggestion = onClickSuggestion,
        onTranslate = onTranslate,
        onClearTranslation = onClearTranslation,
        onToolApproval = onToolApproval,
        onToolAnswer = onToolAnswer,
        onToggleFavorite = onToggleFavorite,
        onToggleReaction = onToggleReaction,
        onTimelineRegenerate = onTimelineRegenerate,
        onTimelineEdit = onTimelineEdit,
        onTimelineFork = onTimelineFork,
        onTimelineDelete = onTimelineDelete,
        onTimelineHideSelected = onTimelineHideSelected,
        onTimelineDeleteSelected = onTimelineDeleteSelected,
        onTimelineToggleFavorite = onTimelineToggleFavorite,
        onTimelineToggleReaction = onTimelineToggleReaction,
        onTapAssistant = onTapAssistant,
        onConversationSystemPromptChange = onConversationSystemPromptChange,
        selectionState = selectionState,

    )
}

// 顶部渐隐：消息滚到标题栏下面时逐渐透明，从状态栏一直淡出到标题栏下沿之外，保证标题可读。
// 让内容自己变透明而不是盖一层背景色，背景图和动态渐变背景才不会被盖住。
internal fun Modifier.topFadingEdge(height: Dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithCache {
        val fadeHeight = height.toPx()
        val brush = Brush.verticalGradient(
            0f to Color.Transparent,
            0.6f to Color.Black.copy(alpha = 0.15f),
            1f to Color.Black,
            startY = 0f,
            endY = fadeHeight,
        )
        onDrawWithContent {
            drawContent()
            drawRect(brush, size = Size(size.width, fadeHeight), blendMode = BlendMode.DstIn)
        }
    }

// Let the timeline center the whole group. A full-width label would pin the indicator to the edge.
@Composable
internal fun ChatProcessingIndicator(status: String?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ContainedLoadingIndicator(modifier = Modifier.size(28.dp).testTag("chat.processing.indicator"))
        AnimatedVisibility(visible = !status.isNullOrBlank()) {
            Text(
                text = status.orEmpty(),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ChatListNormal(
    restoreHistory: Boolean,
    readingPosition: ReadingPosition,
    onLatest: () -> Unit,
    archive: LazyPagingItems<MessageNode>?,
    assistant: Assistant,
    innerPadding: PaddingValues,
    conversation: Conversation,
    state: LazyListState,
    loading: Boolean,
    compressing: Boolean,
    processingStatus: String? = null,
    settings: Settings,
    hazeState: HazeState,
    errors: List<ChatError>,
    focusMessageId: Uuid?,
    focusPartId: Uuid?,
    onDismissError: (Uuid) -> Unit,
    onClearAllErrors: () -> Unit,
    onRegenerate: (UIMessage) -> Unit,
    onEdit: (UIMessage) -> Unit,
    onCorrectText: (suspend (Uuid, Int, UIMessagePart.Text, String) -> Boolean)?,
    onForkMessage: (UIMessage, Uuid?) -> Unit,
    onDelete: (UIMessage) -> Unit,
    onHideSelected: (List<UIMessage>) -> Unit,
    onDeleteSelected: (List<UIMessage>) -> Unit,
    onRestoreHidden: (UIMessage) -> Unit,
    onBubbleVisibility: (Uuid, Uuid, String, Boolean) -> Unit,
    onReply: (UIMessage, partIndex: Int?, segmentIndex: Int?) -> Unit,
    onOpenReplyReference: (UIMessageAnnotation.ReplyReference) -> Unit,
    onUpdateMessage: (MessageNode) -> Unit,
    onClickSuggestion: (String) -> Unit,
    onTranslate: ((UIMessage, java.util.Locale) -> Unit)?,
    onClearTranslation: (UIMessage) -> Unit,
    onToolApproval: ((toolCallId: String, approved: Boolean, reason: String, messageId: Uuid) -> Unit)? = null,
    onToolAnswer: ((toolCallId: String, answer: String, messageId: Uuid) -> Unit)? = null,
    onToggleFavorite: ((MessageNode) -> Unit)? = null,
    onToggleReaction: ((MessageNode, Uuid?, Int?, String) -> Unit)? = null,
    onTimelineRegenerate: (Uuid, UIMessage) -> Unit,
    onTimelineEdit: (Uuid, UIMessage) -> Unit,
    onTimelineFork: (Uuid, UIMessage, Uuid?) -> Unit,
    onTimelineDelete: (Uuid, UIMessage) -> Unit,
    onTimelineHideSelected: (Map<Uuid, List<UIMessage>>) -> Unit,
    onTimelineDeleteSelected: (Map<Uuid, List<UIMessage>>) -> Unit,
    onTimelineToggleFavorite: ((Uuid, MessageNode) -> Unit)?,
    onTimelineToggleReaction: ((Uuid, MessageNode, Uuid?, Int?, String) -> Unit)?,
    onTapAssistant: (() -> Unit)? = null,
    onConversationSystemPromptChange: ((String?) -> Unit)? = null,
    selectionState: ChatSelectionState,

) {
    val scope = rememberCoroutineScope()
    val loadingState by rememberUpdatedState(loading)
    var recentFlick by remember(state) { mutableStateOf<Long?>(null) }
    val density = LocalDensity.current
    val activity = LocalContext.current as? me.rerere.rikkahub.RouteActivity

    DisposableEffect(Unit) {
        val listener: (Boolean) -> Boolean = { isVolumeUp ->
            if (settings.displaySetting.enableVolumeKeyScroll) {
                // 列表视口包含标题栏和输入区遮住的部分，翻页时只按可见区域计算
                val coveredPx = with(density) {
                    (innerPadding.calculateTopPadding() + 32.dp + innerPadding.calculateBottomPadding()).toPx()
                }
                val scrollAmount = (state.layoutInfo.viewportSize.height - coveredPx) *
                    settings.displaySetting.volumeKeyScrollRatio
                readingPosition.beginReaderScroll()
                scope.launch { state.scrollBy(if (isVolumeUp) -scrollAmount else scrollAmount) }
                    .invokeOnCompletion { readingPosition.endReaderScroll() }
                true
            } else {
                false
            }
        }
        activity?.volumeKeyListeners?.add(listener)
        onDispose {
            activity?.volumeKeyListeners?.remove(listener)
        }
    }

    fun List<LazyListItemInfo>.isAtBottom(): Boolean {
        val lastItem = lastOrNull() ?: return false
        if (lastItem.index < state.layoutInfo.totalItemsCount - 2) return false
        val inputBarHeight = with(density) { innerPadding.calculateBottomPadding().toPx() }
        val lastPos = lastItem.offset + lastItem.size
        val inputPos = (state.layoutInfo.viewportEndOffset - inputBarHeight.roundToInt())
        // println("lastPos = $lastPos, inputPos = $inputPos  | ${lastPos <= inputPos - 8}")
        return lastPos <= inputPos - 8
    }

    // 聊天选择
    androidx.activity.compose.BackHandler(enabled = selectionState.selecting) { selectionState.cancel() }
    val selectedItems = selectionState.selectedItems
    var showExportSheet by remember { mutableStateOf(false) }

    // This state can change independently of Paging's current generation.
    readingPosition.motionGeneration
    val hasNewestPage = archive.hasNewestPage()
    val provisionalLatest = archive != null && !hasNewestPage && readingPosition.preferLatestRefresh
    val canFollowLiveEnd = hasNewestPage || provisionalLatest
    // The local verified window is usable while the global tail is being
    // fetched; it does not certify the end of the complete archive.
    ImeLazyListAutoScroller(lazyListState = state, canFollowTail = {
        readingPosition.preferLatestRefresh && (archive.hasNewestPage() || provisionalLatest)
    })

    val modelById = remember(settings.providers) {
        settings.providers
            .flatMap { it.models }
            .associateBy { it.id }
    }
    fun precedingGap(previous: MessageRole?, current: MessageRole) = when {
        previous == null -> 0.dp
        previous == current -> ChatBubbleGap
        else -> ChatSpeakerGap
    }
    val lastMessageIndex = conversation.messageNodes.lastIndex
    val hideThinking = settings.displaySetting.hideThinkingProcess
    val streamingNodeId = conversation.messageNodes.lastOrNull()?.id.takeIf { loading && !compressing }
    val activeCalls = remember(conversation.id, conversation.messageNodes.lastOrNull()?.currentMessage) {
        conversation.pendingToolCalls.map { it.toolCallId }
    }
    // The provider may reuse call ids in different replies. Bind to the live owner at composition.
    fun approvalFor(node: MessageNode): ((String, Boolean, String) -> Unit)? {
        val decide = onToolApproval ?: return null
        if (activeCalls.isEmpty() || node !== conversation.messageNodes.lastOrNull()) return null
        return { call, approved, reason -> decide(call, approved, reason, node.currentMessage.id) }
    }
    fun answerFor(node: MessageNode): ((String, String) -> Unit)? {
        val answer = onToolAnswer ?: return null
        if (activeCalls.isEmpty() || node !== conversation.messageNodes.lastOrNull()) return null
        return { call, payload -> answer(call, payload, node.currentMessage.id) }
    }
    // Never stitch a temporary live tail across a nonterminal history gap.
    // During the newest-page request the bounded current-window projection is
    // the entire visible list, not an append to a stale older page.
    val loadedArchiveNodes = if (provisionalLatest) emptyList() else archive?.itemSnapshotList?.items.orEmpty()
    val liveUnifiedTail = when {
        archive == null -> emptyList()
        provisionalLatest -> provisionalTimelineTail(conversation.messageNodes)
        else -> unifiedTail(loadedArchiveNodes, conversation.messageNodes, hasNewestPage)
    }
    val branchUi = LocalChatBranchUi.current
    val branchStart = branchUi.slidingFrom
    val split = remember(branchStart, loadedArchiveNodes, liveUnifiedTail, conversation.messageNodes) {
        if (branchStart == null) Int.MAX_VALUE else {
            val history = loadedArchiveNodes.indexOfFirst { it.id == branchStart && it.sourceConversationId == conversation.id }
            if (history >= 0) history else {
                val local = (if (archive == null) conversation.messageNodes else liveUnifiedTail)
                    .indexOfFirst { it.id == branchStart }
                if (local >= 0) loadedArchiveNodes.size + local else Int.MAX_VALUE
            }
        }
    }
    val liveUnifiedTailIds = liveUnifiedTail.mapTo(hashSetOf()) { it.id }
    val preview = LocalForkPreview.current
    val cutoff = remember(preview?.owner, preview?.message, loadedArchiveNodes, liveUnifiedTail, conversation.messageNodes) {
        if (preview == null) Int.MAX_VALUE else {
            val history = loadedArchiveNodes.indexOfFirst {
                it.sourceConversationId == preview.owner && it.currentMessage.id == preview.message && it.id !in liveUnifiedTailIds
            }
            val live = if (preview.owner == conversation.id)
                (if (archive == null) conversation.messageNodes else liveUnifiedTail).indexOfFirst {
                    it.currentMessage.id == preview.message
                } else -1
            when {
                history >= 0 -> history
                live >= 0 -> loadedArchiveNodes.size + live
                else -> Int.MAX_VALUE
            }
        }
    }
    val visibleCount = if (cutoff == Int.MAX_VALUE) Int.MAX_VALUE else cutoff + 1
    Box(
        modifier = Modifier
            .fillMaxSize(),
    ) {
        // If the user interrupts follow mode, stay with the reading position until they
        // return to the tail. A long reply can fill the viewport within a single list item.
        val dragging by state.interactionSource.collectIsDraggedAsState()
        var readingHistory by remember(conversation.id) { mutableStateOf(restoreHistory) }
        // The initial list may have measured only its empty provisional footer.
        // A real local window arriving (or a deliberate latest request) must
        // immediately expose its own tail without waiting for global SQL paging.
        LaunchedEffect(state, provisionalLatest, liveUnifiedTail.lastOrNull()?.id, readingPosition.latestIntent) {
            if (provisionalLatest && readingPosition.preferLatestRefresh &&
                !dragging && !state.isScrollInProgress && liveUnifiedTail.isNotEmpty()) {
                state.requestScrollToItem(Int.MAX_VALUE / 2)
            }
        }
        // A short new branch lacks the trailing content needed to hold the fork in place.
        // Reserve one viewport during the switch, then retain only the visible gap until
        // the reader takes over or the conversation grows.
        var forkGap by remember(state, branchStart) { mutableStateOf(0.dp) }
        LaunchedEffect(state, branchUi.aligning, dragging, conversation.messageNodes.size, loading) {
            if (branchUi.aligning) {
                snapshotFlow { state.layoutInfo }.collect { layout ->
                    val footer = layout.visibleItemsInfo.lastOrNull { it.key == ScrollBottomKey }
                    val visible = if (footer == null) 0 else layout.viewportEndOffset -
                        layout.afterContentPadding - footer.offset
                    forkGap = with(density) { visible.coerceAtLeast(0).toDp() }
                }
            } else if (dragging || loading) {
                forkGap = 0.dp
            }
        }
        LaunchedEffect(state, dragging, focusMessageId, archive, branchUi.aligning, forkGap, readingPosition.latestIntent, provisionalLatest) {
            if (dragging || (focusMessageId != null && !readingPosition.preferLatestRefresh) || branchUi.aligning || forkGap > 5.dp) {
                readingHistory = true
                return@LaunchedEffect
            }
            if (readingPosition.preferLatestRefresh && (readingPosition.latestIntent > 0 || provisionalLatest))
                readingHistory = false
            snapshotFlow {
                val layout = state.layoutInfo
                (archive.hasNewestPage() || provisionalLatest) && !state.isScrollInProgress && !state.canScrollForward &&
                    layout.totalItemsCount > 1 &&
                    layout.visibleItemsInfo.lastOrNull()?.key == (if (provisionalLatest) TimelineProvisionalTailKey else ScrollBottomKey) &&
                    (provisionalLatest || archive == null || archive.loadState.refresh is androidx.paging.LoadState.NotLoading)
            }.collect { atTail ->
                if (atTail) readingHistory = false
            }
        }
        val motion = LocalBubbleMotion.current
        val opening = motion != null && motion.opening > 0
        LaunchedEffect(state, opening, readingHistory, dragging, settings.displaySetting.enableAutoScroll, canFollowLiveEnd) {
            if (!opening || readingHistory || dragging || !settings.displaySetting.enableAutoScroll || !canFollowLiveEnd) return@LaunchedEffect
            snapshotFlow {
                val layout = state.layoutInfo
                val end = layout.visibleItemsInfo.lastOrNull()
                if (state.isScrollInProgress || !state.canScrollForward || end == null ||
                    end.index < layout.totalItemsCount - 3) null
                else layout.totalItemsCount to (end.offset + end.size)
            }.collect { tail ->
                if (tail != null && tail.first > 0 && !state.isScrollInProgress && readingPosition.preferLatestRefresh) {
                    state.requestScrollToItem(tail.first - 1)
                }
            }
        }
        // 自动滚动到底部
        if (settings.displaySetting.enableAutoScroll && !readingHistory && !dragging && !opening && canFollowLiveEnd) {
            LaunchedEffect(state) {
                snapshotFlow { state.layoutInfo.visibleItemsInfo }.collect { visibleItemsInfo ->
                    // println("is bottom = ${visibleItemsInfo.isAtBottom()}, scroll = ${state.isScrollInProgress}, can_scroll = ${state.canScrollForward}, loading = $loading")
                    if (!state.isScrollInProgress && loadingState && readingPosition.preferLatestRefresh) {
                        if (visibleItemsInfo.isAtBottom()) {
                            state.requestScrollToItem(state.layoutInfo.totalItemsCount - 1)
                            // Log.i(TAG, "ChatList: scroll to ${conversationUpdated.messageNodes.lastIndex}")
                        }
                    }
                }
            }
        }

        val lastLiveMessage = conversation.messageNodes.lastOrNull()?.currentMessage
        val waitingForText = motion != null && loading && !compressing && processingStatus.isNullOrBlank() &&
            lastLiveMessage?.role != MessageRole.ASSISTANT
        val showLoadingRow = loading && !compressing && (motion == null ||
            waitingForText || !processingStatus.isNullOrBlank())
        LaunchedEffect(
            settings.displaySetting.enableAutoScroll,
            loadingState,
            state.isScrollInProgress,
            lastLiveMessage?.id,
            lastLiveMessage?.parts,
            readingHistory,
            opening,
            dragging,
            canFollowLiveEnd,
        ) {
            if (!canFollowLiveEnd || !readingPosition.preferLatestRefresh || branchUi.aligning || !settings.displaySetting.enableAutoScroll || !loadingState || readingHistory || opening || dragging ||
                state.isScrollInProgress) {
                return@LaunchedEffect
            }
            val layout = state.layoutInfo
            val total = layout.totalItemsCount
            val lastVisible = layout.visibleItemsInfo.maxOfOrNull { it.index } ?: return@LaunchedEffect
            // A long tool chain grows inside one LazyColumn item. Merely scrolling to the item index
            // reveals its top, not the final assistant text at its bottom.
            if (lastVisible >= (total - 4).coerceAtLeast(0) && total > 0) {
                // A huge multi-tool reply is one item; a very large offset is clamped to the list
                // end and reveals the final text without a second layout read/scroll mutation.
                state.scrollToItem(total - 1, Int.MAX_VALUE)
            }
        }

        // Measure user input only. Pagination, new content and IME adjustment cannot
        // trigger this by changing the index or the height of the first visible item.
        val compass = remember(state, density) {
            object : NestedScrollConnection {
                private val speed = TimelineFlick()
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    if (source == NestedScrollSource.UserInput) {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (speed.drag(consumed.y / density.density, now) && now - (recentFlick ?: -100L) >= 90L) {
                            recentFlick = now
                        }
                    }
                    return Offset.Zero
                }
            }
        }
        LaunchedEffect(recentFlick) {
            if (recentFlick != null) {
                delay(520)
                recentFlick = null
            }
        }

        // LazyPagingItems.get() is a load hint, not a passive row lookup.
        // During the first live-only layout Compose can transiently measure
        // row 0 of the incoming archive even though the user never requests it.
        // Keep following-latest rows passive until real reader motion. Retain
        // the one legitimate automatic case: the exact oldest row and actual
        // tail are both measured in the same undersized physical viewport.
        readingPosition.motionGeneration
        val readingPage = !readingPosition.preferLatestRefresh
        val fullPageFits by remember(state, archive, conversation.id) {
            derivedStateOf {
                val page = archive?.itemSnapshotList?.items.orEmpty()
                val oldest = page.firstOrNull() ?: return@derivedStateOf false
                val view = state.layoutInfo
                val oldestKey = if (oldest.sourceConversationId == conversation.id) oldest.id
                    else "archive-${oldest.sourceConversationId}-${oldest.id}"
                view.totalItemsCount > page.size &&
                    view.visibleItemsInfo.any { it.index == 0 && it.key == oldestKey && it.size > 0 } &&
                    view.visibleItemsInfo.any { it.key == ScrollBottomKey } &&
                    !state.canScrollBackward && !state.canScrollForward
            }
        }

        ChatFontProvider(displaySetting = settings.displaySetting) {
            LazyColumn(
                state = state,
                // 顶部留白放进 contentPadding，让消息可以滚动到透明标题栏下面
                contentPadding = PaddingValues(vertical = 16.dp) + PaddingValues(
                    top = innerPadding.calculateTopPadding(),
                    bottom = 32.dp + innerPadding.calculateBottomPadding(),
                ),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(compass)
                    .testTag("chat.timeline")
                    .semantics {
                        this[ReadingViewportEvidenceKey] = { readingPosition.evidence(state) }
                        // TalkBack and indexed reading navigation are explicit
                        // reader actions, even if the entire jump fits in a single
                        // frame without a DragInteraction.
                        scrollToIndex { index ->
                            if (index !in 0 until state.layoutInfo.totalItemsCount) false
                            else {
                                if (index == state.layoutInfo.totalItemsCount - 1) {
                                    readingHistory = false
                                    onLatest()
                                } else if (provisionalLatest) {
                                    // Local fallback can be read, but numeric positions
                                    // are not yet the global archive's history anchor.
                                    scope.launch { state.scrollToItem(index) }
                                } else {
                                    readingPosition.beginReaderScroll()
                                    readingHistory = true
                                    scope.launch { state.scrollToItem(index) }
                                        .invokeOnCompletion { readingPosition.endReaderScroll() }
                                }
                                true
                            }
                        }
                    }
                    .topFadingEdge(innerPadding.calculateTopPadding() + 24.dp)
                    .hazeSource(state = hazeState),
            ) {
                if (provisionalLatest && liveUnifiedTail.isEmpty()) {
                    item(key = "TimelineAwaitingLocalTail") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                            me.rerere.rikkahub.ui.floating.HistoryLoader()
                        }
                    }
                }
                if (archive != null && !provisionalLatest) {
                    val count = minOf(visibleCount, archive.itemCount)
                    items(
                        count = count,
                        key = archive.itemKey { node ->
                            if (node.sourceConversationId == conversation.id && node.id !in liveUnifiedTailIds) {
                                node.id
                            } else {
                                "archive-${node.sourceConversationId}-${node.id}"
                            }
                        },
                    ) { index ->
                        // A short viewport can compose the oldest loaded item at the live end.
                        // Automatic backfill must not add a loading row above those replies.
                        if (index == 0 && state.canScrollForward && !LocalScrollCaptureInProgress.current &&
                            archive.loadState.prepend is androidx.paging.LoadState.Loading) {
                            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                                me.rerere.rikkahub.ui.floating.HistoryLoader()
                            }
                        }
                        val archived = if (readingPage || fullPageFits) archive[index] else archive.peek(index)
                        archived?.takeIf { it.id !in liveUnifiedTailIds }?.let { archivedNode ->
                            val currentSource = archivedNode.sourceConversationId == conversation.id
                            val node = if (currentSource) {
                                conversation.messageNodes.firstOrNull { it.id == archivedNode.id } ?: archivedNode
                            } else {
                                archivedNode
                            }
                            val current = node.currentMessage
                            // The active reply can already be in Room before its first text delta.
                            val streaming = currentSource && node.id == streamingNodeId
                            when (node.chatReplyRow(hideThinking, streaming, currentSource)) {
                                ChatReplyRow.OMIT -> return@let
                                ChatReplyRow.VERSIONS -> {
                                    ChatMessageBranchSelector(node, onUpdate = onUpdateMessage)
                                    return@let
                                }
                                ChatReplyRow.MESSAGE -> Unit
                            }
                            val snapshot = archive.itemSnapshotList
                            val previousMessage = (index - 1 downTo snapshot.placeholdersBefore).firstNotNullOfOrNull { prior ->
                                snapshot.getOrNull(prior)?.takeIf {
                                    !it.currentMessage.isNativeTimelineCheckpoint &&
                                        it.chatReplyRow(hideThinking, streaming = false) == ChatReplyRow.MESSAGE
                                }?.currentMessage
                            }
                            if (previousMessage != null && !current.isNativeTimelineCheckpoint) {
                                Spacer(Modifier.height(precedingGap(previousMessage.role, current.role)))
                            }
                            if (!current.isNativeTimelineCheckpoint && shouldShowChatTimeSeparator(previousMessage?.createdAt, current.createdAt)) {
                                Text(
                                    text = formatChatTimelineTime(current),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                                )
                            }
                            ChatBranchFrame(
                                node.id,
                                current.role,
                                settings.displaySetting.bubbleOpacity,
                                inMovingBranch = index > split,
                                draft = preview?.takeIf { index == cutoff },
                                showControl =
                                archivedNode.sourceConversationId == conversation.id && !selectionState.selecting,
                            ) {
                                val sourceWindow = archivedNode.sourceConversationId
                                ListSelectableItem(
                                    key = node.id,
                                    onSelectChange = {
                                        if (!selectedItems.contains(node.id)) {
                                            selectedItems.add(node.id)
                                        } else {
                                            selectedItems.remove(node.id)
                                        }
                                    },
                                    selectedKeys = selectedItems,
                                    enabled = selectionState.selecting,
                                ) {
                                    ChatMessage(
                                        node = node,
                                        model = current.modelId?.let(modelById::get) ?: current.snapshotModel(),
                                        assistant = assistant,
                                        loading = streaming,
                                        lastMessage =
                                        currentSource && node.id == conversation.messageNodes.lastOrNull()?.id,
                                        readOnly = sourceWindow == null,
                                        highlighted = current.id == focusMessageId &&
                                            (focusPartId == null || current.partIndexOf(focusPartId) != null),
                                        onFork = { partId ->
                                            sourceWindow?.let { onTimelineFork(it, current, partId) }
                                        },
                                        onRegenerate = {
                                            sourceWindow?.let { onTimelineRegenerate(it, current) }
                                        },
                                        onEdit = {
                                            sourceWindow?.let { onTimelineEdit(it, current.forOrdinaryChat()) }
                                        },
                                        onCorrectText = onCorrectText.takeIf { currentSource },
                                        onShare = { selectionState.start(listOf(node.id)) },
                                        onBubbleVisibility = { key, hide -> sourceWindow?.let { onBubbleVisibility(it, current.id, key, hide) } },
                                        onDelete = {
                                            sourceWindow?.let { onTimelineDelete(it, current) }
                                        },
                                        onReply = { partIndex, segmentIndex ->
                                            onReply(current.forOrdinaryChat(), partIndex, segmentIndex)
                                        },
                                        onOpenReplyReference = if (currentSource) onOpenReplyReference else ({}),
                                        onUpdate = if (currentSource) onUpdateMessage else ({}),
                                        isFavorite = node.isFavorite,
                                        onToggleFavorite = sourceWindow?.takeIf {
                                            onTimelineToggleFavorite != null
                                        }?.let { id ->
                                            { onTimelineToggleFavorite?.invoke(id, node) }
                                        },
                                        onToggleReaction = sourceWindow?.takeIf {
                                            onTimelineToggleReaction != null
                                        }?.let { id ->
                                            { partId, segment, emoji ->
                                                onTimelineToggleReaction?.invoke(id, node, partId, segment, emoji)
                                            }
                                        },
                                        onTapAssistant = onTapAssistant,
                                        onTranslate = onTranslate.takeIf { currentSource },
                                        onClearTranslation = if (currentSource) onClearTranslation else ({}),
                                        activeCalls = if (currentSource) activeCalls else emptyList(),
                                        onToolApproval = if (currentSource) approvalFor(node) else null,
                                        onToolAnswer = if (currentSource) answerFor(node) else null,
                                    )
                                }
                            }
                        }
                    }
                }
                if (archive == null) {
                    itemsIndexed(
                        items = if (preview == null) conversation.messageNodes else conversation.messageNodes.take(visibleCount),
                        key = { _, item -> item.id },
                    ) { index, node ->
                        val current = node.currentMessage
                        val focused = current.id == focusMessageId &&
                            (focusPartId == null || current.partIndexOf(focusPartId) != null)
                        val hidden = current.isHiddenFromTimeline
                        val deleted = current.isPermanentlyDeleted

                        val showMessage = !deleted && (!hidden || focused)
                        if (showMessage) {
                            val streaming = node.id == streamingNodeId
                            if (!hidden) when (node.chatReplyRow(hideThinking, streaming)) {
                                ChatReplyRow.OMIT -> return@itemsIndexed
                                ChatReplyRow.VERSIONS -> {
                                    ChatMessageBranchSelector(node, onUpdate = onUpdateMessage)
                                    return@itemsIndexed
                                }
                                ChatReplyRow.MESSAGE -> Unit
                            }
                            val previousMessage = conversation.messageNodes
                                .subList(0, index)
                                .asReversed()
                                .firstOrNull {
                                    !it.currentMessage.isHiddenFromTimeline &&
                                        !it.currentMessage.isPermanentlyDeleted &&
                                        !it.currentMessage.isNativeTimelineCheckpoint &&
                                        it.chatReplyRow(hideThinking, streaming = false) == ChatReplyRow.MESSAGE
                                }
                                ?.currentMessage
                            if (previousMessage != null && !current.isNativeTimelineCheckpoint) {
                                Spacer(Modifier.height(precedingGap(previousMessage.role, current.role)))
                            }
                            if (!current.isNativeTimelineCheckpoint && shouldShowChatTimeSeparator(previousMessage?.createdAt, current.createdAt)) {
                                Text(
                                    text = formatChatTimelineTime(current),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
                                )
                            }
                            ChatBranchFrame(
                                node.id,
                                current.role,
                                settings.displaySetting.bubbleOpacity,
                                inMovingBranch = index > split,
                                draft = preview?.takeIf { index == cutoff },
                                showControl = !hidden && !selectionState.selecting,
                            ) {
                                ListSelectableItem(
                                    key = node.id,
                                    onSelectChange = {
                                        if (!selectedItems.contains(node.id)) {
                                            selectedItems.add(node.id)
                                        } else {
                                            selectedItems.remove(node.id)
                                        }
                                    },
                                    selectedKeys = selectedItems,
                                    enabled = selectionState.selecting,
                                ) {
                                    when {
                                        hidden && focused -> {
                                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Surface(
                                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                                    shape = MaterialTheme.shapes.large,
                                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth().padding(
                                                            horizontal = 12.dp,
                                                            vertical = 6.dp
                                                        ),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                    ) {
                                                        Text(
                                                            "已隐藏 · Archive",
                                                            style = MaterialTheme.typography.labelMedium,
                                                        )
                                                        TextButton(onClick = { onRestoreHidden(current) }) {
                                                            Text("恢复到时间线")
                                                        }
                                                    }
                                                }
                                                ChatMessage(
                                                    node = node,
                                                    model =
                                                    current.modelId?.let(modelById::get) ?: current.snapshotModel(),
                                                    assistant = assistant,
                                                    loading = false,
                                                    onRegenerate = { onRegenerate(current) },
                                                    onEdit = { onEdit(current.forOrdinaryChat()) },
                                                    onCorrectText = onCorrectText,
                                                    onFork = { partId -> onForkMessage(current, partId) },
                                                    onBubbleVisibility = { key, hide -> onBubbleVisibility(conversation.id, current.id, key, hide) },
                                    onDelete = { onDelete(current) },
                                                    onReply = { partIndex, segmentIndex ->
                                                        onReply(current.forOrdinaryChat(), partIndex, segmentIndex)
                                                    },
                                                    onOpenReplyReference = onOpenReplyReference,
                                                    onShare = { selectionState.start(listOf(node.id)) },
                                                    onUpdate = onUpdateMessage,
                                                    isFavorite = node.isFavorite,
                                                    onToggleFavorite = { onToggleFavorite?.invoke(node) },
                                                    onToggleReaction = { partId, segment, emoji ->
                                                        onToggleReaction?.invoke(node, partId, segment, emoji)
                                                    },
                                                    onTapAssistant = onTapAssistant,
                                                    onTranslate = onTranslate,
                                                    onClearTranslation = onClearTranslation,
                                                    activeCalls = activeCalls,
                                                    onToolApproval = approvalFor(node),
                                                    onToolAnswer = answerFor(node),
                                                    lastMessage = false,
                                                )
                                            }
                                        }

                                        else -> ChatMessage(
                                            node = node,
                                            highlighted = focused,
                                            model = current.modelId?.let(modelById::get) ?: current.snapshotModel(),
                                            assistant = assistant,
                                            loading = streaming,
                                            onRegenerate = { onRegenerate(current) },
                                            onEdit = { onEdit(current.forOrdinaryChat()) },
                                            onCorrectText = onCorrectText,
                                            onFork = { partId -> onForkMessage(current, partId) },
                                            onBubbleVisibility = { key, hide -> onBubbleVisibility(conversation.id, current.id, key, hide) },
                                    onDelete = { onDelete(current) },
                                            onReply = { partIndex, segmentIndex ->
                                                onReply(current.forOrdinaryChat(), partIndex, segmentIndex)
                                            },
                                            onOpenReplyReference = onOpenReplyReference,
                                            onShare = { selectionState.start(listOf(node.id)) },
                                            onUpdate = onUpdateMessage,
                                            isFavorite = node.isFavorite,
                                            onToggleFavorite = { onToggleFavorite?.invoke(node) },
                                            onToggleReaction = { partId, segment, emoji ->
                                                onToggleReaction?.invoke(node, partId, segment, emoji)
                                            },
                                            onTapAssistant = onTapAssistant,
                                            onTranslate = onTranslate,
                                            onClearTranslation = onClearTranslation,
                                            activeCalls = activeCalls,
                                            onToolApproval = approvalFor(node),
                                            onToolAnswer = answerFor(node),
                                            lastMessage = index == lastMessageIndex,
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    items(
                        count = minOf(liveUnifiedTail.size, (visibleCount - loadedArchiveNodes.size).coerceAtLeast(0)),
                        key = { index -> liveUnifiedTail[index].id },
                    ) { index ->
                        val live = liveUnifiedTail[index]
                        val current = live.currentMessage
                        val streaming = live.id == streamingNodeId
                        when (live.chatReplyRow(hideThinking, streaming)) {
                            ChatReplyRow.OMIT -> return@items
                            ChatReplyRow.VERSIONS -> {
                                ChatMessageBranchSelector(live, onUpdate = onUpdateMessage)
                                return@items
                            }
                            ChatReplyRow.MESSAGE -> Unit
                        }
                        val previous = liveUnifiedTail.subList(0, index).lastOrNull {
                            !it.currentMessage.isNativeTimelineCheckpoint &&
                                it.chatReplyRow(hideThinking, streaming = false) == ChatReplyRow.MESSAGE
                        } ?: loadedArchiveNodes.lastOrNull {
                            !it.currentMessage.isNativeTimelineCheckpoint &&
                                it.chatReplyRow(hideThinking, streaming = false) == ChatReplyRow.MESSAGE
                        }
                        if (previous != null && !current.isNativeTimelineCheckpoint) {
                            Spacer(Modifier.height(precedingGap(previous.currentMessage.role, current.role)))
                        }
                        ChatBranchFrame(
                            live.id,
                            current.role,
                            settings.displaySetting.bubbleOpacity,
                            inMovingBranch = loadedArchiveNodes.size + index > split,
                            draft = preview?.takeIf { loadedArchiveNodes.size + index == cutoff },
                            showControl = !selectionState.selecting,
                        ) {
                            ListSelectableItem(
                                key = live.id,
                                onSelectChange = {
                                    if (!selectedItems.contains(live.id)) {
                                        selectedItems.add(live.id)
                                    } else {
                                        selectedItems.remove(live.id)
                                    }
                                },
                                selectedKeys = selectedItems,
                                enabled = selectionState.selecting,
                            ) {
                                ChatMessage(
                                    node = live,
                                    highlighted = current.id == focusMessageId &&
                                        (focusPartId == null || current.partIndexOf(focusPartId) != null),
                                    model = current.modelId?.let(modelById::get) ?: current.snapshotModel(),
                                    assistant = assistant,
                                    loading = streaming,
                                    lastMessage = live.id == conversation.messageNodes.lastOrNull()?.id,
                                    onRegenerate = { onRegenerate(current) },
                                    onEdit = { onEdit(current.forOrdinaryChat()) },
                                    onCorrectText = onCorrectText,
                                    onFork = { partId -> onForkMessage(current, partId) },
                                    onBubbleVisibility = { key, hide -> onBubbleVisibility(conversation.id, current.id, key, hide) },
                                    onDelete = { onDelete(current) },
                                    onReply = { partIndex, segmentIndex ->
                                        onReply(current.forOrdinaryChat(), partIndex, segmentIndex)
                                    },
                                    onOpenReplyReference = onOpenReplyReference,
                                    onShare = { selectionState.start(listOf(live.id)) },
                                    onUpdate = onUpdateMessage,
                                    isFavorite = live.isFavorite,
                                    onToggleFavorite = { onToggleFavorite?.invoke(live) },
                                    onToggleReaction = { partId, segment, emoji ->
                                        onToggleReaction?.invoke(live, partId, segment, emoji)
                                    },
                                    onTapAssistant = onTapAssistant,
                                    onTranslate = onTranslate,
                                    onClearTranslation = onClearTranslation,
                                    activeCalls = activeCalls,
                                    onToolApproval = approvalFor(live),
                                    onToolAnswer = answerFor(live),
                                )
                            }
                        }
                    }
                }

                if (!loading && assistant.allowConversationSystemPrompt && onConversationSystemPromptChange != null) {
                    item(key = "ConversationSystemPrompt") {
                        Box(Modifier.padding(horizontal = 16.dp)) {
                            ConversationSystemPromptButton(
                                customSystemPrompt = conversation.customSystemPrompt,
                                onSystemPromptChange = onConversationSystemPromptChange,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }

                if (showLoadingRow && canFollowLiveEnd) {
                    item(LoadingIndicatorKey) {
                        Row(
                            modifier = if (waitingForText) Modifier.fillMaxWidth().padding(start = 16.dp, top = 6.dp)
                                else Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (LocalSoftwareSurface.current && lastLiveMessage?.role != MessageRole.ASSISTANT &&
                                (assistant.useAssistantAvatar || settings.displaySetting.showModelIcon)
                            ) {
                                ChatMessageAssistantAvatar(
                                    MessageRole.ASSISTANT, true, settings.getChatModelOf(conversation), assistant,
                                    portraitOnly = true,
                                )
                            }
                            if (waitingForText && motion != null) {
                                ReplySeed(
                                    motion,
                                    branchBubbleFill(MessageRole.ASSISTANT, settings.displaySetting.bubbleOpacity),
                                    Modifier.size(46.dp, 30.dp).semantics { contentDescription = "正在回复" },
                                )
                            } else {
                                ChatProcessingIndicator(processingStatus)
                            }
                        }
                    }
                }

                // 为了能正确滚动到这
                item(when {
                    hasNewestPage -> ScrollBottomKey
                    provisionalLatest -> TimelineProvisionalTailKey
                    else -> TimelinePageBoundaryKey
                }) {
                    Spacer(
                        Modifier
                            .fillMaxWidth()
                            .then(if (provisionalLatest) Modifier.testTag("chat.timeline.provisional-tail") else Modifier)
                            .then(
                                if (branchUi.aligning) Modifier.fillParentMaxHeight()
                                else Modifier.height(maxOf(5.dp, forkGap))
                            )
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            // 完成选择
            val selectableNodes = remember(loadedArchiveNodes, conversation.messageNodes, conversation.id) {
                selectableChatNodes(loadedArchiveNodes, conversation.messageNodes, conversation.id)
            }
            val selectedNodes = selectableNodes.filter { it.id in selectedItems }
            val selectedGroups = selectedNodes.groupBy { it.sourceConversationId ?: conversation.id }
                .mapValues { (_, nodes) -> nodes.map { it.currentMessage } }

            ChatSelectionToolbar(
                backdrop = hazeState,
                state = selectionState,
                allIds = selectableNodes.map { it.id },
                onConfirm = {
                    selectionState.selecting = false
                    if (selectedNodes.isNotEmpty()) showExportSheet = true
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = -(48).dp),
            )

            // 跨窗口多选仍可统一导出；隐藏/永久删除按真实来源窗口分组执行。
            ChatExportSheet(
                visible = showExportSheet,
                onDismissRequest = {
                    showExportSheet = false
                    selectedItems.clear()
                },
                conversation = conversation.copy(messageNodes = selectedNodes),
                selectedMessages = selectedNodes.map { it.currentMessage },
                onHide = {
                    if (archive == null) onHideSelected(it) else onTimelineHideSelected(selectedGroups)
                    selectedItems.clear()
                },
                onDelete = {
                    if (archive == null) onDeleteSelected(it) else onTimelineDeleteSelected(selectedGroups)
                    selectedItems.clear()
                },
            )

            val captureProgress = LocalScrollCaptureInProgress.current

            // 消息快速跳转
            val showJump = recentFlick != null && settings.displaySetting.showMessageJumper &&
                !captureProgress && (state.canScrollBackward || state.canScrollForward || !hasNewestPage)
            val onLeft = settings.displaySetting.messageJumperOnLeft
            if (LocalSoftwareSurface.current) {
                TimelineCompass(showJump, onLeft, state, hazeState, onLatest, readingPosition, hasNewestPage)
            } else {
                MessageJumper(show = showJump, onLeft = onLeft, scope = scope, state = state, backdrop = hazeState, onLatest = onLatest, readingPosition = readingPosition)
            }

            // Suggestion
            if (conversation.chatSuggestions.isNotEmpty() && !captureProgress) {
                ChatSuggestionsRow(
                    conversation = conversation,
                    onClickSuggestion = onClickSuggestion,
                    modifier = Modifier.align(Alignment.BottomCenter)
                )
            }
        }
    }
}

/** Bounded local data while the newest chronological archive page is pending.
 * It is a replacement projection, never stitched onto an unproven old page. */
internal fun provisionalTimelineTail(live: List<MessageNode>): List<MessageNode> =
    live.takeLast(64).filter { !it.currentMessage.isHiddenFromTimeline && !it.currentMessage.isPermanentlyDeleted }

internal fun unifiedTail(history: List<MessageNode>, live: List<MessageNode>, hasNewestPage: Boolean = true): List<MessageNode> {
    // Do not stitch a current window across an unloaded chronological gap.
    if (!hasNewestPage) return emptyList()
    val loaded = history.mapTo(hashSetOf()) { it.id }
    val latest = history.lastOrNull()?.currentMessage?.createdAt
    return live.drop(live.indexOfLast { it.id in loaded } + 1).filter { node ->
        node.id !in loaded && !node.currentMessage.isHiddenFromTimeline &&
            !node.currentMessage.isPermanentlyDeleted && (latest == null || node.currentMessage.createdAt >= latest)
    }
}
