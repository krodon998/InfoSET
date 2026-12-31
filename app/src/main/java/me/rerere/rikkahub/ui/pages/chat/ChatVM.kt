package me.rerere.rikkahub.ui.pages.chat

import android.app.Application
import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.firebase.analytics.FirebaseAnalytics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.rerere.rikkahub.data.ai.intelligent.UiAction
import me.rerere.rikkahub.data.ai.intelligent.UiPatches
import me.rerere.rikkahub.data.ai.intelligent.uiPatches
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.InfoSetQuestionnaire
import me.rerere.ai.ui.InfoSetQuestionnaireAnswer
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isEmptyInputMessage
import me.rerere.rikkahub.BuildConfig
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.chatPickerCandidates
import me.rerere.rikkahub.data.datastore.chatPickerRef
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import me.rerere.rikkahub.data.model.NodeFavoriteTarget
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.repository.ChatTimelineWindow
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FavoriteRepository
import me.rerere.rikkahub.service.ActiveChatRequestModel
import me.rerere.rikkahub.service.BackgroundShellManager
import me.rerere.rikkahub.service.BackgroundShellTask
import me.rerere.rikkahub.service.ChatError
import me.rerere.rikkahub.service.ChatService
import me.rerere.rikkahub.service.CompressionEvent
import me.rerere.rikkahub.service.SessionActivity
import me.rerere.rikkahub.ui.hooks.ChatInputState
import me.rerere.rikkahub.ui.hooks.writeStringPreference
import me.rerere.rikkahub.utils.UiState
import me.rerere.rikkahub.utils.UpdateChecker
import me.rerere.rikkahub.web.ApiException
import java.util.Locale
import kotlin.uuid.Uuid

private const val TAG = "ChatVM"

class ChatVM(
    id: String,
    private val pagedTimeline: Boolean,
    private val conversationRepo: ConversationRepository,
    private val context: Application,
    private val settingsStore: SettingsStore,
    private val chatService: ChatService,
    val updateChecker: UpdateChecker,
    private val analytics: FirebaseAnalytics,
    private val filesManager: FilesManager,
    private val favoriteRepository: FavoriteRepository,
    private val backgroundShellManager: BackgroundShellManager,
    private val nudgeRuntime: me.rerere.rikkahub.service.AireNudgeRuntime,
) : ViewModel() {
    private val _conversationId: Uuid = Uuid.parse(id)
    private val live = chatService.getConversationFlow(_conversationId)
    val sessionReady = chatService.getSessionInitializedFlow(_conversationId)
    private val window = MutableStateFlow<ChatTimelineWindow?>(null)
    private val pageMutex = Mutex()
    val conversation: StateFlow<Conversation> = combine(live, sessionReady, window) { current, ready, page ->
        if (ready) current else page?.display ?: current
    }.stateIn(viewModelScope, SharingStarted.Eagerly, live.value)

    val reachedStart = combine(sessionReady, window) { ready, page ->
        ready || (page != null && page.oldestNodeId == null)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun showsLiveConversation(value: Conversation): Boolean = sessionReady.value && value == live.value

    suspend fun fullConversation(): Conversation {
        chatService.initializeConversation(_conversationId)
        return live.value
    }

    var failedHistoryPage by mutableStateOf<Uuid?>(null)
        private set

    suspend fun prependHistory(retryAt: Uuid? = null) {
        if (!pageMutex.tryLock()) return
        try {
            val current = window.value ?: return
            val before = current.oldestNodeId ?: return
            if (sessionReady.value || failedHistoryPage != retryAt || (retryAt != null && before != retryAt)) return
            val older = try {
                conversationRepo.readTimelinePage(_conversationId, before)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!sessionReady.value) failedHistoryPage = before
                return
            }
            if (!sessionReady.value) {
                window.value = ChatTimelineWindow(
                    current.display.copy(messageNodes = older.nodes + current.display.messageNodes),
                    older.oldestNodeId,
                )
                failedHistoryPage = null
            }
        } finally {
            pageMutex.unlock()
        }
    }

    internal val readingPosition = ReadingPosition()
    var chatListInitialized by mutableStateOf(false) // 聊天列表是否已经滚动到底部

    // 聊天输入状态 - 保存在 ViewModel 中避免 TransactionTooLargeException
    var inputState = ChatInputState()
        internal set

    val voiceSession = VoiceSessionController(viewModelScope, context::getString) {
        chatService.enqueueVoiceMessage(_conversationId, it)
    }

    // 异步任务 (从ChatService获取，响应式)
    val conversationJob: StateFlow<Job?> =
        chatService
            .getGenerationJobStateFlow(_conversationId)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val sessionActivity: StateFlow<SessionActivity?> =
        chatService
            .getActivityFlow(_conversationId)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    internal val compressionFlow: StateFlow<CompressionEvent?> = chatService.getCompressionFlow(_conversationId)
    internal val stagedCheckpoint = chatService.getStagedCheckpoint(_conversationId)
    internal val preparedCheckpoint = chatService.getPreparedCheckpoint(_conversationId)
    internal val backgroundCheckpointLandings = chatService.getBackgroundCheckpointLandings(_conversationId)

    val processingStatus: StateFlow<String?> =
        chatService
            .getProcessingStatusFlow(_conversationId)

    val activeRequestModel: StateFlow<ActiveChatRequestModel?> =
        chatService.getActiveRequestModelFlow(_conversationId)

    val conversationJobs = chatService
        .getConversationJobs()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    init {
        // 添加对话引用
        chatService.addConversationReference(_conversationId)

        // 初始化对话
        viewModelScope.launch {
            val first = try {
                if (pagedTimeline && !sessionReady.value) conversationRepo.readTimelineStart(_conversationId) else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                chatService.addError(e, _conversationId)
                return@launch
            }
            val needsRecovery = first?.display?.messageNodes?.lastOrNull()?.currentMessage?.let { last ->
                last.getTools().any { !it.isExecuted } || last.toolLifecycle?.phase?.let {
                    it !in setOf(
                        me.rerere.ai.agent.TurnPhase.COMPLETED,
                        me.rerere.ai.agent.TurnPhase.CANCELLED,
                        me.rerere.ai.agent.TurnPhase.INTERRUPTED,
                    )
                } == true
            } == true
            if (first == null || sessionReady.value) {
                fullConversation()
            } else {
                val display = first.display.bindConfig(settingsStore.awaitLoaded())
                settingsStore.selectAssistant(display.assistantId)
                // The bounded, persisted display is available even when an
                // interrupted request still needs full-conversation recovery.
                // Recovery never blocks reading these committed recent rows.
                window.value = first.copy(display = display)
                if (needsRecovery) fullConversation()
                sessionReady.first { it }
                failedHistoryPage = null
                window.value = null
            }
        }

        // 记住对话ID, 方便下次启动恢复
        context.writeStringPreference("lastConversationId", _conversationId.toString())
    }

    override fun onCleared() {
        voiceSession.stop()
        super.onCleared()
        // 移除对话引用
        chatService.removeConversationReference(_conversationId)
    }

    // 用户设置
    val settings: StateFlow<Settings> =
        settingsStore.settingsFlow.stateIn(viewModelScope, SharingStarted.Eagerly, Settings.dummy())

    // 流式输出时会话每个 chunk 都在变，助手和模型只取决于下面这几个字段
    private val configuredConversation = conversation.distinctUntilChanged { old, new ->
        old.assistantId == new.assistantId && old.config == new.config &&
            old.modeInjectionIds == new.modeInjectionIds && old.lorebookIds == new.lorebookIds
    }

    // 会话视角下的助手：会话开始后，模型、思考级别、搜索等以会话上固定的配置为准
    val assistant: StateFlow<Assistant> = combine(settings, configuredConversation) { settings, conversation ->
        settings.getAssistantOf(conversation)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, settings.value.getAssistantOf(conversation.value))

    // 当前模型
    val currentChatModel: StateFlow<Model?> = combine(settings, configuredConversation) { settings, conversation ->
        settings.getChatModelOf(conversation)
    }.stateIn(viewModelScope, SharingStarted.Lazily, settings.value.getChatModelOf(conversation.value))

    // 错误状态
    val errors: StateFlow<List<ChatError>> = chatService.errors

    fun dismissError(id: Uuid) = chatService.dismissError(id)

    fun clearAllErrors() = chatService.clearAllErrors()

    val lateResponses = chatService.lateToolResponses
    val messageQueue = chatService.getInboxFlow(_conversationId)

    fun removeQueuedMessage(id: Uuid) = chatService.removeInboxItem(_conversationId, id)

    fun beginEditQueuedMessage(id: Uuid) = chatService.beginEditQueuedMessage(_conversationId, id)

    fun finishEditQueuedMessage(id: Uuid, parts: List<UIMessagePart>?) =
        chatService.finishEditQueuedMessage(_conversationId, id, parts)

    fun resumeMessageQueue() = chatService.resumeInbox(_conversationId)

    // 这个会话启动的后台命令，按启动时间排序
    val backgroundTasks: StateFlow<List<BackgroundShellTask>> = backgroundShellManager.tasks
        .map { tasks -> tasks.values.filter { it.conversationId == _conversationId }.sortedBy { it.startedAt } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun stopBackgroundTask(id: String) = backgroundShellManager.stop(id)

    // 生成完成
    val generationDoneFlow: SharedFlow<Uuid> = chatService.generationDoneFlow

    // MCP管理器
    val mcpManager = chatService.mcpManager

    // 更新设置
    fun updateSettings(fn: (Settings) -> Settings): Job {
        return viewModelScope.launch {
            var oldSettings: Settings? = null
            var newSettings: Settings? = null
            settingsStore.update { old ->
                fn(old).also { new ->
                    oldSettings = old
                    newSettings = new
                }
            }
            // 检查用户头像是否有变化，如果有则删除旧头像
            checkUserAvatarDelete(oldSettings ?: return@launch, newSettings ?: return@launch)
        }
    }

    // 检查用户头像删除
    private fun checkUserAvatarDelete(oldSettings: Settings, newSettings: Settings) {
        val oldAvatar = oldSettings.displaySetting.userAvatar
        val newAvatar = newSettings.displaySetting.userAvatar

        if (oldAvatar is Avatar.Image && oldAvatar != newAvatar) {
            filesManager.deleteChatFiles(listOf(oldAvatar.url.toUri()))
        }
    }

    // 聊天页对助手的修改：新会话直接改助手，会话开始后只改当前会话
    fun updateAssistant(assistant: Assistant) {
        viewModelScope.launch {
            chatService.updateChatAssistant(_conversationId) { assistant }
        }
    }

    // 新会话开始前归入抽屉里选中的文件夹
    suspend fun updateDraftFolder(folderId: Uuid?) {
        chatService.updateDraftConversationFolder(_conversationId, folderId)
    }

    // 设置聊天模型
    fun setChatModel(model: Model) {
        viewModelScope.launch {
            val settings = settingsStore.awaitLoaded()
            // Recheck the live conversation owner and policy, even if the sheet opened before an edit.
            val ownerId = settings.getAssistantOf(live.value).id
            val ref = settings.chatPickerRef(model)
            if (ref == null || ref !in settings.chatPickerCandidates(ownerId)) {
                chatService.addError(
                    error = IllegalArgumentException("该模型已不可用，请检查当前助手的叙说模型设置和供应商开关。"),
                    conversationId = _conversationId,
                    title = "模型不可用于当前叙说",
                )
                return@launch
            }
            chatService.updateChatAssistant(_conversationId) { it.copy(chatModelId = model.id) }
        }
    }

    // 切换搜索方式
    fun updateSearch(enableWebSearch: Boolean, builtInSearch: Boolean) {
        viewModelScope.launch {
            chatService.updateChatSearch(_conversationId, enableWebSearch, builtInSearch)
        }
    }

    // Update checker
    val updateState = settingsStore.settingsFlow
        .map { settings ->
            BuildConfig.APP_UPDATES_ENABLED &&
                !BuildConfig.IS_PLAY_STORE &&
                !settings.init &&
                settings.displaySetting.updateCheckDisabledUntilEpochMillis <= System.currentTimeMillis()
        }
        .distinctUntilChanged()
        .flatMapLatest { enabled ->
            if (enabled) updateChecker.updateState else flowOf(UiState.Loading)
        }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000),
            UiState.Loading,
        )

    /**
     * 处理消息发送
     *
     * @param content 消息内容
     * @param answer 是否触发消息生成，如果为false，则仅添加消息到消息列表中
     */
    fun interruptAndSend(
        observed: kotlinx.coroutines.Job?,
        pendingId: Uuid?,
        content: List<UIMessagePart>,
        annotations: List<UIMessageAnnotation>,
    ) = chatService.interruptAndSend(_conversationId, observed, pendingId, content, annotations)

    fun handleMessageSend(
        content: List<UIMessagePart>,
        annotations: List<UIMessageAnnotation> = emptyList(),
        answer: Boolean = true,
    ): kotlinx.coroutines.Deferred<Boolean> {
        if (content.isEmptyInputMessage()) return kotlinx.coroutines.CompletableDeferred(false)
        analytics.logEvent("ai_send_message", null)
        return chatService.sendMessage(_conversationId, content, annotations = annotations, answer = answer)
    }

    /**
     * InfoSET 生活交互入口：真实拍一拍记在当前会话，是否醒来由同一自主活动执行器决定。
     *
     * UI 入口与动效由表现层决定；这里仅提供稳定调用面。
     */
    fun handleTap(
        senderLabel: String,
        targetLabel: String,
        senderId: String? = null,
        targetId: String? = null,
        style: String? = "轻轻",
        requestResponse: Boolean = true,
    ) {
        analytics.logEvent("life_tap", null)
        chatService.postTap(
            conversationId = _conversationId,
            senderLabel = senderLabel,
            targetLabel = targetLabel,
            senderId = senderId,
            targetId = targetId,
            style = style,
            requestResponse = false,
        )
        if (requestResponse) viewModelScope.launch {
            val owner = conversation.value.assistantId
            val current = settingsStore.awaitLoaded()
            if (targetId == owner.toString() && current.assistantId == owner) {
                nudgeRuntime.nudgeNow(owner.toString())
            }
        }
    }

    fun handleQuestionnaire(
        questionnaire: InfoSetQuestionnaire,
        requestResponse: Boolean = true,
    ) {
        analytics.logEvent("life_questionnaire", null)
        chatService.postQuestionnaire(
            conversationId = _conversationId,
            questionnaire = questionnaire,
            requestResponse = requestResponse,
        )
    }

    fun handleQuestionnaireAnswer(
        questionnaire: InfoSetQuestionnaire,
        answer: InfoSetQuestionnaireAnswer,
        memoryCandidate: Boolean = true,
        requestResponse: Boolean = true,
    ) {
        analytics.logEvent("life_questionnaire_answer", null)
        chatService.postQuestionnaireAnswer(
            conversationId = _conversationId,
            questionnaire = questionnaire,
            answer = answer,
            memoryCandidate = memoryCandidate,
            requestResponse = requestResponse,
        )
    }

    private val uiWrites = Mutex()

    internal suspend fun archivedUi(window: Uuid): UiPatches =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            chatService.getConversation(window)?.uiPatches().orEmpty()
        }

    internal fun interact(action: UiAction, done: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = try {
                uiWrites.withLock { chatService.interact(action) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { false }
            done(ok)
        }
    }

    suspend fun correctTextPart(messageId: Uuid, index: Int, expected: UIMessagePart.Text, replacement: String): Boolean =
        chatService.correctTextPart(_conversationId, messageId, index, expected, replacement)

    fun handleMessageEdit(parts: List<UIMessagePart>, messageId: Uuid, conversationId: Uuid = _conversationId) {
        if (parts.isEmptyInputMessage()) return
        analytics.logEvent("ai_edit_message", null)

        viewModelScope.launch {
            chatService.editMessage(conversationId, messageId, parts)
        }
    }

    fun handleCompressContext(additionalPrompt: String, keepRecentMessages: Int) {
        viewModelScope.launch {
            chatService.compressConversation(_conversationId, additionalPrompt, keepRecentMessages).onFailure {
                chatService.addError(
                    it,
                    _conversationId,
                    title = context.getString(R.string.error_title_compress_conversation)
                )
            }
        }
    }

    suspend fun prepareBranch(id: Uuid, owner: Uuid, node: Uuid) = chatService.prepareBranch(id, owner, node)

    suspend fun sendFork(
        source: Uuid, messageId: Uuid, through: Uuid?, content: List<UIMessagePart>,
        annotations: List<UIMessageAnnotation>, answer: Boolean,
    ): Conversation? {
        if (content.isEmptyInputMessage()) return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            chatService.sendBranchMessage(source, messageId, through, content, annotations, answer)
        }
    }

    suspend fun forkMessage(
        message: UIMessage,
        throughPartId: Uuid? = null,
        conversationId: Uuid = _conversationId,
    ): Conversation {
        return chatService.forkConversationAtMessage(conversationId, message.id, throughPartId, beforeMessage = false)
    }

    suspend fun forkEditedMessage(
        messageId: Uuid,
        parts: List<UIMessagePart>,
        conversationId: Uuid = _conversationId,
    ): Conversation {
        return chatService.forkConversationAtEditedMessage(
            conversationId = conversationId,
            messageId = messageId,
            parts = parts,
        )
    }

    internal val archiveNotice = MutableStateFlow<Pair<Uuid, Uuid>?>(null)

    fun setBubbleHidden(source: Uuid, message: Uuid, key: String, hide: Boolean) {
        viewModelScope.launch {
            chatService.setBubbleHidden(source, message, key, hide)
            if (hide) archiveNotice.value = source to message
        }
    }

    fun hideMessage(message: UIMessage, conversationId: Uuid = _conversationId) {
        viewModelScope.launch {
            chatService.hideMessage(conversationId, message.id)
            archiveNotice.value = conversationId to message.id
        }
    }

    fun restoreHiddenMessage(message: UIMessage) {
        viewModelScope.launch {
            chatService.restoreHiddenMessage(_conversationId, message.id)
        }
    }

    fun hideMessages(messages: List<UIMessage>, conversationId: Uuid = _conversationId) {
        viewModelScope.launch {
            chatService.setMessagesHidden(conversationId, messages.map { it.id }, hidden = true)
            messages.firstOrNull()?.let { archiveNotice.value = conversationId to it.id }
        }
    }

    fun permanentlyDeleteMessage(message: UIMessage, conversationId: Uuid = _conversationId) {
        viewModelScope.launch {
            chatService.deleteMessage(conversationId, message)
        }
    }

    fun permanentlyDeleteMessages(messages: List<UIMessage>, conversationId: Uuid = _conversationId) {
        viewModelScope.launch {
            chatService.deleteMessages(conversationId, messages.map { it.id })
        }
    }

    fun toggleMessageReaction(
        nodeId: Uuid,
        messageId: Uuid,
        partId: Uuid?,
        actorId: String,
        actorLabel: String,
        emoji: String,
        segmentIndex: Int? = null,
        conversationId: Uuid = _conversationId,
    ) {
        viewModelScope.launch {
            chatService.toggleMessageReaction(
                conversationId = conversationId,
                nodeId = nodeId,
                messageId = messageId,
                partId = partId,
                actorId = actorId,
                actorLabel = actorLabel,
                emoji = emoji,
                segmentIndex = segmentIndex,
            )
        }
    }

    fun showDeleteBlockedWhileGeneratingError() {
        chatService.addError(
            error = IllegalStateException("请先停止生成再删除消息"),
            conversationId = _conversationId,
            title = context.getString(R.string.error_title_operation)
        )
    }

    fun regenerateAtMessage(message: UIMessage, conversationId: Uuid = _conversationId) {
        analytics.logEvent("ai_regenerate_at_message", null)
        chatService.regenerateAtMessage(conversationId, message.id)
    }

    fun dispatchQueued(id: Uuid, job: kotlinx.coroutines.Job?, pending: Uuid?) =
        chatService.interruptAndSend(_conversationId, job, pending, emptyList(), emptyList(), id)

    internal fun reconcileOnResume() = chatService.reconcileOnResume(_conversationId)

    internal fun dismissPastApproval(messageId: Uuid) {
        chatService.dismissPastApproval(_conversationId, messageId)
    }

    internal fun approveSelection(tools: List<me.rerere.ai.ui.UIMessagePart.Tool>, duration: String, expected: Uuid?) {
        if (tools.isEmpty()) return
        chatService.handleToolApproval(_conversationId, tools.first().toolCallId, approved = true,
            grantDuration = duration.takeIf { it == "session" || it == "always" }, batch = tools, expectedMessage = expected)
    }

    fun handleToolApproval(
        toolCallId: String,
        approved: Boolean,
        reason: String = "", expected: Uuid? = null
    ) {
        analytics.logEvent("ai_tool_approval", null)
        chatService.handleToolApproval(
            _conversationId,
            toolCallId,
            approved,
            if (approved) "" else reason,
            expectedMessage = expected,
            grantDuration = reason.takeIf { approved && it in setOf("session", "always") }
        )
    }

    fun handleToolAnswer(
        toolCallId: String,
        answer: String, expected: Uuid? = null,
    ) {
        analytics.logEvent("ai_tool_answer", null)
        chatService.handleToolApproval(_conversationId, toolCallId, approved = true, answer = answer, expectedMessage = expected)
    }

    fun stopGeneration() {
        viewModelScope.launch {
            chatService.stopGeneration(_conversationId)
        }
    }

    fun updateTitle(title: String) {
        updateTitle(_conversationId, title)
    }

    fun updateTitle(conversationId: Uuid, title: String) {
        val normalized = title.trim()
        if (normalized.isEmpty()) return
        viewModelScope.launch {
            chatService.updateTitle(conversationId, normalized)
        }
    }

    fun deleteConversation(conversation: Conversation): Job =
        viewModelScope.launch {
            chatService.deleteConversation(conversation.id)
        }

    fun updatePinnedStatus(conversation: Conversation) {
        viewModelScope.launch {
            chatService.toggleConversationPinned(conversation.id)
        }
    }

    fun moveConversationToAssistant(conversation: Conversation, targetAssistantId: Uuid) {
        viewModelScope.launch {
            chatService.moveConversationToAssistant(conversation.id, targetAssistantId)
            if (conversation.id == _conversationId) {
                settingsStore.selectAssistant(targetAssistantId)
            }
        }
    }

    fun translateMessage(message: UIMessage, targetLanguage: Locale, conversationId: Uuid = _conversationId) {
        chatService.translateMessage(conversationId, message, targetLanguage)
    }

    fun generateTitle(conversation: Conversation, force: Boolean = false) {
        viewModelScope.launch {
            chatService.generateTitle(conversation.id, force)
        }
    }

    fun clearTranslationField(messageId: Uuid, conversationId: Uuid = _conversationId) {
        viewModelScope.launch {
            chatService.clearTranslationField(conversationId, messageId)
        }
    }

    fun selectMessageNode(nodeId: Uuid, selectIndex: Int, conversationId: Uuid = _conversationId) {
        viewModelScope.launch {
            try {
                chatService.selectMessageNode(conversationId, nodeId, selectIndex)
            } catch (e: ApiException) {
                // 界面上的分支已经过时（比如刚被清理掉），切换不了就算了
                Log.w(TAG, "selectMessageNode: ${e.message}")
            }
        }
    }

    fun updateConversationSystemPrompt(systemPrompt: String?) {
        viewModelScope.launch {
            chatService.updateConversationSystemPrompt(_conversationId, systemPrompt)
        }
    }

    fun updateWorkspaceCwd(workspaceCwd: String?) {
        viewModelScope.launch {
            chatService.updateWorkspaceCwd(_conversationId, workspaceCwd)
        }
    }

    fun toggleMessageFavorite(node: MessageNode, conversationId: Uuid = _conversationId) {
        viewModelScope.launch {
            val source = if (conversationId == _conversationId) {
                fullConversation()
            } else {
                conversationRepo.getConversationById(conversationId) ?: return@launch
            }
            val currentlyFavorited = favoriteRepository.isNodeFavorited(conversationId, node.id)
            if (currentlyFavorited) {
                favoriteRepository.removeNodeFavorite(conversationId, node.id)
            } else {
                favoriteRepository.addNodeFavorite(
                    NodeFavoriteTarget(
                        conversationId = conversationId,
                        conversationTitle = source.title,
                        nodeId = node.id,
                        node = node
                    )
                )
            }

            chatService.setNodeFavorite(conversationId, node.id, favorite = !currentlyFavorited)
        }
    }
}
