package me.rerere.rikkahub.service

import me.rerere.rikkahub.ui.hooks.readStringPreference
import me.rerere.rikkahub.data.model.narrationMain
import me.rerere.rikkahub.data.ai.prompts.TaskPrompt

import me.rerere.ai.core.ToolTiming
import me.rerere.rikkahub.data.model.updateBubbleVisibility
import kotlinx.coroutines.ensureActive
import me.rerere.ai.agent.TurnControl
import me.rerere.ai.agent.TurnPhase
import android.app.Application
import android.util.Log
import androidx.annotation.StringRes
import androidx.core.net.toUri
import me.rerere.rikkahub.data.ai.intelligent.UiAction
import me.rerere.rikkahub.data.ai.intelligent.applyUiAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.completeWith
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.rerere.ai.agent.AgentEvent
import me.rerere.ai.agent.AgentFinishReason
import me.rerere.ai.agent.RetryAttempt
import me.rerere.ai.agent.runAgent
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ToolUnavailableException
import me.rerere.ai.provider.BuiltInTools
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.ui.InfoSetQuestionnaire
import me.rerere.ai.ui.InfoSetQuestionnaireAnswer
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessageAnnotation
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.infoSetQuestionnaireAnswerNotice
import me.rerere.ai.ui.infoSetQuestionnaireAnswerOrNull
import me.rerere.ai.ui.infoSetQuestionnaireNotice
import me.rerere.ai.ui.infoSetQuestionnaireOrNull
import me.rerere.ai.ui.infoSetTapNotice
import me.rerere.ai.ui.isEmptyInputMessage
import me.rerere.ai.ui.withToolLifecycle
import me.rerere.ai.ui.reconcileTools
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.ai.ui.withoutPermanentlyDeleted
import me.rerere.common.android.Logging
import me.rerere.rikkahub.AppScope
import me.rerere.rikkahub.R
import me.rerere.rikkahub.utils.JsonInstant
import me.rerere.rikkahub.data.ai.adultPermissionEnabled
import me.rerere.rikkahub.data.ai.chatCacheAuthorizationVersion
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.providers.openai.ResponseAPI
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.TaskModelProfile
import me.rerere.rikkahub.data.datastore.taskModelProfile
import me.rerere.rikkahub.data.datastore.contextFor
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.ai.ChatRequestFactory
import me.rerere.rikkahub.data.ai.ChatTurnContext
import me.rerere.rikkahub.data.ai.ContextComposer
import me.rerere.rikkahub.data.ai.ConversationMetaGenerator
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.ai.TranslationHandler
import me.rerere.rikkahub.data.ai.mcp.McpManager
import me.rerere.rikkahub.data.ai.prompts.buildCompressPrompt
import me.rerere.rikkahub.data.ai.tools.GrantKey
import me.rerere.rikkahub.data.ai.tools.InvalidMcpServerNamesException
import me.rerere.rikkahub.data.ai.tools.ToolGrants
import me.rerere.rikkahub.data.ai.tools.grantTarget
import me.rerere.rikkahub.data.ai.tools.shouldUseExternalWebSearch
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.getAssistantById
import me.rerere.rikkahub.data.datastore.findModelById
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.event.AppEvent
import me.rerere.rikkahub.data.event.AppEventBus
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.ArchiveVisibilityScope
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.data.model.effectiveContextTokenBudget
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.model.cancelInterruptedTools
import me.rerere.rikkahub.data.model.deleteMessage
import me.rerere.rikkahub.data.model.deleteMessages
import me.rerere.rikkahub.data.model.editMessage
import me.rerere.rikkahub.data.model.editMessageAsBranch
import me.rerere.rikkahub.data.model.fillModelSnapshots
import me.rerere.rikkahub.data.model.fillPartIds
import me.rerere.rikkahub.data.model.fork
import me.rerere.rikkahub.data.model.forkForSend
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.getStoredAssistantOf
import me.rerere.rikkahub.data.model.hideMessage
import me.rerere.rikkahub.data.model.insertContextCheckpoint
import me.rerere.rikkahub.data.model.invalidateReplySnapshots
import me.rerere.rikkahub.data.model.isAwaitingToolApproval
import me.rerere.rikkahub.data.model.pendingToolCalls
import me.rerere.rikkahub.data.model.dismissPastApproval
import me.rerere.rikkahub.data.model.manualContextBudget
import me.rerere.rikkahub.data.model.localFileUrls
import me.rerere.rikkahub.data.model.replaceUserRegexes
import me.rerere.rikkahub.data.model.restoreHiddenMessage
import me.rerere.rikkahub.data.model.selectBranch
import me.rerere.rikkahub.data.model.setArchiveBatchHidden
import me.rerere.rikkahub.data.model.toMessageNode
import me.rerere.rikkahub.data.model.toggleMessageReaction
import me.rerere.rikkahub.data.model.withAssistantUpdate
import me.rerere.rikkahub.data.model.withNodeFavorite
import me.rerere.rikkahub.data.model.withToolApproval
import me.rerere.rikkahub.data.model.withTranslation
import me.rerere.rikkahub.data.model.withoutConversationFields
import me.rerere.rikkahub.data.model.blocksCompression
import me.rerere.rikkahub.data.model.forGeneration
import me.rerere.rikkahub.data.repository.AtomQueue
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.FolderRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.runtime.RuntimeExecutionStatus
import me.rerere.rikkahub.data.runtime.RuntimeExecutionWaitingException
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.data.runtime.RuntimeTaskExecution
import me.rerere.rikkahub.web.BadRequestException
import me.rerere.rikkahub.web.NotFoundException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.uuid.Uuid

private const val TAG = "ChatService"

class ChatService(
    private val context: Application,
    private val appScope: AppScope,
    private val appEventBus: AppEventBus,
    private val settingsStore: SettingsStore,
    private val conversationRepo: ConversationRepository,
    private val requestFactory: ChatRequestFactory,
    private val memoryConsolidationScheduler: MemoryConsolidationScheduler,
    private val translationHandler: TranslationHandler,
    private val metaGenerator: ConversationMetaGenerator,
    val mcpManager: McpManager,
    private val filesManager: FilesManager,
    private val folderRepository: FolderRepository,
    private val backgroundShellManager: BackgroundShellManager,
    private val runtimeModelExecutor: RuntimeModelExecutor,
    private val diagnosticCenter: AppDiagnosticCenter,
    private val atomicMemoryRepository: AtomicMemoryRepository? = null,
    private val cacheUsageRecorder: UsageRecorder? = null,
    private val cacheHttpClient: okhttp3.OkHttpClient? = null,
) {
    /** 一次 agent 运行发给模型的消息，和回复要写进的节点 */
    internal val lateToolResponses = MutableStateFlow<Map<String, String>>(emptyMap())

    private class ReplyTarget(val history: List<UIMessage>, val nodeId: Uuid) {
        /** 接着已有的助手消息写时是它的 id，新开回复时为空 */
        val continuedMessageId: Uuid? get() = history.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }?.id
    }

    private fun replyTargetOf(
        conversation: Conversation,
        regenerateNodeId: Uuid?,
        approvedMessage: Uuid? = null,
        resumedTask: String? = null,
        retryableTool: String? = null,
    ): ReplyTarget {
        val nodes = conversation.messageNodes
        val selectedNodes = if (regenerateNodeId != null) {
            val index = nodes.indexOfFirst { it.id == regenerateNodeId }
            check(index != -1) { "Message node $regenerateNodeId not found" }
            nodes.take(index)
        } else {
            nodes
        }
        var lastIncluded: Uuid? = null
        val history = selectedNodes.mapNotNull { node ->
            val message = node.currentMessage
            if (message.isPermanentlyDeleted) return@mapNotNull null
            message.forGeneration(
                isTail = regenerateNodeId == null && node.id == nodes.lastOrNull()?.id,
                approvedMessage = approvedMessage,
                resumedTask = resumedTask,
                conversationId = conversation.id,
                retryableTool = retryableTool,
            )?.also { lastIncluded = node.id }
        }
        val nodeId = when {
            history.lastOrNull()?.role == MessageRole.ASSISTANT -> checkNotNull(lastIncluded)
            regenerateNodeId != null -> regenerateNodeId
            else -> Uuid.random()
        }
        return ReplyTarget(history, nodeId)
    }

    /** 一轮生成的结果 */
    private sealed interface TurnResult {
        data class Finished(val reason: AgentFinishReason) : TurnResult
        data class Waiting(val execution: RuntimeTaskExecution) : TurnResult

        /** 没能完成：错误已经报告给用户，消息队列也已暂停 */
        data object Failed : TurnResult
    }

    private val conversationStore = object : ConversationStore {
        override suspend fun prepareWrite(): (Conversation) -> Conversation {
            // 会话落库即视为开始，此时把助手的配置固定到会话上
            val settings = settingsStore.awaitLoaded()
            return { it.bindConfig(settings).fillModelSnapshots(settings).fillPartIds() }
        }

        override suspend fun write(previous: Conversation?, current: Conversation) {
            if (previous == null && !conversationRepo.existsConversationById(current.id)) {
                conversationRepo.insertConversation(current)
            } else {
                conversationRepo.updateConversation(current)
            }
            if (previous != null && previous.messageNodes !== current.messageNodes) {
                withContext(Dispatchers.IO) { deleteUnreferencedFiles(previous, current) }
                val currentNodeIds = current.messageNodes.mapTo(HashSet()) { it.id }
                val removedNodeIds = previous.messageNodes.map { it.id }.filterNot { it in currentNodeIds }
                if (removedNodeIds.isNotEmpty()) conversationRepo.deleteNodeFavorites(current.id, removedNodeIds)
            }
        }
    }

    private val sessionManager = ConversationSessionManager(
        scope = appScope,
        store = conversationStore,
        createInitialConversation = { id ->
            Conversation.ofId(id, assistantId = settingsStore.settingsFlow.value.getCurrentAssistant().id)
        },
        onGenerationFinished = ::onSessionGenerationFinished,
        onSessionRemoved = { id ->
            ToolGrants.endSession(id.toString())
            me.rerere.rikkahub.data.ai.tools.DirectorySchemas.endSession(id.toString())
            memoryConsolidationScheduler.onConversationLeft(id)
        },
    )

    // App-wide diagnostic state; chat keeps this compatibility surface for existing callers.
    val errors: StateFlow<List<ChatError>> = diagnosticCenter.errors

    fun addError(
        error: Throwable,
        conversationId: Uuid? = null,
        title: String? = null,
        solution: ChatErrorSolution? = null,
        runtimeTaskId: String? = null,
        activeModel: ActiveChatRequestModel? = null,
    ) {
        val taskId = runtimeTaskId ?: (error as? me.rerere.rikkahub.data.ai.CompressionUnknownDispatchException)?.runtimeTaskId
        diagnosticCenter.report(
            error = error,
            conversationId = conversationId,
            title = title,
            solution = solution,
            runtimeTaskId = taskId,
            activeModel = activeModel,
            runtimeDiagnostic = taskId?.let(::runtimeDiagnostic),
        )
    }

    private fun runtimeDiagnostic(taskId: String): String? {
        val snapshot = runtimeModelExecutor.state.value
        val task = snapshot.tasks.firstOrNull { it.taskId == taskId } ?: return null
        val attempts = snapshot.attempts.filter { it.taskId == taskId }.sortedBy { it.sequence }
        return buildString {
            appendLine("operation: ${task.operation}")
            appendLine("status: ${task.status}")
            appendLine("step: ${task.currentStepKey}")
            task.waitingReason?.let { appendLine("waitingReason: $it") }
            task.requiredCapability?.let { appendLine("requiredCapability: $it") }
            appendLine("policyVersion: ${task.routingSnapshot.policyVersion}")
            appendLine("poolVersion: ${task.routingSnapshot.candidatePoolVersion}")
            appendLine("candidates: " + task.routingSnapshot.candidates.joinToString {
                "${it.providerId}/${it.modelId}"
            })
            appendLine("priority: " + task.routingSnapshot.priority.joinToString {
                "${it.providerId}/${it.modelId}"
            })
            if (attempts.isNotEmpty()) {
                appendLine("attempts:")
                attempts.forEach { attempt ->
                    append("  #${attempt.sequence} ${attempt.providerId}/${attempt.modelId} ")
                    append(attempt.status)
                    attempt.failureReason?.let { append(" failure=$it") }
                    attempt.failureDetail?.let { append(" detail=$it") }
                    attempt.fallbackReason?.let { append(" fallback=$it") }
                    appendLine()
                }
            }
        }.trim()
    }

    fun dismissError(id: Uuid) = diagnosticCenter.dismiss(id)

    fun clearAllErrors() = diagnosticCenter.clearAll()

    // 生成完成流
    private val _generationDoneFlow = MutableSharedFlow<Uuid>()
    val generationDoneFlow: SharedFlow<Uuid> = _generationDoneFlow.asSharedFlow()

    fun cleanup() = runCatching { sessionManager.cleanup() }

    init {
        val migrationInspector = me.rerere.rikkahub.data.sync.MigrationActivityGate.registerQuiescence {
            sessionManager.snapshot().all(ConversationSession::migrationReady)
        }
        appScope.coroutineContext[Job]?.invokeOnCompletion { migrationInspector.close() }
        appScope.launch(Dispatchers.IO) {
            runtimeModelExecutor.state.collect { state ->
                state.tasks
                    .filter { it.operation == ModelOperation.CHAT && it.conversationId != null }
                    .forEach { task ->
                        try {
                            when {
                                task.status == RuntimeExecutionStatus.READY_TO_RESUME -> {
                                    val claimed = runtimeModelExecutor.claimResume(task.taskId) ?: return@forEach
                                    launch { resumeClaimedChatTask(claimed) }
                                }
                                task.status == RuntimeExecutionStatus.WAITING_TOOL &&
                                    task.waitingReason == "process_interrupted_tool_confirmation" ->
                                    prepareInterruptedToolConfirmation(task)
                                task.terminal -> task.conversationId?.let { id ->
                                    val live = sessionManager.get(id)?.state?.value
                                    if (live?.messageNodes?.lastOrNull()?.currentMessage?.runtimeTaskId == task.taskId &&
                                        live.isAwaitingToolApproval
                                    ) reconcileOnResume(id)
                                }
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            // A damaged or deleted chat cannot stop reconciliation for every other chat.
                            Log.w(TAG, "Chat reconciliation failed (${failure.javaClass.simpleName})")
                        }
                    }
            }
        }
        appScope.launch {
            backgroundShellManager.noticeEvents.collect { event ->
                when (event) {
                    is BackgroundShellNoticeEvent.Posted -> postNotice(event.conversationId, event.key, event.notice)
                    is BackgroundShellNoticeEvent.Withdrawn ->
                        sessionManager.get(event.conversationId)?.inbox?.withdraw(event.key)
                }
            }
        }
    }

    private suspend fun prepareInterruptedToolConfirmation(execution: RuntimeTaskExecution) {
        val conversationId = execution.conversationId ?: return
        sessionManager.withSession(conversationId) { session ->
            ensureInitialized(session)
            // The runtime key identifies a *tool*, not a call. Never turn all unfinished
            // calls with that name back into approval cards after a process death.
            val waiting = synchronized(session) {
                val current = runtimeModelExecutor.state.value.tasks.firstOrNull { it.taskId == execution.taskId }
                if (current != execution || session.getJob() != null) return@withSession
                val chat = session.state.value
                chat.recoveryFor(execution.taskId, execution.checkpointRef) == ChatRecovery.AWAIT_DECISION
            }
            if (waiting) {
                session.processingStatus.value = context.getString(R.string.runtime_status_waiting_confirmation)
            } else {
                runtimeModelExecutor.cancelWaitingApproval(execution.taskId, conversationId)
                reconcileOnResume(conversationId)
                dispatchInbox(conversationId)
            }
        }
    }

    private suspend fun resumeClaimedChatTask(execution: RuntimeTaskExecution) {
        val conversationId = execution.conversationId ?: return
        try {
            sessionManager.withSession(conversationId) { session ->
                ensureInitialized(session)
                // A tool may have become available while the prior job was still finishing.
                // Never replace that job, or an unrelated user turn that already overtook it.
                session.getJob()?.join()
                val stale = synchronized(session) {
                    val current = runtimeModelExecutor.state.value.tasks.firstOrNull { it.taskId == execution.taskId }
                    if (current != execution) return@withSession
                    val chat = session.state.value
                    when (chat.recoveryFor(execution.taskId, execution.checkpointRef)) {
                        ChatRecovery.STALE -> true
                        ChatRecovery.AWAIT_DECISION -> false
                        ChatRecovery.RESUME -> when {
                            session.getJob() != null -> session.turnControl?.turnId != execution.taskId
                            else -> {
                                startRecoveredTurn(session, execution)
                                false
                            }
                        }
                    }
                }
                if (stale) runtimeModelExecutor.endChatTask(execution.taskId, cancelled = true)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "Chat recovery failed (${failure.javaClass.simpleName})")
            runCatching { runtimeModelExecutor.endChatTask(execution.taskId) }
        }
    }

    private fun startRecoveredTurn(session: ConversationSession, execution: RuntimeTaskExecution) {
        val job = launchGenerationJob(conversationId = session.id) {
            try {
                val chat = session.state.value
                if (chat.recoveryFor(execution.taskId, execution.checkpointRef) != ChatRecovery.RESUME) {
                    if (!chat.isAwaitingToolApproval)
                        runtimeModelExecutor.endChatTask(execution.taskId, cancelled = true)
                    return@launchGenerationJob
                }
                session.processingStatus.value = context.getString(R.string.runtime_status_recovering)
                if (runTurn(session, runtimeTaskIdOverride = execution.taskId) is TurnResult.Finished) {
                    session.inbox.resume()
                    _generationDoneFlow.emit(session.id)
                }
            } catch (e: Exception) {
                reportFailure(session, e, R.string.error_title_generation)
            }
        }
        session.setJob(job)
    }

    private fun onSessionGenerationFinished(session: ConversationSession, cause: Throwable?) {
        // 取消只来自停止（已自行暂停）或删除，这里再暂停会盖掉停止后用户发送时恢复的队列
        if (cause != null && cause !is CancellationException) session.inbox.pause()
        if (session.state.value.isAwaitingToolApproval) {
            if (isClosedTurn(session.state.value)) reconcileOnResume(session.id)
            session.inbox.failReplyWaiters(context.getString(R.string.chat_page_voice_tool_approval))
        }
        appScope.launch {
            if (session.inbox.state.value.messages.isNotEmpty()) {
                if (cause == null) launchAutoCompressIfNeeded(session)
                dispatchInbox(session.id)
                return@launch
            }
            val chat = session.state.value
            val runtimeIsWaiting = runtimeModelExecutor.state.value.tasks.any { task ->
                task.operation == ModelOperation.CHAT && task.conversationId == session.id &&
                    !task.terminal && chat.recoveryFor(task.taskId, task.checkpointRef) != ChatRecovery.STALE
            }
            if (runtimeIsWaiting) return@launch
            // Proactive compression has its own slot; never hold up the inbox.
            if (cause == null) launchAutoCompressIfNeeded(session)
            dispatchInbox(session.id)
        }
    }

    // 保留 UI/Web 的入口，生命周期和状态查询统一交给 SessionManager。
    fun addConversationReference(conversationId: Uuid) {
        sessionManager.acquire(conversationId)
    }

    fun removeConversationReference(conversationId: Uuid) {
        cacheKeepAlive?.stop(conversationId)
        cacheKeepAlive?.api?.stopCacheObservation(conversationId.toString())
        sessionManager.release(conversationId)
    }

    private val cacheKeepAlive by lazy {
        val client = cacheHttpClient
        val recorder = cacheUsageRecorder
        if (client == null || recorder == null) null
        else ChatCacheKeepAlive(context.noBackupFilesDir, appScope, ResponseAPI(client), recorder)
    }
    private var cacheForegroundObserved = false
    private val unavailableCacheDisplay = MutableStateFlow<Map<Uuid, CacheKeepWarmDisplay>>(emptyMap())
    fun getCacheKeepWarmDisplay(): StateFlow<Map<Uuid, CacheKeepWarmDisplay>> =
        cacheKeepAlive?.display ?: unavailableCacheDisplay.asStateFlow()

    fun stopCacheKeepWarm(conversationId: Uuid) {
        cacheKeepAlive?.stop(conversationId)
    }

    /** User explicitly plans to continue this foreground window at a given time and caps a
     * single official prewarm. The future path is never armed by ordinary chat or opening a page. */
    // Follow exactly the pinned narration role, including persisted branch joins.
    internal suspend fun isWarmableTimeline(conversationId: Uuid): Boolean {
        // A paged narration can display a persisted main without loading its full
        // session. Resolve the header only; opening the settings cannot initiate
        // prewarm, and non-main/archived windows remain ineligible.
        val session = sessionManager.get(conversationId) ?: return false
        val owner = (if (session.isInitialized) session.state.value else conversationRepo.atomHeader(conversationId))
            ?.assistantId ?: return false
        val trusted = context.readStringPreference("infoset.primaryConversationIdV2.$owner")
            ?.let { runCatching { Uuid.parse(it) }.getOrNull() }
        val owned = conversationRepo.observeBranchMetadata(owner).first()
        return owned.any { it.id == conversationId && it.join == null } &&
            narrationMain(owner, trusted, owned) == conversationId
    }

    internal suspend fun warmPreview(conversationId: Uuid): WarmPreview? {
        val manager = cacheKeepAlive ?: return null
        if (!isWarmableTimeline(conversationId)) return null
        val conversation = sessionManager.get(conversationId)?.takeIf { it.isInitialized }?.state?.value ?: return null
        val settings = settingsStore.settingsFlow.value
        val assistant = settings.getAssistantOf(conversation)
        val model = settings.getChatModelOf(conversation) ?: return null
        val provider = model.findProvider(settings.providers) as? ProviderSetting.OpenAI ?: return null
        val version = chatCacheAuthorizationVersion(settings, assistant, settings.contextFor(assistant.id),
            conversationId, conversation.config?.activeSegmentId ?: conversationId.toString(),
            conversation.config?.currentSharedState?.takeIf { it.isNotBlank() } ?: assistant.currentSharedState,
            conversation.customSystemPrompt, conversation.workspaceCwd, conversation.config?.projectContext) ?: return null
        val candidate = manager.api.prepareObservedCacheContinuation(provider, model, conversationId.toString(),
            version, "preview", System.currentTimeMillis() + 60_000L) ?: return null
        return WarmPreview(candidate.binding, provider.name + " · " + provider.id.toString().take(8) +
            " · " + candidate.identity.actualModel)
    }

    internal suspend fun inspectCachePlan(conversationId: Uuid) {
        val session = sessionManager.get(conversationId)?.takeIf { it.isInitialized } ?: return
        val prior = cacheKeepAlive?.inspect(session.state.value.assistantId, conversationId) ?: return
        val preview = warmPreview(conversationId)
        if (preview != null && prior.restorable(System.currentTimeMillis(), conversationId.toString(), preview.binding)) {
            startCacheKeepWarm(conversationId, prior.intervalMinutes, prior.budgetMicros,
                ((prior.expectedAt - prior.armedAt) / 60_000L).toInt(), preview.binding, prior)
        } else cacheKeepAlive?.abandon(session.state.value.assistantId, prior.taskId)
    }

    internal suspend fun startCacheKeepWarm(conversationId: Uuid, expectedMinutes: Int, budgetMicros: Long,
        duration: Int? = null, proof: String? = null, resume: CacheKeepAliveConsent? = null): Boolean {
        val manager = cacheKeepAlive ?: return false
        if (!isWarmableTimeline(conversationId)) return false
        val openSession = sessionManager.get(conversationId)?.takeIf { it.isInUse } ?: return false
        // This entry is reached only after explicit user consent. Load the same
        // persisted conversation (never create a new one), then recheck its role
        // and session identity in case navigation or branch ownership changed.
        if (!openSession.isInitialized) {
            try {
                withLoadedSession(conversationId, createIfMissing = false) { }
            } catch (_: NotFoundException) {
                return false
            }
        }
        if (!isWarmableTimeline(conversationId)) return false
        val session = sessionManager.get(conversationId)?.takeIf {
            it === openSession && it.isInitialized && it.isInUse
        } ?: return false
        withContext(Dispatchers.Main.immediate) {
            if (!cacheForegroundObserved) {
                cacheForegroundObserved = true
                androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(
                    androidx.lifecycle.LifecycleEventObserver { _, event ->
                        if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) manager.stopAll()
                    }
                )
            }
        }
        val baseline = session.state.value
        val incarnation = session.incarnation
        suspend fun isForeground(): Boolean = withContext(Dispatchers.Main.immediate) {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState
                .isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }
        if (!isForeground() || session.getJob() != null || session.inbox.state.value.items.isNotEmpty() ||
            baseline.isAwaitingToolApproval || baseline.modeInjectionIds.isNotEmpty() || baseline.lorebookIds.isNotEmpty()) return false
        return manager.start(baseline.assistantId, conversationId, expectedMinutes, budgetMicros, duration, proof, resume,
            live = live@{ task, due ->
                if (!isWarmableTimeline(conversationId) || !isForeground() || sessionManager.get(conversationId) !== session ||
                    !session.isInUse || session.incarnation != incarnation || session.getJob() != null ||
                    session.hasBackgroundCompression() || session.inbox.state.value.items.isNotEmpty())
                    return@live null
                val conversation = session.state.value
                // Any new message, branch edit or checkpoint changes the real continuation.
                if ((duration == null && conversation.messageNodes !== baseline.messageNodes) || conversation.assistantId != baseline.assistantId ||
                    conversation.config != baseline.config || conversation.modeInjectionIds.isNotEmpty() ||
                    conversation.lorebookIds.isNotEmpty() || conversation.isAwaitingToolApproval) return@live null
                val settings = settingsStore.settingsFlow.value
                val assistant = settings.getAssistantOf(conversation)
                val model = settings.getChatModelOf(conversation) ?: return@live null
                val provider = model.findProvider(settings.providers) as? ProviderSetting.OpenAI ?: return@live null
                val version = chatCacheAuthorizationVersion(settings, assistant, settings.contextFor(assistant.id),
                    conversationId, conversation.config?.activeSegmentId ?: conversationId.toString(),
                    conversation.config?.currentSharedState?.takeIf { it.isNotBlank() } ?: assistant.currentSharedState,
                    conversation.customSystemPrompt, conversation.workspaceCwd, conversation.config?.projectContext)
                    ?: return@live null
                manager.api.prepareObservedCacheContinuation(provider, model, conversationId.toString(),
                    version, task, due)
            },
            awaitNormalTurn = { session.getJob()?.join() },
            normalRequestInFlight = {
                session.getJob() != null || session.hasBackgroundCompression() || session.inbox.state.value.items.isNotEmpty()
            },
        )
    }

    fun getConversationFlow(conversationId: Uuid): StateFlow<Conversation> =
        sessionManager.getConversationFlow(conversationId)

    fun getSessionInitializedFlow(id: Uuid): StateFlow<Boolean> = sessionManager.getOrCreate(id).initialized

    suspend fun setConversationContextMode(conversationId: Uuid, mode: ConversationContextMode, tokens: Int? = null) {
        require(tokens == null || tokens in 1_000..16_000_000)
        val settings = settingsStore.awaitLoaded()
        mutate(conversationId) { current ->
            val bound = current.bindConfig(settings)
            bound.copy(config = requireNotNull(bound.config).copy(contextMode = mode, windowTokenBudget = if (mode ==
                ConversationContextMode.UNLIMITED) {
                bound.config?.windowTokenBudget
            } else {
                tokens
            }))
        }
    }

    /** 会话的最新内容：已加载的以内存为准，否则读数据库 */
    suspend fun getConversation(conversationId: Uuid): Conversation? =
        sessionManager.get(conversationId)?.takeIf { it.isInitialized }?.state?.value
            ?: conversationRepo.getConversationById(conversationId)

    /** Commit one prewritten, explicitly authorized local occurrence. No model or user message. */
    internal suspend fun appendScheduledAssistantText(
        owner: Uuid, window: Uuid, id: Uuid, text: String, taskId: String, occurrence: Long,
        authorized: suspend () -> Boolean,
    ): me.rerere.rikkahub.data.repository.FixedMessageAppend =
        withLoadedSession(window, createIfMissing = false) { session ->
            if (!authorized()) return@withLoadedSession me.rerere.rikkahub.data.repository.FixedMessageAppend.DENIED
            synchronized(session) {
                val current = session.state.value
                if (current.assistantId != owner) return@withLoadedSession me.rerere.rikkahub.data.repository.FixedMessageAppend.DENIED
                val existing = current.getMessageNodeByMessageId(id)
                if (existing != null) {
                    val message = existing.currentMessage
                    if (message.id != id || message.role != MessageRole.ASSISTANT ||
                        message.parts.filterIsInstance<UIMessagePart.Text>().singleOrNull()?.text != text) {
                        return@withLoadedSession me.rerere.rikkahub.data.repository.FixedMessageAppend.DENIED
                    }
                } else {
                    if (!session.canStartNextTurn || session.inbox.state.value.items.isNotEmpty()) {
                        return@withLoadedSession me.rerere.rikkahub.data.repository.FixedMessageAppend.BUSY
                    }
                    val message = UIMessage(id = id, role = MessageRole.ASSISTANT,
                        parts = listOf(UIMessagePart.Text(text, metadata = kotlinx.serialization.json.buildJsonObject {
                            put("scheduled_task_id", kotlinx.serialization.json.JsonPrimitive(taskId))
                            put("scheduled_occurrence", kotlinx.serialization.json.JsonPrimitive(occurrence))
                            put("execution_source", kotlinx.serialization.json.JsonPrimitive("FIXED_LOCAL_ACTION"))
                        })))
                    session.update { it.copy(messageNodes = it.messageNodes + message.toMessageNode()) }
                }
            }
            val committed = session.flush()
            check(committed.getMessageNodeByMessageId(id)?.currentMessage?.id == id) { "Scheduled occurrence not committed" }
            me.rerere.rikkahub.data.repository.FixedMessageAppend.COMMITTED
        }

    fun getGenerationJobStateFlow(conversationId: Uuid): Flow<Job?> =
        sessionManager.getGenerationJobStateFlow(conversationId)

    internal fun getCompressionFlow(conversationId: Uuid): StateFlow<CompressionEvent?> =
        sessionManager.getOrCreate(conversationId).compressionSignal.state

    internal fun getStagedCheckpoint(conversationId: Uuid): StateFlow<String?> =
        sessionManager.getOrCreate(conversationId).compressionSignal.stagedCheckpoint

    internal fun getPreparedCheckpoint(conversationId: Uuid): StateFlow<String?> =
        sessionManager.getOrCreate(conversationId).compressionSignal.preparedCheckpoint

    internal fun getBackgroundCheckpointLandings(conversationId: Uuid): Flow<String> =
        sessionManager.getOrCreate(conversationId).compressionSignal.backgroundLandings

    fun getProcessingStatusFlow(conversationId: Uuid): StateFlow<String?> =
        sessionManager.getProcessingStatusFlow(conversationId)

    fun getActiveRequestModelFlow(conversationId: Uuid): StateFlow<ActiveChatRequestModel?> =
        sessionManager.getActiveRequestModelFlow(conversationId)

    fun getReplyMessageIdFlow(conversationId: Uuid): StateFlow<Uuid?> =
        sessionManager.getReplyMessageIdFlow(conversationId)

    fun getGenerationStartedAtFlow(conversationId: Uuid): StateFlow<Long?> =
        sessionManager.getGenerationStartedAtFlow(conversationId)

    fun getConversationJobs(): Flow<Map<Uuid, Job?>> = sessionManager.getConversationJobs()

    /** 任务槽里的任务在做什么，槽空着时是 null */
    fun getActivityFlow(conversationId: Uuid): Flow<SessionActivity?> =
        sessionManager.getActivityFlow(conversationId)

    private fun launchGenerationJob(
        conversationId: Uuid,
        keepAliveInBackground: Boolean = true,
        activity: SessionActivity = SessionActivity.Generating,
        block: suspend () -> Unit,
    ): Job {
        if (!keepAliveInBackground) return appScope.launch(start = CoroutineStart.LAZY) { block() }

        return appScope.launch(start = CoroutineStart.LAZY) {
            val generationId = Uuid.random()
            val foregroundStarted = ChatGenerationForegroundService.acquire(
                context = context,
                generationId = generationId,
                conversationId = conversationId,
                activity = activity,
            )
            try {
                block()
            } finally {
                if (foregroundStarted) {
                    ChatGenerationForegroundService.release(context, generationId)
                }
            }
        }
    }

    // ---- 初始化对话 ----

    suspend fun prepareBranch(id: Uuid, owner: Uuid, node: Uuid) = withContext(Dispatchers.IO) {
        withLoadedSession(id, createIfMissing = false) { session ->
            val chat = session.state.value
            chat.assistantId == owner && (node == id || chat.messageNodes.any { it.id == node })
        }
    }

    suspend fun initializeConversation(conversationId: Uuid) {
        withLoadedSession(conversationId) { session ->
            settingsStore.selectAssistant(session.state.value.assistantId)
            // Opening a window can finish a saved validated summary, but must never trigger a
            // paid request solely because a prior process died.
            val staged = compressionLeases.read(conversationId)?.takeIf { it.summary != null && it.fromBackground }
            if (staged != null) synchronized(session) {
                val settings = settingsStore.settingsFlow.value
                val index = session.state.value.messageNodes.indexOfFirst { it.id.toString() == staged.boundaryId }
                if (index >= 0 && settings.enableAutoCompress && settings.enableProactiveCompress &&
                    session.getJob() == null && !session.hasBackgroundCompression() &&
                    !session.state.value.isAwaitingToolApproval &&
                    session.state.value.config?.contextMode != ConversationContextMode.UNLIMITED
                ) {
                    launchCompressionJob(session, "", session.state.value.messageNodes.size - index - 1,
                        automatic = true, background = true, recoverOnly = true) { result ->
                        result.onFailure { failure ->
                            if (failure !is CancellationException)
                                addError(failure, session.id, title = context.getString(R.string.error_title_auto_compress))
                        }
                    }
                }
            }
        }
    }

    private suspend fun ensureInitialized(session: ConversationSession) {
        session.initialize(
            load = { loadConversation(session.id) },
            create = { newConversation(session.id) },
        )
    }

    /** 持有会话引用并确保已加载后执行 [block]；[createIfMissing] 为 false 时数据库里没有就抛 NotFoundException */
    private suspend fun <T> withLoadedSession(
        conversationId: Uuid,
        createIfMissing: Boolean = true,
        block: suspend (ConversationSession) -> T,
    ): T = sessionManager.withSession(conversationId) { session ->
        session.initialize(
            load = { loadConversation(conversationId) },
            create = {
                if (!createIfMissing) throw NotFoundException("Conversation not found")
                newConversation(conversationId)
            },
        )
        block(session)
    }

    // 新建对话, 并添加预设消息
    private suspend fun newConversation(conversationId: Uuid): Conversation {
        val assistant = settingsStore.awaitLoaded().getCurrentAssistant()
        return Conversation.ofId(
            id = conversationId,
            assistantId = assistant.id,
            newConversation = true
        ).updateCurrentMessages(assistant.presetMessages)
    }

    private val RuntimeTaskExecution.terminal: Boolean
        get() = status == RuntimeExecutionStatus.COMPLETED || status == RuntimeExecutionStatus.CANCELLED ||
            status == RuntimeExecutionStatus.FAILED

    private val RuntimeTaskExecution.retryableTool: String?
        get() = waitingToolName?.takeIf { !terminal && toolAutoRetryAllowed && waitingToolKey != null }

    private fun isClosedTurn(chat: Conversation): Boolean {
        val taskId = chat.messageNodes.lastOrNull()?.currentMessage?.runtimeTaskId ?: return false
        return runtimeModelExecutor.state.value.tasks.any {
            it.taskId == taskId && it.operation == ModelOperation.CHAT && it.conversationId == chat.id && it.terminal
        }
    }

    private fun reconcileUnfinished(chat: Conversation): Conversation {
        val tasks = runtimeModelExecutor.state.value.tasks.filter {
            it.conversationId == chat.id && it.operation == ModelOperation.CHAT
        }.associateBy { it.taskId }
        var changed = false
        val nodes = chat.messageNodes.mapIndexed { index, node ->
            // A dormant alternative must not resurrect its old request when selected later.
            var replacements: MutableList<UIMessage>? = null
            node.messages.forEachIndexed { branch, message ->
                if (message.toolLifecycle == null && message.parts.none {
                        it is UIMessagePart.Tool && !it.isExecuted
                    }) return@forEachIndexed
                val task = tasks[message.runtimeTaskId]
                val checked = message.reconcileTools(
                    chat.id, isTail = branch == node.selectIndex && index == chat.messageNodes.lastIndex,
                    waitingForConfirmation = task?.status == RuntimeExecutionStatus.WAITING_TOOL &&
                        task.waitingReason == "process_interrupted_tool_confirmation",
                    resumable = task?.status == RuntimeExecutionStatus.READY_TO_RESUME ||
                        task?.status == RuntimeExecutionStatus.RUNNING || task?.retryableTool != null,
                    terminalTask = task?.terminal == true,
                    retryableTool = task?.retryableTool,
                )
                if (checked != message) {
                    if (replacements == null) replacements = node.messages.toMutableList()
                    replacements?.set(branch, checked)
                }
            }
            replacements?.let {
                changed = true
                node.copy(messages = it)
            } ?: node
        }
        return if (changed) chat.copy(messageNodes = nodes) else chat
    }

    internal fun reconcileOnResume(conversationId: Uuid) {
        val session = sessionManager.get(conversationId) ?: return
        if (!session.isInitialized || session.getJob() != null) return
        sessionManager.launchWithSession(conversationId) { current ->
            if (session !== current) return@launchWithSession
            try {
                val snapshot = current.state.value
                val checked = withContext(Dispatchers.Default) { reconcileUnfinished(snapshot) }
                if (checked !== snapshot) {
                    current.tryUpdate {
                        checked.takeIf { current.getJob() == null && current.state.value === snapshot }
                    } ?: return@launchWithSession
                    if (!checked.isAwaitingToolApproval) {
                        current.approvalContext = null
                        current.processingStatus.value = null
                    }
                    current.flush()
                    dispatchInbox(conversationId)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addError(e, conversationId, title = context.getString(R.string.error_title_tool_approval))
            }
        }
    }

    private suspend fun loadConversation(conversationId: Uuid): Conversation? {
        val conversation = conversationRepo.getConversationById(conversationId) ?: return null
        val cleaned = reconcileUnfinished(conversation.removeStaleEmptyRuntimeReplies())
        if (cleaned !== conversation) conversationRepo.updateConversation(cleaned)
        // settingsFlow 在启动初期还是占位值，固定配置必须基于真实设置
        val bound = cleaned.bindConfig(settingsStore.awaitLoaded())
        if (bound !== cleaned) conversationRepo.updateConversationConfig(bound)
        return bound
    }

    /**
     * 加载会话后在最新状态上修改并落库。
     * 删除消息或切换分支也可能解除工具审批阻塞，落库后重新检查队列。
     */
    private suspend fun mutate(conversationId: Uuid, transform: (Conversation) -> Conversation): Conversation =
        withLoadedSession(conversationId) { session ->
            session.update(transform)
            session.flush().also { dispatchInbox(conversationId) }
        }

    // 只删上次落库时引用、这次落库不再引用的文件；只在内存里出现过的文件宁可漏删也不误删
    private fun deleteUnreferencedFiles(previous: Conversation, current: Conversation) {
        val session = sessionManager.get(current.id)
        val queuedFiles = (session?.inbox?.state?.value?.messages.orEmpty() +
            listOfNotNull(session?.submittingMessage))
            .flatMap { it.parts }.localFileUrls().map { it.toUri() }
        val retainedFiles = (current.files + queuedFiles).toSet()
        val deletedFiles = previous.files.filter { it !in retainedFiles }
        if (deletedFiles.isNotEmpty()) {
            filesManager.deleteChatFiles(deletedFiles)
            Log.w(TAG, "deleteUnreferencedFiles: $deletedFiles")
        }
    }

    // ---- 发送消息 ----

    private val deliveryJournal by lazy { DeliveryJournal(context.noBackupFilesDir) }
    private val compressionLeases by lazy { CompressionLeaseStore(context.noBackupFilesDir) }

    /**
     * 先按点击顺序进入每个窗口的写锁，再切 IO。即使页面离开，已经接受的发送仍由应用作用域持有。
     * 已恢复的队列一律暂停，不能借由后台任务完成或切换窗口自动发出。
     */
    private fun changeOutbox(
        conversationId: Uuid,
        block: suspend (ConversationSession) -> Unit,
    ): Deferred<Boolean> = appScope.async(start = CoroutineStart.UNDISPATCHED) {
        me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { try {
            sessionManager.withSession(conversationId) { session ->
                session.deliveryMutex.withLock {
                    withContext(Dispatchers.IO) {
                        if (!session.inboxRecovered) {
                            val saved = deliveryJournal.update(conversationId) { it }
                            if (saved.pending.isNotEmpty()) {
                                ensureInitialized(session)
                                val ids = session.state.value.messageNodes.flatMap { it.messages }
                                    .mapTo(hashSetOf()) { it.id.toString() }
                                val reconciled = deliveryJournal.update(conversationId) { it.reconcile(ids) }
                                session.inbox.restore(reconciled.pending.map { it.recover() })
                            }
                            session.inboxRecovered = true
                        }
                        block(session)
                    }
                }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 底层序列化异常可能包含输入内容，只报告操作类型。
            addError(IllegalStateException("待发消息保存或恢复失败，原记录已保留"), conversationId,
                title = context.getString(R.string.error_title_send_message))
            false
        } }
    }

    fun getInboxFlow(conversationId: Uuid): StateFlow<InboxState> {
        val flow = sessionManager.getInboxFlow(conversationId)
        changeOutbox(conversationId) {}
        return flow
    }

    /** 先占住该项防止与出队竞争，持久化撤回成功后再释放附件。 */
    fun removeInboxItem(conversationId: Uuid, itemId: Uuid) {
        val session = sessionManager.get(conversationId) ?: return
        val inbox = session.inbox
        val message = inbox.state.value.messages.firstOrNull { it.id == itemId }
        if (message == null) {
            inbox.remove(itemId)
            dispatchInbox(conversationId)
            return
        }
        if (!message.isEditing && inbox.beginEdit(itemId) == null) return
        changeOutbox(conversationId) {
            try {
                deliveryJournal.update(conversationId) { it.finish(itemId.toString(), "withdrawn") }
                (inbox.remove(itemId) as? QueuedMessage)?.let(::cleanupQueuedAttachments)
                dispatchInbox(conversationId)
            } finally {
                inbox.finishEdit(itemId)
            }
        }
    }

    fun beginEditQueuedMessage(conversationId: Uuid, messageId: Uuid): QueuedMessage? =
        sessionManager.get(conversationId)?.inbox?.beginEdit(messageId)

    fun finishEditQueuedMessage(
        conversationId: Uuid,
        messageId: Uuid,
        parts: List<UIMessagePart>? = null
    ) {
        val inbox = sessionManager.get(conversationId)?.inbox ?: return
        if (parts == null) {
            inbox.finishEdit(messageId)
            dispatchInbox(conversationId)
            return
        }
        val old = inbox.state.value.messages.firstOrNull { it.id == messageId && it.isEditing } ?: return
        changeOutbox(conversationId) {
            try {
                if (parts.isEmptyInputMessage()) return@changeOutbox
                deliveryJournal.update(conversationId) { it.edit(old.copy(parts = parts)) }
                inbox.finishEdit(messageId, parts)?.let(::cleanupQueuedAttachments)
                dispatchInbox(conversationId)
            } finally {
                inbox.finishEdit(messageId)
            }
        }
    }

    private fun cleanupQueuedAttachments(previous: QueuedMessage) {
        val candidates = previous.parts.localFileUrls()
        if (candidates.isEmpty()) return
        appScope.launch {
            try {
                // 未打开的会话及未选中的分支也可能引用同一附件。
                val persistedReferences =
                    candidates.filter { conversationRepo.hasFileReference(it) }.toSet()
                // 数据库查询挂起期间队列可能已推进，删除前重新读取内存引用。
                val currentSessions = sessionManager.snapshot()
                val unusedFiles = unreferencedQueuedAttachmentUrls(
                    previous = previous,
                    conversations = currentSessions.map { it.state.value },
                    pendingMessages = currentSessions.flatMap {
                        it.inbox.state.value.messages + listOfNotNull(it.submittingMessage)
                    },
                ) - persistedReferences
                if (unusedFiles.isNotEmpty()) {
                    filesManager.deleteChatFiles(unusedFiles.map { it.toUri() })
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                // 无法确认引用时保留文件，避免误删。
                Log.w(TAG, "Failed to clean queued attachments", e)
            }
        }
    }

    fun resumeInbox(conversationId: Uuid) {
        sessionManager.get(conversationId)?.inbox?.resume(confirmed = true)
        dispatchInbox(conversationId)
    }

    private fun submitInput(conversationId: Uuid, item: QueuedMessage): Deferred<Boolean> =
        changeOutbox(conversationId) { session ->
            deliveryJournal.update(conversationId) { it.add(item) }
            synchronized(session) {
                session.inbox.submit(item)
                if (session.inbox.state.value.paused) {
                    item.reply?.completeExceptionally(MessageQueuePausedException())
                }
                dispatchInbox(conversationId)
            }
        }

    fun sendMessage(
        conversationId: Uuid,
        content: List<UIMessagePart>,
        annotations: List<UIMessageAnnotation> = emptyList(),
        answer: Boolean = true,
    ): Deferred<Boolean> {
        if (content.isEmptyInputMessage()) return CompletableDeferred(false)
        return submitInput(
            conversationId,
            QueuedMessage(parts = content.toList(), annotations = annotations.toList(), answer = answer),
        )
    }

    // Bind the interrupt to the job the user saw. A stale tap must not cancel its successor.
    fun interruptAndSend(
        conversationId: Uuid,
        observed: Job?,
        pendingId: Uuid?,
        content: List<UIMessagePart>,
        annotations: List<UIMessageAnnotation>,
        queueId: Uuid? = null,
    ): Deferred<Boolean> = changeOutbox(conversationId) { session ->
        if (!session.isInitialized && pendingId != null) ensureInitialized(session)
        val input = if (content.isEmptyInputMessage()) null else QueuedMessage(
            parts = content.toList(), annotations = annotations.toList(), immediate = true,
        )
        if (input != null) deliveryJournal.update(conversationId) { it.add(input) }
        synchronized(session) {
            if (queueId != null && !session.inbox.promote(queueId)) return@synchronized
            if (input != null) session.inbox.submit(input)
            session.inbox.resume()
            if (session.getJob() === observed && (observed != null ||
                    pendingId != null && session.state.value.currentMessages.lastOrNull()?.id == pendingId)) {
                val control = session.turnControl
                val reason = control?.interrupt() ?: if (pendingId != null) "interrupted_before_dispatch" else null
                session.approvalContext = null
                val oldId = if (observed == null) session.state.value.messageNodes.lastOrNull()?.currentMessage?.runtimeTaskId
                    else control?.turnId
                if (reason == "cancel_requested") session.processingStatus.value = "取消中…"
                session.cancelJobs(UserStoppedGeneration())
                val interruptedReply = if (observed == null) pendingId else session.replyMessageId.value ?: pendingId
                if (session.isInitialized && interruptedReply != null) {
                    session.tryUpdate { it.cancelInterruptedTools(reason, interruptedReply) }
                }
                if (observed == null && oldId != null) appScope.launch {
                    runtimeModelExecutor.cancelWaitingApproval(oldId, conversationId)
                }
            }
            dispatchInbox(conversationId)
        }
    }

    /** Enqueue immediately; the result belongs to this item even after edits or later turns. */
    fun enqueueVoiceMessage(conversationId: Uuid, text: String): Deferred<String?> {
        val session = sessionManager.getOrCreate(conversationId)
        val reply = CompletableDeferred<String?>()
        synchronized(session) {
            check(text.isNotBlank()) { context.getString(R.string.chat_page_voice_empty) }
            check(!session.inbox.state.value.paused || session.inbox.state.value.messages.isEmpty()) {
                context.getString(R.string.chat_page_voice_resume_queue)
            }
            check(!session.state.value.isAwaitingToolApproval) {
                context.getString(R.string.chat_page_voice_tools_before_resume)
            }
        }
        val accepted = submitInput(conversationId, QueuedMessage(parts = listOf(UIMessagePart.Text(text)), reply = reply))
        appScope.launch {
            if (!accepted.await()) reply.completeExceptionally(MessageQueuePausedException())
        }
        return reply
    }

    /**
     * 放入一条运行时通知，例如后台命令结束。
     * 正在生成时这一轮在下一步请求模型前取走；空闲时主动开一轮，不用等用户再发消息。
     */
    fun postNotice(conversationId: Uuid, key: String, notice: UIMessagePart.Notice) {
        sessionManager.getOrCreate(conversationId).inbox.post(key, notice)
        dispatchInbox(conversationId)
    }

    /**
     * 把结构化事件作为独立时间线消息排入当前会话。
     *
     * 与 [postNotice] 的运行时通知不同，这里每次 enqueue 都保留，不按 key 合并；[answer] 为 false 时只落 Archive，
     * 不启动模型。Notice 仍通过 expandNotices 以事件语义进入后续上下文。
     */
    fun sendStructuredNotice(
        conversationId: Uuid,
        notice: UIMessagePart.Notice,
        answer: Boolean = true,
    ) {
        val session = sessionManager.getOrCreate(conversationId)
        synchronized(session) {
            if (session.inbox.state.value.messages.isEmpty()) session.inbox.resume()
            session.inbox.enqueue(listOf(notice), answer = answer)
            dispatchInbox(conversationId)
        }
    }

    /**
     * 记录并发送一条 InfoSET 拍一拍生活事件。
     *
     * 事件以结构化 Notice 进入 Conversation Archive；发生时间、双方快照与记忆候选标记都保存在 metadata。
     * [requestResponse] 为 false 时只拍一下并留档，不触发模型调用。
     */
    fun postTap(
        conversationId: Uuid,
        senderLabel: String,
        targetLabel: String,
        senderId: String? = null,
        targetId: String? = null,
        style: String? = "轻轻",
        memoryCandidate: Boolean = true,
        requestResponse: Boolean = true,
    ) {
        sendStructuredNotice(
            conversationId = conversationId,
            notice = infoSetTapNotice(
                senderLabel = senderLabel,
                targetLabel = targetLabel,
                senderId = senderId,
                targetId = targetId,
                style = style,
                memoryCandidate = memoryCandidate,
                requestBriefResponse = requestResponse,
            ),
            answer = requestResponse,
        )
    }

    /** Add a structured questionnaire prompt to the canonical conversation timeline. */
    fun postQuestionnaire(
        conversationId: Uuid,
        questionnaire: InfoSetQuestionnaire,
        requestResponse: Boolean = true,
    ) {
        sendStructuredNotice(
            conversationId = conversationId,
            notice = infoSetQuestionnaireNotice(questionnaire),
            answer = requestResponse,
        )
    }

    /** Add a structured questionnaire answer while preserving its prompt/option snapshots. */
    fun postQuestionnaireAnswer(
        conversationId: Uuid,
        questionnaire: InfoSetQuestionnaire,
        answer: InfoSetQuestionnaireAnswer,
        memoryCandidate: Boolean = true,
        requestResponse: Boolean = true,
    ) {
        sendStructuredNotice(
            conversationId = conversationId,
            notice = infoSetQuestionnaireAnswerNotice(
                questionnaire = questionnaire,
                answer = answer,
                memoryCandidate = memoryCandidate,
            ),
            answer = requestResponse,
        )
    }

    /** 会话空闲时从收件箱开始下一轮：先发用户输入，只剩通知时单独开一轮 */
    private fun dispatchInbox(conversationId: Uuid): Job? {
        val session = sessionManager.get(conversationId) ?: return null
        synchronized(session) {
            // A paged screen may never have opened the writable session. Resolve pending
            // tool approvals against the full archive before taking anything out of its inbox.
            if (!session.isInitialized && session.inbox.state.value.messages.isNotEmpty()) {
                return sessionManager.launchWithSession(conversationId) { held ->
                    if (held !== session) return@launchWithSession
                    try {
                        ensureInitialized(held)
                        if (held.state.value.isAwaitingToolApproval) {
                            held.inbox.failReplyWaiters(context.getString(R.string.chat_page_voice_tool_approval))
                        } else {
                            dispatchInbox(conversationId)
                        }
                    } catch (e: Exception) {
                        reportFailure(held, e, R.string.error_title_generation)
                        held.inbox.failReplyWaiters(context.getString(R.string.error_title_generation))
                    }
                }
            }
            if (!session.canStartNextTurn) {
                if (session.getJob() == null && isClosedTurn(session.state.value)) reconcileOnResume(conversationId)
                return null
            }
            val next = session.inbox.takeNext() ?: return null
            // Invalidate old evidence before dispatch. Only a fresh matching receipt can re-arm.
            cacheKeepAlive?.normalTurn(conversationId)
            cacheKeepAlive?.api?.stopCacheObservation(conversationId.toString())
            return when (next) {
                is InboxTurn.Message -> {
                    session.submittingMessage = next.message
                    sendQueuedMessage(session, next.message)
                }

                InboxTurn.Notices -> sendQueuedNotices(session)
            }
        }
    }

    private fun sendQueuedMessage(session: ConversationSession, queued: QueuedMessage): Job {
        val conversationId = session.id
        // 新消息开始初始化前就清掉旧回复，初始化失败或任务启动前取消也不能留下旧预览。
        session.replyMessageId.value = null
        val job = launchGenerationJob(
            conversationId = conversationId,
            keepAliveInBackground = queued.answer,
        ) {
            try {
                ensureInitialized(session)
                finishInterruptedPendingTools(session)

                val assistant = settingsStore.awaitLoaded().getStoredAssistantOf(session.state.value)
                val processedContent = queued.parts.replaceUserRegexes(assistant)
                val event = processedContent.singleOrNull() as? UIMessagePart.Notice
                if (event != null && session.state.value.currentMessages.hasQuestionnaireEvent(event)) {
                    return@launchGenerationJob
                }

                // 添加消息到列表
                val previousIds = session.state.value.currentMessages.mapTo(HashSet()) { it.id }
                // 等待中的通知存成用户消息之前的节点：写进回复的话，重新生成时就丢了。
                // 不回复时留在收件箱，这一轮结束后单独开一轮
                val notices = if (queued.answer) session.inbox.takeNotices() else emptyList()
                session.update {
                    it.copy(
                        messageNodes = it.messageNodes +
                            listOfNotNull(notices.takeIf { n -> n.isNotEmpty() }?.toNoticeNode()) +
                            UIMessage(
                                id = queued.id,
                                role = MessageRole.USER,
                                parts = processedContent,
                                annotations = queued.annotations,
                            ).toMessageNode(),
                    )
                }
                val archived = session.flush()
                check(archived.getMessageNodeByMessageId(queued.id) != null)
                session.submittingMessage = null
                if (!queued.parts.isEmptyInputMessage()) {
                    // 历史已经提交。写回执失败时重启按请求 ID 消重，不能重发这条消息。
                    try {
                        session.deliveryMutex.withLock {
                            withContext(Dispatchers.IO) {
                                deliveryJournal.update(conversationId) { it.finish(queued.id.toString(), "archived") }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        Log.w(TAG, "Pending delivery receipt will be reconciled")
                    }
                }

                // 开始补全
                val result = if (queued.answer) runTurn(session) else null

                if (result is TurnResult.Waiting) {
                    queued.reply?.completeExceptionally(
                        IllegalStateException(context.getString(R.string.runtime_status_waiting_model))
                    )
                    return@launchGenerationJob
                }
                queued.reply?.completeWith(runCatching {
                    check(result != TurnResult.Failed) { context.getString(R.string.chat_page_voice_generation_failed) }
                    check((result as? TurnResult.Finished)?.reason !is AgentFinishReason.AwaitingApproval) {
                        context.getString(R.string.chat_page_voice_tool_approval)
                    }
                    session.state.value.currentMessages
                        .filter { it.id !in previousIds && it.role == MessageRole.ASSISTANT }
                        .joinToString("\n") { it.toText() }
                })
                // Voice owns playback, including when its observer has already left the page.
                // The ordinary autoplay collector must not read a late voice reply again.
                if (queued.reply == null) _generationDoneFlow.emit(conversationId)
            } catch (e: Exception) {
                queued.reply?.completeExceptionally(e)
                Log.w(TAG, "Chat operation failed (${e.javaClass.simpleName})")
                reportFailure(session, e, R.string.error_title_send_message)
            }
        }
        job.invokeOnCompletion { cause ->
            if (cause != null) queued.reply?.completeExceptionally(cause)
            synchronized(session) {
                if (session.submittingMessage?.id == queued.id) {
                    session.submittingMessage = null
                    if (!queued.parts.isEmptyInputMessage() &&
                        session.state.value.getMessageNodeByMessageId(queued.id) == null
                    ) session.inbox.restore(listOf(queued), afterInterrupt = cause is UserStoppedGeneration)
                }
            }
        }
        session.setJob(job, activity = if (queued.answer) SessionActivity.Generating else SessionActivity.SavingBubble)
        return job
    }

    /** 只有通知在等时开的一轮：通知存成一个 user 节点，模型的回复是它的下一个节点 */
    private fun sendQueuedNotices(session: ConversationSession): Job {
        val conversationId = session.id
        session.replyMessageId.value = null
        val job = launchGenerationJob(conversationId = conversationId) {
            try {
                // 通知来自已经开始过的会话；会话刚被删除时不能重新创建
                session.initialize(
                    load = { loadConversation(conversationId) },
                    create = { throw NotFoundException("Conversation not found") },
                )
                // 加载前不知道是否在等审批；审批后执行完工具，这一轮会自己取走通知
                if (session.state.value.isAwaitingToolApproval) return@launchGenerationJob
                val notices = session.inbox.takeNotices()
                if (notices.isEmpty()) return@launchGenerationJob
                // 存成 user 节点：重新生成和分支都和普通消息一样
                session.update { it.copy(messageNodes = it.messageNodes + notices.toNoticeNode()) }
                session.flush()
                val result = runTurn(session)
                if (result is TurnResult.Finished) _generationDoneFlow.emit(conversationId)
            } catch (e: NotFoundException) {
                Log.w(TAG, "sendQueuedNotices: conversation $conversationId not found, dropping notices")
                session.inbox.takeNotices()
            } catch (e: Exception) {
                reportFailure(session, e, R.string.error_title_generation)
            }
        }
        session.setJob(job)
        return job
    }

    private fun List<UIMessage>.hasQuestionnaireEvent(notice: UIMessagePart.Notice): Boolean {
        val promptId = notice.infoSetQuestionnaireOrNull()?.id
        val answerId = notice.infoSetQuestionnaireAnswerOrNull()?.questionnaireId
        if (promptId == null && answerId == null) return false
        return asSequence().flatMap { it.parts.asSequence() }.filterIsInstance<UIMessagePart.Notice>().any {
            (promptId != null && it.infoSetQuestionnaireOrNull()?.id == promptId) ||
                (answerId != null && it.infoSetQuestionnaireAnswerOrNull()?.questionnaireId == answerId)
        }
    }

    private fun List<UIMessagePart.Notice>.toNoticeNode() =
        UIMessage(role = MessageRole.USER, parts = this).toMessageNode()

    // 发送、重新生成和审批失败时报告错误并暂停队列，排队的消息等用户处理完再继续
    private fun reportFailure(session: ConversationSession, error: Exception, @StringRes title: Int) {
        if (error is CancellationException) throw error
        session.inbox.pause()
        addError(
            error = error,
            conversationId = session.id,
            title = context.getString(title),
            activeModel = session.activeRequestModel.value,
        )
    }

    // ---- 重新生成消息 ----

    /** 重新生成用户消息时去掉它之后的节点再回复；重新生成助手消息时在它的节点上新开一个分支 */
    fun regenerateAtMessage(conversationId: Uuid, messageId: Uuid) {
        val session = sessionManager.getOrCreate(conversationId)
        synchronized(session) {
            val previousJob = session.getJob()
            val job = launchGenerationJob(conversationId = conversationId) {
                try {
                    previousJob?.join()
                    session.replyMessageId.value = null
                    ensureInitialized(session)
                    val node = session.state.value.getMessageNodeByMessageId(messageId)
                        ?: return@launchGenerationJob

                    if (node.role == MessageRole.USER) {
                        session.tryUpdate { conversation ->
                            val index = conversation.messageNodes.indexOfFirst { it.id == node.id }
                            // 查找之后这条消息被删掉了
                            if (index == -1) return@tryUpdate null
                            conversation.copy(messageNodes = conversation.messageNodes.take(index + 1))
                        } ?: return@launchGenerationJob
                        session.flush()
                        val result = runTurn(session)
                        if (result is TurnResult.Finished) _generationDoneFlow.emit(conversationId)
                    } else {
                        val result = runTurn(session, regenerateNodeId = node.id)
                        if (result is TurnResult.Finished) _generationDoneFlow.emit(conversationId)
                    }
                } catch (e: Exception) {
                    reportFailure(session, e, R.string.error_title_regenerate_message)
                }
            }

            session.setJob(job)
        }
    }

    // ---- 处理工具调用审批 ----

    internal fun dismissPastApproval(conversationId: Uuid, messageId: Uuid) {
        sessionManager.launchWithSession(conversationId) { session ->
            try {
                ensureInitialized(session)
                var oldTask: String? = null
                val updated = session.tryUpdate { before ->
                    if (session.getJob() != null && session.replyMessageId.value == messageId) return@tryUpdate null
                    oldTask = before.messageNodes.lastOrNull { it.currentMessage.id == messageId }
                        ?.currentMessage?.runtimeTaskId
                    before.dismissPastApproval(messageId)
                } ?: return@launchWithSession
                session.flush()
                oldTask?.takeIf { it != updated.messageNodes.lastOrNull()?.currentMessage?.runtimeTaskId }
                    ?.let { runtimeModelExecutor.cancelWaitingApproval(it, conversationId) }
                dispatchInbox(conversationId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                addError(e, conversationId, title = context.getString(R.string.error_title_tool_approval))
            }
        }
    }

    fun handleToolApproval(
        conversationId: Uuid,
        toolCallId: String,
        approved: Boolean,
        reason: String = "",
        answer: String? = null,
        grantDuration: String? = null,
        batch: List<UIMessagePart.Tool> = emptyList(),
        expectedMessage: Uuid? = null,
        expectedRequest: ((Conversation) -> Boolean)? = null,
    ): Boolean {
        val session = sessionManager.getOrCreate(conversationId)
        synchronized(session) {
            // A paged preview can show the last bubble before the writable session exists.
            // Load first, then check the same conversation, message and pending calls again.
            if (!session.isInitialized) {
                if (expectedMessage == null || expectedRequest != null) return false
                sessionManager.launchWithSession(conversationId) { loaded ->
                    if (loaded !== session) return@launchWithSession
                    try {
                        ensureInitialized(loaded)
                        handleToolApproval(conversationId, toolCallId, approved, reason, answer,
                            grantDuration, batch, expectedMessage)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        addError(e, conversationId, title = context.getString(R.string.error_title_tool_approval))
                    }
                }
                return true
            }
            val previousJob = session.getJob()
            val atTap = session.state.value
            val approving = atTap.messageNodes.lastOrNull()?.currentMessage ?: return false
            if (isClosedTurn(atTap)) {
                reconcileOnResume(conversationId)
                return false
            }
            if (expectedRequest?.invoke(atTap) == false) return false
            if (expectedMessage != null && approving.id != expectedMessage) return false
            if (atTap.pendingToolCalls.none { it.toolCallId == toolCallId }) return false
            val ids = if (batch.isEmpty()) setOf(toolCallId) else batch.map { it.toolCallId }.toSet()
            if (toolCallId !in ids || (batch.isNotEmpty() && batch.size != ids.size)) return false
            val selected = atTap.pendingToolCalls.filter { it.toolCallId in ids }
            if (selected.size != ids.size) return false
            val selectedById = selected.associateBy { it.toolCallId }
            // Sibling approvals can finish while this job waits. Only the selected calls must be unchanged.
            fun Conversation.sameScope() = assistantId == atTap.assistantId &&
                config?.projectContext == atTap.config?.projectContext &&
                messageNodes.lastOrNull()?.currentMessage?.let {
                    it.id == approving.id && it.runtimeTaskId == approving.runtimeTaskId
                } == true && !isClosedTurn(this)
            val hasOtherPendingTools = atTap.pendingToolCalls.any { it.toolCallId !in ids }

            val job = launchGenerationJob(
                conversationId = conversationId,
                keepAliveInBackground = !hasOtherPendingTools,
            ) {
                try {
                    afterPreviousGeneration(previousJob) {
                        ensureInitialized(session)
                        val newApprovalState = when {
                            answer != null -> ToolApprovalState.Answered(answer)
                            approved -> ToolApprovalState.Approved
                            else -> ToolApprovalState.Denied(reason)
                        }

                        val chat = session.state.value
                        if (!chat.sameScope()) return@afterPreviousGeneration
                        val decisions = chat.pendingToolCalls.filter { it.toolCallId in ids }
                        if (decisions.size != ids.size || decisions.any {
                                !it.sameRequestAs(selectedById.getValue(it.toolCallId))
                            }) return@afterPreviousGeneration
                        if (batch.isNotEmpty() && (!approved || answer != null || decisions.any {
                                batch.none(it::sameRequestAs) || grantTarget(it.toolName, it.inputAsJson()) == null
                            })) return@afterPreviousGeneration
                        val grants = mutableListOf<Pair<GrantKey, String>>()
                        for (pending in decisions) {
                            val grant = pending.let { grantTarget(it.toolName, it.inputAsJson()) }
                            if (grant != null) {
                                val actor = requireNotNull(settingsStore.awaitLoaded().getAssistantById(chat.assistantId))
                                val scope =
                                    GrantKey(
                                        actor.id.toString(),
                                        chat.config?.projectContext?.projectId,
                                        actor.memoryId,
                                        grant,
                                        if (grantDuration == "session") conversationId.toString() else null
                                    )
                                val event = when {
                                    !approved -> "拒绝"
                                    grantDuration == "session" || grantDuration == "always" -> "批准"
                                    else -> "仅本次"
                                }
                                grants.add(scope to event)
                            }
                        }
                        currentCoroutineContext().ensureActive()
                        val updated = session.tryUpdate { current ->
                            if (!current.sameScope() || current.messageNodes != chat.messageNodes) null else
                                ids.fold(current as me.rerere.rikkahub.data.model.Conversation?) { state, id ->
                                    state?.withToolApproval(id, newApprovalState)
                                }
                        } ?: return@afterPreviousGeneration
                        val committed = session.flush()
                        val expected = updated.messageNodes.last().currentMessage.getTools()
                        val persisted = committed.messageNodes.lastOrNull()?.currentMessage ?: return@afterPreviousGeneration
                        val actual = persisted.getTools()
                        if (!committed.sameScope() || actual.size != expected.size ||
                            actual.indices.any { !actual[it].sameRequestAs(expected[it]) }
                        ) return@afterPreviousGeneration

                        currentCoroutineContext().ensureActive()
                        fun stillApproved(): Boolean {
                            val current = session.state.value
                            return current.sameScope() && current.messageNodes.lastOrNull()?.currentMessage == persisted
                        }
                        if (grants.isNotEmpty()) saveApprovalGrant(reportFailure = {
                            val text = if (grants.any { it.second == "批准" })
                                "未能保存长期授权，本次决定仍然有效" else "未能保存授权记录，本次决定仍然有效"
                            addError(IllegalStateException(text), conversationId,
                                title = context.getString(R.string.error_title_tool_approval))
                        }) {
                            withContext(Dispatchers.IO) {
                                if (stillApproved()) ToolGrants.recordAll(context, grants)
                            }
                        }
                        // Only continue generation when all pending tools are handled
                        if (!updated.isAwaitingToolApproval && stillApproved()) {
                            // Claim an interrupted call in this coroutine. Publishing READY here would
                            // also start a second turn from the runtime observer.
                            approving.runtimeTaskId?.let {
                                runtimeModelExecutor.acceptRecoveredDecision(it, conversationId)
                            }
                            if (stillApproved()) {
                                val result = runTurn(session, approvedMessage = approving.id)
                                if (result is TurnResult.Finished && result.reason !is AgentFinishReason.AwaitingApproval) {
                                    _generationDoneFlow.emit(conversationId)
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    reportFailure(session, e, R.string.error_title_tool_approval)
                }
            }

            session.setJob(job, cancelPrevious = false)
            return true
        }
    }

    // ---- 生成回复 ----

    private suspend fun cleanupEmptyRuntimeReply(
        session: ConversationSession,
        runtimeTaskId: String?,
    ) {
        val taskId = runtimeTaskId ?: return
        var changed = false
        session.update { latest ->
            val next = latest.removeEmptyRuntimeReply(taskId)
            changed = next != latest
            next
        }
        if (changed) {
            session.replyMessageId.value = null
            session.flush()
        }
    }

    /**
     * 生成一轮回复：请求模型、执行工具，直到模型不再调用工具、有工具需要审批或达到步数上限。
     *
     * 默认接着当前分支的末尾回复；[regenerateNodeId] 不为空时只发送这个节点之前的消息，回复作为它的新分支。
     * 发送的最后一条是助手消息时从它继续（比如审批之后），回复写回那条消息。
     * 开了自动压缩时，工具执行完发现上下文占用达到阈值就在这里压缩，之后的步骤写进检查点后面新的一条回复。
     * 失败时报告错误、暂停消息队列并返回 [TurnResult.Failed]；取消时直接抛出。
     */
    private suspend fun runTurn(
        session: ConversationSession,
        regenerateNodeId: Uuid? = null,
        runtimeTaskIdOverride: String? = null,
        approvedMessage: Uuid? = null,
    ): TurnResult = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
        val conversationId = session.id
        // 先清理上一轮状态；确定历史后，仅为真正的续写恢复消息 ID。
        session.replyMessageId.value = null
        // 生成开始前失败时通知只用来取消 Live Update，用不到发送者名称
        var senderName = ""
        var activeRuntimeTaskId: String? = runtimeTaskIdOverride
        var activeWake: me.rerere.rikkahub.data.ai.tools.WakeSession? = null
        try {
            val settings = settingsStore.awaitLoaded()
            // 只修改建议。不能发给模型的工具片段只在请求投影里排除，不能清掉实际回复。
            val conversation = session.update { it.copy(chatSuggestions = emptyList()) }
            val recovery = runtimeTaskIdOverride?.let { taskId ->
                runtimeModelExecutor.state.value.tasks.firstOrNull {
                    it.taskId == taskId && it.conversationId == conversationId && it.operation == ModelOperation.CHAT &&
                        it.status == RuntimeExecutionStatus.RUNNING
                }
            }
            if (runtimeTaskIdOverride != null) {
                if (recovery == null) return TurnResult.Failed
                when (conversation.recoveryFor(recovery.taskId, recovery.checkpointRef)) {
                    ChatRecovery.RESUME -> Unit
                    ChatRecovery.AWAIT_DECISION -> return TurnResult.Waiting(recovery)
                    ChatRecovery.STALE -> {
                        runtimeModelExecutor.endChatTask(recovery.taskId, cancelled = true)
                        return TurnResult.Failed
                    }
                }
            }
            var target = replyTargetOf(conversation, regenerateNodeId, approvedMessage, runtimeTaskIdOverride,
                recovery?.retryableTool)
            val runtimeCheckpointRef = chatCheckpoint(
                conversationId, target.nodeId,
                conversation.messageNodes.lastOrNull()?.currentMessage?.takeIf {
                    regenerateNodeId == null && it.role == MessageRole.USER
                }?.id,
            )
            val resumedTurn = conversation.messageNodes.lastOrNull()?.currentMessage?.takeIf {
                approvedMessage != null && it.id == approvedMessage &&
                    it.id == target.continuedMessageId && it.toolLifecycle?.conversationId == conversationId.toString()
            }?.runtimeTaskId
            val runtimeTaskId = runtimeTaskIdOverride
                ?: resumedTurn?.takeIf { id -> runtimeModelExecutor.state.value.tasks.any { task ->
                    task.taskId == id && task.conversationId == conversationId &&
                        task.operation == ModelOperation.CHAT && task.status == RuntimeExecutionStatus.RUNNING
                } }
                ?: runtimeModelExecutor.activeTask(ModelOperation.CHAT, runtimeCheckpointRef)?.taskId
                ?: java.util.UUID.randomUUID().toString()
            activeRuntimeTaskId = runtimeTaskId
            // 接着上一条助手消息写时就是它，否则等第一次输出。要在 createContext 之前换掉，
            // 它会挂起也可能失败，期间或失败后不能还指着上一轮的回复
            session.replyMessageId.value = target.continuedMessageId
            // 中途压缩把检查点插在回复之后；重新生成较早的消息时后面还有别的节点，不压缩
            val canCompress = regenerateNodeId == null || conversation.messageNodes.lastOrNull()?.id == regenerateNodeId

            val timing = ToolTiming(target.history.lastOrNull()
                ?.takeIf { it.id == target.continuedMessageId && it.runtimeTaskId == runtimeTaskId }
                ?.turnTiming)
            val control = TurnControl(runtimeTaskId) { generation, status ->
                lateToolResponses.update { old -> old.entries.toList().takeLast(63).associate { it.toPair() } + (runtimeTaskId to status) }
                appScope.launch(Dispatchers.IO) {
                    ToolGrants.auditLate(context, conversation.assistantId.toString(), generation, status)
                }
            }
            currentCoroutineContext().ensureActive()
            val retained = session.approvalContext?.takeIf { session.turnControl?.turnId == runtimeTaskId }
            session.turnControl = control
            session.approvalContext = null
            if (approvedMessage != null) session.autoCompressedReplyId = approvedMessage
            val continuing = target.history.lastOrNull()?.let { reply ->
                reply.role == MessageRole.ASSISTANT && reply.getTools().any { !it.isExecuted }
            } == true
            if (continuing) runtimeModelExecutor.ensureChatTask(runtimeTaskId, conversationId, runtimeCheckpointRef, conversation.assistantId)
            val turn = retained?.takeIf {
                approvedMessage != null && approvedMessage == target.continuedMessageId &&
                    it.conversationId == conversationId && it.assistant == settings.getAssistantOf(conversation) &&
                    it.model == settings.getChatModelOf(conversation) && it.projectContext == conversation.config?.projectContext &&
                    it.workspaceCwd == conversation.workspaceCwd && it.conversationSystemPrompt == conversation.customSystemPrompt &&
                    it.contextSegmentId == (conversation.config?.activeSegmentId ?: conversation.id.toString()) &&
                    it.windowTokenBudget == conversation.config?.windowTokenBudget &&
                    it.contextMode == (conversation.config?.contextMode ?: ConversationContextMode.FLOWING) &&
                    it.settings.contextConfiguration.reloadGeneration == settings.contextConfiguration.reloadGeneration &&
                    it.settings == settings.copy(contextConfiguration = it.settings.contextConfiguration)
            } ?: withContext(timing) { requestFactory.createContext(settings, conversation, runtimeTaskId) }
            session.activeRequestModel.value = ActiveChatRequestModel(
                modelId = turn.model.id.toString(),
                modelDisplayName = turn.model.displayName,
                providerId = turn.providerSetting.id.toString(),
                providerName = turn.providerSetting.name,
            )
            senderName = if (turn.assistant.useAssistantAvatar) {
                turn.assistant.name.ifEmpty { context.getString(R.string.assistant_page_default_assistant) }
            } else {
                turn.model.displayName
            }
            activeWake = turn.toolRegistry.wake
            warnIfToolsUnavailable(turn, conversationId)

            var finishReason: AgentFinishReason? = null
            // 上一段是压缩后新开的；摘要加系统提示词本身就超过阈值时再压也没用，这一轮不再压缩
            var afterCompression = false
            fun mayPauseForCompression(): Boolean {
                val inbox = session.inbox.state.value
                val current = session.state.value
                return approvedMessage == null && canCompress && !session.hasBackgroundCompression() &&
                    current.config?.contextMode != ConversationContextMode.UNLIMITED &&
                    canAutoCompress(
                        paused = inbox.paused,
                        hasQueuedMessages = inbox.messages.isNotEmpty(),
                        awaitingApproval = current.isAwaitingToolApproval,
                        continuingTools = continuing,
                        alreadyCompressed = afterCompression,
                    )
            }
            try {
                while (true) {
                    val replyNodeId = target.nodeId
                    val (request, hooks) = requestFactory.createAgent(
                        turn = turn,
                        approvedMessage = approvedMessage,
                        messages = target.history,
                        processingStatus = session.processingStatus,
                        takePendingParts = session.inbox::takeNotices,
                        pauseAfterTools = pause@{ message ->
                            if (!mayPauseForCompression()) return@pause false
                            // 同一条回复只试一次，压缩失败后接着它写时不再重试
                            if (message.id == session.autoCompressedReplyId) return@pause false
                            if (!reachesAutoCompressThreshold(
                                    conversation = session.state.value,
                                    reply = message,
                                    cache = session.historyPressure,
                                    rawMessages = target.history.filterNot { it.id == message.id } + message,
                                )) {
                                return@pause false
                            }
                            true
                        },
                        runtimeTaskId = runtimeTaskId,
                        runtimeCheckpointRef = runtimeCheckpointRef,
                        commitRuntimeState = { session.flush() },
                        onRuntimeModelSelected = { selected ->
                            session.activeRequestModel.value = ActiveChatRequestModel(
                                modelId = selected.model.id.toString(),
                                modelDisplayName = selected.model.displayName,
                                providerId = selected.providerSetting.id.toString(),
                                providerName = selected.providerSetting.name,
                            )
                            senderName = if (turn.assistant.useAssistantAvatar) {
                                turn.assistant.name.ifEmpty {
                                    context.getString(R.string.assistant_page_default_assistant)
                                }
                            } else {
                                selected.model.displayName
                            }
                            if (selected.model.id != turn.model.id ||
                                selected.providerSetting.id != turn.providerSetting.id
                            ) {
                                session.processingStatus.value = context.getString(
                                    R.string.runtime_status_fallback_model,
                                    "${selected.providerSetting.name}：${selected.model.displayName}",
                                )
                            }
                        },
                    )
                    finishReason = null
                    val checkpoints = ReplyCheckpoints()
                    // 与 Agent 的提交钩子串行。flowOn 的缓冲通道会让 Runtime 先提交、正文还没进入会话。
                    withContext(Dispatchers.IO + timing) {
                        runAgent(request.copy(control = control), hooks).collect { event ->
                            currentCoroutineContext().ensureActive()
                            if (session.turnControl !== control || control.phase == TurnPhase.INTERRUPTED)
                                throw UserStoppedGeneration()
                            when (event) {
                                is AgentEvent.MessageUpdated -> {
                                    // 生成过程中只有网络重试的提示会留着，收到新内容说明重试已经成功
                                    session.processingStatus.value = null
                                    session.tryUpdate {
                                        if (session.turnControl !== control || control.phase == TurnPhase.INTERRUPTED) null
                                        else it.upsertMessage(
                                            replyNodeId,
                                            event.message.copy(turnTiming = timing.snapshot())
                                                .withToolLifecycle(conversationId, control.phase)
                                        )
                                    } ?: throw UserStoppedGeneration()
                                    session.replyMessageId.value = event.message.id
                                    val transition = event.message.getTools().any {
                                        !it.isExecuted && (it.isPending || it.startedAt != null)
                                    }
                                    if (checkpoints.shouldSave(event.message.parts.size, transition)) {
                                        try {
                                            val saved = session.checkpointReply(
                                                replyNodeId, event.message.id, conversationRepo::checkpointReply,
                                            )
                                            if (transition && !saved) session.flush()
                                        } catch (e: Exception) {
                                            if (e is CancellationException || transition) throw e
                                            // 普通预览写入失败交给下一帧重试，不能触发 Provider 重放。
                                            Log.w(TAG, "Reply checkpoint deferred (${e.javaClass.simpleName})")
                                        }
                                    }
                                    // 通知等边缘副作用由 ChatNotificationManager 消费；
                                    // tryEmit 不挂起，事件丢失只影响单次通知更新，不能反压生成链
                                    appEventBus.tryEmit(
                                        AppEvent.ChatGenerationUpdate(conversationId, event.message, senderName)
                                    )
                                }

                                is AgentEvent.Retrying -> {
                                    logRetry(event.attempt)
                                    session.processingStatus.value = retryStatus(event.attempt)
                                }

                                is AgentEvent.Finished -> {
                                    Log.i(TAG, "runTurn: finished (${event.reason})")
                                    session.tryUpdate { chat ->
                                        val node = chat.messageNodes.lastOrNull { it.id == replyNodeId }
                                            ?: return@tryUpdate null
                                        val reply = node.currentMessage
                                        if (reply.id != session.replyMessageId.value || session.turnControl !== control ||
                                            control.phase == TurnPhase.INTERRUPTED) return@tryUpdate null
                                        val awaiting = event.reason is AgentFinishReason.AwaitingApproval
                                        chat.upsertMessage(
                                            node.id,
                                            reply.copy(turnTiming = timing.snapshot(awaiting))
                                                .withToolLifecycle(conversationId, control.phase)
                                        )
                                    }
                                    finishReason = event.reason
                                }
                            }
                        }
                    }
                    if (finishReason != AgentFinishReason.Paused) break

                    // 工具结束到收到暂停事件之间，队列里可能又来了新消息。
                    afterCompression = mayPauseForCompression() && compressMidTurn(session)
                    // 压缩成功：检查点在末尾，新开一条回复；失败：接着刚才那条回复写
                    target = replyTargetOf(session.state.value, regenerateNodeId = null)
                    session.replyMessageId.value = target.continuedMessageId
                }
            } finally {
                withContext(NonCancellable) {
                    session.processingStatus.value = null
                    // 可能被取消了，或者意外结束，兜底保存
                    val finished = session.finishGeneration()
                    // 生成结束：取消 Live Update 通知，后台时发送完成通知
                    appEventBus.emit(
                        chatNotificationEvent(finished, senderName, finishReason, control,
                            sessionManager.observeExisting(conversationId))
                    )
                }
            }

            val reason = checkNotNull(finishReason)
            turn.toolRegistry.wake?.finish(
                stepLimit = reason == AgentFinishReason.StepLimitReached,
                waiting = reason is AgentFinishReason.AwaitingApproval,
                spoke = session.state.value.currentMessages.lastOrNull()?.let { reply ->
                    reply.role == MessageRole.ASSISTANT && reply.parts.any { it is UIMessagePart.Text && it.text.isNotBlank() }
                } == true,
            )
            activeWake = null
            if (reason is AgentFinishReason.AwaitingApproval && control.phase == TurnPhase.AWAITING_APPROVAL)
                session.approvalContext = turn
            if (reason !is AgentFinishReason.AwaitingApproval) {
                runtimeModelExecutor.completeTask(runtimeTaskId)
            }
            // 等待审批时这一轮还没结束，标题、建议和记忆整理等审批之后再做
            if (reason !is AgentFinishReason.AwaitingApproval && turn.toolRegistry.wake == null) {
                sessionManager.launchWithSession(conversationId) { generateTitle(conversationId) }
                sessionManager.launchWithSession(conversationId) { generateSuggestion(conversationId) }
                if (!turn.assistant.atomizationEnabled && turn.assistant.enableMemory) {
                    memoryConsolidationScheduler.onTurnFinished(session.state.value)
                } else if (turn.assistant.enableMemory && turn.assistant.autoConsolidateMemory &&
                    turn.assistant.atomizationModelEnabled && turn.assistant.atomizationTrigger == "idle_main" &&
                    turn.assistant.atomizationWindow == conversationId.toString()) {
                    AtomQueue.enqueue(context, conversationId, force = true, trigger = "idle_main")
                }
            }
            return TurnResult.Finished(reason)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                if (e is UserStoppedGeneration) {
                    activeWake?.interrupted(cancelled = true)
                    session.turnControl?.takeIf { it.turnId == activeRuntimeTaskId }?.let { active ->
                        val status = active.interrupt()
                        session.replyMessageId.value?.let { replyId ->
                            session.tryUpdate { it.cancelInterruptedTools(status, replyId) }
                        }
                        session.flush()
                    }
                    activeRuntimeTaskId?.let { runtimeModelExecutor.endChatTask(it, cancelled = true) }
                }
                cleanupEmptyRuntimeReply(session, activeRuntimeTaskId)
            }
            appEventBus.tryEmit(AppEvent.ChatGenerationEnded(conversationId, senderName, null))
            throw e
        } catch (e: ToolUnavailableException) {
            appEventBus.tryEmit(AppEvent.ChatGenerationEnded(conversationId, senderName, null))
            cleanupEmptyRuntimeReply(session, activeRuntimeTaskId)
            val taskId = activeRuntimeTaskId ?: throw e
            val waiting = runtimeModelExecutor.waitForTool(
                taskId = taskId,
                toolKey = e.toolKey,
                reason = e.safeReason,
                autoRetryAllowed = e.autoRetryAllowed,
                // The runtime's active tool is the outer directory call, even if the
                // availability key belongs to a nested MCP target.
                toolName = null,
            )
            session.processingStatus.value = context.getString(
                if (e.autoRetryAllowed) R.string.runtime_status_waiting_tool
                else R.string.error_title_tool_unavailable
            )
            return TurnResult.Waiting(waiting)
        } catch (e: RuntimeExecutionWaitingException) {
            appEventBus.tryEmit(AppEvent.ChatGenerationEnded(conversationId, senderName, null))
            cleanupEmptyRuntimeReply(session, activeRuntimeTaskId)
            session.inbox.pause()
            val waiting = if (e.execution.operation != ModelOperation.CHAT && activeRuntimeTaskId != null) {
                runtimeModelExecutor.waitForModelDependency(activeRuntimeTaskId, e.execution.taskId)
            } else {
                e.execution
            }
            session.processingStatus.value = when (e.execution.status) {
                RuntimeExecutionStatus.WAITING_PERMISSION ->
                    context.getString(R.string.runtime_status_waiting_permission)
                else -> context.getString(R.string.runtime_status_waiting_model)
            }
            if (waiting.status == RuntimeExecutionStatus.WAITING_MODEL &&
                waiting.waitingReason in setOf("all_candidates_exhausted", "no_available_candidate")
            ) {
                val message = e.guidance ?: when (waiting.waitingReason) {
                    "all_candidates_exhausted" ->
                        "Chat 候选模型都请求失败了。点复制可带出每次 Provider / 模型尝试及失败原因。"
                    else ->
                        "Chat 候选池里当前没有可用模型。点复制可查看候选、Provider 状态和能力筛选结果。"
                }
                addError(
                    error = IllegalStateException(message, e),
                    conversationId = conversationId,
                    title = context.getString(R.string.error_title_generation),
                    runtimeTaskId = waiting.taskId,
                    activeModel = session.activeRequestModel.value,
                )
            }
            return TurnResult.Waiting(waiting)
        } catch (e: InvalidMcpServerNamesException) {
            activeRuntimeTaskId?.let { runtimeModelExecutor.endChatTask(it) }
            cleanupEmptyRuntimeReply(session, activeRuntimeTaskId)
            session.inbox.pause()
            addError(
                error = IllegalStateException(
                    context.getString(R.string.error_mcp_invalid_server_name, e.names.joinToString(", "))
                ),
                conversationId = conversationId,
            )
            return TurnResult.Failed
        } catch (e: Exception) {
            activeWake?.interrupted(cancelled = false)
            activeRuntimeTaskId?.let { runtimeModelExecutor.endChatTask(it) }
            cleanupEmptyRuntimeReply(session, activeRuntimeTaskId)
            // 兜底取消 Live Update 通知（生成开始前失败时上面的 finally 不会执行）
            appEventBus.tryEmit(AppEvent.ChatGenerationEnded(conversationId, senderName, null))
            session.inbox.pause()
            Log.w(TAG, "Chat operation failed (${e.javaClass.simpleName})")
            addError(
                error = e,
                conversationId = conversationId,
                title = context.getString(R.string.error_title_generation),
                runtimeTaskId = activeRuntimeTaskId,
                activeModel = session.activeRequestModel.value,
            )
            Logging.log(TAG, "runTurn: $e")
            Logging.log(TAG, e.stackTraceToString())
            return TurnResult.Failed
        } catch (e: OutOfMemoryError) {
            activeRuntimeTaskId?.let { runtimeModelExecutor.endChatTask(it) }
            cleanupEmptyRuntimeReply(session, activeRuntimeTaskId)
            // 组装请求体时一次性分配上百 MB（多张大图的 base64）会 OOM。它不是 Exception，
            // 不接住就只会落到 AppScope 打日志，界面看不到任何错误 (#2365)。
            // 抛出后那块大分配已随栈展开释放，可以继续运行
            appEventBus.tryEmit(AppEvent.ChatGenerationEnded(conversationId, senderName, null))
            session.inbox.pause()
            Log.e(TAG, "runTurn: out of memory", e)
            Logging.log(TAG, "runTurn: $e")
            addError(
                IllegalStateException(
                    "Out of memory while building the request. The conversation likely contains too many " +
                        "or too large images; remove some of them or start a new conversation.",
                    e
                ),
                conversationId,
                title = context.getString(R.string.error_title_generation),
                runtimeTaskId = activeRuntimeTaskId,
                activeModel = session.activeRequestModel.value,
            )
            return TurnResult.Failed
        }
    }

    // 模型不支持工具调用时，搜索和 MCP 工具都不会生效，提醒一下
    private fun warnIfToolsUnavailable(turn: ChatTurnContext, conversationId: Uuid) {
        if (ModelAbility.TOOL in turn.model.abilities) return
        if (shouldUseExternalWebSearch(turn.assistant, turn.model) ||
            mcpManager.getAllAvailableTools(turn.assistant).isNotEmpty()
        ) {
            addError(
                IllegalStateException(context.getString(R.string.tools_warning)),
                conversationId,
                title = context.getString(R.string.error_title_tool_unavailable)
            )
        }
    }

    private fun logRetry(attempt: RetryAttempt) {
        Log.w(
            TAG,
            "Provider connection failed, retrying in ${attempt.delay} (${attempt.retry}/${attempt.maxRetries}, ${attempt.cause.javaClass.simpleName})",
        )
    }

    private fun retryStatus(attempt: RetryAttempt): String {
        val reason = when (attempt.cause) {
            is UnknownHostException -> R.string.chat_generation_network_unknown_host
            is SocketTimeoutException -> R.string.chat_generation_network_timeout
            is ConnectException, is NoRouteToHostException -> R.string.chat_generation_network_unreachable
            else -> R.string.chat_generation_network_disconnected
        }
        return context.getString(
            R.string.chat_generation_network_retrying,
            context.getString(reason),
            attempt.retry,
            attempt.maxRetries,
        )
    }

    private suspend fun finishInterruptedPendingTools(session: ConversationSession) {
        session.tryUpdate { it.cancelInterruptedTools() }
        session.flush()
    }

    // ---- 生成标题 ----

    suspend fun generateTitle(
        conversationId: Uuid,
        force: Boolean = false
    ): Unit = withContext(Dispatchers.IO) {
        withLoadedSession<Unit>(conversationId) { session ->
            val incarnation = session.incarnation
            val conversation = session.state.value
            if (!force && conversation.title.isNotBlank()) return@withLoadedSession

            val settings = settingsStore.awaitLoaded()
            // 关掉自动生成后只跳过对话结束时的自动调用，手动重新生成照常执行
            if (!force && !settings.enableAutoTitle) return@withLoadedSession

            runCatching {
                metaGenerator.generateTitle(settings, conversation) { title ->
                    session.updateMetadata(
                        transform = { it.copy(title = title) },
                        persist = { conversationRepo.updateTitle(conversationId, title) },
                        expectedIncarnation = incarnation,
                    )
                }
            }.onFailure {
                Log.w(TAG, "Chat operation failed (${it.javaClass.simpleName})")
                addError(
                    error = it,
                    conversationId = conversationId,
                    title = context.getString(R.string.error_title_generate_title),
                    solution = ChatErrorSolution.CheckFastModelSettings,
                )
            }
        }
    }

    // ---- 生成建议 ----

    private suspend fun generateSuggestion(conversationId: Uuid): Unit = withContext(Dispatchers.IO) {
        sessionManager.withSession<Unit>(conversationId) { session ->
            runCatching {
                val settings = settingsStore.awaitLoaded()
                if (!settings.enableSuggestion) return@runCatching

                // 上一轮的建议在这一轮开始时已经清掉了
                ensureInitialized(session)
                val incarnation = session.incarnation
                metaGenerator.generateSuggestions(settings, session.state.value) { suggestions ->
                    session.updateMetadata(
                        transform = { it.copy(chatSuggestions = suggestions) },
                        persist = { conversationRepo.updateChatSuggestions(conversationId, suggestions) },
                        expectedIncarnation = incarnation,
                    )
                }
            }.onFailure {
                Log.w(TAG, "Chat operation failed (${it.javaClass.simpleName})")
            }
        }
    }

    // ---- 压缩对话历史 ----

    /**
     * 开始把上一个检查点之后的消息压缩成摘要检查点，不等它完成。
     *
     * 压缩和生成一样在会话的任务槽里跑：聊天页显示压缩中，切换对话、离开页面都不影响，停止生成可以取消；
     * 失败报告到这个对话的错误里。返回失败只表示没能开始，比如正在生成。
     *
     * [keepRecentMessages] 为 0 时压缩全部消息，请求和上一轮对话前缀一致，缓存命中最好；
     * 大于 0 时最近的这些消息不参与压缩、留在检查点之后，对话已经超出模型上下文、整段发不出去时用来缩小压缩请求。
     */
    suspend fun compressConversation(
        conversationId: Uuid,
        additionalPrompt: String,
        keepRecentMessages: Int = settingsStore.settingsFlow.value.compressKeepRecentMessages,
    ): Result<Unit> = runCatching {
        withLoadedSession(conversationId) { session ->
            synchronized(session) {
                // 生成中的回复还没写完，压缩不到它，检查点也不能插到它前面。
                // 等审批时允许压缩：保留区可以把待审批的工具留在检查点之后
                check(session.getJob() == null) { context.getString(R.string.chat_page_compress_blocked_generating) }
                session.cancelBackgroundCompression()
                launchCompressionJob(
                    session = session,
                    additionalPrompt = additionalPrompt,
                    keepRecentMessages = keepRecentMessages,
                    automatic = false,
                ) { result ->
                    // 停止生成取消的不算失败，addError 会忽略
                    result.onFailure { e ->
                        addError(e, session.id, title = context.getString(R.string.error_title_compress_conversation),
                            runtimeTaskId = (e as? RuntimeExecutionWaitingException)?.execution?.taskId)
                    }
                }
            }
        }
    }

    /**
     * 工具间隙和回复结束时共用当前窗口的压缩条件。需要压缩时返回任务，否则返回 null。
     * 上一轮失败或被停止时队列是暂停的，这时不压缩，等用户恢复队列、下一轮结束后再看。
     */
    private fun launchAutoCompressIfNeeded(session: ConversationSession): Job? {
        synchronized(session) {
            val settings = settingsStore.settingsFlow.value
            if (!settings.enableAutoCompress || !session.isInitialized ||
                session.state.value.config?.contextMode == ConversationContextMode.UNLIMITED) {
                return null
            }
            val inbox = session.inbox.state.value
            val conversation = session.state.value
            if (session.getJob() != null || session.hasBackgroundCompression() || !canAutoCompress(
                    paused = inbox.paused,
                    hasQueuedMessages = !settings.enableProactiveCompress && inbox.messages.isNotEmpty(),
                    awaitingApproval = conversation.isAwaitingToolApproval,
                )) return null
            val reply = conversation.currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT } ?: return null
            if (reply.id == session.autoCompressedReplyId) return null
            if (!reachesAutoCompressThreshold(
                    conversation = conversation,
                    reply = reply,
                    cache = session.historyPressure,
                    rawMessages = conversation.currentMessages,
                    proactive = settings.enableProactiveCompress,
                )) {
                return null
            }

            val keepRecent = proactiveCompressionKeepRecent(
                conversation.currentMessages, settings.compressKeepRecentMessages,
            ) ?: return null
            session.autoCompressedReplyId = reply.id
            return launchCompressionJob(
                session = session,
                additionalPrompt = "",
                keepRecentMessages = keepRecent,
                automatic = true,
                background = settings.enableProactiveCompress,
            ) { result ->
                result.onFailure { e ->
                    if (e is RuntimeExecutionWaitingException &&
                        e.execution.operation == ModelOperation.COMPRESSION
                    ) {
                        Log.w(
                            TAG,
                            "Auto compression skipped (${e.execution.status}/${e.execution.waitingReason})",
                        )
                        addError(e, session.id, title = context.getString(R.string.error_title_auto_compress),
                            runtimeTaskId = e.execution.taskId)
                        appScope.launch {
                            runtimeModelExecutor.abandonTask(
                                e.execution.taskId,
                                "auto_compression_skipped:${e.execution.waitingReason}",
                            )
                        }
                    } else {
                        Log.w(TAG, "Auto compression failed (${e.javaClass.simpleName})")
                        // 这一轮的回复已经完成，压缩失败不暂停队列；取消时 addError 会忽略
                        // Leave the original history untouched; only foreground/urgent failures interrupt chat.
                        // A later explicit compression can surface the full diagnostic.
                        if (e !is CancellationException) {
                            addError(e, session.id, title = context.getString(R.string.error_title_auto_compress))
                        }
                    }
                }
            }
        }
    }

    /**
     * 手动压缩占生成槽；提前压缩在独立后台槽，不阻塞聊天或审批。
     *
     * 调用方持有会话锁；启动时固定原始消息前缀。停止生成能取消两类任务。
     * [onResult] 恰好调用一次，取消时收到 CancellationException。
     * 失败只交给 [onResult]，任务本身正常结束，免得被当成生成失败暂停收件箱。
     */
    private fun launchCompressionJob(
        session: ConversationSession,
        additionalPrompt: String,
        keepRecentMessages: Int,
        automatic: Boolean,
        background: Boolean = false,
        recoverOnly: Boolean = false,
        onResult: (Result<Unit>) -> Unit,
    ): Job {
        // 成功回调之后、任务结束之前被取消的话完成回调还会再报一次取消，只认第一次
        val delivered = AtomicBoolean(false)
        val deliver = { result: Result<Unit> -> if (delivered.compareAndSet(false, true)) onResult(result) }
        val source = session.state.value
        val sourceIncarnation = session.incarnation
        val job = launchGenerationJob(conversationId = session.id, keepAliveInBackground = !background,
            activity = SessionActivity.Compressing) {
            if (!background) session.processingStatus.value = context.getString(R.string.chat_page_compressing)
            try {
                insertCompressionCheckpoint(session, additionalPrompt, keepRecentMessages, automatic, background = background,
                    source = source, incarnation = sourceIncarnation, recoverOnly = recoverOnly)
                deliver(Result.success(Unit))
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                deliver(Result.failure(e))
            } finally {
                if (!background) session.processingStatus.value = null
            }
        }
        // 包括任务还没进入函数体就被取消的情况
        job.invokeOnCompletion { cause -> if (cause != null) deliver(Result.failure(cause)) }
        if (background) session.setBackgroundCompression(job)
        else session.setJob(job, activity = SessionActivity.Compressing)
        return job
    }

    private fun reachesAutoCompressThreshold(
        conversation: Conversation,
        reply: UIMessage,
        rawMessages: List<UIMessage>,
        cache: HistoryPressureCache,
        proactive: Boolean = false,
    ): Boolean {
        val settings = settingsStore.settingsFlow.value
        if (!settings.enableAutoCompress || conversation.config?.contextMode == ConversationContextMode.UNLIMITED) {
            return false
        }
        val cursor = rawMessages.indexOfLast { it.isContextCheckpoint && !it.isPermanentlyDeleted } + 1
        val fresh = rawMessages.subList(cursor, rawMessages.size).withoutPermanentlyDeleted()
        // A receipt from before the latest checkpoint no longer describes this window.
        if (fresh.none { it.id == reply.id }) return false
        val model = settings.findModelById(reply.modelId) ?: settings.getChatModelOf(conversation) ?: return false
        val assistant = settings.getAssistantOf(conversation)
        val profile = settings.taskModelProfile(assistant.id, TaskModelKey.CHAT)
        val manualBudget = manualContextBudget(
            conversation.config?.windowTokenBudget, assistant.contextTokenBudgetOverride,
        )
        // Align with the actual ChatRequestFactory compiler. A task-specific
        // input cap can be lower than the conversation or assistant window.
        // Otherwise proactive compression begins after the composer already drops raw turns.
        val liveBudget = compressionContextLimit(
            requestedBudget = manualBudget ?: assistant.effectiveContextTokenBudget(),
            modelContext = model.contextLength,
            outputLimit = listOfNotNull(assistant.maxTokens ?: model.maxOutputTokens, profile?.maxOutputTokens).minOrNull(),
            taskInputLimit = profile?.contextTokens,
        )
        val manualLimit = liveBudget.takeIf { manualBudget != null || profile?.contextTokens != null }
        val proactiveLimit = if (proactive)
            proactiveCompressionThreshold(liveBudget, settings.autoCompressHeadroomTokens)
        else null
        return shouldCompressHistory(
            hot = cache.estimate(fresh),
            actual = reply.contextTokens(),
            window = model.contextLength.takeIf { it > 0 }?.let { (it * settings.autoCompressThreshold).toInt() },
            budget = settings.autoCompressTokenThreshold.takeIf { it > 0 },
            manualLimit = proactiveLimit ?: manualLimit,
        )
    }

    /**
     * 一轮回复的中途压缩上下文：这时回复里的工具都已经执行完，把到它为止的全部消息压成检查点。
     * 在生成任务里直接做，任务槽和前台服务一直占着，停止生成同样能取消。
     *
     * @return 是否压缩成功；失败时报告错误，这一轮照常继续
     */
    private suspend fun compressMidTurn(session: ConversationSession): Boolean {
        val reply = session.state.value.currentMessages.lastOrNull { it.role == MessageRole.ASSISTANT }
        session.autoCompressedReplyId = reply?.id
        // 压缩前把已经生成的内容存下来
        session.finishGeneration()
        session.setActivity(SessionActivity.Compressing)
        session.processingStatus.value = context.getString(R.string.chat_page_compressing)
        return try {
            insertCompressionCheckpoint(
                session = session,
                additionalPrompt = "",
                keepRecentMessages = 0,
                automatic = true,
                midTurn = true,
            )
            true
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is RuntimeExecutionWaitingException &&
                e.execution.operation == ModelOperation.COMPRESSION
            ) {
                Log.w(
                    TAG,
                    "Mid-turn compression skipped (${e.execution.status}/${e.execution.waitingReason})",
                )
                addError(e, session.id, title = context.getString(R.string.error_title_auto_compress),
                    runtimeTaskId = e.execution.taskId)
                runtimeModelExecutor.abandonTask(
                    e.execution.taskId,
                    "mid_turn_compression_skipped:${e.execution.waitingReason}",
                )
            } else {
                Log.w(TAG, "Mid-turn compression failed (${e.javaClass.simpleName})")
                addError(e, session.id, title = context.getString(R.string.error_title_auto_compress))
            }
            false
        } finally {
            session.processingStatus.value = null
            // 被取消时任务槽可能已经换成别的任务，不能改它的状态
            if (currentCoroutineContext().isActive) session.setActivity(SessionActivity.Generating)
        }
    }

    /**
     * 把上一个检查点之后、最近 [keepRecentMessages] 条之前的消息压缩成摘要检查点。
     * 只压已经提交的稳定前缀；后台提交等待当前生成结束并核对前缀版本。
     */
    private suspend fun insertCompressionCheckpoint(
        session: ConversationSession,
        additionalPrompt: String,
        keepRecentMessages: Int,
        automatic: Boolean,
        midTurn: Boolean = false,
        background: Boolean = false,
        source: Conversation = session.state.value,
        incarnation: Int = session.incarnation,
        recoverOnly: Boolean = false,
    ) {
        val conversation = source
        val sourceSettings = settingsStore.awaitLoaded()
        val promptOwner = sourceSettings.assistants.singleOrNull { it.id == conversation.assistantId }
            ?: error(context.getString(R.string.chat_page_compress_conversation_changed))
        val sourcePermission = sourceSettings.contextConfiguration.adultPermissionEnabled()
        val sourceTaskProfile = sourceSettings.taskModelProfile(conversation.assistantId, TaskModelKey.COMPRESSION)
        val nodes = conversation.messageNodes
        val checkpointIndex = nodes.indexOfLast { it.currentMessage.isContextCheckpoint && !it.currentMessage.isPermanentlyDeleted }
        // 压缩范围是 (checkpointIndex, endIndex)，之后的节点原样保留
        val requestedEnd = nodes.size - keepRecentMessages.coerceAtLeast(0)
        var previousLease = compressionLeases.read(conversation.id)
        // A process can die after the DB checkpoint commit and before deleting the encrypted lease.
        // Verify the checkpoint is durable before releasing its record, not just visible in memory.
        previousLease?.takeIf { it.summary != null }?.let { prior ->
            val index = nodes.indexOfFirst { it.id.toString() == prior.boundaryId }
            val saved = nodes.getOrNull(index + 1)?.currentMessage
            if (index >= 0 && saved?.isContextCheckpoint == true && !saved.isPermanentlyDeleted && saved.toText() == prior.summary) {
                val persisted = session.flush()
                check(persisted.messageNodes.any { it.currentMessage.id == saved.id && it.currentMessage.isContextCheckpoint })
                compressionLeases.clear(conversation.id, prior.id)
                previousLease = null
                if (automatic) return
            }
        }
        val compressPrompt = buildCompressPrompt(
            template = promptOwner.promptBook.values[TaskPrompt.COMPRESSION.name],
            additionalPrompt = additionalPrompt,
            locale = Locale.getDefault().displayName,
            midTurn = midTurn,
        )
        fun inputs(end: Int) = conversation.currentMessages.subList(checkpointIndex.coerceAtLeast(0), end)
            .withoutPermanentlyDeleted()
            .mapNotNull { it.forGeneration(false, null, null, conversation.id) }
        fun digest(end: Int, messages: List<UIMessage>): String = CompressionSourceDigest().apply {
            add(conversation.id.toString())
            add(conversation.assistantId.toString())
            add(nodes[end - 1].id.toString())
            val config = conversation.config
            add(config?.activeSegmentId)
            add(config?.timelineId)
            add(config?.chatModelId?.toString())
            add(config?.windowTokenBudget?.toString())
            add(config?.contextMode?.name)
            add(config?.forkOrigin?.toString())
            add(config?.branchJoin?.toString())
            add(config?.projectContext?.toString())
            add(config?.workspaceId?.toString())
            add(config?.mcpServers?.map { it.toString() }?.sorted()?.joinToString("|"))
            add(conversation.modeInjectionIds.map { it.toString() }.sorted().joinToString("|"))
            add(conversation.lorebookIds.map { it.toString() }.sorted().joinToString("|"))
            add(sourcePermission.toString())
            add(sourceSettings.fastModelId.toString())
            add(sourceSettings.fastModelReasoningLevel.name)
            add(sourceSettings.getChatModelOf(conversation)?.id?.toString())
            add(JsonInstant.encodeToString(me.rerere.rikkahub.data.datastore.ModelRoutingPolicy.serializer(), sourceSettings.modelRoutingPolicy))
            add(JsonInstant.encodeToString(me.rerere.rikkahub.data.datastore.ModelRoutingPolicy.serializer(), promptOwner.taskRouting))
            add(sourceTaskProfile?.let { JsonInstant.encodeToString(TaskModelProfile.serializer(), it) })
            add(sourceSettings.compressionOutputTokens.toString())
            add(sourceSettings.compressionSummaryTargetTokens.toString())
            // A checkpoint's true provenance includes earlier selected raw messages. Hash local
            // already-loaded rows incrementally; no extra provider requests or raw disk staging.
            for (node in nodes.take(checkpointIndex.coerceAtLeast(0))) {
                add(node.id.toString())
                add(node.selectIndex.toString())
                add(JsonInstant.encodeToString(UIMessage.serializer(), node.currentMessage))
            }
            // Hash the real transport configuration, including route and model override fields,
            // without persisting or logging any raw credential, header, or source content.
            for (provider in sourceSettings.providers.sortedBy { it.id.toString() }) {
                add(JsonInstant.encodeToString(ProviderSetting.serializer(), provider))
            }
            add(compressPrompt)
            for (message in messages) add(JsonInstant.encodeToString(UIMessage.serializer(), message))
        }.finish()
        // Restore an older validated prefix even if new raw messages arrived while the app was gone.
        // No old body is replayed. An altered source/configuration invalidates the staged summary.
        val stagedEnd = previousLease?.takeIf { automatic && !midTurn && it.summary != null && it.fromBackground }?.let { prior ->
            val end = nodes.indexOfFirst { it.id.toString() == prior.boundaryId } + 1
            if (end > checkpointIndex + 1 && end <= nodes.size && digest(end, inputs(end)) == prior.sourceDigest) end else null
        }
        if (recoverOnly && stagedEnd == null) {
            // Scope/content/model changed since the staged result; do not apply or resend.
            previousLease?.takeIf { it.summary != null && it.fromBackground }?.let { compressionLeases.clear(conversation.id, it.id) }
            return
        }
        val endIndex = stagedEnd ?: requestedEnd
        // 上一个检查点之后没有可压缩的消息
        if (endIndex <= checkpointIndex + 1) {
            throw IllegalStateException(
                context.getString(
                    if (keepRecentMessages > 0) {
                        R.string.chat_page_compress_not_enough_messages
                    } else {
                        R.string.chat_page_compress_nothing_to_compress
                    }
                )
            )
        }
        // 未完成的工具调用没有结果，请求会被服务端拒绝；压到检查点之前也再不会执行。
        // 保留区里的不发给压缩请求，压缩后照常留在检查点之后，不用检查
        check(nodes.subList(checkpointIndex + 1, endIndex).none { node ->
            conversation.blocksCompression(node)
        }) { context.getString(R.string.chat_page_compress_handle_pending_tools) }

        // 上次摘要参与模型请求，取样仅覆盖本次新增、未被永久删除的气泡。
        val messages = inputs(endIndex)
        val sourceDigest = digest(endIndex, messages)
        val sources = messages.mapNotNullTo(hashSetOf()) { if (it.isContextCheckpoint) null else it.id.toString() }
        val summarize: suspend () -> String? = summarize@{
            val foregroundToken = if (background) null else session.compressionSignal.state.value?.token
            val boundaryNodeId = nodes[endIndex - 1].id
            val prior = previousLease
            val action = compressionLeaseAction(prior, sourceDigest, automatic)
            if (recoverOnly && action != CompressionLeaseAction.REUSE) return@summarize null
            if (action == CompressionLeaseAction.WAIT_STAGED_MANUAL) {
                error("上次手动压缩的摘要已安全暂存；请从手动压缩继续，未自动重复发送。")
            }
            if (action == CompressionLeaseAction.WAIT_UNKNOWN) {
                error("上次压缩的费用或结果尚未确认，已停止自动重复请求；原消息保留。可从手动压缩检查并确认重试。")
            }
            if (action == CompressionLeaseAction.ACKNOWLEDGE_RETRY) {
                checkNotNull(prior)
                compressionLeases.replace(conversation.id, prior, prior.copy(manualRetryAcknowledged = true))
                error("上次压缩可能已产生费用但未确认结果。原消息保留；若仍需发新请求，请再次手动压缩确认重试。")
            }
            val lease = if (action == CompressionLeaseAction.REUSE) checkNotNull(prior) else {
                val id = Uuid.random().toString()
                val pending = CompressionLease(id, sourceDigest, boundaryNodeId.toString(),
                    "compression:${conversation.id}:$boundaryNodeId:${sourceDigest.take(24)}:$id", fromBackground = background)
                compressionLeases.replace(conversation.id, prior, pending)
                pending
            }
            val runtimeCheckpointRef = lease.runtimeTaskId
            var checkpointId: String? = null
            val commitCheckpoint: suspend (String) -> Unit = { summary ->
                        // 原消息原样保留，摘要插在压缩范围的最后一条消息之后。只有写回并 flush 成功，
                        // Runtime 才会提交这一步。
                        // Do not change the active turn's history while it is saving a reply.
                        // The summarizer never occupies that turn's slot. New tail nodes are retained.
                        var committed: Conversation?
                        do {
                            if (background) session.generationJob.first { it == null }
                            currentCoroutineContext().ensureActive()
                            val live = settingsStore.settingsFlow.value
                            val liveOwner = live.assistants.singleOrNull { it.id == conversation.assistantId }
                            val sourceStillAllowed = liveOwner != null &&
                                liveOwner.promptBook == promptOwner.promptBook &&
                                liveOwner.taskRouting == promptOwner.taskRouting &&
                                live.taskModelProfile(conversation.assistantId, TaskModelKey.COMPRESSION) == sourceTaskProfile &&
                                live.modelRoutingPolicy == sourceSettings.modelRoutingPolicy &&
                                live.providers == sourceSettings.providers &&
                                live.fastModelId == sourceSettings.fastModelId &&
                                live.fastModelReasoningLevel == sourceSettings.fastModelReasoningLevel &&
                                live.getChatModelOf(conversation)?.id == sourceSettings.getChatModelOf(conversation)?.id &&
                                live.contextConfiguration.adultPermissionEnabled() == sourcePermission &&
                                live.compressionOutputTokens == sourceSettings.compressionOutputTokens &&
                                live.compressionSummaryTargetTokens == sourceSettings.compressionSummaryTargetTokens &&
                                (!automatic || live.enableAutoCompress) &&
                                (!background || live.enableProactiveCompress)
                            // tryUpdate and setJob share the session monitor. If another send wins the
                            // race to the interactive slot, retain the valid summary and try at the next
                            // idle boundary instead of losing a completed expensive background pass.
                            committed = session.tryUpdate { latest ->
                                if (!sourceStillAllowed || session.incarnation != incarnation ||
                                    (automatic && latest.config?.contextMode == ConversationContextMode.UNLIMITED) ||
                                    !compressionPrefixMatches(conversation, latest, endIndex)) {
                                    throw StaleCompressionSource()
                                }
                                if (background && latest.isAwaitingToolApproval)
                                    throw CancellationException("Compression deferred for tool approval")
                                if (background && session.getJob() != null) return@tryUpdate null
                                val updated = latest.insertContextCheckpoint(
                                    afterNodeId = boundaryNodeId,
                                    summary = summary,
                                ) ?: throw IllegalStateException(
                                    context.getString(R.string.chat_page_compress_conversation_changed)
                                )
                                // Announce only the actual inserted ID before publishing the
                                // session state; the UI can reserve its exact row while saving.
                                updated.messageNodes.getOrNull(endIndex)?.currentMessage
                                    ?.takeIf { it.isContextCheckpoint }?.let {
                                        session.compressionSignal.checkpointStaged(it.id.toString())
                                    }
                                if (!automatic) updated.copy(chatSuggestions = emptyList()) else updated
                            }
                        } while (background && committed == null)
                        val checkpoint = committed?.messageNodes?.getOrNull(endIndex)
                        val persisted = try {
                            session.flush()
                        } catch (failure: Throwable) {
                            // The new summary has not been durably acknowledged. Remove only its own
                            // node, not any fresh tail or original archive.
                            if (checkpoint != null) {
                                session.compressionSignal.checkpointAborted(checkpoint.currentMessage.id.toString())
                                session.tryUpdate { latest ->
                                    latest.copy(messageNodes = latest.messageNodes.filterNot { it.id == checkpoint.id })
                                }
                            }
                            throw failure
                        }
                        val saved = persisted.messageNodes.getOrNull(endIndex)
                        if (checkpoint != null && saved != null && saved.id == checkpoint.id &&
                            saved.currentMessage.id == checkpoint.currentMessage.id && saved.currentMessage.isContextCheckpoint
                        ) {
                            val stableId = saved.currentMessage.id.toString()
                            checkpointId = stableId
                            session.compressionSignal.checkpointCommitted(stableId, background, foregroundToken)
                            compressionLeases.clear(conversation.id, lease.id)
                        } else {
                            checkpoint?.let { session.compressionSignal.checkpointAborted(it.currentMessage.id.toString()) }
                            error(context.getString(R.string.chat_page_compress_conversation_changed))
                        }
            }
            try {
                if (action == CompressionLeaseAction.REUSE) {
                    commitCheckpoint(requireNotNull(lease.summary))
                    val task = runtimeModelExecutor.state.value.tasks.firstOrNull { it.taskId == runtimeCheckpointRef }
                    if (task != null && !task.terminal) {
                        val attempt = lease.attemptId
                        if (attempt != null) runtimeModelExecutor.finishSingleStepSucceeded(runtimeCheckpointRef, attempt)
                        else runtimeModelExecutor.completeTask(runtimeCheckpointRef)
                    }
                } else {
                    // A genuine manual retry must end the previous unresolved runtime identity.
                    if (prior != null && prior.summary == null && runtimeModelExecutor.state.value.tasks.any {
                            it.taskId == prior.runtimeTaskId && !it.terminal
                        }) runtimeModelExecutor.abandonTask(prior.runtimeTaskId, "manual_compression_retry")
                    requestFactory.generateCompressionSummary(
                        conversation = conversation,
                        messages = messages,
                        compressPrompt = compressPrompt,
                        runtimeCheckpointRef = runtimeCheckpointRef,
                        commit = { summary ->
                            val attempt = runtimeModelExecutor.state.value.tasks.firstOrNull {
                                it.taskId == runtimeCheckpointRef
                            }?.currentAttemptId
                            compressionLeases.stage(conversation.id, lease.id, summary, attempt)
                            commitCheckpoint(summary)
                        },
                    )
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) {
                    if (e is StaleCompressionSource) compressionLeases.clear(conversation.id, lease.id)
                    else if (compressionLeases.read(conversation.id)?.summary == null &&
                        runtimeModelExecutor.state.value.attempts.none { it.taskId == runtimeCheckpointRef }) {
                        compressionLeases.clear(conversation.id, lease.id)
                    }
                    if (runtimeModelExecutor.state.value.tasks.any { it.taskId == runtimeCheckpointRef && !it.terminal }) {
                        runtimeModelExecutor.abandonTask(runtimeCheckpointRef, "compression_cancelled")
                    }
                }
                if (e is StaleCompressionSource && !background)
                    error(context.getString(R.string.chat_page_compress_conversation_changed))
                throw e
            } catch (e: Exception) {
                // A missing candidate before any attempt is not a potentially billed dispatch.
                if (runtimeModelExecutor.state.value.attempts.none { it.taskId == runtimeCheckpointRef })
                    compressionLeases.clear(conversation.id, lease.id)
                throw e
            }
            checkpointId
        }
        // Only explicit/urgent compression gets the full-screen animation. A speculative
        // background checkpoint should not close the composer, move bubbles or steal focus.
        if (background) summarize() else session.compressionSignal.track(sources, automatic, summarize)
    }

    internal suspend fun replaceProjectContext(
        conversationId: Uuid,
        actor: Uuid,
        expected: me.rerere.rikkahub.data.model.ProjectContext?,
        replacement: me.rerere.rikkahub.data.model.ProjectContext?,
    ) = withLoadedSession(conversationId, createIfMissing = false) { session ->
        val settings = settingsStore.awaitLoaded()
        check(session.updateMetadata(
            transform = { current ->
                check(current.assistantId == actor && current.config?.projectContext == expected) { "项目已变动，请重新读取" }
                val bound = if (current.config == null) current.bindConfig(settings) else current
                bound.copy(config = requireNotNull(bound.config).copy(projectContext = replacement))
            },
            persist = conversationRepo::updateConversationConfig,
        ))
    }

    // ---- 聊天页配置 ----

    /**
     * 聊天页对助手的修改：会话持有的字段只改当前会话，其余写回助手设置。
     *
     * @param update 接收会话视角下的助手，返回修改后的助手
     */
    suspend fun updateChatAssistant(conversationId: Uuid, update: (Assistant) -> Assistant) {
        withLoadedSession(conversationId) { session ->
            val settings = settingsStore.awaitLoaded()
            val conversation = session.state.value
            val stored = settings.getStoredAssistantOf(conversation)
            val updated = update(settings.getAssistantOf(conversation))
            val assistant = updated.withoutConversationFields(conversation, stored)
            session.updateMetadata(
                transform = { it.withAssistantUpdate(updated, settings) },
                persist = conversationRepo::updateConversationConfig,
            )
            if (assistant != stored) {
                settingsStore.update { latest ->
                    latest.copy(assistants = latest.assistants.map { if (it.id == assistant.id) assistant else it })
                }
            }
        }
    }

    /**
     * 切换搜索方式，传 null 的一项保持不变。
     * 模型内置搜索在会话开始前是模型自身的开关，开始后固定在会话上。
     */
    suspend fun updateChatSearch(
        conversationId: Uuid,
        enableWebSearch: Boolean? = null,
        builtInSearch: Boolean? = null,
    ) {
        withLoadedSession(conversationId) { session ->
            val conversation = session.state.value
            if (conversation.config != null) {
                session.updateMetadata(
                    transform = {
                        it.copy(
                            config = it.config?.let { config ->
                                config.copy(
                                    enableWebSearch = enableWebSearch ?: config.enableWebSearch,
                                    builtInSearch = builtInSearch ?: config.builtInSearch,
                                )
                            }
                        )
                    },
                    persist = conversationRepo::updateConversationConfig,
                )
                return@withLoadedSession
            }
            settingsStore.update { settings ->
                val assistant = settings.getAssistantOf(conversation)
                val model = settings.getChatModelOf(conversation)
                settings.copy(
                    assistants = if (enableWebSearch == null) {
                        settings.assistants
                    } else {
                        settings.assistants.map {
                            if (it.id == assistant.id) it.copy(enableWebSearch = enableWebSearch) else it
                        }
                    },
                    providers = if (builtInSearch == null || model == null) {
                        settings.providers
                    } else {
                        settings.providers.map { provider ->
                            provider.editModel(
                                model.copy(
                                    tools = if (builtInSearch) {
                                        model.tools + BuiltInTools.Search
                                    } else {
                                        model.tools - BuiltInTools.Search
                                    }
                                )
                            )
                        }
                    },
                )
            }
        }
    }

    // 工作目录和配置一起按列落库；还没落过库的新会话先留在内存里，发出第一条消息时一起写入
    suspend fun updateWorkspaceCwd(conversationId: Uuid, workspaceCwd: String?) {
        withLoadedSession(conversationId) { session ->
            session.updateMetadata(
                transform = { it.copy(workspaceCwd = workspaceCwd) },
                persist = conversationRepo::updateConversationConfig,
            )
        }
    }

    suspend fun updateConversationSystemPrompt(conversationId: Uuid, systemPrompt: String?) {
        updateColumn(
            conversationId = conversationId,
            transform = { it.copy(customSystemPrompt = systemPrompt) },
            persist = { conversationRepo.updateCustomSystemPrompt(conversationId, systemPrompt) },
        )
    }

    suspend fun updateTitle(conversationId: Uuid, title: String) {
        updateColumn(
            conversationId = conversationId,
            transform = { it.copy(title = title) },
            persist = { conversationRepo.updateTitle(conversationId, title) },
        )
    }

    /**
     * 用户在聊天页改的单列字段：已落库的会话只写这一列，生成中也不会顺带写入还没生成完的回复；
     * 还没落过库的新会话整份落库，留下记录（没有内容的新会话仍然不写）。
     */
    private suspend fun updateColumn(
        conversationId: Uuid,
        transform: (Conversation) -> Conversation,
        persist: suspend () -> Unit,
    ) {
        withLoadedSession(conversationId) { session ->
            session.updateMetadata(transform, persist = { persist() })
            if (!session.existsInDatabase) session.flush()
        }
    }

    // ---- 会话元数据 ----

    private suspend fun updateConversationMetadata(
        conversationId: Uuid,
        transform: (Conversation) -> Conversation,
        persist: suspend (Conversation) -> Unit,
    ) {
        withLoadedSession(conversationId, createIfMissing = false) { session ->
            session.updateMetadata(transform, persist)
        }
    }

    suspend fun toggleConversationPinned(conversationId: Uuid) {
        updateConversationMetadata(
            conversationId = conversationId,
            transform = { it.copy(isPinned = !it.isPinned) },
            persist = { conversationRepo.updatePinStatus(conversationId, it.isPinned) },
        )
    }

    suspend fun moveConversationToAssistant(conversationId: Uuid, assistantId: Uuid) {
        updateConversationMetadata(
            conversationId = conversationId,
            // 文件夹属于助手，移动后清除原助手的文件夹归属。
            transform = { it.copy(assistantId = assistantId, folderId = null) },
            persist = { conversationRepo.updateConversationAssistant(conversationId, it.assistantId) },
        )
    }

    /**
     * 移动会话到文件夹（folderId 为 null 表示移出到未归类）。
     * 有 session 的会话先改内存，免得之后整份落库时写回旧的文件夹；没有的只改这一列，不必加载整个会话。
     */
    suspend fun moveConversationToFolder(conversationId: Uuid, folderId: Uuid?) {
        if (sessionManager.get(conversationId) == null) {
            conversationRepo.updateConversationFolderId(conversationId, folderId)
            // 写库期间页面可能刚好打开了这个会话，加载时读到的可能是旧值，再同步一次内存
            if (sessionManager.get(conversationId) == null) return
        }
        updateConversationMetadata(
            conversationId = conversationId,
            transform = { it.copy(folderId = folderId) },
            persist = { conversationRepo.updateConversationFolderId(conversationId, folderId) },
        )
    }

    /**
     * 还没开始的新会话跟随抽屉里选中的文件夹，首次落库时归入；已经落库的会话不受影响，移动走 [moveConversationToFolder]。
     */
    suspend fun updateDraftConversationFolder(conversationId: Uuid, folderId: Uuid?) {
        // Opening a persisted timeline must not hydrate its history just to set a draft folder.
        val existing = sessionManager.get(conversationId)
        if (existing?.existsInDatabase == true ||
            (existing?.isInitialized != true && conversationRepo.existsConversationById(conversationId))) {
            return
        }
        val folder = folderId?.let { folderRepository.getFolderById(it) }
        withLoadedSession(conversationId) { session ->
            session.updateDraft { latest ->
                // 文件夹属于助手：已被删除或不属于会话的助手时不归入
                val target = folder?.takeIf { it.assistantId == latest.assistantId }?.id
                if (latest.folderId == target) latest else latest.copy(folderId = target)
            }
        }
    }

    /**
     * 文件夹内是否存在正在生成回复的会话。
     * 仅活跃 session 可能在生成；内存态 folderId 为权威（移动会先同步内存态）。
     */
    fun hasGeneratingConversationInFolder(folderId: Uuid): Boolean {
        return sessionManager.snapshot().any { it.isGenerating && it.state.value.folderId == folderId }
    }

    /**
     * 删除文件夹（folder_id 归属会被清空，会话本身保留）。
     * 已加载的会话先改内存再删库，之后落库不会写回已删除的文件夹。
     */
    suspend fun deleteFolder(folderId: Uuid) {
        sessionManager.snapshot()
            .filter { it.isInitialized && it.state.value.folderId == folderId }
            .forEach { session ->
                // 这一列由下面删文件夹时统一清空，这里只改内存，不让会话因此变成有未落库的修改
                session.updateMetadata(
                    transform = { if (it.folderId == folderId) it.copy(folderId = null) else it },
                    persist = {},
                )
            }
        folderRepository.deleteFolder(folderId)
    }

    // ---- 删除会话 ----

    /**
     * 删除会话：停掉生成后在会话的写锁内删库，内存换成一个还没落过库的新会话。
     * 还停在这个会话上的页面看到的是空会话，之后再发消息会新建记录，不会写回已删除的那条。
     */
    private val removedWindowStore by lazy {
        me.rerere.rikkahub.data.archive.WindowRemovalStore(java.io.File(context.noBackupFilesDir, "removed-windows"))
    }

    internal data class ArchiveTask(
        val owner: Uuid,
        val label: String,
        val done: Int,
        val total: Int,
        val running: Boolean = true,
        val failed: Boolean = false,
    )

    private val archiveWork = MutableStateFlow<ArchiveTask?>(null)
    internal val archiveTask = archiveWork.asStateFlow()

    // Only the application service owns the job. Do not capture a screen, its selection, or its scope.
    internal fun runArchiveTask(owner: Uuid, remove: List<Uuid> = emptyList(),
        batches: List<java.util.UUID> = emptyList(), purge: Boolean = false) {
        require(remove.isEmpty() xor batches.isEmpty())
        val previous = archiveWork.value
        if (previous?.running == true) return
        val label = if (remove.isNotEmpty()) "移除" else if (purge) "彻底删除" else "恢复"
        var state = ArchiveTask(owner, label, 0, remove.size + batches.size)
        if (!archiveWork.compareAndSet(previous, state)) return
        appScope.launch(Dispatchers.IO) {
            try {
                for (id in remove) {
                    deleteSelectedWindows(owner, listOf(id), java.util.UUID.randomUUID(), "ARCHIVE_UI")
                    state = state.copy(done = state.done + 1)
                    archiveWork.value = state
                }
                for (batch in batches) {
                    if (purge) finalizeSelectedWindows(owner, batch) else restoreSelectedWindows(owner, batch)
                    state = state.copy(done = state.done + 1)
                    archiveWork.value = state
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state = state.copy(failed = true)
            } finally {
                archiveWork.value = state.copy(running = false)
            }
        }
    }

    private val removalLock = kotlinx.coroutines.sync.Mutex()

    internal suspend fun deleteSelectedWindows(owner: Uuid, ids: Collection<Uuid>, batch: java.util.UUID, executionSource: String): Int =
        withContext(Dispatchers.IO) { removalLock.withLock { removeWindows(owner, ids, batch, executionSource) } }

    private suspend fun removeWindows(owner: Uuid, ids: Collection<Uuid>, batch: java.util.UUID, executionSource: String): Int {
        require(ids.isNotEmpty() && ids.distinct().size == ids.size)
        withContext(Dispatchers.IO) { conversationRepo.prepareWindowRemoval(owner, ids, batch, executionSource) }
        val previous = conversationRepo.removedWindows(
            owner,
            batch
        ).map { Uuid.parse(requireNotNull(it.targetRef)) }.toSet()
        require(ids.containsAll(previous))
        val remaining = ids.filterNot { it in previous }
        require(remaining.all { conversationRepo.belongsToAssistant(it, owner) }) { "窗口或所属助手已变化" }
        for (id in remaining) deleteConversationInternal(id, owner, batch, executionSource)
        return remaining.size
    }

    internal suspend fun restoreSelectedWindows(owner: Uuid, batch: java.util.UUID): Int =
        withContext(Dispatchers.IO) { removalLock.withLock { restoreWindows(owner, batch) } }

    private suspend fun restoreWindows(owner: Uuid, batch: java.util.UUID): Int {
        val ids = conversationRepo.removedWindows(owner, batch).map { Uuid.parse(requireNotNull(it.targetRef)) }.toSet()
        return sessionManager.withClosedArchiveWindows(ids) {
            conversationRepo.restoreSelectedWindows(owner, batch, removedWindowStore)
        }
    }

    internal suspend fun finalizeSelectedWindows(owner: Uuid, batch: java.util.UUID): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            removalLock.withLock { conversationRepo.finalizeRemovedWindows(owner, batch, removedWindowStore) }
        }

    suspend fun deleteConversation(conversationId: Uuid) =
        deleteConversationInternal(conversationId, null, null, "UI")

    private suspend fun deleteConversationInternal(conversationId: Uuid, owner: Uuid?, batch: java.util.UUID?, source: String) {
        val session = sessionManager.getOrCreate(conversationId)
        session.deliveryMutex.withLock {
            withContext(Dispatchers.IO) { deliveryJournal.discard(conversationId) }
            session.submittingMessage = null
            discardQueuedMessages(session)
        }
        session.replace(newConversation(conversationId), existsInDatabase = false) { previous ->
            if (batch != null) {
                // removeSelectedWindow reads and checks the current owner inside its transaction.
                conversationRepo.removeSelectedWindow(requireNotNull(owner), conversationId, batch, removedWindowStore, source)
            } else conversationRepo.getConversationById(conversationId)?.let { window ->
                conversationRepo.deleteConversation(window)
                settingsStore.settingsFlow.value.getAssistantById(window.assistantId)?.let {
                    AtomQueue.invalidate(context, it, conversationId.toString())
                }
                val key = window.assistantId.toString()
                settingsStore.update { settings ->
                    val hidden = settings.timelineHiddenWindows[key].orEmpty()
                    val remaining = hidden - conversationId.toString()
                    if (remaining == hidden) settings else settings.copy(timelineHiddenWindows =
                        if (remaining.isEmpty()) settings.timelineHiddenWindows - key
                        else settings.timelineHiddenWindows + (key to remaining))
                }
            }
            // 数据库那份不知道只在内存里出现过的附件
            if (batch == null) previous?.let { filesManager.deleteChatFiles(it.files) }
        }
        compressionLeases.removeWindow(conversationId)
        cacheKeepAlive?.stop(conversationId)
        cacheKeepAlive?.api?.stopCacheObservation(conversationId.toString())
        sessionManager.removeIfIdle(session)
        // 后台命令随会话一起终止, 撤销删除也不会恢复; 终止要等宽限期, 不阻塞删除
        appScope.launch { backgroundShellManager.killConversation(conversationId) }
    }

    suspend fun deleteConversationsOfAssistant(assistantId: Uuid) {
        val persisted = conversationRepo.getConversationsOfAssistant(assistantId).first().map { it.id }
        val loaded = sessionManager.snapshot()
            .filter { it.isInitialized && it.state.value.assistantId == assistantId }
            .map { it.id }
        (persisted + loaded).distinct().forEach { deleteConversation(it) }
    }

    private fun discardQueuedMessages(session: ConversationSession) {
        session.inbox.pause()
        session.inbox.state.value.messages.forEach { queued ->
            (session.inbox.remove(queued.id) as? QueuedMessage)?.let(::cleanupQueuedAttachments)
        }
        session.inbox.takeNotices()
    }

    // ---- 翻译消息 ----

    fun translateMessage(
        conversationId: Uuid,
        message: UIMessage,
        targetLanguage: Locale
    ) {
        appScope.launch(Dispatchers.IO) {
            sessionManager.withSession<Unit>(conversationId) { session ->
                try {
                    ensureInitialized(session)
                    val settings = settingsStore.awaitLoaded()

                    val messageText = message.parts.filterIsInstance<UIMessagePart.Text>()
                        .joinToString("\n\n") { it.text }
                        .trim()

                    if (messageText.isBlank()) return@withSession

                    // Set loading state for translation
                    val loadingText = context.getString(R.string.translating)
                    session.update { it.withTranslation(message.id, loadingText) }

                    translationHandler.translateText(
                        owner = session.state.value.assistantId,
                        settings = settings,
                        sourceText = messageText,
                        targetLanguage = targetLanguage,
                        conversationId = conversationId,
                        messageId = message.id,
                        onStreamUpdate = { translatedText ->
                            session.update { it.withTranslation(message.id, translatedText) }
                        },
                        commitTranslation = { translatedText ->
                            session.update { it.withTranslation(message.id, translatedText) }
                            session.flush()
                        },
                    ).collect { /* Final translation is committed by the handler callback. */ }
                } catch (e: RuntimeExecutionWaitingException) {
                    if (session.isInitialized) {
                        session.update {
                            it.withTranslation(
                                message.id,
                                context.getString(
                                    if (e.execution.status == RuntimeExecutionStatus.WAITING_PERMISSION) {
                                        R.string.runtime_status_waiting_permission
                                    } else {
                                        R.string.runtime_status_waiting_model
                                    }
                                )
                            )
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // Clear translation field on error
                    if (session.isInitialized) session.update { it.withTranslation(message.id, null) }
                    addError(e, conversationId, title = context.getString(R.string.error_title_translate_message))
                }
            }
        }
    }

    suspend fun clearTranslationField(conversationId: Uuid, messageId: Uuid) {
        mutate(conversationId) { it.withTranslation(messageId, null) }
    }

    // ---- 消息操作 ----

    suspend fun editMessage(
        conversationId: Uuid,
        messageId: Uuid,
        parts: List<UIMessagePart>
    ) {
        if (parts.isEmptyInputMessage()) return
        val settings = settingsStore.awaitLoaded()

        mutate(conversationId) { conversation ->
            conversation.editMessage(messageId, parts.replaceUserRegexes(settings.getStoredAssistantOf(conversation)))
        }
    }

    internal suspend fun interact(action: UiAction): Boolean = withContext(Dispatchers.IO) {
        val window = action.address.window
        val event = withLoadedSession(window, createIfMissing = false) { session ->
            var part: UIMessagePart.Text? = null
            session.update { current ->
                val change = current.applyUiAction(action)
                part = change.event
                change.updated
            }
            if (part == null) session.flush()
            part
        }
        // Local controls do not dispatch the inbox or wake any model.
        if (event == null) true else sendMessage(window, listOf(event)).await()
    }

    suspend fun correctTextPart(
        conversationId: Uuid,
        messageId: Uuid,
        index: Int,
        expected: UIMessagePart.Text,
        replacement: String,
    ): Boolean {
        val updated = mutate(conversationId) { conversation ->
            val node = conversation.getMessageNodeByMessageId(messageId) ?: return@mutate conversation
            val message = node.currentMessage
            if (message.id != messageId || message.parts.getOrNull(index) != expected) return@mutate conversation
            val parts = message.parts.toMutableList()
            parts[index] = expected.copy(text = replacement)
            conversation.editMessage(messageId, parts)
        }
        val saved = updated.getMessageNodeByMessageId(messageId)?.currentMessage ?: return false
        return saved.id == messageId && (saved.parts.getOrNull(index) as? UIMessagePart.Text)?.text == replacement
    }

    suspend fun sendBranchMessage(
        conversationId: Uuid, messageId: Uuid, through: Uuid?, parts: List<UIMessagePart>,
        annotations: List<UIMessageAnnotation>, answer: Boolean,
    ): Conversation {
        if (parts.isEmptyInputMessage()) throw BadRequestException("Message is empty")
        val settings = settingsStore.awaitLoaded()
        val source = withLoadedSession(conversationId, createIfMissing = false) { it.state.value }.bindConfig(settings)
        val user = UIMessage(role = MessageRole.USER, parts = parts.replaceUserRegexes(settings.getStoredAssistantOf(source)),
            annotations = annotations)
        val child = source.forkForSend(messageId, through, user, ::copyChatFile)
            ?: throw NotFoundException("Message not found")
        // Persist the branch together with its first user turn. No empty or duplicate draft branch.
        val prepared = conversationStore.prepareWrite()(child)
        conversationRepo.insertConversation(prepared)
        memoryConsolidationScheduler.onConversationForked(prepared)
        if (answer) regenerateAtMessage(prepared.id, user.id)
        return prepared
    }

    suspend fun forkConversationAtMessage(
        conversationId: Uuid,
        messageId: Uuid,
        throughPartId: Uuid? = null,
        beforeMessage: Boolean = false,
    ): Conversation {
        val source = withLoadedSession(conversationId, createIfMissing = false) { it.state.value }
        val existingTitles = conversationRepo.getTitlesOfAssistant(source.assistantId)
        val bound = source.bindConfig(settingsStore.awaitLoaded())
        val fork = bound.fork(
            messageId,
            existingTitles,
            throughPartId,
            beforeMessage,
            newTitle = "未命名分支",
            copyFile = ::copyChatFile
        )
            ?: throw NotFoundException("Message not found")
        // 新会话直接落库，打开时再从数据库加载
        val forkConversation = conversationStore.prepareWrite()(fork)
        conversationRepo.insertConversation(forkConversation)
        memoryConsolidationScheduler.onConversationForked(forkConversation)
        return forkConversation
    }

    /**
     * “从此处重新回复”：在独立 fork 中应用真实的新消息版本，保留原会话与原后续。
     * 这条分支的模型历史会看到新文本；直接订正则仍只改变显示投影。
     */
    suspend fun forkConversationAtEditedMessage(
        conversationId: Uuid,
        messageId: Uuid,
        parts: List<UIMessagePart>,
    ): Conversation {
        if (parts.isEmptyInputMessage()) throw BadRequestException("Message is empty")
        val source = withLoadedSession(conversationId) { it.state.value }
        val settings = settingsStore.awaitLoaded()
        val existingTitles = conversationRepo.getTitlesOfAssistant(source.assistantId)
        val fork =
            source.bindConfig(settings).fork(messageId, existingTitles, newTitle = "未命名分支", copyFile = ::copyChatFile)
                ?: throw NotFoundException("Message not found")
        val edited = fork.editMessageAsBranch(
            messageId = messageId,
            parts = parts.replaceUserRegexes(settings.getStoredAssistantOf(fork)),
        )
        val prepared = conversationStore.prepareWrite()(edited)
        conversationRepo.insertConversation(prepared)
        memoryConsolidationScheduler.onConversationForked(prepared)

        val editedMessage = prepared.messageNodes.lastOrNull()?.currentMessage
        if (editedMessage?.role == MessageRole.USER) {
            regenerateAtMessage(prepared.id, editedMessage.id)
        }
        return prepared
    }

    private fun copyChatFile(url: String): String =
        filesManager.createChatFilesByContents(listOf(url.toUri())).firstOrNull()?.toString() ?: url

    suspend fun selectMessageNode(
        conversationId: Uuid,
        nodeId: Uuid,
        selectIndex: Int
    ) {
        mutate(conversationId) { conversation ->
            val targetNode = conversation.messageNodes.firstOrNull { it.id == nodeId }
                ?: throw NotFoundException("Message node not found")
            if (selectIndex !in targetNode.messages.indices) {
                throw BadRequestException("Invalid selectIndex")
            }
            if (targetNode.selectIndex == selectIndex) return@mutate conversation
            conversation.selectBranch(nodeId, selectIndex)
        }
    }

    // 收藏记录在单独的表里，节点上的标记只用于显示，不需要落库
    suspend fun setNodeFavorite(conversationId: Uuid, nodeId: Uuid, favorite: Boolean) {
        val session = sessionManager.get(conversationId)?.takeIf { it.isInitialized } ?: return
        session.updateMetadata(transform = { it.withNodeFavorite(nodeId, favorite) }, persist = {})
    }

    suspend fun toggleMessageReaction(
        conversationId: Uuid,
        nodeId: Uuid,
        messageId: Uuid,
        partId: Uuid?,
        actorId: String,
        actorLabel: String,
        emoji: String,
        segmentIndex: Int? = null,
    ) {
        mutate(conversationId) { conversation ->
            conversation.toggleMessageReaction(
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

    private val archiveSnapshots by lazy {
        me.rerere.rikkahub.data.archive.ArchiveSnapshotStore(java.io.File(context.noBackupFilesDir, "archive-rollback"))
    }

    internal suspend fun relocateArchiveNodes(
        owner: Uuid,
        batch: String,
        destination: String,
        selected: Set<String>?,
        undo: String?,
    ): String {
        val windows = listOf(batch, destination).map {
            val receipt = requireNotNull(conversationRepo.archiveImportReceipt(owner, it))
            require(receipt.action == "archive_bulk_insert")
            Uuid.parse(requireNotNull(receipt.targetRef))
        }.toSet()
        require(windows.size == 2)
        return sessionManager.withClosedArchiveWindows(windows) {
            conversationRepo.relocateArchiveNodes(owner, batch, destination, selected, undo, archiveSnapshots)
        }
    }

    internal suspend fun purgeArchiveSource(owner: Uuid, source: String?, undo: String?): String {
        val windows = conversationRepo.sourcePurgeWindows(owner, source, undo)
        return sessionManager.withClosedArchiveWindows(windows) {
            conversationRepo.purgeArchiveSource(owner, source, undo, windows, archiveSnapshots)
        }
    }

    internal suspend fun finalizeArchiveSourcePurge(owner: Uuid, operationId: String): Int {
        val windows = conversationRepo.sourcePurgeWindows(owner, null, operationId)
        return sessionManager.withClosedArchiveWindows(windows) {
            conversationRepo.finalizeArchiveSourcePurge(owner, operationId, archiveSnapshots)
        }
    }

    internal suspend fun finalizeArchivePurge(owner: Uuid, operationId: String): Int {
        val receipt = requireNotNull(conversationRepo.archiveImportReceipt(owner, operationId))
        require(receipt.action == "archive_purge")
        val windowId = Uuid.parse(requireNotNull(receipt.targetRef))
        return sessionManager.withClosedArchiveWindows(setOf(windowId)) {
            conversationRepo.finalizeArchivePurge(owner, operationId, archiveSnapshots)
        }
    }

    internal suspend fun purgeArchive(owner: Uuid, reference: String, scope: String, messageId: Uuid?): String {
        val receipt = requireNotNull(conversationRepo.archiveImportReceipt(owner, reference))
        val id = Uuid.parse(requireNotNull(receipt.targetRef))
        return sessionManager.withClosedArchiveWindows(setOf(id)) {
            conversationRepo.purgeArchive(owner, id, reference, scope, messageId, archiveSnapshots)
        }
    }

    internal suspend fun changeArchivePatch(
        owner: Uuid,
        reference: String,
        changes: List<me.rerere.rikkahub.data.archive.ArchiveMessagePatch>?,
    ): String {
        val receipt = requireNotNull(conversationRepo.archiveImportReceipt(owner, reference))
        val windowId = Uuid.parse(requireNotNull(receipt.targetRef))
        return sessionManager.withSession(windowId) { session ->
            session.changeUnloadedArchive {
                conversationRepo.changeArchivePatch(owner, windowId, reference, changes, archiveSnapshots)
            }
        }
    }

    internal suspend fun changeArchiveRollback(owner: Uuid, batchId: String, restore: Boolean): String {
        val receipt = requireNotNull(conversationRepo.archiveImportReceipt(owner, batchId)?.takeIf {
            it.action == "archive_bulk_insert"
        })
        val windowId = Uuid.parse(requireNotNull(receipt.targetRef))
        return sessionManager.withSession(windowId) { session ->
            session.changeUnloadedArchive {
                conversationRepo.changeArchiveRollback(
                    owner,
                    batchId,
                    restore,
                    archiveSnapshots
                )
            }
        }
    }

    internal suspend fun setArchiveSourceHidden(owner: Uuid, source: String, hidden: Boolean): String {
        val windows = conversationRepo.sourceVisibilityWindows(owner, source, hidden)
        return sessionManager.withClosedArchiveWindows(windows) {
            conversationRepo.changeSourceVisibility(owner, source, hidden, windows, archiveSnapshots)
        }
    }

    internal suspend fun setArchiveBatchHidden(assistantId: Uuid, batchId: String, hidden: Boolean, scope: ArchiveVisibilityScope) {
        val receipt = requireNotNull(conversationRepo.archiveImportReceipt(assistantId, batchId)?.takeIf {
            it.action == "archive_bulk_insert" && it.result == "SUCCEEDED"
        }) {
            "Archive import not found"
        }
        val id = Uuid.parse(requireNotNull(receipt.targetRef))
        withLoadedSession(id, createIfMissing = false) { session ->
            session.update { latest ->
                check(latest.assistantId == assistantId)
                latest.setArchiveBatchHidden(batchId, hidden, scope)
            }
            session.flush()
        }
    }

    suspend fun setBubbleHidden(conversationId: Uuid, messageId: Uuid, key: String, hide: Boolean) {
        withLoadedSession(conversationId, createIfMissing = false) { session ->
            session.tryUpdate { chat ->
                val node = chat.getMessageNodeByMessageId(messageId) ?: return@tryUpdate null
                val message = node.currentMessage
                if (message.id != messageId || message.isPermanentlyDeleted) return@tryUpdate null
                val next = updateBubbleVisibility(
                    current = message.hiddenSegments,
                    messageId = message.id.toString(),
                    segmentKey = key,
                    hide = hide,
                    streamingTarget = session.isGenerating && session.replyMessageId.value == message.id,
                )
                if (next == message.hiddenSegments) return@tryUpdate null
                chat.upsertMessage(node.id, message.copy(hiddenSegments = next))
            }
            session.flush()
        }
    }

    suspend fun hideMessage(
        conversationId: Uuid,
        messageId: Uuid,
    ) {
        setMessagesHidden(conversationId, listOf(messageId), hidden = true)
    }

    suspend fun restoreHiddenMessage(
        conversationId: Uuid,
        messageId: Uuid,
    ) {
        setMessagesHidden(conversationId, listOf(messageId), hidden = false)
    }

    suspend fun setMessagesHidden(
        conversationId: Uuid,
        messageIds: Collection<Uuid>,
        hidden: Boolean,
    ) {
        val targets = messageIds.distinct()
        if (targets.isEmpty()) return
        mutate(conversationId) { initial ->
            targets.fold(initial) { conversation, messageId ->
                (if (hidden) conversation.hideMessage(messageId) else conversation.restoreHiddenMessage(messageId))
                    ?: throw NotFoundException("Message not found: $messageId")
            }
        }
    }

    suspend fun deleteMessage(
        conversationId: Uuid,
        messageId: Uuid,
        failIfMissing: Boolean = true,
    ) {
        mutate(conversationId) { conversation ->
            conversation.deleteMessage(messageId)
                ?: if (failIfMissing) throw NotFoundException("Message not found") else conversation
        }
        clearPendingAtoms(conversationId, listOf(messageId))
        val hotSessions = sessionManager.snapshot().filter { it.isInitialized }
        val hotIds = hotSessions.mapTo(linkedSetOf()) { it.id } + conversationId
        conversationRepo.invalidateReplySnapshots(
            targetMessageId = messageId,
            exceptConversationIds = hotIds,
        )
        atomicMemoryRepository?.invalidateChatMessage(
            conversationId = conversationId.toString(),
            messageId = messageId.toString(),
        )
        hotSessions
            .filter { it.id != conversationId }
            .forEach { session ->
                val changed = session.tryUpdate { current ->
                    val updated = current.invalidateReplySnapshots(messageId)
                    updated.takeIf { it !== current }
                }
                if (changed != null) session.flush()
            }
    }

    suspend fun deleteMessage(
        conversationId: Uuid,
        message: UIMessage,
    ) {
        deleteMessage(conversationId, message.id, failIfMissing = false)
    }

    suspend fun deleteMessages(
        conversationId: Uuid,
        messageIds: List<Uuid>,
    ) {
        val targets = messageIds.distinct()
        if (targets.isEmpty()) return
        mutate(conversationId) { conversation ->
            conversation.deleteMessages(targets) ?: conversation
        }
        clearPendingAtoms(conversationId, targets)
        val hotSessions = sessionManager.snapshot().filter { it.isInitialized }
        val hotIds = hotSessions.mapTo(linkedSetOf()) { it.id } + conversationId
        targets.forEach { messageId ->
            conversationRepo.invalidateReplySnapshots(
                targetMessageId = messageId,
                exceptConversationIds = hotIds,
            )
            atomicMemoryRepository?.invalidateChatMessage(
                conversationId = conversationId.toString(),
                messageId = messageId.toString(),
            )
        }
        hotSessions
            .filter { it.id != conversationId }
            .forEach { session ->
                val changed = session.tryUpdate { current ->
                    val updated = targets.fold(current) { value, messageId ->
                        value.invalidateReplySnapshots(messageId)
                    }
                    updated.takeIf { it !== current }
                }
                if (changed != null) session.flush()
            }
    }

    private suspend fun clearPendingAtoms(window: Uuid, targets: List<Uuid>) {
        val owner = sessionManager.get(window)?.state?.value?.assistantId
            ?: conversationRepo.getConversationById(window)?.assistantId ?: return
        val actor = settingsStore.settingsFlow.value.getAssistantById(owner) ?: return
        AtomQueue.invalidate(context, actor, window.toString(), targets.mapTo(mutableSetOf()) { it.toString() })
    }

    private class UserStoppedGeneration : CancellationException("Generation stopped by user")

    // 停止当前会话生成任务（不清理会话缓存）
    suspend fun stopGeneration(conversationId: Uuid) {
        val session = sessionManager.get(conversationId) ?: return
        var cancelledApproval: String? = null
        val jobs = synchronized(session) {
            session.inbox.pause()
            val pending = session.state.value.takeIf { it.isAwaitingToolApproval }
                ?.messageNodes?.lastOrNull()?.currentMessage
            val status = if (session.getJob() != null) session.turnControl?.interrupt() else null
            val replyId = pending?.id ?: session.replyMessageId.value?.takeIf { status != null }
            val stopped = session.cancelJobs(UserStoppedGeneration())
            if ((stopped.isNotEmpty() || pending != null) && session.isInitialized && replyId != null) {
                session.approvalContext = null
                session.tryUpdate { current -> current.cancelInterruptedTools(status ?: "cancelled", replyId) }
                if (pending != null) {
                    session.processingStatus.value = null
                    cancelledApproval = pending.runtimeTaskId
                }
            }
            stopped
        }
        cancelledApproval?.let { runtimeModelExecutor.cancelWaitingApproval(it, conversationId) }
        jobs.forEach { it.join() }
        // The next turn may already be running. Never cancel tools on the now-current last message.
        if (session.isInitialized) session.flush()
    }
}
