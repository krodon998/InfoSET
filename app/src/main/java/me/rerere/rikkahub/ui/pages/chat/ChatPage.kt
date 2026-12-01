package me.rerere.rikkahub.ui.pages.chat

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.rerere.ui.toast.ToastType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.rerere.ai.core.MessageRole
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.infoSetQuestionnaireAnswerOrNull
import me.rerere.ai.ui.partIdAt
import me.rerere.ai.ui.partIndexOf
import me.rerere.ai.ui.stickerMetadata
import me.rerere.rikkahub.ui.pages.home.ProtectedVaultReader
import me.rerere.rikkahub.data.vault.VaultEntrance
import me.rerere.hugeicons.stroke.Key01
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Menu03
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.datastore.getSelectedASRProvider
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.files.FileFolders
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.locateMomentOrigin
import me.rerere.rikkahub.data.model.locateReplyTarget
import me.rerere.rikkahub.data.db.entity.SharedStateKinds
import me.rerere.rikkahub.data.repository.SharedStateRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.service.BackgroundShellStatus
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.SessionActivity
import me.rerere.rikkahub.ui.components.ai.BackgroundTasksSheet
import me.rerere.rikkahub.ui.components.ai.ChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.ai.ChatInput
import me.rerere.rikkahub.ui.components.ai.ChatTopBarCapsule
import me.rerere.rikkahub.ui.components.ai.FilesPicker
import me.rerere.rikkahub.ui.components.ai.SearchMode
import me.rerere.rikkahub.ui.components.ai.StickerPickerSheet
import me.rerere.rikkahub.ui.components.ai.completion.WorkspaceCompletionProvider
import me.rerere.rikkahub.ui.components.ai.rememberChatAttachmentPickerActions
import me.rerere.rikkahub.ui.components.message.ChatQuestionnaireHandler
import me.rerere.rikkahub.ui.components.message.LocalChatQuestionnaireHandler
import me.rerere.rikkahub.ui.context.LocalNavController
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.rikkahub.ui.context.Navigator
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.utils.base64Decode
import me.rerere.rikkahub.utils.navigateToChatPage
import org.koin.androidx.compose.koinViewModel
import org.koin.compose.koinInject
import org.koin.core.parameter.parametersOf
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid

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
) {
    val vm: ChatVM = koinViewModel(
        parameters = {
            parametersOf(id.toString())
        }
    )
    val filesManager: FilesManager = koinInject()
    val navController = LocalNavController.current
    val scope = rememberCoroutineScope()

    val setting by vm.settings.collectAsStateWithLifecycle()
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val loadingJob by vm.conversationJob.collectAsStateWithLifecycle()
    val processingStatus by vm.processingStatus.collectAsStateWithLifecycle()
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

    val inputState = vm.inputState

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

    val chatListState = rememberLazyListState()
    LaunchedEffect(momentOrigin, conversation.id, conversation.messageNodes.isNotEmpty()) {
        val origin = momentOrigin ?: return@LaunchedEffect
        if (conversation.id != id || conversation.messageNodes.isEmpty()) return@LaunchedEffect
        val location = conversation.locateMomentOrigin(id, origin)
        if (location == null) {
            vm.chatListInitialized = true
            onMomentOriginHandled()
            return@LaunchedEffect
        }
        if (conversation.messageNodes[location.nodeIndex].selectIndex != location.branchIndex) {
            vm.selectMessageNode(location.nodeId, location.branchIndex)
        }
        chatListState.scrollToItem(location.nodeIndex)
        vm.chatListInitialized = true
        onMomentOriginHandled()
    }
    LaunchedEffect(nodeId, messageId, partId, conversation.messageNodes.size) {
        if (momentOrigin != null) return@LaunchedEffect
        if (conversation.messageNodes.isEmpty()) return@LaunchedEffect
        val hasExplicitTarget = messageId != null || nodeId != null
        if (hasExplicitTarget || !vm.chatListInitialized) {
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
                chatListState.scrollToItem(index)
            } else if (!hasExplicitTarget) {
                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
            }
            vm.chatListInitialized = true
        }
    }

    ChatPageContent(
        onStartVoiceMode = startVoiceMode,
        inputState = inputState,
        loadingJob = loadingJob,
        processingStatus = processingStatus,
        setting = setting,
        conversation = conversation,
        navController = navController,
        vm = vm,
        chatListState = chatListState,
        assistant = assistant,
        currentChatModel = currentChatModel,
        errors = errors,
        focusMessageId = messageId,
        focusPartId = partId,
        onDismissError = { vm.dismissError(it) },
        onClearAllErrors = { vm.clearAllErrors() },
    )
}

@Composable
private fun ChatPageContent(
    onStartVoiceMode: () -> Unit,
    inputState: ChatInputState,
    loadingJob: Job?,
    processingStatus: String? = null,
    setting: Settings,
    conversation: Conversation,
    navController: Navigator,
    vm: ChatVM,
    chatListState: LazyListState,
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
    val sharedStateRepository: SharedStateRepository = koinInject()
    val assistantActorId = assistant.id.toString()
    val assistantStateRows by remember(sharedStateRepository, assistantActorId) {
        sharedStateRepository.observeHistory(assistantActorId, limit = 20)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    var sharedStateNow by remember { mutableStateOf(System.currentTimeMillis()) }
    fun activeAssistantState(kind: String) = assistantStateRows.firstOrNull {
        it.kind == kind &&
            it.endedAt == null &&
            it.expectedEndAt > sharedStateNow &&
            it.visibleToPartner
    }
    val aireMoodEvent = activeAssistantState(SharedStateKinds.MOOD)
    val aireMomentEvent = activeAssistantState(SharedStateKinds.MOMENT)
    val nextSharedStateExpiry = listOfNotNull(
        aireMoodEvent?.expectedEndAt,
        aireMomentEvent?.expectedEndAt,
    ).minOrNull()
    LaunchedEffect(nextSharedStateExpiry) {
        val target = nextSharedStateExpiry ?: return@LaunchedEffect
        delay((target - System.currentTimeMillis()).coerceAtLeast(1L))
        sharedStateNow = System.currentTimeMillis()
    }
    val aireMood = aireMoodEvent?.let { state ->
        listOfNotNull(state.emoji, state.value.takeIf { it.isNotBlank() }).joinToString(" ")
    }?.takeIf { it.isNotBlank() }
    val aireMoment = aireMomentEvent?.value?.takeIf { it.isNotBlank() }

    val selectionState = rememberChatSelectionState()
    val hazeState = rememberHazeState()
    var showFilesSheet by remember { mutableStateOf(false) }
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
    val hiddenMessages = remember(conversation.messageNodes) {
        conversation.messageNodes.flatMap { node ->
            node.messages
                .filter { it.id in node.hiddenMessageIds }
                .map { message -> node.id to message }
        }
    }

    val questionnaireAnswers = remember(conversation.currentMessages) {
        conversation.currentMessages
            .asSequence()
            .flatMap { it.parts.asSequence() }
            .filterIsInstance<UIMessagePart.Notice>()
            .mapNotNull { it.infoSetQuestionnaireAnswerOrNull() }
            .associateBy { it.questionnaireId }
    }
    val questionnaireHandler = remember(vm, questionnaireAnswers) {
        ChatQuestionnaireHandler(
            answerFor = questionnaireAnswers::get,
            onSubmit = { questionnaire, answer ->
                vm.handleQuestionnaireAnswer(questionnaire, answer)
            },
        )
    }

    TTSAutoPlay(vm = vm, setting = setting, conversation = conversation)

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize()
    ) {
        AssistantBackground(setting = setting, modifier = Modifier.hazeSource(hazeState))
        Scaffold(
            topBar = {
                TopBar(
                    settings = setting,
                    assistant = assistant,
                    vaultBrain = me.rerere.rikkahub.data.vault.privateBrain(setting, currentChatModel, assistant.id, conversation.id),
                    hazeState = hazeState,
                    showCapsuleBackground = listScrolledUnderTopBar,
                    loading = loadingJob != null,
                    processingStatus = processingStatus,
                    currentChatModel = currentChatModel,
                    aireMood = aireMood,
                    aireMoment = aireMoment,
                    hiddenMessages = hiddenMessages,
                    onRestoreHidden = { nodeId, hiddenMessageId ->
                        vm.setMessageHidden(nodeId, hiddenMessageId, false)
                    },
                    onOpenMoment = { navController.navigate(Screen.SetMoments) },
                    onOpenSettings = {
                        navController.navigate(Screen.ChatSettings(assistant.id.toString()))
                    },
                )
            },
            bottomBar = {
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
                ChatInput(
                    onStartVoiceMode = onStartVoiceMode,
                    voiceState = voiceState,
                    onStopVoiceMode = vm.voiceSession::stop,
                    state = inputState,
                    messageQueue = messageQueue,
                    onRemoveQueuedMessage = vm::removeQueuedMessage,
                    onBeginEditQueuedMessage = vm::beginEditQueuedMessage,
                    onFinishEditQueuedMessage = vm::finishEditQueuedMessage,
                    onResumeMessageQueue = vm::resumeMessageQueue,
                    runningBackgroundTasks = backgroundTasks.count { it.status == BackgroundShellStatus.RUNNING },
                    onShowBackgroundTasks = { showBackgroundTasks = true },
                    loading = loadingJob != null,
                    settings = setting,
                    assistant = assistant,
                    chatModel = currentChatModel,
                    hazeState = hazeState,
                    completionProviders = completionProviders,
                    onCancelClick = {
                        vm.stopGeneration()
                    },
                    onSendClick = {
                        if (currentChatModel == null) {
                            toaster.show("请先选择模型", type = ToastType.Error)
                            return@ChatInput
                        }
                        if (inputState.isEditing()) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            vm.handleMessageSend(
                                content = inputState.getContents(),
                                annotations = listOfNotNull(inputState.replyReference),
                            )
                            scope.launch {
                                delay(100.milliseconds)
                                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
                            }
                        }
                        inputState.clearInput()
                    },
                    onLongSendClick = {
                        if (inputState.isEditing()) {
                            vm.handleMessageEdit(
                                parts = inputState.getContents(),
                                messageId = inputState.editingMessage!!,
                            )
                        } else {
                            vm.handleMessageSend(
                                content = inputState.getContents(),
                                annotations = listOfNotNull(inputState.replyReference),
                                answer = false,
                            )
                            scope.launch {
                                chatListState.requestScrollToItem(conversation.currentMessages.size + 5)
                            }
                        }
                        inputState.clearInput()
                    },
                    onUpdateChatModel = vm::setChatModel,
                    onUpdateAssistant = vm::updateAssistant,
                    onStickersClick = {
                        showStickersSheet = true
                    },
                    onMoreClick = {
                        showFilesSheet = true
                    },
                )
            },
            containerColor = Color.Transparent,
        ) { innerPadding ->
            CompositionLocalProvider(LocalChatQuestionnaireHandler provides questionnaireHandler) {
                ChatList(
                    innerPadding = innerPadding,
                    conversation = conversation,
                    state = chatListState,
                    selectionState = selectionState,
                    loading = loadingJob != null,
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
                    onEdit = {
                        inputState.editingMessage = it.id
                        inputState.setContents(it.parts)
                    },
                onForkMessage = { message, throughPartId ->
                    scope.launch {
                        val fork = vm.forkMessage(message = message, throughPartId = throughPartId)
                        navigateToChatPage(navController, chatId = fork.id)
                    }
                },
                onHide = { node ->
                    if (loadingJob != null) {
                        vm.showDeleteBlockedWhileGeneratingError()
                    } else {
                        vm.setMessageHidden(node.id, node.currentMessage.id, true)
                    }
                },
                onDelete = {
                    if (loadingJob != null) {
                        vm.showDeleteBlockedWhileGeneratingError()
                    } else {
                        vm.deleteMessage(it)
                    }
                },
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
                        previewSnapshot = message.replyPreview(partIndex, segmentIndex),
                    )
                },
                onOpenReplyReference = { reference ->
                    conversation.locateReplyTarget(reference)?.let { location ->
                        val targetNode = conversation.messageNodes[location.nodeIndex]
                        if (targetNode.selectIndex != location.branchIndex) {
                            vm.selectMessageNode(location.nodeId, location.branchIndex)
                        }
                        scope.launch { chatListState.animateScrollToItem(location.nodeIndex) }
                    }
                },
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
                onToggleReaction = { node, targetPartId, emoji ->
                    vm.toggleMessageReaction(
                        nodeId = node.id,
                        messageId = node.currentMessage.id,
                        partId = targetPartId,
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
                onToolApproval = { toolCallId, approved, reason ->
                    vm.handleToolApproval(toolCallId, approved, reason)
                },
                onToolAnswer = { toolCallId, answer ->
                    vm.handleToolAnswer(toolCallId, answer)
                },
                onToggleFavorite = { node ->
                    vm.toggleMessageFavorite(node)
                },
                onConversationSystemPromptChange = { newPrompt ->
                    vm.updateConversationSystemPrompt(newPrompt)
                },
                )
            }
        }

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
    var showCompressDialog by remember { mutableStateOf(false) }

    fun dismissAll() {
        showCompressDialog = false
        onDismiss()
    }

    val filesSheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        sheetState = filesSheetState,
        onDismissRequest = { dismissAll() },
    ) {
        FilesPicker(
            conversation = conversation,
            state = inputState,
            assistant = assistant,
            chatModel = chatModel,
            mcpManager = vm.mcpManager,
            onCompressContext = vm::handleCompressContext,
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
            showCompressDialog = showCompressDialog,
            onShowCompressDialogChange = { showCompressDialog = it },
            onDismiss = { dismissAll() },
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
                    dismissAll()
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    onStartVoiceMode()
                }
            } else null,
        )
    }
}

@Composable
private fun TopBar(
    vaultBrain: me.rerere.rikkahub.data.vault.VaultBrain?,
    settings: Settings,
    assistant: Assistant,
    hazeState: HazeState,
    showCapsuleBackground: Boolean,
    loading: Boolean,
    processingStatus: String?,
    currentChatModel: Model?,
    aireMood: String?,
    aireMoment: String?,
    hiddenMessages: List<Pair<Uuid, UIMessage>>,
    onRestoreHidden: (Uuid, Uuid) -> Unit,
    onOpenMoment: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    var vaultOpen by remember(assistant.id) { mutableStateOf(false) }
    var sharedStateOpen by remember(assistant.id) { mutableStateOf(false) }
    var hiddenOpen by remember(assistant.id) { mutableStateOf(false) }
    if (vaultOpen) ProtectedVaultReader(VaultEntrance.CHAT, actorControls = { home, grant ->
        me.rerere.rikkahub.ui.pages.home.VaultActorControls(vaultBrain, home, grant)
    }, onClose = { vaultOpen = false })
    if (sharedStateOpen) {
        AlertDialog(
            onDismissRequest = { sharedStateOpen = false },
            title = { Text(assistant.name.ifBlank { "Aire" } + " · 此刻") },
            text = {
                Column {
                    Text(aireMood?.let { "Mood · $it" } ?: "Mood · 暂无")
                    Text(aireMoment?.let { "Moment · $it" } ?: "Moment · 暂无")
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
    if (hiddenOpen) {
        AlertDialog(
            onDismissRequest = { hiddenOpen = false },
            title = { Text("隐藏的消息 · " + hiddenMessages.size) },
            text = {
                if (hiddenMessages.isEmpty()) {
                    Text("没有隐藏消息。")
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                        items(
                            items = hiddenMessages,
                            key = { pair -> pair.first.toString() + ":" + pair.second.id.toString() },
                        ) { (nodeId, message) ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Text(
                                    if (message.role == MessageRole.USER) "我" else assistant.name.ifBlank { "Aire" },
                                    style = MaterialTheme.typography.labelMedium,
                                )
                                Text(
                                    message.parts.filterIsInstance<UIMessagePart.Text>()
                                        .joinToString(" ") { it.text }
                                        .replace('\n', ' ')
                                        .take(120)
                                        .ifBlank { "结构化 / 附件消息" },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                TextButton(
                                    onClick = { onRestoreHidden(nodeId, message.id) },
                                ) { Text("恢复到时间线") }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { hiddenOpen = false }) { Text("关闭") }
            },
        )
    }
    TopAppBar(
        colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent),
        title = {
            Column(Modifier.clickable { sharedStateOpen = true }) {
                Text(
                    text = assistant.name.ifBlank { "Aire" },
                    maxLines = 1,
                    style = MaterialTheme.typography.titleMedium,
                    overflow = TextOverflow.Ellipsis,
                )
                val running = processingStatus ?: if (loading) "正在输入…" else ""
                val sharedState = listOfNotNull(
                    aireMood,
                    aireMoment?.let { "Moment · $it" },
                ).joinToString(" · ")
                val status = when {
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
                if (hiddenMessages.isNotEmpty()) {
                    TextButton(onClick = { hiddenOpen = true }) {
                        Text("隐藏 " + hiddenMessages.size)
                    }
                }
                IconButton(onClick = { vaultOpen = true }) { Icon(HugeIcons.Key01, "受保护阅读") }
                IconButton(
                    onClick = onOpenSettings,
                ) {
                    Icon(HugeIcons.Menu03, "聊天设置")
                }
            }
        },
    )
}
