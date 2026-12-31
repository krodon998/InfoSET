package me.rerere.rikkahub.ui.pages.chat

import me.rerere.rikkahub.ui.components.intelligent.UiMessageHost
import me.rerere.rikkahub.ui.components.message.BubbleMotion
import me.rerere.rikkahub.ui.components.message.FlightOverlay
import me.rerere.rikkahub.ui.components.message.LocalBubbleMotion
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import me.rerere.rikkahub.data.model.writableBranch
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.infoSetQuestionnaireAnswerOrNull
import me.rerere.ai.ui.infoSetQuestionnaireOrNull
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.partIndexOf
import me.rerere.ai.ui.stickerMetadata
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.ai.ContextComposer
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.datastore.getSelectedASRProvider
import me.rerere.rikkahub.data.db.entity.SharedStateKinds
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.blocksCompression
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.branchSwitches
import me.rerere.rikkahub.data.model.joinCandidates
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.data.model.availableContextTokens
import me.rerere.rikkahub.data.model.effectiveContextTokenBudget
import me.rerere.rikkahub.data.model.manualContextBudget
import me.rerere.rikkahub.data.model.lastContextTokens
import me.rerere.rikkahub.data.model.locateMomentOrigin
import me.rerere.rikkahub.data.model.locateReplyTarget
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.SharedStateRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.service.ActiveChatRequestModel
import me.rerere.rikkahub.service.BackgroundShellStatus
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.SessionActivity
import me.rerere.rikkahub.ui.components.ai.BackgroundTasksSheet
import me.rerere.rikkahub.ui.components.ai.ChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.ai.ChatInput
import me.rerere.rikkahub.ui.components.ai.chatSurfaceGlass
import me.rerere.rikkahub.ui.components.ai.ChatTopBarCapsule
import me.rerere.rikkahub.ui.components.ai.CompressionShortcut
import me.rerere.rikkahub.ui.components.ai.CompressionTimeline
import me.rerere.rikkahub.ui.components.ai.GravityField
import me.rerere.rikkahub.ui.components.ai.gravity
import me.rerere.rikkahub.ui.components.ai.CompressionWindow
import me.rerere.rikkahub.ui.components.ai.FilesPicker
import me.rerere.rikkahub.ui.components.ai.SearchMode
import me.rerere.rikkahub.ui.components.ai.StickerPickerSheet
import me.rerere.rikkahub.ui.components.ai.completion.WorkspaceCompletionProvider
import me.rerere.rikkahub.ui.components.ai.rememberChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.message.ChatQuestionnaireHandler
import me.rerere.rikkahub.ui.components.message.LocalBubbleBackdrop
import me.rerere.rikkahub.ui.components.message.LocalChatQuestionnaireHandler
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareDockInset
import me.rerere.rikkahub.ui.pages.software.LocalSoftwareSurface
import me.rerere.rikkahub.ui.pages.software.SoftwareAlertDialog
import me.rerere.rikkahub.ui.pages.software.systemReducedMotion
import me.rerere.rikkahub.ui.pages.software.visual.Infoset
import me.rerere.rikkahub.utils.base64Decode
import me.rerere.rikkahub.utils.navigateToChatPage
import me.rerere.ui.toast.ToastType
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.uuid.Uuid

internal fun shouldReadImportedHistory(pagedTimeline: Boolean, reachedStart: Boolean): Boolean =
    pagedTimeline && reachedStart

@Composable
fun ChatPage(
    id: Uuid,
    text: String?,
    files: List<Uri>,
    nodeId: Uuid? = null,
    messageId: Uuid? = null,
    partId: Uuid? = null,
    momentOrigin: Uuid? = null,
    onMomentOriginHandled: () -> Unit = {},
    pendingMomentIds: List<String> = emptyList(),
    onMomentsAttached: () -> Unit = {},
    pagedTimeline: Boolean = false,
    resumeMain: Boolean = false,
    branchOffset: Int? = null,
    composeFrom: String? = null,
    requestToken: String? = null,
    pendingLetters: Map<String, String> = emptyMap(),
    onLettersAttached: () -> Unit = {},
    viewportRouteActive: Boolean = true,
    pendingObjects: List<UIMessageAnnotation.ChatObjectReference> = emptyList(),
    onObjectsAttached: () -> Unit = {},
) {
    val vm: ChatVM = koinViewModel(
        parameters = {
            parametersOf(
                id.toString(),
                pagedTimeline && nodeId == null && branchOffset == null && messageId == null && momentOrigin == null
            )
        }
    )
    val filesManager: FilesManager = koinInject()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()

    val setting by vm.settings.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val loadingJob by vm.conversationJob.collectAsStateWithLifecycle()
    val processingStatus by vm.processingStatus.collectAsStateWithLifecycle()
    val activeRequestModel by vm.activeRequestModel.collectAsStateWithLifecycle()
    val currentChatModel by vm.currentChatModel.collectAsStateWithLifecycle()
    val assistant by vm.assistant.collectAsStateWithLifecycle()
    val errors by vm.errors.collectAsStateWithLifecycle()

    // 新会话发出第一条消息前，跟随抽屉当前选中的文件夹（#2133）
    val drawerVm: ChatDrawerVM = koinViewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity)
    val selectedFolderId by drawerVm.selectedFolderId.collectAsStateWithLifecycle()
    LaunchedEffect(selectedFolderId) {
        vm.updateDraftFolder(selectedFolderId)
    }

    val startVoiceMode = rememberVoiceModeStarter(vm, setting)

    val branchDrafts = androidx.lifecycle.viewmodel.compose.viewModel<ChatBranchDrafts>(
        viewModelStoreOwner = LocalContext.current as ComponentActivity,
    )
    val view = LocalView.current
    val readingPosition = remember(id, pagedTimeline, branchDrafts) { branchDrafts.positionFor(id, pagedTimeline) }
    val inputState = remember(vm) {
        branchDrafts.enter(id, vm.inputState).also { vm.inputState = it }
    }

    LaunchedEffect(inputState, pendingLetters) {
        if (pendingLetters.isNotEmpty()) {
            pendingLetters.forEach { (key, text) -> inputState.attachLetter(key, text) }
            onLettersAttached()
        }
    }
    LaunchedEffect(inputState, pendingObjects) {
        if (pendingObjects.isNotEmpty()) {
            pendingObjects.forEach(inputState::attachObject)
            onObjectsAttached()
        }
    }
    LaunchedEffect(inputState, pendingMomentIds) {
        if (pendingMomentIds.isNotEmpty()) {
            pendingMomentIds.forEach(inputState::attachMoment)
            onMomentsAttached()
        }
    }

    // 初始化输入状态（处理传入的 files 和 text 参数）
    LaunchedEffect(files, text) {
        if (files.isNotEmpty()) {
            val localFiles = filesManager.createChatFilesByContents(files)
            val contentTypes = files.mapNotNull { file ->
                filesManager.getFileMimeType(file)
            }
            val parts = buildList {
                localFiles.forEachIndexed { index, file ->
                    val type = contentTypes.getOrNull(index)
                    if (type?.startsWith("image/") == true) {
                        add(UIMessagePart.Image(url = file.toString()))
                    } else if (type?.startsWith("video/") == true) {
                        add(UIMessagePart.Video(url = file.toString()))
                    } else if (type?.startsWith("audio/") == true) {
                        add(UIMessagePart.Audio(url = file.toString()))
                    }
                }
            }
            inputState.messageContent = parts
        }
        text?.base64Decode()?.let { decodedText ->
            if (decodedText.isNotEmpty()) {
                inputState.setMessageText(decodedText)
            }
        }
    }

    val jumpRequested = messageId != null || nodeId != null || momentOrigin != null
    var explicitTargetHandled by rememberSaveable(id.toString(), messageId?.toString(), nodeId?.toString()) {
        mutableStateOf(false)
    }
    val chatListState = if (pagedTimeline && branchOffset == null) {
        // Saved indices are local to a Paging generation. On return the same index
        // may belong to an entirely different window. RestoreChatViewport owns
        // the saved message, source and pixel offset, including a pinned live end.
        remember(id) { LazyListState(firstVisibleItemIndex = if (jumpRequested) 0 else Int.MAX_VALUE / 2) }
    } else androidx.compose.runtime.key(id) {
        val anchor = if (branchOffset != null) conversation.messageNodes.indexOfFirst { it.id == nodeId } else -1
        rememberLazyListState(
            initialFirstVisibleItemIndex = if (anchor >= 0) anchor else if (jumpRequested) 0 else Int.MAX_VALUE / 2,
            initialFirstVisibleItemScrollOffset = if (anchor >= 0) -(branchOffset ?: 0) else 0,
        )
    }
    val composerFocus = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        vm.reconcileOnResume()
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
        composerFocus.clearFocus(force = true)
        keyboard?.hide()
    }
    val repository: ConversationRepository = koinInject()
    val routes by remember(conversation.assistantId) {
        repository.observeBranchMetadata(conversation.assistantId)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val branches = remember(id, routes, conversation.messageNodes, loadingJob) {
        val switches = branchSwitches(id, routes)
        val origin = conversation.config?.forkOrigin
        if (origin?.waitForReply == true && origin.childNode in switches) {
            val index = conversation.messageNodes.indexOfFirst { it.id == origin.childNode }
            val visible = index >= 0 && conversation.messageNodes.asSequence().drop(index + 1).any { node ->
                val reply = node.currentMessage
                reply.role == me.rerere.ai.core.MessageRole.ASSISTANT && reply.parts.any {
                    (it is UIMessagePart.Text && it.text.isNotBlank()) || it is UIMessagePart.Image ||
                        it is UIMessagePart.Audio || it is UIMessagePart.Video
                }
            }
            if (visible || loadingJob == null) switches else switches - origin.childNode
        } else switches
    }
    val relatives = remember(id, routes) { joinCandidates(id, routes) }
    val currentBranch = routes.find { it.id == id }
    val host = LocalContext.current
    fun rememberMain(main: Uuid) {
        host.writeStringPreference("infoset.primaryConversationIdV2.${conversation.assistantId}", main.toString())
        host.writeStringPreference("infoset.primaryConversationId.${conversation.assistantId}", main.toString())
    }
    val liveMain = remember(id, routes) { writableBranch(id, routes) }
    LaunchedEffect(id, resumeMain, liveMain) {
        if (resumeMain && liveMain != null && liveMain != id) {
            rememberMain(liveMain)
            navController.switchChatBranch(id.toString(), Screen.Chat(id = liveMain.toString(), unifiedTimeline = true))
        }
    }
    var mergeOpen by rememberSaveable(id.toString()) { mutableStateOf(false) }
    if (mergeOpen && currentBranch != null) {
        BranchJoinDialog(currentBranch, relatives, onDismiss = { mergeOpen = false }) { main, side, note, name ->
            repository.joinBranches(conversation.assistantId, main, side, "user:self", note, name)
            mergeOpen = false
            if (pagedTimeline) rememberMain(main)
            if (main != id) navController.switchChatBranch(
                id.toString(), Screen.Chat(id = main.toString(), unifiedTimeline = pagedTimeline)
            )
        }
    }
    var arrived by rememberSaveable(id.toString()) { mutableStateOf(branchOffset == null) }
    var positioned by remember(id, nodeId) { mutableStateOf(arrived || nodeId == null) }
    val slide = remember(id) { Animatable(if (arrived) 0f else 1f) }
    var leaving by remember(id) { mutableStateOf(false) }
    var rename by rememberSaveable(id.toString()) { mutableStateOf<String?>(null) }
    var branchActions by rememberSaveable(id.toString()) { mutableStateOf<String?>(null) }
    branchActions?.let { title ->
        BranchActionsDialog(
            title = title.ifBlank { "主线" },
            canMerge = relatives.isNotEmpty(),
            onDismiss = { branchActions = null },
            onRename = {
                branchActions = null
                rename = title
            },
            onMerge = {
                branchActions = null
                mergeOpen = true
            },
        )
    }
    rename?.let { value ->
        SoftwareAlertDialog(
            onDismissRequest = { rename = null },
            title = { Text("更改分支名") },
            text = {
                androidx.compose.material3.OutlinedTextField(
                    value,
                    { rename = it },
                    singleLine = true,
                    label = { Text("分支名") }
                )
            },
            confirmButton = {
                TextButton(enabled = value.isNotBlank(), onClick = {
                    vm.updateTitle(value)
                    rename = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { rename = null }) { Text("取消") } },
        )
    }
    var slidingFrom by remember(id, nodeId) { mutableStateOf(nodeId.takeIf { branchOffset != null }) }
    val branchUi = ChatBranchUi(
        branches,
        { slide.value },
        { branchActions = it },
        slidingFrom = slidingFrom,
        aligning = nodeId != null && !arrived,
        awaitingLayout = !positioned && !arrived,
        joined = routes.filter { it.join?.mainId == id }.sortedBy { it.join?.createdAt },
        archivedInto = currentBranch?.join?.let { liveMain ?: it.mainId },
    ) { node, next ->
        if (!leaving && arrived) {
            leaving = true
            scope.launch {
                var switched = false
                try {
                    if (repository.hasBranchTarget(conversation.assistantId, next) &&
                        vm.prepareBranch(next.conversationId, conversation.assistantId, next.nodeId)) {
                        val offset =
                            chatListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == node || it.key == "archive-$id-$node" }?.offset ?: 0
                        slidingFrom = node
                        slide.animateTo(1f, tween(180))
                        switched = navController.switchChatBranch(id.toString(), Screen.Chat(
                            id = next.conversationId.toString(),
                            nodeId = next.nodeId.takeUnless { it == next.conversationId }?.toString(),
                            branchOffset = offset,
                            unifiedTimeline = pagedTimeline,
                        ))
                        if (switched) branchDrafts.leave(id, inputState, null)
                    }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    android.widget.Toast.makeText(host, "分支暂时无法载入", android.widget.Toast.LENGTH_SHORT).show()
                } finally {
                    if (!switched) {
                        leaving = false
                        slidingFrom = null
                        slide.snapTo(0f)
                    }
                }
            }
        }
    }
    val sessionReady by vm.sessionReady.collectAsStateWithLifecycle()
    val reachedStart by vm.reachedStart.collectAsStateWithLifecycle()
    // A promoted branch might have been hidden before it became the writable timeline.
    val hiddenWindows = setting.timelineHiddenWindows[conversation.assistantId.toString()].orEmpty() - id.toString()
    val hideCurrentFromTimeline = pagedTimeline && messageId == null && nodeId == null && id.toString() in hiddenWindows
    // 主叙说从第一帧就是全局时间线；不能先画当前窗口、滚到顶部后才挂载其他窗口，
    // 否则跨窗口的较新消息会被排到当前窗口旧消息上方，形成“分两段”的假时间顺序。
    var archiveInitialKey by rememberSaveable(id.toString()) { mutableStateOf<Int?>(null) }
    // Branch hops use one preloaded window. The global archive belongs to the main timeline.
    val archive = if (pagedTimeline && branchOffset == null) {
        remember(
            repository,
            conversation.assistantId,
            id,
            hiddenWindows,
            archiveInitialKey,
        ) {
            repository.importedHistory(
                conversation.assistantId,
                id,
                hiddenWindows,
                initialKey = archiveInitialKey,
                preferLatest = { readingPosition.preferLatestRefresh },
            )
        }.collectAsLazyPagingItems()
    } else {
        null
    }
    val historyCount = archive?.itemCount ?: 0
    fun returnToLatest() {
        val wasFollowing = readingPosition.preferLatestRefresh
        readingPosition.requestLatest()
        if (archive != null && !archive.hasNewestPage()) {
            // A default/newest refresh already in flight does not need to be
            // discarded just because a user sends another message. A genuine
            // old-page intent, however, must explicitly request the latest.
            val latestRequest = archiveInitialKey == null || archiveInitialKey == Int.MAX_VALUE
            if (!wasFollowing || !latestRequest) {
                if (archiveInitialKey != Int.MAX_VALUE) archiveInitialKey = Int.MAX_VALUE
                else archive.refresh()
            } else if (archive.loadState.refresh is androidx.paging.LoadState.Error) {
                archive.retry()
            }
        }
        // Also position the bounded local tail while the new global page loads.
        chatListState.requestScrollToItem(Int.MAX_VALUE / 2)
    }
    LaunchedEffect(chatListState, vm, pagedTimeline, reachedStart, conversation.messageNodes.size, archive, viewportRouteActive) {
        if (pagedTimeline && viewportRouteActive) {
            androidx.compose.runtime.snapshotFlow {
                // At the live end, archive[0] would move Paging's refresh anchor to the
                // oldest row. Normal item access still fills an undersized viewport.
                // The interim live-only projection can report index 0 before its
                // archive page is measured. That is not a request to fetch the
                // preceding 64 rows. Observe actual reader intent as well as the
                // oldest visible region; ordinary LazyColumn item access still
                // fills an undersized viewport.
                readingPosition.motionGeneration
                vm.chatListInitialized && (archive == null ||
                    !readingPosition.preferLatestRefresh && chatListState.canScrollForward) &&
                    chatListState.firstVisibleItemIndex < 6 && (chatListState.isScrollInProgress ||
                        conversation.messageNodes.size < 6 || !chatListState.canScrollBackward && vm.chatListInitialized)
            }.collect { nearTop ->
                if (nearTop) {
                    if (archive != null) {
                        if (archive.itemCount > 0) archive[0]
                    } else if (!reachedStart) {
                        vm.prependHistory()
                    }
                }
            }
        }
    }
    var pendingReply by remember(vm) { mutableStateOf<UIMessageAnnotation.ReplyReference?>(null) }
    var locating by remember(vm) { mutableStateOf<RequestFocus?>(null) }
    val toaster = LocalToaster.current
    var requestConsumed by rememberSaveable(requestToken) { mutableStateOf(false) }
    val fromRequest = requestToken != null
    if (fromRequest && !requestConsumed && locating == null) {
        LaunchedEffect(requestToken, sessionReady, conversation) {
            if (!sessionReady) {
                vm.fullConversation()
                return@LaunchedEffect
            }
            if (!vm.showsLiveConversation(conversation)) return@LaunchedEffect
            val target = if (nodeId != null && messageId != null && partId != null) {
                RequestTarget(id, nodeId, messageId, partId)
            } else null
            vm.chatListInitialized = true
            val call = pendingReplies(conversation, activeOnly = true).firstOrNull { it.id == messageId }
                ?.calls?.firstOrNull { it.target == target }
            if (call != null) {
                locating = RequestFocus(call.target, call.name)
            } else {
                requestConsumed = true
                vm.reconcileOnResume()
                toaster.show("请求已处理或原消息已移除。")
                chatListState.requestScrollToItem(Int.MAX_VALUE / 2)
            }
        }
    }
    if (locating != null) {
        LocatePendingReply(
            focus = requireNotNull(locating),
            conversation = conversation,
            state = chatListState,
            archive = archive,
            initialKey = archiveInitialKey,
            hidden = hideCurrentFromTimeline,
            pageOf = { target ->
                repository.importedHistoryPageStart(conversation.assistantId, id, hiddenWindows, target)
            },
            loadPage = { archiveInitialKey = it },
            finished = { status ->
                requestConsumed = true
                locating = null
                if (status != null) toaster.show(status)
            },
        )
    }
    RestoreChatViewport(
        chatId = id,
        owner = conversation.assistantId,
        state = chatListState,
        archive = archive,
        memory = readingPosition,
        routeActive = viewportRouteActive,
        followReflow = setting.displaySetting.enableAutoScroll,
        live = if (hideCurrentFromTimeline) emptyList() else conversation.messageNodes,
        explicitJump = (!fromRequest && !explicitTargetHandled && (messageId != null || nodeId != null) &&
            (branchOffset == null || !arrived)) ||
            (fromRequest && !requestConsumed) || momentOrigin != null || pendingReply != null || locating != null,
        initialKey = archiveInitialKey,
        pageOf = { origin, message ->
            repository.importedHistoryPageStart(conversation.assistantId, id, hiddenWindows, message, origin)
        },
        loadPage = { archiveInitialKey = it },
        initialized = { vm.chatListInitialized = true },
    )
    LaunchedEffect(pendingReply, conversation, sessionReady, historyCount, archiveInitialKey, archive) {
        val reference = pendingReply ?: return@LaunchedEffect

        if (pagedTimeline && archive != null) {
            var rows = archive.itemSnapshotList.items
            var archiveIndex = rows.indexOfFirst { node ->
                node.messages.any { it.id == reference.targetMessageId }
            }
            if (archiveIndex < 0) {
                val directPage = repository.importedHistoryPageStart(
                    assistantId = conversation.assistantId,
                    current = id,
                    hidden = hiddenWindows,
                    targetMessageId = reference.targetMessageId,
                )
                if (directPage != null) {
                    Log.i("ChatReplyJump", "directPage=$directPage initialKey=$archiveInitialKey snapshot=${rows.size}")
                    if (archiveInitialKey != directPage) {
                        archiveInitialKey = directPage
                        return@LaunchedEffect
                    }
                    // A direct-key Pager may publish its page after this effect
                    // starts. Wait for the exact source row, not a matching count.
                    rows = androidx.compose.runtime.snapshotFlow { archive.itemSnapshotList.items }
                        .first { page -> page.any { node ->
                            node.messages.any { it.id == reference.targetMessageId }
                        } }
                    archiveIndex = rows.indexOfFirst { node ->
                        node.messages.any { it.id == reference.targetMessageId }
                    }
                }
            }
            if (archiveIndex >= 0) {
                val node = rows[archiveIndex]
                val branchIndex = node.messages.indexOfFirst { it.id == reference.targetMessageId }
                val currentSource = node.sourceConversationId == conversation.id
                // A row outside the live display window still has a persisted
                // selection. Null live lookup is not evidence of a changed
                // branch and must not keep re-selecting an already selected one.
                val selectedBranch = conversation.messageNodes.firstOrNull { it.id == node.id }
                    ?.selectIndex ?: node.selectIndex
                if (currentSource && branchIndex >= 0 && selectedBranch != branchIndex) {
                    if (!sessionReady) vm.fullConversation()
                    else if (vm.showsLiveConversation(conversation)) vm.selectMessageNode(node.id, branchIndex)
                    return@LaunchedEffect
                }

                // Numeric indices belong to one Paging snapshot. Keep the
                // explicit quote navigation active until the exact stable row
                // has been measured; otherwise viewport restoration/paging
                // can process a stale anchor before the requested page arrives.
                val attempts = ReadingRepairBudget()
                while (true) {
                    val snapshot = archive.itemSnapshotList
                    val history = snapshot.items
                    val index = history.indexOfFirst { it.id == node.id &&
                        it.sourceConversationId == node.sourceConversationId }
                    if (index < 0) return@LaunchedEffect
                    val liveTail = unifiedTail(history, conversation.messageNodes, archive.hasNewestPage())
                    val liveIndex = if (currentSource) liveTail.indexOfFirst { it.id == node.id } else -1
                    val position = if (liveIndex >= 0) history.size + liveIndex else index
                    val key: Any = if (currentSource) node.id else "archive-${node.sourceConversationId}-${node.id}"
                    val layout = chatListState.layoutInfo
                    if (layout.visibleItemsInfo.any { it.key == key && it.size > 0 }) {
                        Log.i("ChatReplyJump", "measured target index=$position snapshot=${history.size}")
                        // Record deliberate reader motion across the asynchronous
                        // page swap before restoring ordinary viewport tracking.
                        readingPosition.beginReaderScroll()
                        readingPosition.endReaderScroll()
                        pendingReply = null
                        return@LaunchedEffect
                    }
                    val projection = ReadingRepairTarget(history.firstOrNull()?.id, history.lastOrNull()?.id,
                        position, layout.viewportStartOffset, 0)
                    if (!attempts.take(projection)) {
                        Log.w("ChatReplyJump", "target did not measure after bounded requests")
                        pendingReply = null
                        return@LaunchedEffect
                    }
                    chatListState.requestScrollToItem(position)
                    val measured = kotlinx.coroutines.withTimeoutOrNull(3_000) {
                        androidx.compose.runtime.snapshotFlow {
                            archive.itemSnapshotList !== snapshot ||
                                chatListState.layoutInfo.let { next ->
                                    next !== layout && next.visibleItemsInfo.any { it.size > 0 }
                                }
                        }.first { it }
                    }
                    if (measured == null) {
                        Log.w("ChatReplyJump", "waiting for measured target position=$position")
                    }
                }
            }

            if (historyCount > 0) {
                archive[0]
                chatListState.scrollToItem(0)
                return@LaunchedEffect
            }
        }

        val location = conversation.locateReplyTarget(reference)
        if (location == null) {
            if (!sessionReady) {
                vm.fullConversation()
            } else if (vm.showsLiveConversation(conversation)) {
                pendingReply = null
            }
            return@LaunchedEffect
        }
        if (conversation.messageNodes[location.nodeIndex].selectIndex != location.branchIndex) {
            if (!sessionReady) {
                vm.fullConversation()
            } else if (vm.showsLiveConversation(conversation)) {
                vm.selectMessageNode(location.nodeId, location.branchIndex)
            }
            return@LaunchedEffect
        }
        chatListState.animateScrollToItem(location.nodeIndex)
        pendingReply = null
    }
    LaunchedEffect(momentOrigin, conversation, sessionReady) {
        val origin = momentOrigin ?: return@LaunchedEffect
        if (!sessionReady) {
            vm.fullConversation()
            return@LaunchedEffect
        }
        if (!vm.showsLiveConversation(conversation) || conversation.id != id ||
            conversation.messageNodes.isEmpty()) {
            return@LaunchedEffect
        }
        val location = conversation.locateMomentOrigin(id, origin)
        if (location == null) {
            vm.chatListInitialized = true
            onMomentOriginHandled()
            return@LaunchedEffect
        }
        if (conversation.messageNodes[location.nodeIndex].selectIndex != location.branchIndex) {
            vm.selectMessageNode(location.nodeId, location.branchIndex)
        }
        chatListState.scrollToItem(historyCount + location.nodeIndex)
        vm.chatListInitialized = true
        onMomentOriginHandled()
    }
    LaunchedEffect(nodeId, messageId, partId, conversation.messageNodes.size, sessionReady, archive) {
        if (momentOrigin != null || fromRequest || explicitTargetHandled) return@LaunchedEffect
        if (branchOffset != null && arrived) return@LaunchedEffect
        if ((messageId != null || nodeId != null) && !sessionReady) {
            if (branchOffset != null && conversation.messageNodes.isEmpty()) {
                vm.fullConversation()
                return@LaunchedEffect
            }
            if (branchOffset == null || conversation.messageNodes.none { it.id == nodeId }) {
                vm.fullConversation()
                return@LaunchedEffect
            }
        }
        if (conversation.messageNodes.isEmpty()) {
            if (branchOffset != null && vm.showsLiveConversation(conversation)) {
                slide.snapTo(0f)
                arrived = true
            }
            return@LaunchedEffect
        }
        val hasExplicitTarget = messageId != null || nodeId != null
        if (branchOffset != null && !hasExplicitTarget && !arrived) {
            chatListState.requestScrollToItem(Int.MAX_VALUE / 2)
            positioned = true
            slide.animateTo(0f, tween(220))
            arrived = true
        }
        if (hasExplicitTarget) {
            val target = when {
                messageId != null -> conversation.messageNodes.mapIndexedNotNull { index, node ->
                    val branchIndex = node.messages.indexOfFirst { it.id == messageId }
                    if (branchIndex >= 0) Triple(index, node, branchIndex) else null
                }.firstOrNull()
                nodeId != null -> conversation.messageNodes.indexOfFirst { it.id == nodeId }
                    .takeIf { it >= 0 }
                    ?.let { index ->
                        val node = conversation.messageNodes[index]
                        Triple(index, node, node.selectIndex)
                    }
                else -> null
            }
            if (target != null) {
                val (index, node, branchIndex) = target
                if (node.selectIndex != branchIndex) {
                    vm.selectMessageNode(node.id, branchIndex)
                }
                // partIndexOf also resolves deterministic IDs for legacy messages that predate persisted part IDs.
                partId?.let { node.messages[branchIndex].partIndexOf(it) }
                val position = if (archive == null) index else {
                    // A unified page includes this conversation. Adding its size to the full
                    // conversation index can overshoot the list and snap to the last reply.
                    androidx.compose.runtime.snapshotFlow { archive.loadState.refresh }
                        .first { it !is androidx.paging.LoadState.Loading }
                    val rows = archive.itemSnapshotList.items
                    val inPage = rows.indexOfFirst { it.id == node.id && it.sourceConversationId == id }
                    if (inPage >= 0) inPage else {
                        val direct = repository.importedHistoryPageStart(
                            conversation.assistantId, id, hiddenWindows, node.currentMessage.id, id,
                        )
                        if (direct != null && direct != archiveInitialKey) {
                            archiveInitialKey = direct
                            return@LaunchedEffect
                        }
                        val liveIndex = unifiedTail(rows, conversation.messageNodes, archive.hasNewestPage()).indexOfFirst { it.id == node.id }
                        if (liveIndex >= 0) rows.size + liveIndex else null
                    }
                }
                if (position != null) {
                    if (branchOffset != null && archive != null) {
                        // Paging may publish rows before LazyColumn has measured the matching items.
                        kotlinx.coroutines.withTimeoutOrNull(800) {
                            androidx.compose.runtime.snapshotFlow { chatListState.layoutInfo.totalItemsCount }
                                .first { it > position + 1 }
                        }
                    }
                    chatListState.scrollToItem(position, -(branchOffset ?: 0))
                    explicitTargetHandled = true
                    if (branchOffset != null) {
                        readingPosition.record(node.currentMessage.id.toString(), id.toString(), -branchOffset)
                    }
                }
            }
            if (branchOffset != null && target == null) chatListState.requestScrollToItem(Int.MAX_VALUE / 2)
            vm.chatListInitialized = true
            if (branchOffset != null && !arrived) {
                positioned = true
                slide.animateTo(0f, tween(180))
                arrived = true
                slidingFrom = null
            }
        }
    }

    me.rerere.rikkahub.ui.components.message.OrbitHost(systemReducedMotion()) {
        CompositionLocalProvider(LocalChatBranchUi provides branchUi, LocalRequestFocus provides locating) {
            ChatPageContent(
                composeFrom = composeFrom,
                hideCurrentFromTimeline = hideCurrentFromTimeline,
                archive = archive,
                onOpenReplyReference = {
                    Log.i("ChatReplyJump", "quote input received")
                    pendingReply = it
                },
                onLocateRequest = { request ->
                    val target = request.target
                    if (target.conversation != id || hideCurrentFromTimeline ||
                        (archive != null && pendingIndex(conversation, target, archive.itemSnapshotList.items, archive.hasNewestPage()) == null)
                    ) {
                        navController.openChatSurface(Screen.Chat(
                            id = target.conversation.toString(), nodeId = target.node.toString(),
                            messageId = target.message.toString(), partId = target.part.toString(),
                            requestToken = Uuid.random().toString(),
                        ))
                    } else {
                        locating = request
                    }
                },
                onStartVoiceMode = startVoiceMode,
                inputState = inputState,
                loadingJob = loadingJob,
                processingStatus = processingStatus,
                activeRequestModel = activeRequestModel,
                setting = setting,
                conversation = conversation,
                navController = navController,
                vm = vm,
                chatListState = chatListState,
                readingPosition = readingPosition,
                onLatest = ::returnToLatest,
                viewportRouteActive = viewportRouteActive,
                assistant = assistant,
                currentChatModel = currentChatModel,
                errors = errors,
                focusMessageId = locating?.target?.message ?: messageId.takeUnless { fromRequest },
                focusPartId = locating?.target?.part ?: partId.takeUnless { fromRequest },
                onDismissError = { vm.dismissError(it) },
                onClearAllErrors = { vm.clearAllErrors() },
            )
        }
    }
}

@Composable
private fun ChatPageContent(
    composeFrom: String?,
    hideCurrentFromTimeline: Boolean,
    archive: LazyPagingItems<MessageNode>?,
    onOpenReplyReference: (UIMessageAnnotation.ReplyReference) -> Unit,
    onLocateRequest: (RequestFocus) -> Unit,
    onStartVoiceMode: () -> Unit,
    inputState: ChatInputState,
    loadingJob: Job?,
    processingStatus: String? = null,
    activeRequestModel: ActiveChatRequestModel? = null,
    setting: Settings,
    conversation: Conversation,
    navController: Navigator,
    vm: ChatVM,
    chatListState: LazyListState,
    readingPosition: ReadingPosition,
    onLatest: () -> Unit,
    viewportRouteActive: Boolean,
    assistant: Assistant,
    currentChatModel: Model?,
    errors: List<ChatError>,
    focusMessageId: Uuid? = null,
    focusPartId: Uuid? = null,
    onDismissError: (Uuid) -> Unit,
    onClearAllErrors: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toaster = LocalToaster.current
    val workspaceRepository: WorkspaceRepository = koinInject()
    val filesManager: FilesManager = koinInject()
    val sessionActivity by vm.sessionActivity.collectAsStateWithLifecycle()
    val showingGeneration = loadingJob != null && sessionActivity != null && sessionActivity != SessionActivity.SavingBubble
    val fieldFocus = LocalFocusManager.current
    val ime = LocalSoftwareKeyboardController.current
    var pendingFork by remember(conversation.id, composeFrom) {
        mutableStateOf<Triple<Uuid, Uuid, Uuid?>?>(
            composeFrom?.let { Triple(conversation.id, Uuid.parse(it), null) }
        )
    }
    var sendingFork by remember(conversation.id) { mutableStateOf(false) }
    BackHandler(enabled = pendingFork != null && !sendingFork) { pendingFork = null }
    fun openFork(fork: Conversation) {
        val link = fork.config?.forkOrigin
        if (link == null || link.childNode == fork.id) {
            navigateToChatPage(navController, chatId = fork.id)
            return
        }
        val sourceKey = "archive-${link.parentId}-${link.parentNode}"
        val y = chatListState.layoutInfo.visibleItemsInfo.firstOrNull {
            it.key == link.parentNode || it.key == sourceKey
        }?.offset
        navController.switchChatBranch(conversation.id.toString(), Screen.Chat(
            id = fork.id.toString(), nodeId = link.childNode.toString(),
            branchOffset = y ?: 0, unifiedTimeline = archive != null,
        ))
    }
    fun leaveComposer() {
        fieldFocus.clearFocus(force = true)
        ime?.hide()
    }
    val sharedStateRepository: SharedStateRepository = koinInject()
    val assistantActorId = assistant.id.toString()
    val liveStatus by remember(sharedStateRepository, assistantActorId) {
        sharedStateRepository.observeCurrent(assistantActorId, true)
    }.collectAsStateWithLifecycle(null)
    val aireMoodEvent = liveStatus?.mood
    val aireMomentEvent = liveStatus?.moment
    val aireMood = aireMoodEvent?.let { state ->
        listOfNotNull(state.emoji, state.value.takeIf { it.isNotBlank() }).joinToString(" ")
    }?.takeIf { it.isNotBlank() }
    val aireMoment = aireMomentEvent?.value?.takeIf { it.isNotBlank() }
    var editTarget by remember(conversation.id) { mutableStateOf<Pair<Uuid, UIMessage>?>(null) }
    editTarget?.let { (sourceWindow, target) ->
        val editor =
            remember(target) {
                ChatInputState().apply {
                    editingMessage = target.id
                    setContents(target.parts)
                }
            }
        me.rerere.rikkahub.ui.components.message.MessageEditorPage(
            value = editor.textContent.text.toString(),
            onChange = editor::setMessageText,
            onClose = { editTarget = null },
            canSave = !editor.isEmpty(),
            onSave = {
                vm.handleMessageEdit(editor.getContents(), target.id, conversationId = sourceWindow)
                editTarget = null
            },
            onFork = {
                val parts = editor.getContents()
                scope.launch {
                    val fork = vm.forkEditedMessage(target.id, parts, conversationId = sourceWindow)
                    editTarget = null
                    navigateToChatPage(navController, chatId = fork.id)
                }
            },
        )
    }
    var lifecycleTarget by remember { mutableStateOf<Pair<Uuid, UIMessage>?>(null) }
    var permanentDeleteTarget by remember { mutableStateOf<Pair<Uuid, UIMessage>?>(null) }

    val selectionState = rememberChatSelectionState()
    val hazeState = rememberHazeState()
    var showFilesSheet by remember { mutableStateOf(false) }
    val canCompress = assistant.contextMessageLimit <= 0 && LocalChatBranchUi.current.archivedInto == null
    var compressionOpen by remember(conversation.id, canCompress) { mutableStateOf(false) }
    val composerWidth = remember { mutableStateOf(0) }
    val compressionEvent by vm.compressionFlow.collectAsStateWithLifecycle()
    val stagedCheckpoint by vm.stagedCheckpoint.collectAsStateWithLifecycle()
    val compressingNow = compressionEvent?.let { it.success == null } == true
    LaunchedEffect(compressingNow) {
        if (compressingNow) compressionOpen = false
    }
    // The usage receipt belongs to the reply that produced it, even after changing the next model.
    val lastTokens = remember(conversation.messageNodes, canCompress) {
        if (canCompress) conversation.lastContextTokens() else null
    }
    val usageModel = remember(conversation.messageNodes, setting.providers, currentChatModel, lastTokens) {
        val owner = if (lastTokens == null) null else conversation.currentMessages.lastOrNull {
            it.role == me.rerere.ai.core.MessageRole.ASSISTANT
        }?.modelId
        setting.findModelById(owner) ?: currentChatModel
    }
    val manualBudget = if (conversation.config?.contextMode == ConversationContextMode.UNLIMITED) null
        else manualContextBudget(conversation.config?.windowTokenBudget, assistant.contextTokenBudgetOverride)
    val tokenLimit = manualBudget?.let {
        availableContextTokens(it, usageModel?.contextLength ?: 0, assistant.maxTokens ?: usageModel?.maxOutputTokens)
    } ?: usageModel?.contextLength?.takeIf { it > 0 } ?: assistant.effectiveContextTokenBudget().coerceAtLeast(1)
    val used = lastTokens?.toFloat()?.div(tokenLimit)
    fun setCompression(open: Boolean) {
        leaveComposer()
        compressionOpen = canCompress && !compressingNow && open
    }
    BackHandler(enabled = compressionOpen && !showFilesSheet) { setCompression(false) }
    var showStickersSheet by remember { mutableStateOf(false) }
    val attachmentPickerActions = rememberChatAttachmentPickerActions(
        inputState = inputState,
        setting = setting,
        onAttachmentAdded = { showFilesSheet = false },
    )
    val allowAudioVideoAttachments =
        currentChatModel?.findProvider(setting.providers) is ProviderSetting.Google

    val completionProviders = remember(assistant.workspaceId, conversation.workspaceCwd, workspaceRepository) {
        assistant.workspaceId?.let { workspaceId ->
            listOf(
                WorkspaceCompletionProvider(
                    workspaceId = workspaceId.toString(),
                    repository = workspaceRepository,
                    currentCwd = conversation.workspaceCwd,
                )
            )
        }.orEmpty()
    }

    val listScrolledUnderTopBar by remember(chatListState) {
        derivedStateOf { chatListState.canScrollBackward }
    }
    val questionnaireAnswers = remember(conversation.currentMessages) {
        conversation.currentMessages
            .asSequence()
            .flatMap { it.parts.asSequence() }
            .filterIsInstance<UIMessagePart.Notice>()
            .mapNotNull { it.infoSetQuestionnaireAnswerOrNull() }
            .associateBy { it.questionnaireId }
    }
    val questionnairePrompts = remember(conversation.currentMessages) {
        conversation.currentMessages
            .asSequence()
            .flatMap { it.parts.asSequence() }
            .filterIsInstance<UIMessagePart.Notice>()
            .mapNotNull { it.infoSetQuestionnaireOrNull() }
            .associateBy { it.id }
    }
    val questionnaireHandler = remember(vm, questionnaireAnswers, questionnairePrompts) {
        ChatQuestionnaireHandler(
            answerFor = questionnaireAnswers::get,
            promptFor = questionnairePrompts::get,
            onSubmit = { questionnaire, answer ->
                vm.handleQuestionnaireAnswer(questionnaire, answer)
            },
            onCommitDraft = { questionnaire ->
                vm.handleQuestionnaire(questionnaire, requestResponse = false)
            },
        )
    }

    TTSAutoPlay(vm = vm, setting = setting, conversation = conversation)

    lifecycleTarget?.let { (sourceWindow, target) ->
        MessageRemovalDialog(
            onDismiss = { lifecycleTarget = null },
            onHide = {
                lifecycleTarget = null
                vm.hideMessage(target, conversationId = sourceWindow)
            },
            onDelete = {
                lifecycleTarget = null
                permanentDeleteTarget = sourceWindow to target
            },
        )
    }
    permanentDeleteTarget?.let { (sourceWindow, target) ->
        MessageRemovalDialog(
            onDismiss = { permanentDeleteTarget = null },
            onDelete = {
                permanentDeleteTarget = null
                vm.permanentlyDeleteMessage(target, conversationId = sourceWindow)
            },
        )
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        // The composer samples the scrolling list. Bubbles must sample the wallpaper only,
        // or a message would become part of its own refraction input.
        val wallpaper = setting.getCurrentAssistant()
        val bubbleSource = if (
            setting.displaySetting.liquidGlassBubbles &&
            Build.VERSION.SDK_INT >= 33 &&
            !systemReducedMotion() &&
            !Infoset.env.lowGpu && !Infoset.env.reducedMotion &&
            (wallpaper.background != null || wallpaper.useGradientBackground)
        ) {
            rememberHazeState()
        } else {
            null
        }
        val field = remember(conversation.id) { GravityField() }
        val background = Modifier.gravity(field).hazeSource(hazeState)
        AssistantBackground(
            setting = setting,
            modifier = if (bubbleSource == null) background else background.hazeSource(bubbleSource),
        )
        val dock = LocalSoftwareDockInset.current
        val env = Infoset.env
        val arrivals = if (LocalSoftwareSurface.current && !env.reducedMotion && !env.lowGpu &&
            !env.thermalSevere && env.active && !systemReducedMotion() && !hideCurrentFromTimeline) {
            remember(conversation.id) { BubbleMotion(conversation.messageNodes.lastOrNull()?.currentMessage?.id) }
        } else null
        fun outgoing(queued: Boolean = false): List<UIMessagePart> {
            val parts = inputState.getContents()
            return if (queued || inputState.isEditing()) parts else arrivals?.tag(parts) ?: parts
        }
        // The input barrier and the visible cards are the very same projection. An old
        // imported row or a cancelled tool cannot leave a send mode with no decision.
        val approval = remember(conversation.id, conversation.messageNodes.lastOrNull()) {
            pendingReplies(conversation, activeOnly = true).singleOrNull()
        }
        // The journal may finish after a branch switch. Release only that branch's exact draft.
        val outboxScope: me.rerere.rikkahub.AppScope = koinInject()
        fun submitInput(answer: Boolean = true, send: () -> kotlinx.coroutines.Deferred<Boolean>) {
            if (sendingFork) return
            val point = pendingFork
            if (point == null) {
                inputState.submitInput(outboxScope, send)
                return
            }
            val parts = inputState.getContents().toList()
            val refs = inputState.outgoingAnnotations().toList()
            inputState.submitInput(outboxScope) {
                sendingFork = true
                outboxScope.async(Dispatchers.Main.immediate) {
                    try {
                        val fork = vm.sendFork(point.first, point.second, point.third, parts, refs, answer)
                            ?: return@async false
                        pendingFork = null
                        scope.launch { openFork(fork) }
                        true
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        scope.launch { toaster.show("分支发送失败，草稿已保留", type = ToastType.Error) }
                        false
                    } finally {
                        sendingFork = false
                    }
                }
            }
        }
        // Keep the list and wallpaper full height. Only interactive input clears the
        // floating rail. Scaffold includes that clearance in the last message's padding.
        Scaffold(
            topBar = {
                TopBar(
                    settings = setting,
                    assistant = assistant,
                    hazeState = hazeState,
                    showCapsuleBackground = listScrolledUnderTopBar,
                    compressing = compressingNow,
                    compressionShortcut = {
                        if (canCompress) CompressionShortcut(used, compressionOpen) { setCompression(!compressionOpen) }
                    },
                    loading = showingGeneration,
                    processingStatus = processingStatus,
                    activeRequestModel = activeRequestModel,
                    currentChatModel = currentChatModel,
                    aireMood = aireMood,
                    aireMoment = aireMoment,
                    onOpenMoment = { navController.navigate(Screen.SetMoments) },
                    onOpenSettings = {
                        navController.navigate(Screen.ChatSettings(assistant.id.toString(), conversation.id.toString()))
                    },
                )
            },
            bottomBar = {
                val clearance = if (dock > 0.dp) {
                    val bars = WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                    Modifier.windowInsetsPadding(WindowInsets.ime.union(WindowInsets(bottom = dock).add(bars)))
                } else {
                    Modifier
                }
                Box(clearance) {
                    val messageQueue by vm.messageQueue.collectAsStateWithLifecycle()
                    val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
                    val backgroundTasks by vm.backgroundTasks.collectAsStateWithLifecycle()
                    var showBackgroundTasks by remember { mutableStateOf(false) }
                    if (showBackgroundTasks) {
                        BackgroundTasksSheet(
                            tasks = backgroundTasks,
                            onStop = vm::stopBackgroundTask,
                            onDismiss = { showBackgroundTasks = false },
                        )
                    }
                    val archivedInto = LocalChatBranchUi.current.archivedInto.takeIf { pendingFork == null }
                    if (archivedInto != null) {
                        TextButton(
                            onClick = {
                                navController.switchChatBranch(
                                    conversation.id.toString(),
                                    Screen.Chat(id = archivedInto.toString(), unifiedTimeline = true)
                                )
                            }
                        ) {
                            Text("已归档 · 查看主线")
                        }
                    } else {
                        Column {
                        CompositionLocalProvider(LocalBubbleMotion provides arrivals) {
                            ChatInput(
                                onComposerWidth = { composerWidth.value = it },
                                onStartVoiceMode = onStartVoiceMode,
                                voiceState = voiceState,
                                onStopVoiceMode = vm.voiceSession::stop,
                                state = inputState,
                                messageQueue = messageQueue,
                                onRemoveQueuedMessage = vm::removeQueuedMessage,
                                onBeginEditQueuedMessage = vm::beginEditQueuedMessage,
                                onFinishEditQueuedMessage = vm::finishEditQueuedMessage,
                                onResumeMessageQueue = vm::resumeMessageQueue,
                                onDispatchQueued = { item ->
                                    vm.dispatchQueued(item, loadingJob, approval?.id)
                                },
                                runningBackgroundTasks = backgroundTasks.count {
                                    it.status == BackgroundShellStatus.RUNNING
                                },
                                onShowBackgroundTasks = { showBackgroundTasks = true },
                                loading = showingGeneration,
                                awaitingApproval = approval != null,
                                settings = setting,
                                assistant = assistant,
                                chatModel = currentChatModel,
                                hazeState = hazeState,
                                completionProviders = completionProviders,
                                toolControls = {
                                    val notice by vm.archiveNotice.collectAsStateWithLifecycle()
                                    notice?.let { target ->
                                        LaunchedEffect(target) {
                                            kotlinx.coroutines.delay(7000)
                                            vm.archiveNotice.compareAndSet(target, null)
                                        }
                                        val shape = RoundedCornerShape(24.dp)
                                        Row(
                                            Modifier.clip(shape)
                                                .chatSurfaceGlass(hazeState, MaterialTheme.colorScheme.surfaceContainer, shape)
                                                .padding(start = 16.dp, end = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("已隐藏", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                            TextButton({
                                                vm.archiveNotice.compareAndSet(target, null)
                                                navController.navigate(Screen.WindowPreview(
                                                    conversation.assistantId.toString(), target.first.toString(),
                                                    "hidden", target.second.toString(),
                                                ))
                                            }) { Text("查看记录") }
                                            IconButton({ vm.archiveNotice.compareAndSet(target, null) }) {
                                                Icon(HugeIcons.Cancel01, "关闭隐藏提示")
                                            }
                                        }
                                    }
                                    val late by vm.lateResponses.collectAsStateWithLifecycle()
                                    val stopped = conversation.messageNodes.lastOrNull()?.currentMessage?.takeIf { it.interruption != null }
                                    val context = LocalContext.current
                                    if (stopped != null && loadingJob == null) {
                                        val notices = remember(context) {
                                            context.getSharedPreferences("chat_interruption_notices", 0)
                                        }
                                        val key = conversation.id.toString()
                                        val token = "${stopped.id}/${stopped.runtimeTaskId}/${stopped.interruption}"
                                        // A retry can swap the selected reply. Dismissing it must not
                                        // revive a previous interruption when switching versions.
                                        fun previousDismissals() = notices.getString(key, null).orEmpty()
                                            .lineSequence().filter { it.isNotEmpty() }.toList()
                                        var dismissed by remember(key, token) {
                                            mutableStateOf(token in previousDismissals())
                                        }
                                        fun dismissNotice() {
                                            val recent = (previousDismissals() + token).distinct().takeLast(32)
                                            notices.edit().putString(key, recent.joinToString("\n")).apply()
                                            dismissed = true
                                        }
                                        val shape = RoundedCornerShape(24.dp)
                                        if (!dismissed) Row(
                                            Modifier.clip(shape)
                                                .chatSurfaceGlass(hazeState, MaterialTheme.colorScheme.surfaceContainer, shape)
                                                .padding(start = 16.dp, end = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(when {
                                                late.containsKey(stopped.runtimeTaskId.orEmpty()) ->
                                                    late[stopped.runtimeTaskId.orEmpty()].orEmpty() + " · 已停止后续调用"
                                                stopped.interruption == "submitted" -> "工具已提交，无法撤回"
                                                stopped.interruption == "cancel_requested" -> "已请求取消 · 外部结果待核对"
                                                stopped.interruption == "interrupted_before_dispatch" -> "已中断 · 未发出调用"
                                                else -> "已中断"
                                            }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                            TextButton({
                                                val original = conversation.currentMessages.takeWhile { it.id != stopped.id }
                                                    .lastOrNull { it.role == me.rerere.ai.core.MessageRole.USER && !it.isContextCheckpoint }
                                                inputState.setMessageText("继续先前中断的任务，先核对已提交的操作，避免重复执行。" +
                                                    original?.toText().orEmpty())
                                                dismissNotice()
                                            }, enabled = inputState.isEmpty()) { Text("恢复草稿") }
                                            IconButton({ dismissNotice() }) {
                                                Icon(HugeIcons.Cancel01, "关闭中断提示")
                                            }
                                        }
                                    }
                                    if (approval != null) PendingDecisions(approval, vm) { target ->
                                        leaveComposer()
                                        onLocateRequest(target)
                                    }
                                    JournalWriteControls(assistant.id, conversation.id, assistant.name)
                                },
                                onInterruptSend = {
                                    if (currentChatModel == null) {
                                        toaster.show("请先选择模型", type = ToastType.Error)
                                        return@ChatInput
                                    }
                                    submitInput {
                                        if (loadingJob != null || approval != null) {
                                            vm.interruptAndSend(
                                                loadingJob, approval?.id,
                                                outgoing(),
                                                inputState.outgoingAnnotations(),
                                            )
                                        } else {
                                            // Approval completed between pointer down and up. Deliver without cancelling a successor.
                                            vm.handleMessageSend(outgoing(), inputState.outgoingAnnotations())
                                        }
                                    }
                                    if (pendingFork == null) onLatest()
                                },
                                onCancelClick = {
                                    vm.stopGeneration()
                                },
                                onSendClick = {
                                    if (inputState.isEditing()) {
                                        vm.handleMessageEdit(
                                            parts = inputState.getContents(),
                                            messageId = inputState.editingMessage!!,
                                        )
                                        inputState.clearInput()
                                    } else {
                                        if (currentChatModel == null) {
                                            toaster.show("请先选择模型", type = ToastType.Error)
                                            return@ChatInput
                                        }
                                        val queued = loadingJob != null || approval != null
                                        submitInput {
                                            vm.handleMessageSend(
                                                content = outgoing(queued = queued),
                                                annotations = inputState.outgoingAnnotations(),
                                            )
                                        }
                                        // This is a deliberate outgoing message, not an incoming
                                        // background event. Return to the actual latest even from history.
                                        if (pendingFork == null) onLatest()
                                    }
                                },
                                onLongSendClick = {
                                    if (inputState.isEditing()) {
                                        val editingMessageId = inputState.editingMessage!!
                                        val editedParts = inputState.getContents()
                                        inputState.clearInput()
                                        scope.launch {
                                            val fork = vm.forkEditedMessage(
                                                messageId = editingMessageId,
                                                parts = editedParts,
                                            )
                                            navigateToChatPage(navController, chatId = fork.id)
                                        }
                                    } else {
                                        submitInput(answer = false) {
                                            vm.handleMessageSend(
                                                content = outgoing(),
                                                annotations = inputState.outgoingAnnotations(),
                                                answer = false,
                                            )
                                        }
                                        if (pendingFork == null) onLatest()
                                    }
                                },
                                onUpdateChatModel = vm::setChatModel,
                                onUpdateAssistant = vm::updateAssistant,
                                onStickersClick = {
                                    leaveComposer()
                                    showStickersSheet = true
                                },
                                onMoreClick = {
                                    leaveComposer()
                                    showFilesSheet = true
                                },
                            )
                        }
                        }
                    }
                }
            },
            containerColor = Color.Transparent,
        ) { innerPadding ->
            CompositionLocalProvider(
                LocalBubbleMotion provides arrivals,
                LocalForkPreview provides pendingFork?.let { point ->
                    ForkPreview(point.first, point.second, inputState, sendingFork) { if (!sendingFork) pendingFork = null }
                },
                LocalBubbleBackdrop provides bubbleSource,
                LocalChatQuestionnaireHandler provides questionnaireHandler,
            ) {
                val range = remember(conversation.messageNodes) {
                    lazy(LazyThreadSafetyMode.NONE) { compressionRange(conversation) }
                }
                CompressionTimeline(
                    field = field,
                    visible = compressionOpen,
                    insets = innerPadding,
                    event = compressionEvent,
                    stagedCheckpoint = stagedCheckpoint,
                    preparedCheckpoint = { vm.preparedCheckpoint.value },
                    routeActive = viewportRouteActive,
                    backgroundLandings = vm.backgroundCheckpointLandings,
                    viewportSignature = { readingPosition.motionGeneration },
                    reduceMotion = systemReducedMotion(),
                    composerWidth = composerWidth.value,
                    usage = used,
                    defaultKeep = setting.compressKeepRecentMessages,
                    tokenLabel = buildString {
                        if (lastTokens != null) append(tokenAmount(lastTokens)).append(" / ") else append("上限 ")
                        append(tokenAmount(tokenLimit))
                        if (manualBudget != null && manualBudget > tokenLimit) {
                            append("（设定 ").append(tokenAmount(manualBudget)).append("）")
                        }
                    },
                    estimatedLoad = if (used == null && (compressionOpen || compressingNow)) {
                        estimateCompressionLoad(conversation, tokenLimit)
                    } else null,
                    window = { range.value },
                    busy = loadingJob != null,
                    onDismiss = { setCompression(false) },
                    onConfirm = { prompt, keep ->
                        if (compressionOpen && loadingJob == null) {
                            setCompression(false)
                            vm.handleCompressContext(prompt, keep)
                        }
                    },
                ) { timelineInsets ->
                    UiMessageHost(conversation, vm::archivedUi, vm::interact) {
                    ChatList(
                        archive = archive,
                        assistant = assistant,
                        innerPadding = timelineInsets,
                        conversation = if (hideCurrentFromTimeline) {
                            conversation.copy(
                                messageNodes = emptyList()
                            )
                        } else {
                            conversation
                        },
                        state = chatListState,
                        readingPosition = readingPosition,
                        onLatest = onLatest,
                        restoreHistory = readingPosition.message != null || focusMessageId != null ||
                            LocalChatBranchUi.current.slidingFrom != null,
                        selectionState = selectionState,
                        loading = showingGeneration,
                        compressing = sessionActivity == SessionActivity.Compressing,
                        processingStatus = processingStatus,
                        settings = setting,
                        hazeState = hazeState,
                        errors = errors,
                        focusMessageId = focusMessageId,
                        focusPartId = focusPartId,
                        onDismissError = onDismissError,
                        onClearAllErrors = onClearAllErrors,
                        onRegenerate = {
                            vm.regenerateAtMessage(it)
                        },
                        onCorrectText = vm::correctTextPart,
                        onEdit = { editTarget = conversation.id to it },
                        onForkMessage = { message, throughPartId ->
                            if (!sendingFork && !inputState.isEditing())
                                pendingFork = Triple(conversation.id, message.id, throughPartId)
                        },
                        onDelete = {
                            if (loadingJob != null) {
                                vm.showDeleteBlockedWhileGeneratingError()
                            } else {
                                lifecycleTarget = conversation.id to it
                            }
                        },
                        onHideSelected = { messages ->
                            if (loadingJob != null) {
                                vm.showDeleteBlockedWhileGeneratingError()
                            } else {
                                vm.hideMessages(messages)
                            }
                        },
                        onDeleteSelected = { messages ->
                            if (loadingJob != null) {
                                vm.showDeleteBlockedWhileGeneratingError()
                            } else {
                                vm.permanentlyDeleteMessages(messages)
                            }
                        },
                        onRestoreHidden = vm::restoreHiddenMessage,
                        onBubbleVisibility = vm::setBubbleHidden,
                        onReply = { message, partIndex, segmentIndex ->
                            val speaker = when (message.role) {
                                me.rerere.ai.core.MessageRole.USER -> setting.displaySetting.userNickname.ifBlank { "自己" }
                                else -> assistant.name.ifBlank { currentChatModel?.displayName ?: "助手" }
                            }
                            inputState.replyReference = UIMessageAnnotation.ReplyReference(
                                targetMessageId = message.id,
                                targetPartId = partIndex?.let(message::partIdAt),
                                targetPartIndex = partIndex,
                                targetSegmentIndex = segmentIndex,
                                scope = if (partIndex != null || segmentIndex != null) {
                                    me.rerere.ai.ui.ReplyScope.SELECTION
                                } else {
                                    me.rerere.ai.ui.ReplyScope.WHOLE
                                },
                                targetRole = message.role,
                                speakerSnapshot = speaker,
                                previewSnapshot = message.replyPreview(
                                    partIndex,
                                    segmentIndex,
                                    mode = setting.displaySetting.assistantMessageBreakMode,
                                    maxSegments = setting.displaySetting.messageBreakMaxSegments,
                                    streaming = loadingJob != null &&
                                        conversation.messageNodes.lastOrNull()?.currentMessage?.id == message.id,
                                ),
                            )
                        },
                        onOpenReplyReference = onOpenReplyReference,
                        onUpdateMessage = { newNode ->
                            vm.selectMessageNode(newNode.id, newNode.selectIndex)
                        },
                        onClickSuggestion = { suggestion ->
                            inputState.editingMessage = null
                            inputState.setMessageText(suggestion)
                        },
                        onTranslate = { message, locale ->
                            vm.translateMessage(message, locale)
                        },
                        onClearTranslation = { message ->
                            vm.clearTranslationField(message.id)
                        },
                        onToggleReaction = { node, targetPartId, segmentIndex, emoji ->
                            vm.toggleMessageReaction(
                                nodeId = node.id,
                                messageId = node.currentMessage.id,
                                partId = targetPartId,
                                segmentIndex = segmentIndex,
                                actorId = INFOSET_USER_ACTOR_ID,
                                actorLabel = setting.displaySetting.userNickname.ifBlank { "我" },
                                emoji = emoji,
                            )
                        },
                        onTapAssistant = {
                            vm.handleTap(
                                senderLabel = setting.displaySetting.userNickname.ifBlank { "我" },
                                targetLabel = assistant.name.ifBlank { "Aire" },
                                senderId = INFOSET_USER_ACTOR_ID,
                                targetId = assistant.id.toString(),
                            )
                        },
                        onToolApproval = vm::handleToolApproval,
                        onToolAnswer = vm::handleToolAnswer,
                        onToggleFavorite = { node ->
                            vm.toggleMessageFavorite(node)
                        },
                        onTimelineRegenerate = { sourceWindow, message ->
                            vm.regenerateAtMessage(message, conversationId = sourceWindow)
                        },
                        onTimelineEdit = { sourceWindow, message ->
                            editTarget = sourceWindow to message
                        },
                        onTimelineFork = { sourceWindow, message, throughPartId ->
                            if (!sendingFork && !inputState.isEditing())
                                pendingFork = Triple(sourceWindow, message.id, throughPartId)
                        },
                        onTimelineDelete = { sourceWindow, message ->
                            lifecycleTarget = sourceWindow to message
                        },
                        onTimelineHideSelected = { groups ->
                            groups.forEach { (sourceWindow, messages) ->
                                vm.hideMessages(messages, conversationId = sourceWindow)
                            }
                        },
                        onTimelineDeleteSelected = { groups ->
                            groups.forEach { (sourceWindow, messages) ->
                                vm.permanentlyDeleteMessages(messages, conversationId = sourceWindow)
                            }
                        },
                        onTimelineToggleFavorite = { sourceWindow, node ->
                            vm.toggleMessageFavorite(node, conversationId = sourceWindow)
                        },
                        onTimelineToggleReaction = { sourceWindow, node, targetPartId, segmentIndex, emoji ->
                            vm.toggleMessageReaction(
                                nodeId = node.id,
                                messageId = node.currentMessage.id,
                                partId = targetPartId,
                                segmentIndex = segmentIndex,
                                actorId = INFOSET_USER_ACTOR_ID,
                                actorLabel = setting.displaySetting.userNickname.ifBlank { "我" },
                                emoji = emoji,
                                conversationId = sourceWindow,
                            )
                        },
                        onConversationSystemPromptChange = { newPrompt ->
                            vm.updateConversationSystemPrompt(newPrompt)
                        },
                    )
                    }
                }
                val failedHistoryAnchor = vm.failedHistoryPage
                val pagingHistoryFailed = archive?.loadState?.let { state ->
                    state.refresh is androidx.paging.LoadState.Error ||
                        state.prepend is androidx.paging.LoadState.Error
                } == true
                if (failedHistoryAnchor != null || pagingHistoryFailed) {
                    Box(
                        Modifier.fillMaxWidth().padding(top = innerPadding.calculateTopPadding()),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        FilledTonalButton(onClick = {
                            archive?.retry()
                            failedHistoryAnchor?.let { anchor ->
                                scope.launch { vm.prependHistory(retryAt = anchor) }
                            }
                        }) {
                            Text("加载旧消息失败，点此重试")
                        }
                    }
                }
            }
        }

        if (arrivals != null) FlightOverlay(arrivals)

        if (showFilesSheet) {
            ChatFilesPickerSheet(
                inputState = inputState,
                setting = setting,
                conversation = conversation,
                assistant = assistant,
                chatModel = currentChatModel,
                vm = vm,
                attachmentPickerActions = attachmentPickerActions,
                onStartVoiceMode = onStartVoiceMode,
                onOpenStickers = {
                    showFilesSheet = false
                    showStickersSheet = true
                },
                onDismiss = { showFilesSheet = false },
            )
        }
        if (showStickersSheet) {
            StickerPickerSheet(
                onStickerSelected = { sticker ->
                    scope.launch {
                        val copy = filesManager.copyManagedFile(sticker, FileFolders.UPLOAD)
                        inputState.insertInlinePart(UIMessagePart.Image(
                            url = filesManager.getFile(copy).toUri().toString(),
                            metadata = stickerMetadata(sticker.relativePath),
                        ))
                        showStickersSheet = false
                    }
                },
                onDismiss = { showStickersSheet = false },
            )
        }
    }
}

// Only the drawing uses this estimate. Never recompose a prompt or report estimated usage.
@Composable
private fun estimateCompressionLoad(conversation: Conversation, limit: Int): Float? {
    if (limit <= 0) return null
    val nodes = conversation.messageNodes
    val estimate by produceState<Float?>(null, nodes, limit) {
        value = withContext(Dispatchers.Default) {
            var tokens = 0L
            for (index in nodes.indices.reversed()) {
                val message = nodes[index].currentMessage
                if (message.isContextCheckpoint) break
                if (!message.isPermanentlyDeleted) tokens += ContextComposer.estimateTokens(message)
                if (tokens >= limit) break
            }
            (tokens.toFloat() / limit).coerceIn(0f, 1f)
        }
    }
    return estimate
}

private fun compressionRange(conversation: Conversation): CompressionWindow {
    val nodes = conversation.messageNodes
    val start = nodes.indexOfLast { it.currentMessage.isContextCheckpoint } + 1
    val tail = nodes.subList(start, nodes.size)
    val pending = tail.indexOfFirst { node -> conversation.blocksCompression(node) }
    val omitted = tail.indices.filter { tail[it].currentMessage.isPermanentlyDeleted }.toIntArray()
    return CompressionWindow(tail.size, pending, omitted)
}

@Composable
private fun ChatFilesPickerSheet(
    inputState: ChatInputState,
    setting: Settings,
    conversation: Conversation,
    assistant: Assistant,
    chatModel: Model?,
    vm: ChatVM,
    attachmentPickerActions: ChatAttachmentPickerActions,
    onStartVoiceMode: () -> Unit,
    onOpenStickers: () -> Unit,
    onDismiss: () -> Unit,
) {
    val voiceState by vm.voiceSession.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val filesSheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        sheetState = filesSheetState,
        onDismissRequest = onDismiss,
    ) {
        FilesPicker(
            conversation = conversation,
            state = inputState,
            assistant = assistant,
            chatModel = chatModel,
            mcpManager = vm.mcpManager,
            onUpdateAssistant = vm::updateAssistant,
            onUpdateWorkspaceCwd = vm::updateWorkspaceCwd,
            onUpdateSearchMode = { mode ->
                vm.updateSearch(
                    enableWebSearch = mode == SearchMode.LOCAL,
                    builtInSearch = mode == SearchMode.BUILT_IN,
                )
            },
            onUpdateSearchService = { index ->
                vm.updateSettings { it.copy(searchServiceSelected = index) }
            },
            onDismiss = onDismiss,
            onTakePic = attachmentPickerActions.onTakePicture,
            onPickImage = attachmentPickerActions.onPickImage,
            onPickVideo = attachmentPickerActions.onPickVideo,
            onPickAudio = attachmentPickerActions.onPickAudio,
            onPickFile = attachmentPickerActions.onPickFile,
            onSketch = attachmentPickerActions.onSketch,
            onOpenStickers = onOpenStickers,
            onStartVoiceMode = if (
                setting.getSelectedASRProvider()?.supportsServerVadVoiceMode == true &&
                voiceState.phase == VoicePhase.Off
            ) {
                {
                    onDismiss()
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onStartVoiceMode()
                }
            } else {
                null
            },
        )
    }
}

@Composable
private fun TopBar(
    settings: Settings,
    assistant: Assistant,
    hazeState: HazeState,
    showCapsuleBackground: Boolean,
    compressionShortcut: @Composable () -> Unit,
    compressing: Boolean,
    loading: Boolean,
    processingStatus: String?,
    activeRequestModel: ActiveChatRequestModel?,
    currentChatModel: Model?,
    aireMood: String?,
    aireMoment: String?,
    onOpenMoment: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var sharedStateOpen by remember(assistant.id) { mutableStateOf(false) }
    if (sharedStateOpen) {
        SoftwareAlertDialog(
            onDismissRequest = { sharedStateOpen = false },
            title = { Text(assistant.name.ifBlank { "Aire" } + "  ·  此刻") },
            text = {
                val light = MaterialTheme.colorScheme.primary
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 385.dp).verticalScroll(rememberScrollState())
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.linearGradient(listOf(light.copy(.13f), light.copy(.02f))))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp),
                ) {
                    Text("心情   /   Mood", style = MaterialTheme.typography.labelSmall, color = light)
                    Text(aireMood ?: "未设置", style = MaterialTheme.typography.titleMedium)
                    Text("此刻   /   Moment", style = MaterialTheme.typography.labelSmall, color = light)
                    Text(aireMoment ?: "未设置", style = MaterialTheme.typography.bodyLarge)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        sharedStateOpen = false
                        onOpenMoment()
                    },
                ) { Text("前往此刻") }
            },
            dismissButton = {
                TextButton(onClick = { sharedStateOpen = false }) { Text("关闭") }
            },
        )
    }
    TopAppBar(
        modifier = Modifier.testTag("chat.topbar"),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        title = {
            Column(
                Modifier.clip(
                    RoundedCornerShape(16.dp)
                ).clickable { sharedStateOpen = true }.padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = assistant.name.ifBlank { "Aire" },
                    maxLines = 1,
                    style = MaterialTheme.typography.titleMedium,
                    overflow = TextOverflow.Ellipsis,
                )
                val running = processingStatus?.takeIf { it.isNotBlank() }
                    ?: if (loading || activeRequestModel != null) "正在生成…" else ""
                val sharedState = listOfNotNull(
                    aireMood,
                    aireMoment?.let { "Moment · $it" },
                ).joinToString(" · ")
                val activeModelLabel = activeRequestModel?.let {
                    listOf(it.modelDisplayName.ifBlank { it.modelId }, it.providerName)
                        .filter(String::isNotBlank)
                        .distinct()
                        .joinToString(" · ")
                }
                val status = when {
                    compressing -> "正在压缩历史"
                    LocalSoftwareSurface.current -> (aireMood ?: if (aireMoment == null) "查看此刻状态" else "此刻") +
                        if (aireMoment == null) "" else " …"
                    running.isNotEmpty() && !activeModelLabel.isNullOrBlank() -> "$activeModelLabel · $running"
                    running.isNotEmpty() && currentChatModel != null -> "${currentChatModel.displayName} · $running"
                    running.isNotEmpty() -> running
                    sharedState.isNotEmpty() -> sharedState
                    else -> "查看此刻状态"
                }
                Text(
                    text = status,
                    maxLines = 1,
                    color = LocalContentColor.current.copy(alpha = 0.62f),
                    style = MaterialTheme.typography.labelSmall,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            ChatTopBarCapsule(
                hazeState = hazeState,
                displaySetting = settings.displaySetting,
                showBackground = showCapsuleBackground,
                modifier = Modifier.padding(start = 4.dp, end = 8.dp),
            ) {
                compressionShortcut()
                IconButton(
                    onClick = onOpenSettings,
                ) {
                    Icon(HugeIcons.Menu03, "聊天设置")
                }
            }
        },
    )
}

@Composable
private fun MessageRemovalDialog(onDismiss: () -> Unit, onDelete: () -> Unit, onHide: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val paper = if (LocalSoftwareSurface.current) me.rerere.rikkahub.ui.pages.software.visual.Infoset.palette else null
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = paper?.sheet ?: colors.surface,
            border = BorderStroke(1.dp, paper?.line ?: colors.outlineVariant),
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(if (onHide != null) "处理这条消息" else "永久删除这条消息？", style = MaterialTheme.typography.titleLarge)
                Text(
                    if (onHide != null) {
                        "隐藏后仍可在归档中查看，模型也会保留这条历史。永久删除会清除正文、附件和引用快照。"
                    } else {
                        "删除后，正文和附件将从时间线、搜索和归档中移除。已有引用将显示“原文已删除”。"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                ) {
                    if (onHide != null) {
                        OutlinedButton(
                            onClick = onHide,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(6.dp)
                        ) {
                            Text("隐藏", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = onDelete,
                        modifier = if (onHide != null) Modifier.weight(1f) else Modifier,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.error),
                    ) {
                        Text(
                            "永久删除",
                            maxLines = 1,
                            autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = 14.sp)
                        )
                    }
                }
            }
        }
    }
}

private fun tokenAmount(count: Number): String {
    val value = count.toLong()
    return when {
        value < 10_000 -> value.toString()
        value % 1000L == 0L -> "${value / 1000}k"
        else -> java.lang.String.format(java.util.Locale.ROOT, "%.1fk", value / 1000.0)
    }
}
