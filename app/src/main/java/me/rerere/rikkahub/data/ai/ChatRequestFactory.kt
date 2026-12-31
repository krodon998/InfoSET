package me.rerere.rikkahub.data.ai

import me.rerere.rikkahub.data.datastore.contextFor
import me.rerere.rikkahub.data.datastore.saveContextFor

import me.rerere.ai.core.ToolTiming
import me.rerere.ai.core.timedToolStage
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.ModelCallContext
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.expandNotices
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.isProtectedVaultInvocation
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.coerceReasoningLevel
import me.rerere.ai.provider.effectivePricing
import me.rerere.ai.provider.supportedReasoningLevels
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.ModelCallEvidence
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.asModelHistoryVersion
import me.rerere.ai.ui.withoutPermanentlyDeleted
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.prompts.buildAtomicMemoryPrompt
import me.rerere.rikkahub.data.ai.prompts.buildLongTermMemorySummary
import me.rerere.rikkahub.data.ai.prompts.MemoryOverview
import me.rerere.rikkahub.data.ai.tools.ChatToolFactory
import me.rerere.rikkahub.data.ai.tools.ChatToolRegistry
import me.rerere.rikkahub.data.ai.tools.ContextWorkbenchToolNames
import me.rerere.rikkahub.data.ai.tools.QuestionnaireToolNames
import me.rerere.rikkahub.data.ai.transformers.Base64ImageToLocalFileTransformer
import me.rerere.rikkahub.data.ai.transformers.DocumentAsPromptTransformer
import me.rerere.rikkahub.data.ai.transformers.InputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.OcrTransformer
import me.rerere.rikkahub.data.ai.transformers.OutputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.PlaceholderTransformer
import me.rerere.rikkahub.data.ai.transformers.RegexOutputTransformer
import me.rerere.rikkahub.data.ai.transformers.MomentReferenceTransformer
import me.rerere.rikkahub.data.repository.sharedLetterIds
import me.rerere.rikkahub.data.ai.transformers.ReplyReferenceTransformer
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.ai.transformers.ThinkTagTransformer
import me.rerere.rikkahub.data.ai.transformers.WorkspaceReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.runtimeTimeReminder
import me.rerere.rikkahub.data.ai.transformers.withStableSentTimes
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.ai.transformers.collectInjections
import me.rerere.rikkahub.data.ai.transformers.messageBreakContract
import me.rerere.rikkahub.data.ai.transformers.onGenerationFinish
import me.rerere.rikkahub.data.ai.transformers.transformThinkTags
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.ai.transformers.visualTransforms
import me.rerere.rikkahub.data.archive.normalizeGitHubArchiveMarkdownEnvelope
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.EffortRange
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.taskModelProfile
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.datastore.effectiveModelPool
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.routingForAssistant
import me.rerere.rikkahub.data.datastore.routingForTaskProfile
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationContextMode
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.MemoryRecallResult
import me.rerere.rikkahub.data.model.ProjectContext
import me.rerere.rikkahub.data.model.ResolvedStyleProfile
import me.rerere.rikkahub.data.model.StyleProfileResolver
import me.rerere.rikkahub.data.model.asContextText
import me.rerere.rikkahub.data.model.availableContextTokens
import me.rerere.rikkahub.data.model.manualContextBudget
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.joinCandidates
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.PartnerState
import me.rerere.rikkahub.data.repository.SharedStateRepository
import me.rerere.rikkahub.data.repository.StateDelivery
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.data.runtime.RuntimePreparedModelStep
import me.rerere.rikkahub.data.runtime.TaskRequestProfile
import me.rerere.rikkahub.data.runtime.affordableOutput
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val TAG = "ChatRequestFactory"

/**
 * 一轮对话的请求上下文，按会话固定的配置解析一次。
 *
 * 仅供交互对话。压缩使用独立任务合同和待压缩原文，不能继承聊天人格。
 */
class ChatTurnContext(
    val settings: Settings,
    val assistant: Assistant,
    val model: Model,
    val providerSetting: ProviderSetting,
    val conversationId: Uuid,
    val conversationSystemPrompt: String?,
    val workspaceCwd: String?,
    val memories: List<MemoryFile>,
    val atomicMemoryActive: Boolean,
    val passiveSurface: MemoryRecallResult?,
    val archiveRecall: List<ContextItem>,
    val toolRegistry: ChatToolRegistry,
    val currentSharedState: String,
    val projectContext: ProjectContext?,
    val resolvedStyleProfile: ResolvedStyleProfile,
    val recallQuery: String,
    val contextSegmentId: String,
    val contextMode: ConversationContextMode = ConversationContextMode.FLOWING,
    val windowTokenBudget: Int? = null,
    val decision: String = "",
) {
    internal val continuation = ApprovalContinuation<TextGenerationParams>()
}

/** 把会话变成发给模型的请求：系统提示词、上下文裁剪、输入输出转换都在这里 */
class ChatRequestFactory(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val chatToolFactory: ChatToolFactory,
    private val memoryRepository: MemoryRepository,
    private val atomicMemoryRepository: AtomicMemoryRepository,
    private val memoryGalaxyRepository: MemoryGalaxyRepository,
    private val conversationRepository: ConversationRepository,
    private val sharedStateRepository: SharedStateRepository,
    private val runtimeModelExecutor: RuntimeModelExecutor,
    private val settingsStore: SettingsStore,
    templateTransformer: TemplateTransformer,
    workspaceRepository: WorkspaceRepository,
    dynamicPostRepository: DynamicPostRepository,
    private val memoryMeter: me.rerere.rikkahub.data.runtime.MemoryMeter? = null,
    objectReferences: me.rerere.rikkahub.data.repository.ObjectReferenceRepository? = null,
    readingRepository: me.rerere.rikkahub.data.repository.ReadingRepository? = null,
) {
    private val consumedOnceSlots = ConcurrentHashMap.newKeySet<String>()
    private val projectionTransformers: List<InputMessageTransformer> = listOf(
        ReplyReferenceTransformer,
        PlaceholderTransformer,
        DocumentAsPromptTransformer,
        OcrTransformer,
        templateTransformer,
        // Keep user-shared post excerpts out of placeholder/template evaluation.
        MomentReferenceTransformer(dynamicPostRepository, objectReferences, readingRepository),
    )
    private val workspaceContextTransformer = WorkspaceReminderTransformer(workspaceRepository)
    private val archiveRawRecallEngine = ArchiveRawRecallEngine(conversationRepository)

    private val outputTransformers: List<OutputMessageTransformer> = listOf(
        ThinkTagTransformer,
        Base64ImageToLocalFileTransformer,
        RegexOutputTransformer,
    )

    /** 解析本轮的助手、模型、记忆和工具；MCP 服务名不合法时抛出 InvalidMcpServerNamesException */
    suspend fun createContext(
        settings: Settings,
        conversation: Conversation,
        runtimeTaskId: String? = null
    ): ChatTurnContext {
        // 模型、思考级别、搜索、工具等以会话上固定的配置为准
        val assistant = settings.getAssistantOf(conversation)
        require(!assistant.isSecretary) { "Secretary is a work-only Agent, not a private chat" }
        val recallHistory = conversation.currentMessages.withoutPermanentlyDeleted()
        val recallIndex = recallHistory.indexOfLast {
            it.role == MessageRole.USER && !it.isContextCheckpoint
        }
        val recallQuery = recallHistory.getOrNull(recallIndex)
        val activityWindow = conversation.id == me.rerere.rikkahub.data.model.activityConversationId(assistant.id) &&
            recallQuery?.parts?.filterIsInstance<UIMessagePart.Notice>()?.any {
                it.metadata?.containsKey(me.rerere.rikkahub.data.ai.tools.WAKE_ID) == true
            } == true
        // Actual activity uses its scoped BACKGROUND candidate configuration. Its
        // persisted CHAT operation/approval recovery stays compatible.
        val background = if (activityWindow) settings.routingForAssistant(assistant.id, ModelOperation.BACKGROUND) else null
        val initialCandidate = if (background != null) {
            val priority = background.effectiveModelPool(ModelOperation.BACKGROUND)?.priority.orEmpty()
            background.resolveModelCandidates(ModelOperation.BACKGROUND).filter { it.providerEnabled }
                .sortedBy { priority.indexOf(it.ref).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }
                .firstOrNull()?.model
        } else settings.getChatModelOf(conversation)
        val model = initialCandidate ?: throw IllegalStateException("No eligible chat/activity model selected")
        val provider = model.findProvider(settings.providers) ?: error("Provider not found")
        val memoryId = assistant.memoryId
        val legacyMemories = if (assistant.enableMemory) memoryRepository.getContextFiles(memoryId) else emptyList()
        val projectContext = conversation.config?.projectContext
        val branchMetadata = conversationRepository.observeBranchMetadata(assistant.id).first()
        // Joins are a navigation feature. Reading their summaries requires an explicit action.
        val excluded = branchMetadata.mapNotNullTo(mutableSetOf()) { it.join?.archiveId?.toString() }
        // Background activity is its own timeline; never passively recall its raw tool transcript into narration.
        val activity = me.rerere.rikkahub.data.model.activityConversationId(assistant.id)
        if (conversation.id != activity) excluded += activity.toString()
        if (assistant.enableMemory && legacyMemories.any { isMemoryProjection(it.path) }) {
            // A shared library can contain evidence from another assistant's archived branches.
            for (other in settings.assistants) {
                if (other.id != assistant.id && other.memoryId == memoryId) {
                    excluded += me.rerere.rikkahub.data.model.activityConversationId(other.id).toString()
                    conversationRepository.observeBranchMetadata(other.id).first()
                        .mapNotNullTo(excluded) { it.join?.archiveId?.toString() }
                }
            }
        }
        val actualCue = recallQuery?.takeUnless { it.isSynthetic || it.developerInstruction }?.parts.orEmpty().filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text }
        val nearbyUser = recallHistory.take(recallIndex.coerceAtLeast(0)).asReversed()
            .takeWhile { !it.isContextCheckpoint && !it.isSynthetic && !it.developerInstruction }
            .take(4).firstOrNull { it.role == MessageRole.USER }
            ?.parts.orEmpty().filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
        val cueText = contextualRecallQuery(actualCue, nearbyUser)
        val intent = RecallIntent(cueText, excluded)
        val recallPrefs = assistant.recallPolicy.current
        val archiveRecall = if (recallPrefs.includeArchive && assistant.enableMemory && intent.archiveAllowed) {
            archiveRawRecallEngine.recall(
                query = cueText,
                intent = intent,
                assistantId = assistant.id,
                currentConversationId = conversation.id,
                currentProjectId = projectContext?.projectId,
                excludedMessageIds = conversation.currentMessages.hotHistoryMessageIds(),
            ).take(recallPrefs.topK ?: Int.MAX_VALUE)
        } else {
            emptyList()
        }
        val available = recallPrefs.budget(assistant.contextRecallTokenBudget)
        val atomicBudget = (minOf(intent.budget, available) -
            ContextComposer.estimateTextTokens(ATOMIC_EVIDENCE_CONTRACT) - 4).coerceAtLeast(0)
        val wantAtoms = assistant.enableMemory && recallPrefs.includeAtoms && atomicBudget > 0
        val configuration = settings.contextFor(assistant.id)
        val ledgerFiles = if (assistant.enableMemory && recallPrefs.includeGalaxyLedgers &&
            atomicBudget > 0 && !configuration.minimalMode) {
            val slot = configuration.previewSlots().firstOrNull { it.id == "retrieved_memory" }
            if (slot?.enabled == false || slot?.contentLimitTokens() == 0) emptyList()
            else legacyMemories.filter { it.path.startsWith(GALAXY_LEDGER_DIR) }
        } else emptyList()
        val galaxies = if (ledgerFiles.isEmpty()) emptyList() else memoryGalaxyRepository.observe(memoryId).first()
        var atoms = if (wantAtoms) atomicMemoryRepository.getAtoms(memoryId) else emptyList()
        if (wantAtoms && atoms.isEmpty() && legacyMemories.isNotEmpty()) {
            atomicMemoryRepository.importMarkdownFiles(memoryId, legacyMemories)
            atoms = atomicMemoryRepository.getAtoms(memoryId)
        }
        // The standing decision belongs to the summary slot, independent of on-demand sources.
        val decision = if (assistant.enableMemory && recallPrefs.includeSegments && available > 0 &&
            !intent.declinesMemory && !configuration.minimalMode) {
            liveDecision(legacyMemories.firstOrNull { it.path == MEMORY_DECISION_PATH },
                atomicMemoryRepository, memoryId, intent, if (wantAtoms) atoms else null,
                assistant.memoryLedgerCapacity.normalized().injectionChars,
                legacyMemories.firstOrNull { it.path == MEMORY_TOTAL_PATH }, context, assistant)
        } else ""
        // Only reserve deduplication for a standing summary already active without a recall.
        // buildStep resolves conditional slots again with the actual tools and model.
        val standingDecision = if (decision.isEmpty() || galaxies.isEmpty()) "" else {
            val environment = ContextSlotEnvironment(
                assistantId = assistant.id.toString(),
                conversationId = conversation.id.toString(),
                projectId = projectContext?.projectId,
                modeIds = assistant.modeInjectionIds.mapTo(linkedSetOf()) { it.toString() },
                providerId = provider.id.toString(),
                modelId = model.modelId,
                activeToolNames = emptySet(),
                memoryRecallHappened = false,
            )
            val summary = configuration.effectiveSlots(environment).firstOrNull { it.id == "memory_summary" }
            if (summary != null && summary.contentLimitTokens() != 0) decision else ""
        }
        val recallScopes = setOfNotNull("assistant:" + assistant.id, projectContext?.projectId?.let { "project:$it" })
        val semantic = if (recallPrefs.semanticRecall && !intent.short && !intent.quiet &&
            (wantAtoms && atoms.isNotEmpty() || galaxies.isNotEmpty())) {
            // Explicit opt-in and a configured RMB budget are required before one
            // query embedding; never cold-index from a normal chat turn.
            val allowPaid = runCatching { memoryMeter?.load()?.limits?.enabled == true }.getOrDefault(false)
            chatToolFactory.passiveSemanticRecall(assistant, cueText, recallScopes, allowPaid)
        } else emptyMap()
        val passiveSurface = recallQuery?.takeIf {
            (wantAtoms && atoms.isNotEmpty()) || galaxies.isNotEmpty()
        }?.let { cue ->
            atomicMemoryRepository.passiveSurface(
                memoryId = memoryId,
                query = cueText,
                intent = intent,
                tokenBudget = atomicBudget,
                includeAtoms = wantAtoms,
                ledgerFiles = ledgerFiles,
                galaxies = galaxies,
                standingDecision = standingDecision,
                conversationId = conversation.id.toString(),
                traceKey = "${conversation.id}:${cue.id}:${conversation.config?.activeSegmentId}" +
                    if (assistant.recallPolicy.revision ==
                        "initial") {
                        ""
                    } else {
                        ":${assistant.recallPolicy.revision}:$atomicBudget"
                    },
                scopeKeys = recallScopes, semanticHits = semantic, semanticThreshold = recallPrefs.semanticThreshold,
                topK = recallPrefs.topK ?: Int.MAX_VALUE, threshold = recallPrefs.threshold, weights = recallPrefs.weights,
            )
        }
        val configuredSharedState = conversation.config?.currentSharedState
            ?.takeIf { it.isNotBlank() }
            ?: assistant.currentSharedState
        val resolvedStyleProfile = StyleProfileResolver.resolve(
            userDefault = settings.styleProfile,
            conversationMode = assistant.styleProfileOverride,
            projectOverride = projectContext?.styleOverride,
            currentTaskOverride = projectContext?.taskStyleOverride,
        )
        return ChatTurnContext(
            settings = settings,
            assistant = assistant,
            model = model,
            providerSetting = provider,
            conversationId = conversation.id,
            conversationSystemPrompt = conversation.customSystemPrompt,
            workspaceCwd = conversation.workspaceCwd,
            decision = decision,
            memories = selectLegacyChatFiles(
                legacyMemories, recallPrefs, available, intent, configuration.minimalMode, ::isMemoryProjection,
            ),
            atomicMemoryActive = atoms.isNotEmpty(),
            passiveSurface = passiveSurface,
            archiveRecall = archiveRecall,
            toolRegistry = timedToolStage(ToolTiming.Stage.DISCOVERY) {
                chatToolFactory.createTools(
                    settings = settings,
                    assistant = assistant,
                    model = model,
                    conversationId = conversation.id,
                    runtimeTaskId = runtimeTaskId,
                    projectId = projectContext?.projectId,
                    wakeNotice = recallQuery?.parts?.filterIsInstance<UIMessagePart.Notice>()?.firstOrNull {
                        it.metadata?.containsKey(me.rerere.rikkahub.data.ai.tools.WAKE_ID) == true
                    },
                    hasRelatedBranches = joinCandidates(conversation.id, branchMetadata).isNotEmpty(),
                    sharedLetters = recallHistory.sharedLetterIds(),
                    workspaceCwd = conversation.workspaceCwd,
                )
            },
            currentSharedState = configuredSharedState,
            projectContext = projectContext,
            resolvedStyleProfile = resolvedStyleProfile,
            recallQuery = cueText,
            contextSegmentId = conversation.config?.activeSegmentId ?: conversation.id.toString(),
            contextMode = conversation.config?.contextMode ?: ConversationContextMode.FLOWING,
            windowTokenBudget = conversation.config?.windowTokenBudget,
        )
    }

    /**
     * 本轮交给 runAgent 的请求和钩子。[messages] 的最后一条是助手消息时从它继续，否则新建一条助手消息。
     * [processingStatus] 用来显示 OCR 这类输入转换的进度；[takePendingParts] 取出要在请求模型前写进助手消息的通知。
     * [pauseAfterTools] 在一批工具执行完之后调用，返回 true 时这次运行以 Paused 结束。
     */
    fun createAgent(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        processingStatus: MutableStateFlow<String?>,
        takePendingParts: suspend () -> List<UIMessagePart> = { emptyList() },
        pauseAfterTools: (UIMessage) -> Boolean = { false },
        runtimeTaskId: String? = null,
        runtimeCheckpointRef: String? = null,
        onRuntimeModelSelected: (RuntimePreparedModelStep) -> Unit = {},
        commitRuntimeState: suspend (UIMessage) -> Unit = {},
        approvedMessage: Uuid? = null,
    ): Pair<AgentRequest, AgentHooks> {
        val usageSource = if (turn.toolRegistry.wake != null) UsageSource.BACKGROUND else UsageSource.CHAT
        val request = AgentRequest(
            provider = usageRecorder.wrap(
                providerManager.getProviderByType(turn.providerSetting),
                UsageTag(usageSource, turn.assistant.id, turn.conversationId),
            ),
            providerSetting = turn.providerSetting,
            messages = messages,
            tools = turn.toolRegistry.tools,
            stream = turn.assistant.streamOutput,
            authoredMessageBreakLimit = turn.settings.displaySetting.run {
                assistantMessageBreakMode.authoredLimit(messageBreakMaxSegments)
            },
            // Runtime fallback treats each exhausted Provider request as one ModelAttempt. Legacy
            // callers keep the existing network retry policy.
            retry = if (runtimeTaskId == null) turn.settings.retryPolicy() else RetryPolicy.NONE,
            runtimeTaskId = runtimeTaskId,
        ).let { request ->
            turn.toolRegistry.wake?.let { request.copy(maxSteps = it.remainingSteps) } ?: request
        }
        var routedAttemptId: String? = null
        var routedStepIndex = 0
        var activeTurn = turn
        var resume = approvedMessage
        var pendingDelivery: StateDelivery? = null
        val hooks = object : AgentHooks {
            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
                pendingDelivery = null
                turn.toolRegistry.wake?.checkLive(step = true)
                val state = sharedStateRepository.forAssistant(turn.assistant.id.toString())
                if (runtimeTaskId == null) {
                    activeTurn = turn
                    Log.i(TAG, "prepareStep: ${turn.model.id}")
                    return buildStep(turn, messages, state, { pendingDelivery = it }, processingStatus)
                }
                val prepared = runtimeModelExecutor.prepareStep(
                    taskId = runtimeTaskId,
                    operation = ModelOperation.CHAT,
                    stepKey = "model:$routedStepIndex",
                    checkpointRef = runtimeCheckpointRef,
                    usageTag = UsageTag(usageSource, turn.assistant.id, turn.conversationId),
                    preferredCandidate = ModelCandidateRef(turn.providerSetting.id, turn.model.id),
                    requiredAbilities = turn.toolRequirements(messages),
                    initialProfile = TaskRequestProfile.suggested(turn.recallQuery),
                    requiredInputModalities = if (messages.any { message ->
                            message.parts.any { it is UIMessagePart.Image }
                        }
                    ) {
                        setOf(Modality.IMAGE)
                    } else {
                        emptySet()
                    },
                )
                routedStepIndex = prepared.execution.currentStepKey
                    .substringAfter("model:", missingDelimiterValue = "")
                    .toIntOrNull()
                    ?: routedStepIndex
                routedAttemptId = prepared.attempt.id
                activeTurn = turn.withModel(
                    prepared.model,
                    prepared.providerSetting,
                    conversationRepository.projectContext(turn.conversationId, turn.assistant.id)
                )
                onRuntimeModelSelected(prepared)
                Log.i(TAG, "prepareStep(runtime): ${prepared.model.id}")
                val profile = runtimeModelExecutor.effectiveRequestProfile(prepared.execution)
                val requestTime = if (activeTurn.assistant.enableTimeReminder) {
                    runtimeTimeReminder(messages, activeTurn.assistant.timeReminderIntervalMinutes)
                } else null
                val currentSettings = settingsStore.awaitLoaded()
                val currentOwner = currentSettings.assistants.firstOrNull { it.id == activeTurn.assistant.id }
                val key = listOf(
                    turn.conversationId, runtimeTaskId, activeTurn.assistant.id, activeTurn.projectContext,
                    prepared.providerSetting.id, prepared.model.id, profile,
                    currentSettings.contextFor(activeTurn.assistant.id).reloadGeneration,
                    // A retained approval projection cannot outlive recall permission or budget.
                    currentOwner?.let { listOf(it.enableMemory, it.memoryId, it.recallPolicy,
                        it.contextRecallTokenBudget, it.enableTimeReminder, it.timeReminderIntervalMinutes, it.localTools) },
                    activeTurn.toolRegistry.tools.singleOrNull { it.name == "get_time_info" }?.let { clock ->
                        runCatching { clock.needsApproval(kotlinx.serialization.json.JsonObject(emptyMap())) }.getOrDefault(true)
                    },
                    state.context, state.current, state.selfContext, requestTime,
                )
                val restored = resume?.let { turn.continuation.resume(key, messages, it) }
                resume = null
                val assembled = if (restored == null) {
                    buildStep(activeTurn, messages, state, { pendingDelivery = it }, processingStatus, profile, requestTime) { projected, params ->
                        turn.continuation.retain(key, messages, projected, params)
                    }
                } else {
                    kotlinx.coroutines.currentCoroutineContext()[ToolTiming]?.reusedProjection()
                    val (projected, params) = restored
                    StepRequest(transformProjection(projected, activeTurn, processingStatus), params, toolSelectionApplied = true)
                }
                val budget = profile?.costBudgetMicros
                val step = if (budget == null) {
                    assembled
                } else {
                    val facts = runtimeModelExecutor.taskDetail(runtimeTaskId)
                    check(facts?.attempts.orEmpty().none {
                        it.id != prepared.attempt.id &&
                            it.estimatedCostMicros == null
                    }) {
                        "本任务已有未计价请求，无法核定剩余预算"
                    }
                    val remaining = budget - (facts?.estimatedCostMicros ?: 0L)
                    val params = assembled.params
                    check(params.customBody.none {
                        it.key.lowercase() in
                            setOf("model", "max_tokens", "max_completion_tokens", "max_output_tokens")
                    }) {
                        "自定义请求参数覆盖模型或输出上限，无法执行费用预算"
                    }
                    val output = affordableOutput(
                        prepared.model.effectivePricing(),
                        remaining,
                        params.contextBlocks.sumOf { it.estimatedTokens.toLong() },
                        params.maxTokens ?: prepared.model.maxOutputTokens ?: prepared.model.contextLength
                    )
                    assembled.copy(params = params.copy(maxTokens = output))
                }
                runtimeModelExecutor.annotateAttempt(
                    attemptId = prepared.attempt.id,
                    params = step.params,
                    configuredModel = turn.model.modelId,
                    fallbackFrom = prepared.fallbackFromModel,
                )
                return step.copy(
                    provider = prepared.provider,
                    providerSetting = prepared.providerSetting,
                    modelCallContext = ModelCallContext(
                        configuredModel = turn.model.modelId,
                        attemptId = prepared.attempt.id,
                        fallbackFrom = prepared.fallbackFromModel,
                        fallbackReason = prepared.attempt.fallbackReason,
                    ),
                )
            }

            override suspend fun onStepRequestFailed(error: Throwable): Boolean {
                if (runtimeTaskId == null) return false
                val attemptId = routedAttemptId ?: return false
                runtimeModelExecutor.finishFailed(attemptId, error)
                routedAttemptId = null
                // Re-enter prepareStep at the same boundary. Failed candidates are excluded by
                // Runtime for the current epoch; exhaustion becomes waitingModel.
                return true
            }

            override suspend fun onStepCommitted(message: UIMessage) {
                val batch = pendingDelivery?.takeIf { message.interruption == null }
                pendingDelivery = null
                if (batch != null) sharedStateRepository.delivered(batch)
                commitStep(message)
                if (message.interruption == null) turn.passiveSurface?.traceId?.let { trace ->
                    val actual = message.contextBlocks.filter { it.enabled }.flatMap { it.items }
                        .filter { it.enabled && !it.providerTarget.isNullOrBlank() &&
                            it.provenance.sourceType == "memory_atom" &&
                            it.source in setOf("memory_atom_recall", "galaxy_ledger_recall") }
                        .associate { it.provenance.sourceId to it.estimatedTokens }
                    runCatching { atomicMemoryRepository.confirmPassiveUse(trace, actual) }
                        .onFailure { Log.w(TAG, "Recall use confirmation failed", it) }
                }
                // Only a successful response with a committed step earns a durable acknowledgement.
                if (batch != null) sharedStateRepository.acknowledge(batch, message.id.toString())
            }

            private suspend fun commitStep(message: UIMessage) {
                val taskId = runtimeTaskId ?: return
                val attemptId = routedAttemptId ?: return
                message.modelCalls.lastOrNull { it.attemptId == attemptId }?.let { evidence ->
                    runtimeModelExecutor.recordProviderEvidence(attemptId, evidence)
                }
                commitRuntimeState(message)
                routedStepIndex += 1
                runtimeModelExecutor.finishSucceeded(
                    taskId = taskId,
                    attemptId = attemptId,
                    nextStepKey = "model:$routedStepIndex",
                )
                routedAttemptId = null
            }

            // The loop serializes dispatches inside one agent. Each resumed agent has
            // its own lease, even when the tool name and runtime task are identical.
            private var toolLease: String? = null

            override suspend fun onToolExecutionStarted(
                toolName: String,
                toolKey: String,
                autoRetryAllowed: Boolean,
            ) {
                val taskId = runtimeTaskId ?: return
                toolLease = runtimeModelExecutor.markToolStarted(
                    taskId, toolName, toolKey, autoRetryAllowed, turn.conversationId,
                ).activeToolLease
            }

            override suspend fun onToolExecutionCommitted(
                message: UIMessage,
                toolName: String,
                toolKey: String,
            ) {
                val taskId = runtimeTaskId ?: return
                val lease = toolLease ?: throw kotlinx.coroutines.CancellationException("Tool turn expired")
                commitRuntimeState(message)
                runtimeModelExecutor.markToolFinished(taskId, toolKey, lease)
                toolLease = null
            }

            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int) =
                message.transformNewParts(newPartsFrom) {
                    it.visualTransforms(
                        outputTransformers,
                        context,
                        activeTurn.model,
                        activeTurn.assistant,
                        activeTurn.settings
                    )
                }

            override suspend fun finishStep(message: UIMessage, newPartsFrom: Int) =
                message.transformNewParts(newPartsFrom) {
                    it.transforms(
                        outputTransformers,
                        context,
                        activeTurn.model,
                        activeTurn.assistant,
                        activeTurn.settings
                    )
                        .visualTransforms(
                            outputTransformers,
                            context,
                            activeTurn.model,
                            activeTurn.assistant,
                            activeTurn.settings
                        )
                        .onGenerationFinish(
                            outputTransformers,
                            context,
                            activeTurn.model,
                            activeTurn.assistant,
                            activeTurn.settings
                        )
                }

            override suspend fun pendingParts() = takePendingParts()

            override suspend fun shouldPause(message: UIMessage) = pauseAfterTools(message)
        }
        return request to hooks
    }

    /** Summarize the exact requested prefix separately from the interactive agent. */
    suspend fun generateCompressionSummary(
        conversation: Conversation,
        messages: List<UIMessage>,
        compressPrompt: String,
        runtimeCheckpointRef: String,
        commit: suspend (String) -> Unit,
    ): String {
        // Resolve routing only. Never load Chat memory, relationship, modes or tools for a summary.
        val settings = settingsStore.awaitLoaded()
        val taskSettings = settings.taskModelProfile(conversation.assistantId, TaskModelKey.COMPRESSION)
        val routes = settings.routingForTaskProfile(conversation.assistantId, ModelOperation.COMPRESSION, null, runtimeCheckpointRef)
        val preferred = settings.getChatModelOf(conversation)?.let { model ->
            model.findProvider(settings.providers)?.let { ModelCandidateRef(it.id, model.id) }
        }
        return withContext(Dispatchers.IO) {
            requestCompressionSummary(
                assistantId = conversation.assistantId,
                conversationId = conversation.id,
                preferred = preferred,
                reasoningLevel = settings.fastModelReasoningLevel,
                retryEffortRange = routes.modelRoutingPolicy.effort[ModelOperation.COMPRESSION],
                configuredOutputLimit = minOf(settings.compressionOutputTokens, taskSettings?.maxOutputTokens ?: Int.MAX_VALUE),
                configuredContextLimit = taskSettings?.contextTokens,
                extraInstructionTokens = taskSettings?.instructions.orEmpty().filter { it.enabled }
                    .sumOf { ContextComposer.estimateTextTokens(it.text) + 16 },
                summaryTargetTokens = settings.compressionSummaryTargetTokens,
                messages = messages,
                compressPrompt = compressPrompt,
                runtimeCheckpointRef = runtimeCheckpointRef,
                commit = commit,
            )
        }
    }

    private suspend fun requestCompressionSummary(
        assistantId: Uuid,
        conversationId: Uuid,
        preferred: ModelCandidateRef?,
        reasoningLevel: ReasoningLevel,
        retryEffortRange: EffortRange?,
        configuredOutputLimit: Int,
        configuredContextLimit: Int?,
        extraInstructionTokens: Int,
        summaryTargetTokens: Int,
        messages: List<UIMessage>,
        compressPrompt: String,
        runtimeCheckpointRef: String,
        commit: suspend (String) -> Unit,
    ): String {
        val start = System.nanoTime()
        // Summary target is not the Provider's maximum response allocation.
        val target = summaryTargetTokens.coerceIn(256, 3_072)
        val compressionMessages = summaryRequest(messages, "$compressPrompt\nConfigured summary length target: about $target estimated visible tokens; preserve all headings and the most important evidence.")
        val assembled = System.nanoTime()
        var waitingSince = assembled
        return runtimeModelExecutor.executeSingleStep(
            taskId = runtimeCheckpointRef,
            operation = ModelOperation.COMPRESSION,
            checkpointRef = runtimeCheckpointRef,
            usageTag = UsageTag(UsageSource.COMPRESSION, assistantId, conversationId),
            preferredCandidate = preferred,
            // Compression is a summary-only request and explicitly forbids tool calls.
            // Do not exclude otherwise valid chat models merely because the live conversation exposes tools.
            requiredAbilities = emptySet(),
            request = { prepared ->
                val instructions = compressionMessages.first().toText()
                var call = 0
                val fingerprint = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(instructions.toByteArray()).take(8)
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
                var diagnostic = "preset=$fingerprint context=${prepared.model.contextLength} target=$target configuredOutputLimit=$configuredOutputLimit"
                val callDiagnostics = mutableListOf<String>()
                val summary = try {
                    recoverCompression(
                        transcript = compressionMessages.last().toText(),
                        contextLength = configuredContextLimit?.let { limit ->
                            // Input-budget cap plus existing output allowance; never cut source evidence.
                            // Reserve framing overhead so dispatch's conservative estimate stays within the cap.
                            val planningLimit = (limit.toLong() + configuredOutputLimit.toLong() - 32L)
                                .coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
                            prepared.model.contextLength.takeIf { it > 0 }?.let { minOf(it, planningLimit) } ?: planningLimit
                        } ?: prepared.model.contextLength,
                        maxOutputTokens = prepared.model.maxOutputTokens,
                        instructionTokens = ContextComposer.estimateTextTokens(instructions) + extraInstructionTokens,
                        estimate = ContextComposer::estimateTextTokens,
                        requestedOutputLimit = configuredOutputLimit,
                        summaryTargetTokens = target,
                    ) { text, output, pass ->
                        // Resolve the actual supported lowest effort within the configured range,
                        // not an unsupported endpoint that would coerce to AUTO (and then the max).
                        val effort = retryEffortRange?.let { range ->
                            val supported = prepared.model.supportedReasoningLevels().filterNot {
                                prepared.model.modelId.contains("deepseek", true) &&
                                    it in setOf(ReasoningLevel.MEDIUM, ReasoningLevel.XHIGH)
                            }
                            range.resolve(
                                if (pass in setOf(CompressionPass.OUTPUT_RETRY, CompressionPass.COMPACT_OUTPUT_RETRY))
                                    range.min else reasoningLevel,
                                supported,
                            )
                        } ?: reasoningLevel
                        val params = compressionTextGenerationParams(
                            prepared.model, conversationId, effort, output,
                        ).copy(
                            providerId = prepared.providerSetting.id,
                            providerName = prepared.providerSetting.name,
                        )
                        val prefix = when (pass) {
                            CompressionPass.SUMMARY -> compressionMessages.first()
                            CompressionPass.FORMAT_RETRY -> UIMessage.system(
                                instructions + "\nThe previous output was incomplete or incorrectly formatted. " +
                                    "Summarize the supplied evidence again in all seven sections, with concise content. " +
                                    "Do not omit headings, invent facts or output a plan."
                            ).copy(isSynthetic = true)
                            CompressionPass.OUTPUT_RETRY -> UIMessage.system(
                                instructions + "\nThe previous response reached its total output allowance. " +
                                    "Write all seven sections, prioritizing durable facts, exact evidence and unfinished work. " +
                                    "Aim for no more than ${minOf(target, 1000, (output / 3).coerceAtLeast(180))} visible summary tokens; " +
                                    "keep any reasoning brief. Return the complete checkpoint only."
                            ).copy(isSynthetic = true)
                            CompressionPass.COMPACT_OUTPUT_RETRY -> UIMessage.system(
                                instructions + "\nOnly condense the attached validated summary; do not reconstruct missing material. " +
                                    "Keep all seven headings, exact durable evidence and unfinished work, with concise body text aiming for $target estimated visible tokens."
                            ).copy(isSynthetic = true)
                            CompressionPass.COMPACT -> UIMessage.system(
                                instructions + "\n仅精简所附摘要。保留七节、重要原话、纠正与未完事项，目标为 $target 个估算可见输出 token。"
                            ).copy(isSynthetic = true)
                        }
                        diagnostic = "preset=$fingerprint call=${++call} pass=$pass " +
                            "inputEstimate=${ContextComposer.estimateTextTokens(prefix.toText()) + ContextComposer.estimateTextTokens(text)} " +
                            "outputLimit=$output requestedEffort=${params.reasoningLevel.name} context=${prepared.model.contextLength} target=$target"
                        runtimeModelExecutor.annotateAttempt(prepared.attempt.id, params, fallbackFrom = prepared.fallbackFromModel,
                            assistantId = assistantId)
                        val dispatched = System.nanoTime()
                        val result = try {
                            prepared.provider.generateText(
                                providerSetting = prepared.providerSetting,
                                messages = listOf(prefix, UIMessage.user(text).copy(isSynthetic = true)),
                                params = params,
                            )
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (failure: Exception) {
                            // Providers can return an error body echoing private text or credentials.
                            // Store a controlled category and HTTP code, not raw request/response bodies.
                            val safeFailure = compressionProviderFailureDetail(failure)
                            callDiagnostics += "call=$call $pass failure=$safeFailure outputLimit=$output"
                            // Preserve local dispatch boundaries and official Flex's own fail-closed guard.
                            if (failure is me.rerere.rikkahub.data.runtime.TaskProfileBoundaryException ||
                                failure is me.rerere.ai.provider.providers.openai.DiscountedProcessingException) throw failure
                            if (compressionDispatchAmbiguous(failure)) throw CompressionUnknownDispatchException(safeFailure)
                            error(safeFailure)
                        } finally {
                            val finished = System.nanoTime()
                            Log.d(TAG, "compression assemblyMs=${(assembled - start) / 1_000_000} " +
                                "routeWaitMs=${(dispatched - waitingSince) / 1_000_000} " +
                                "providerMs=${(finished - dispatched) / 1_000_000} $diagnostic")
                            waitingSince = finished
                        }
                        val receipt = compressionReceiptDiagnostic(result.finishReason, result.usage)
                        diagnostic += " $receipt"
                        callDiagnostics += "call=$call $pass outputLimit=$output $receipt"
                        Log.d(TAG, "compression receipt $diagnostic")
                        val actual = result.model.takeIf {
                            it.isNotBlank() && !result.modelEvidenceSource.isNullOrBlank()
                        }
                        runtimeModelExecutor.recordProviderEvidence(
                            prepared.attempt.id,
                            ModelCallEvidence(
                                providerId = prepared.providerSetting.id.toString(),
                                providerName = prepared.providerSetting.name,
                                configuredModel = prepared.model.modelId,
                                requestedModel = prepared.model.modelId,
                                actualModel = actual,
                                actualModelEvidenceSource = result.modelEvidenceSource.takeIf { actual != null },
                                fallbackFrom = prepared.fallbackFromModel,
                                fallbackTo = prepared.model.modelId.takeIf { prepared.fallbackFromModel != null },
                                attemptId = prepared.attempt.id,
                                responseId = result.id.takeIf(String::isNotBlank),
                                usage = result.usage,
                                timestampEpochMillis = System.currentTimeMillis(),
                            ),
                        )
                        if (compressionOutputInterrupted(result.finishReason, result.usage?.completionTokens, output))
                            throw CompressionOutputInterrupted(diagnostic)
                        check(!compressionUnsuccessfulFinish(result.finishReason)) {
                            "compression_incomplete_response"
                        }
                        result.message.compressionSummaryOrNull() ?: error("compression_tool_response")
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    // Do not erase a typed stop signal when adding bounded diagnostics.
                    if (failure is me.rerere.rikkahub.data.runtime.TaskProfileBoundaryException ||
                        failure is me.rerere.ai.provider.providers.openai.DiscountedProcessingException) throw failure
                    if (failure is CompressionUnknownDispatchException) {
                        throw CompressionUnknownDispatchException(
                            "$diagnostic; calls=${callDiagnostics.joinToString("|").takeLast(1100)}", runtimeCheckpointRef)
                    }
                    // This detail contains only bounded stage/budget metadata and safe failure codes.
                    val detail = if (failure is IllegalStateException && failure.message.orEmpty().startsWith("compression_")) {
                        failure.message.orEmpty()
                    } else compressionProviderFailureDetail(failure)
                    error("$detail ($diagnostic; calls=${callDiagnostics.joinToString("|").takeLast(1100)})")
                }
                check(isStructuredSummary(summary) && isBoundedCompressionSummary(summary)) { "compression_invalid_format" }
                summary
            },
            commit = { summary ->
                val saving = System.nanoTime()
                try {
                    commit(summary)
                } finally {
                    Log.d(TAG, "compression checkpointMs=${(System.nanoTime() - saving) / 1_000_000}")
                }
            },
        )
    }

    /** Assemble the interactive turn, including the selected tools and role configuration. */
    private suspend fun buildStep(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        state: PartnerState,
        onSelected: (StateDelivery) -> Unit,
        processingStatus: MutableStateFlow<String?> = MutableStateFlow(null),
        profile: TaskRequestProfile? = null,
        requestTime: String? = if (turn.assistant.enableTimeReminder) {
            runtimeTimeReminder(messages, turn.assistant.timeReminderIntervalMinutes)
        } else null,
        retain: ((List<UIMessage>, TextGenerationParams) -> Unit)? = null,
    ): StepRequest {
        val assistant = turn.assistant
        val taskProfile = turn.settings.taskModelProfile(assistant.id,
            if (turn.toolRegistry.wake != null) TaskModelKey.BACKGROUND else TaskModelKey.CHAT)
        val replyLimit = listOfNotNull(
            profile?.outputLimit(assistant.maxTokens, turn.model.maxOutputTokens, turn.model.contextLength)
                ?: assistant.maxTokens ?: turn.model.maxOutputTokens,
            taskProfile?.maxOutputTokens,
        ).minOrNull()
        val requestedBudget = if (turn.contextMode == ConversationContextMode.UNLIMITED) {
            turn.model.contextLength.takeIf { it > 0 } ?: (Int.MAX_VALUE / 16)
        } else {
            manualContextBudget(turn.windowTokenBudget, assistant.contextTokenBudgetOverride)
                ?: assistant.contextTokenBudget
        }
        val hardBudget = availableContextTokens(requestedBudget, turn.model.contextLength, replyLimit)
        val totalBudget = minOf(
            hardBudget, taskProfile?.contextTokens ?: hardBudget,
            if (turn.contextMode == ConversationContextMode.UNLIMITED) hardBudget else profile?.contextTokens ?: hardBudget,
        )
        // A deleted checkpoint must never hide the still-visible raw primary history.
        val liveMessages = messages.withoutPermanentlyDeleted()
        val lastUser = liveMessages.indexOfLast { it.role == MessageRole.USER }
        val modelHistory = liveMessages
            .mapIndexed { index, message ->
                message.asModelHistoryVersion().normalizeGitHubArchiveMarkdownEnvelope()
                    .projectPartnerReads(if (index > lastUser && lastUser >= 0) state.current else "[]")
                    .projectToolResults()
            }
            .withContinuationHint()
        val currentQuery = modelHistory.lastOrNull { it.role == MessageRole.USER }?.toText().orEmpty()
        val activeToolNames = modelHistory.activeTurnToolNames()
        val liveSettings = settingsStore.awaitLoaded()
        val latest = liveSettings.contextFor(assistant.id)
        val configuration = turn.settings.contextFor(assistant.id).forRequest(latest)
        val liveRecall = liveSettings.assistants.firstOrNull { it.id == assistant.id }
        // A passive recall was selected under the turn's snapshot. A change in
        // settings or library invalidates the selection; the next turn recomputes it.
        val liveRecallValid = permitsCapturedRecall(assistant, liveRecall, latest.minimalMode || configuration.minimalMode)
        val liveRecallBudget = liveRecall?.takeIf {
            liveRecallValid && it.recallPolicy.current.includeSegments
        }?.let { it.recallPolicy.current.budget(it.contextRecallTokenBudget) } ?: 0
        val slotEnvironment = ContextSlotEnvironment(
            assistantId = assistant.id.toString(),
            conversationId = turn.conversationId.toString(),
            projectId = turn.projectContext?.projectId,
            modeIds = assistant.modeInjectionIds.mapTo(linkedSetOf()) { it.toString() },
            providerId = turn.providerSetting.id.toString(),
            modelId = turn.model.modelId,
            activeToolNames = activeToolNames,
            memoryRecallHappened = liveRecallValid && (
                turn.archiveRecall.isNotEmpty() ||
                    turn.passiveSurface?.injectedContent?.isNotBlank() == true ||
                    turn.passiveSurface?.candidates?.any { it.injected } == true
                ),
        )
        val effectiveSlots = configuration.effectiveSlots(slotEnvironment)
        consumeOneRequestSlots(turn, modelHistory, effectiveSlots)
        fun activeSlot(id: String) = effectiveSlots.firstOrNull { it.id == id }
        fun ContextLayer.configured(id: String) = withSlot(activeSlot(id))
        // The clock tool is opt-in through the user's existing local tool setting. It must
        // be genuinely available in this request with the unedited runtime slot; otherwise
        // retain the fresh clock path. Never restore revoked tool access for caching.
        val liveClockEnabled = liveRecall?.localTools?.contains(LocalToolOption.TimeInfo) == true
        val clockTool = turn.toolRegistry.tools.singleOrNull { it.name == "get_time_info" }
        val anchoredRuntime = effectiveSlots.any { it.insertionPoint in setOf(ContextInsertionPoint.BEFORE_RUNTIME, ContextInsertionPoint.AFTER_RUNTIME) }
        val timeEnabled = liveRecall?.enableTimeReminder == true
        val onDemandClock = timeEnabled && liveClockEnabled && turn.toolRegistry.wake == null &&
            turn.model.abilities.contains(ModelAbility.TOOL) &&
            "get_time_info" in turn.toolRegistry.alwaysAvailable &&
            clockTool != null && runCatching { !clockTool.needsApproval(kotlinx.serialization.json.JsonObject(emptyMap())) }.getOrDefault(false) &&
            activeSlot("tool_contract")?.enabled == true &&
            defaultRuntimeAnchor(activeSlot("runtime_state"), anchoredRuntime)
        val requestTools = turn.toolRegistry.tools.filter { it.name != "get_time_info" || liveClockEnabled }
        val history = ContextComposer.historyLayers(
            messages = if (onDemandClock) modelHistory.withStableSentTimes() else modelHistory,
            minimumRecentTurns = assistant.contextMinimumRecentTurns,
            conversationId = turn.conversationId.toString(),
        )

        val coreIdentitySlot = activeSlot("core_identity")
        val coreIdentityText = (
            coreIdentitySlot?.content?.takeIf(String::isNotBlank) ?: assistant.systemPrompt
            ).limitContextSlot(coreIdentitySlot?.contentLimitTokens())
        val coreIdentityMessage = coreIdentityText.takeIf(String::isNotBlank)?.let {
            UIMessage.system(it).copy(isSynthetic = true)
        }
        val coreIdentity = ContextLayer(
            kind = ContextLayerKind.CORE_IDENTITY,
            source = "assistant.systemPrompt",
            selectionReason = "active assistant identity",
            enabled = coreIdentityMessage != null,
            items = coreIdentityMessage?.let { message ->
                listOf(
                    ContextComposer.item(
                        id = "core-identity:${assistant.id}",
                        layer = ContextLayerKind.CORE_IDENTITY,
                        contentKind = ContextContentKind.RULE,
                        source = "assistant_system_prompt",
                        selectionReason = "active assistant identity",
                        provenance = ContextProvenance("assistant", assistant.id.toString()),
                        messages = listOf(message),
                    )
                )
            }.orEmpty(),
        ).configured("core_identity")

        val coreBondSlot = activeSlot("core_bond")
        val coreBondText = (
            coreBondSlot?.content?.takeIf(String::isNotBlank) ?: turn.currentSharedState
            ).limitContextSlot(coreBondSlot?.contentLimitTokens())
        val bondMessage = coreBondText.takeIf(String::isNotBlank)?.let {
            UIMessage.system("<core_bond_state>\n$it\n</core_bond_state>").copy(isSynthetic = true)
        }
        val coreBond = ContextLayer(
            kind = ContextLayerKind.CORE_BOND,
            source = "shared_state",
            selectionReason = "active durable relationship state",
            enabled = bondMessage != null,
            items = bondMessage?.let { message ->
                listOf(
                    ContextComposer.item(
                        id = "core-bond:${assistant.id}",
                        layer = ContextLayerKind.CORE_BOND,
                        contentKind = ContextContentKind.SUMMARY,
                        source = "shared_state",
                        content = coreBondText,
                        selectionReason = "active durable relationship state",
                        provenance = ContextProvenance("shared_state", assistant.id.toString()),
                        messages = listOf(message),
                    )
                )
            }.orEmpty(),
        ).configured("core_bond")

        // When the user withdraws permission during a tool continuation, never retain
        // old legacy evidence for caching. Core identity and explicit style remain independent.
        val profileFile = turn.memories.firstOrNull { it.path == MemoryFile.PROFILE_PATH }
            ?.takeIf { activeSlot("user_profile") != null }
        val profileExcerpt = profileFile?.pinnedChatExcerpt(liveRecallBudget,
            activeSlot("user_profile")?.contentLimitTokens(), "user_profile")
        val userProfile = ContextLayer(
            kind = ContextLayerKind.USER_PROFILE,
            source = "memory/profile.md",
            selectionReason = "persisted user profile",
            enabled = assistant.enableMemory && profileExcerpt != null,
            items = profileFile?.takeIf { assistant.enableMemory && profileExcerpt != null }?.let { file ->
                val excerpt = requireNotNull(profileExcerpt)
                val prompt = "<user_profile>\n${excerpt.content}\n</user_profile>"
                listOf(
                    ContextComposer.item(
                        id = "user-profile:${file.version}",
                        layer = ContextLayerKind.USER_PROFILE,
                        contentKind = ContextContentKind.SUMMARY,
                        source = "memory_file",
                        content = excerpt.content,
                        trimmedFromTokens = excerpt.trimmedFromTokens,
                        sourceTimestamp = file.updatedAt,
                        selectionReason = "authorized bounded persisted user profile",
                        provenance = ContextProvenance(
                            sourceType = "memory_file",
                            sourceId = file.path,
                            fileRef = "${assistant.memoryId}|${file.path}",
                        ),
                        messages = listOf(UIMessage.system(prompt).copy(isSynthetic = true)),
                    )
                )
            }.orEmpty(),
        ).let { layer ->
            val slot = activeSlot("user_profile")
            layer.copy(items = layer.items.map { it.defaultDynamicEvidence(slot) }).withSlot(slot)
        }

        val preferencesFile = turn.memories.firstOrNull { it.path == MemoryFile.PREFERENCES_PATH }
        val styleItems = buildList {
            add(
                ContextComposer.item(
                    id = "style-profile:${assistant.id}",
                    layer = ContextLayerKind.STYLE_PROFILE,
                    contentKind = ContextContentKind.RULE,
                    source = "resolved_style_profile",
                    selectionReason = "user default → conversation → project → current task override",
                    provenance = ContextProvenance("style_profile", assistant.id.toString()),
                    messages = listOf(
                        UIMessage.system(turn.resolvedStyleProfile.asContextText()).copy(isSynthetic = true)
                    ),
                )
            )
            preferencesFile?.takeIf { assistant.enableMemory && activeSlot("style_profile") != null }?.let { file ->
                val excerpt = file.pinnedChatExcerpt(liveRecallBudget,
                    activeSlot("style_profile")?.contentLimitTokens(), "style_preferences")
                    ?: return@let
                add(
                    ContextComposer.item(
                        id = "style-preferences:${file.version}",
                        layer = ContextLayerKind.STYLE_PROFILE,
                        contentKind = ContextContentKind.SUMMARY,
                        source = "memory/preferences.md",
                        content = excerpt.content,
                        trimmedFromTokens = excerpt.trimmedFromTokens,
                        sourceTimestamp = file.updatedAt,
                        selectionReason = "authorized bounded persisted expression preferences",
                        provenance = ContextProvenance(
                            sourceType = "memory_file",
                            sourceId = file.path,
                            fileRef = "${assistant.memoryId}|${file.path}",
                        ),
                        messages = listOf(
                            UIMessage.system("<style_preferences>\n${excerpt.content}\n</style_preferences>")
                                .copy(isSynthetic = true)
                        ),
                        insertionOrder = 1,
                    )
                )
            }
            val display = turn.settings.displaySetting
            messageBreakContract(display.assistantMessageBreakMode, display.messageBreakMaxSegments)?.let { contract ->
                add(
                    ContextComposer.item(
                        id = "style-message-break",
                        layer = ContextLayerKind.STYLE_PROFILE,
                        contentKind = ContextContentKind.RULE,
                        source = "display_settings",
                        selectionReason = "enabled response segmentation contract",
                        provenance = ContextProvenance("settings", "message_break_contract"),
                        messages = listOf(UIMessage.system(contract).copy(isSynthetic = true)),
                        insertionOrder = 2,
                    )
                )
            }
        }
        val styleProfile = ContextLayer(
            kind = ContextLayerKind.STYLE_PROFILE,
            source = "style_profile",
            selectionReason = "presentation only; never changes facts, permissions or memory",
            items = styleItems.map { item ->
                // Presentation settings are stable native rules. Only the optional,
                // authorized legacy memory file is evidence and moves out of the prefix.
                if (item.provenance.sourceType == "memory_file") item.defaultDynamicEvidence(activeSlot("style_profile"))
                else item
            },
        ).configured("style_profile")

        val activeProjectContext = turn.projectContext
        var activeAdultMode = false
        val projectItems = buildList {
            if (assistant.allowConversationSystemPrompt && !turn.conversationSystemPrompt.isNullOrBlank()) {
                add(
                    ContextComposer.item(
                        id = "project:conversation-system",
                        layer = ContextLayerKind.PROJECT_CONTEXT,
                        contentKind = ContextContentKind.RULE,
                        source = "conversation.customSystemPrompt",
                        selectionReason = "conversation-scoped project rule",
                        provenance = ContextProvenance(
                            sourceType = "conversation",
                            sourceId = turn.conversationId.toString(),
                            conversationId = turn.conversationId.toString(),
                        ),
                        messages = listOf(UIMessage.system(turn.conversationSystemPrompt).copy(isSynthetic = true)),
                        insertionOrder = size,
                    )
                )
            }
            if (activeProjectContext != null) {
                addAll(activeProjectContext.projectItems(turn.conversationId.toString(), size))
            }
            collectInjections(
                messages = modelHistory,
                assistant = assistant,
                modeInjections = turn.settings.modeInjections,
                lorebooks = turn.settings.lorebooks,
            ).forEach { injection ->
                val slotId = "prompt-injection:${injection.id}"
                val hasStoredSlot = configuration.slots.any { it.id == slotId }
                val storedSlot = activeSlot(slotId)
                val configuredContent = (
                    storedSlot?.content?.takeIf(String::isNotBlank) ?: injection.content
                    ).limitContextSlot(storedSlot?.contentLimitTokens())
                // Once materialized, scope/activation/preset resolution owns whether this source is present.
                // A legacy source without a stored Slot keeps its existing behaviour until the user saves it.
                val configuredEnabled = if (hasStoredSlot) storedSlot?.enabled == true else true
                if (configuredEnabled && configuredContent.isNotBlank()) {
                    if (injection is me.rerere.rikkahub.data.model.PromptInjection.ModeInjection &&
                        isAdultFictionMode(injection.name, configuredContent)) activeAdultMode = true
                    add(
                        ContextComposer.item(
                            id = "project-injection:${injection.id}",
                            layer = ContextLayerKind.PROJECT_CONTEXT,
                            contentKind = ContextContentKind.RULE,
                            source = "prompt_injection",
                            selectionReason = "active ${injection.position.name.lowercase()} injection",
                            provenance = ContextProvenance("prompt_injection", injection.id.toString()),
                            content = configuredContent,
                            messages = listOf(UIMessage.system(configuredContent).copy(isSynthetic = true)),
                            priority = storedSlot?.dropPriority ?: (
                                ContextLayerKind.PROJECT_CONTEXT.retentionPriority + injection.priority.coerceIn(-40, 40)
                            ),
                            insertionOrder = storedSlot?.order ?: size,
                            slotId = slotId,
                            insertionPoint = storedSlot?.insertionPoint ?: injection.position.toContextInsertionPoint(),
                            mappedRole = storedSlot?.role ?: injection.role.toContextSlotRole(),
                            scope = storedSlot?.scope?.toString() ?: "assistant:${assistant.id}",
                            depth = storedSlot?.depth ?: injection.injectDepth,
                            cachePolicy = storedSlot?.cachePolicy ?: ContextCachePolicy.FOLLOW_PROVIDER,
                        )
                    )
                }
            }
            workspaceContextPrompt(turn, processingStatus)?.let { workspacePrompt ->
                add(
                    ContextComposer.item(
                        id = "project-workspace:${assistant.workspaceId}",
                        layer = ContextLayerKind.PROJECT_CONTEXT,
                        contentKind = ContextContentKind.RAW,
                        source = "workspace_runtime",
                        selectionReason = "active workspace contract and scoped AGENTS.md",
                        provenance = ContextProvenance(
                            sourceType = "workspace",
                            sourceId = assistant.workspaceId.toString(),
                        ),
                        messages = listOf(UIMessage.system(workspacePrompt).copy(isSynthetic = true)),
                        insertionOrder = size,
                    )
                )
            }
        }
        val projectContext = ContextLayer(
            kind = ContextLayerKind.PROJECT_CONTEXT,
            source = "conversation_project_scope",
            selectionReason = "rules active only inside this conversation/project",
            enabled = projectItems.isNotEmpty(),
            items = projectItems,
        ).configured("project_context")

        val customSlotItems = effectiveSlots
            .filter { it.sourceType == ContextSlotSourceType.CUSTOM_PROMPT && it.content.isNotBlank() }
            .map { slot ->
                val originalTokens = ContextComposer.estimateTextTokens(slot.content)
                val limitedContent = slot.content.limitContextSlot(slot.contentLimitTokens())
                ContextComposer.item(
                    id = "context-slot:${slot.id}",
                    layer = ContextLayerKind.CUSTOM_PROMPT,
                    contentKind = ContextContentKind.RULE,
                    source = "context_slot",
                    content = limitedContent,
                    selectionReason = "runtime Context Slot; scope and activation matched",
                    provenance = ContextProvenance("context_slot", slot.id),
                    messages = listOf(
                        UIMessage(
                            role = slot.role.toMessageRole(),
                            parts = listOf(UIMessagePart.Text(limitedContent)),
                            isSynthetic = true,
                        )
                    ),
                    priority = slot.dropPriority,
                    insertionOrder = slot.order,
                    required = slot.locked,
                    slotId = slot.id,
                    insertionPoint = slot.insertionPoint,
                    mappedRole = slot.role,
                    scope = slot.scope.toString(),
                    depth = slot.depth,
                    cachePolicy = slot.cachePolicy,
                    trimmedFromTokens = originalTokens.takeIf {
                        it > ContextComposer.estimateTextTokens(
                            limitedContent
                        )
                    },
                )
            }
        val customPrompts = ContextLayer(
            kind = ContextLayerKind.CUSTOM_PROMPT,
            source = "runtime_context_slots",
            selectionReason = "editable runtime Prompt Slots",
            insertionOrder = customSlotItems.minOfOrNull(ContextItem::insertionOrder)
                ?: ContextLayerKind.CUSTOM_PROMPT.insertionOrder,
            enabled = customSlotItems.isNotEmpty(),
            items = customSlotItems,
        )

        val focus = RecallIntent(turn.recallQuery)
        val overview = if (!focus.quiet && !focus.short && liveRecallBudget > 0 && assistant.recallPolicy.current.includeSegments &&
            assistant.enableMemory && activeSlot("memory_summary") != null) {
            buildLongTermMemorySummary(
                turn.memories, assistant.id.toString(), turn.conversationId.toString(),
                turn.projectContext?.projectId, assistant.recallPolicy.current.includeSegments,
            )
        } else null
        val decision = turn.decision.takeIf {
            liveRecallBudget > 0 && activeSlot("memory_summary")?.let { slot -> slot.contentLimitTokens() != 0 } == true && it.isNotBlank()
        }
        val wake = if (assistant.enableMemory && !focus.declinesMemory && !configuration.minimalMode &&
            assistant.recallPolicy.current.includeSegments && liveRecallBudget > 0 &&
            turn.projectContext == null && activeSlot("memory_summary")?.contentLimitTokens() != 0 &&
            activeSlot("memory_summary") != null) chatToolFactory.wakeNotes(assistant.id, turn.conversationId, liveMessages.lastOrNull { it.isContextCheckpoint }?.id?.toString() ?: turn.contextSegmentId) else ""
        val longTermSummary = memorySummaryForRequest(decision, overview, wake,
            assistant.id.toString(), assistant.memoryId, activeSlot("memory_summary"))

        val retrievedItems = buildList {
            if (!liveRecallValid) return@buildList
            val selected = turn.passiveSurface?.candidates.orEmpty().filter { it.injected }
            val surfaced = selected.filterNot { it.galaxyLedger != null && it.atom.repeatsDecision(decision) }
            val sources = selected.map { it.atom.sourceRef.orEmpty().substringBefore('#') }.toSet()
            addAll(turn.archiveRecall.filter { raw ->
                raw.provenance.conversationId !in sources &&
                    selected.none { sameRecallEvidence(it.atom.statement, raw.content) }
            }.distinctBy { it.content.trim().lowercase() }
                .take((minOf(focus.limit, assistant.recallPolicy.current.topK ?: Int.MAX_VALUE) - surfaced.size).coerceAtLeast(0)))
            if (assistant.enableMemory && (turn.atomicMemoryActive || surfaced.isNotEmpty())) {
                if (selected.isEmpty()) {
                    val cachedSurface = turn.passiveSurface?.injectedContent.orEmpty()
                    if (cachedSurface.isNotBlank()) {
                        add(
                            ContextComposer.item(
                                id = "atomic-recall:${turn.passiveSurface?.traceId}",
                                layer = ContextLayerKind.RETRIEVED_EVIDENCE,
                                contentKind = ContextContentKind.SUMMARY,
                                source = "memory_atom_recall",
                                selectionReason = "persisted deterministic atom surface; raw archive outranks summaries",
                                provenance = ContextProvenance(
                                    sourceType = "memory_recall_trace",
                                    sourceId = turn.passiveSurface?.traceId ?: assistant.memoryId,
                                ),
                                messages = listOf(
                                    UIMessage.system(buildAtomicMemoryPrompt(cachedSurface)).copy(isSynthetic = true)
                                ),
                                priority = ContextLayerKind.RETRIEVED_EVIDENCE.retentionPriority - 40,
                                insertionOrder = size,
                            )
                        )
                    }
                } else if (surfaced.isNotEmpty()) {
                    add(
                        ContextComposer.item(
                            id = "atomic-contract:${turn.passiveSurface?.traceId}",
                            layer = ContextLayerKind.RETRIEVED_EVIDENCE,
                            contentKind = ContextContentKind.RULE,
                            source = "memory_atom_contract",
                            selectionReason = "atom evidence handling contract",
                            provenance = ContextProvenance(
                                sourceType = "memory_recall_trace",
                                sourceId = turn.passiveSurface?.traceId ?: assistant.memoryId,
                            ),
                            messages = listOf(
                                UIMessage.system(ATOMIC_EVIDENCE_CONTRACT).copy(isSynthetic = true)
                            ),
                            priority = ContextLayerKind.RETRIEVED_EVIDENCE.retentionPriority - 50,
                            insertionOrder = size,
                        )
                    )
                    surfaced.forEach { candidate ->
                        val atom = candidate.atom
                        val sourceRef = atom.sourceRef.orEmpty()
                        val chatConversationId = sourceRef.substringBefore('#').takeIf {
                            atom.sourceKind == AtomicMemoryRepository.CHAT_SOURCE && it.isNotBlank()
                        }
                        val chatMessageId = sourceRef.substringAfter('#', "").takeIf(String::isNotBlank)
                        val fileRef = atom.sourceRef?.takeIf {
                            atom.sourceKind == AtomicMemoryRepository.MARKDOWN_SOURCE
                        }?.let { "${assistant.memoryId}|$it" }
                        add(
                            ContextComposer.item(
                                id = "atomic:${turn.passiveSurface?.traceId}:${atom.id}",
                                content = atom.statement,
                                sourceTimestamp = atom.updatedAt,
                                layer = ContextLayerKind.RETRIEVED_EVIDENCE,
                                contentKind = ContextContentKind.SUMMARY,
                                source = if (candidate.galaxyLedger == null) "memory_atom_recall" else "galaxy_ledger_recall",
                                selectionReason = (candidate.galaxyLedger?.let { "星系账本 · $it" } ?: "当前意图匹配") +
                                    " · " + recallAuthority(atom.sourceSummary) + " · " + candidate.totalScore +
                                    (candidate.semanticScore?.let { " · 语义向量 " + "%.3f".format(java.util.Locale.ROOT, it) }.orEmpty()),
                                provenance = ContextProvenance(
                                    sourceType = "memory_atom",
                                    sourceId = atom.id,
                                    conversationId = chatConversationId,
                                    messageId = chatMessageId,
                                    fileRef = fileRef,
                                ),
                                messages = listOf(
                                    UIMessage.system(candidate.recallMessage())
                                        .copy(isSynthetic = true)
                                ),
                                priority = ContextLayerKind.RETRIEVED_EVIDENCE.retentionPriority - 40 +
                                    (candidate.totalScore.coerceIn(0.0, 1.0) * 40).toInt(),
                                insertionOrder = size,
                                relevance = candidate.totalScore.toFloat(),
                            )
                        )
                    }
                }
            }
        }
        val recallLimit = minOf(
            focus.budget,
            assistant.recallPolicy.current.budget(assistant.contextRecallTokenBudget),
            profile?.recallTokens ?: Int.MAX_VALUE
        )
        val retrievedEvidence = ContextLayer(
            kind = ContextLayerKind.RETRIEVED_EVIDENCE,
            source = "archive_and_memory_recall",
            selectionReason = "mechanical recall → rank → budget; verbatim archive retained",
            enabled = retrievedItems.isNotEmpty(),
            tokenBudget = recallLimit,
            items = retrievedItems.map { item ->
                val preferred = when (assistant.recallPolicy.current.evidencePreference) {
                    me.rerere.rikkahub.data.model.EvidencePreference.RAW -> item.contentKind == ContextContentKind.RAW
                    me.rerere.rikkahub.data.model.EvidencePreference.SUMMARY -> item.contentKind ==
                        ContextContentKind.SUMMARY
                    me.rerere.rikkahub.data.model.EvidencePreference.BALANCED -> false
                }
                if (preferred) item.copy(priority = item.priority + 120) else item
            },
        ).configured("retrieved_memory").let { layer ->
            layer.copy(tokenBudget = minOf(layer.tokenBudget ?: recallLimit, recallLimit))
        }

        val usedToolNames = activeToolNames
        val toolItems = requestTools.mapIndexed { index, tool ->
            val prompt = tool.systemPrompt(turn.model, modelHistory).trim()
            val schemaText = buildString {
                append(tool.name)
                append('\n')
                append(tool.description)
                append('\n')
                append(runCatching { tool.parameters()?.toString().orEmpty() }.getOrDefault(""))
            }
            val alwaysAvailable = tool.name in turn.toolRegistry.alwaysAvailable
            val relevance = toolRelevance(tool, currentQuery, turn.projectContext != null)
            ContextComposer.item(
                id = "tool:${tool.name}",
                semanticKey = "tool:${tool.name}",
                content = schemaText + "\n" + prompt,
                layer = ContextLayerKind.TOOL_CONTRACT,
                contentKind = ContextContentKind.TOOL,
                source = "active_tool_registry",
                selectionReason = when {
                    tool.name in usedToolNames -> "tool already used in the active turn"
                    alwaysAvailable -> "enabled native chat capability"
                    relevance > 0f -> "tool capability matches the current task"
                    else -> "no current-task capability match"
                },
                provenance = ContextProvenance("tool", tool.name),
                messages = prompt.takeIf(String::isNotBlank)?.let {
                    listOf(UIMessage.system(it).copy(isSynthetic = true))
                }.orEmpty(),
                priority = ContextLayerKind.TOOL_CONTRACT.retentionPriority + (relevance * 100).toInt(),
                insertionOrder = index,
                relevance = relevance,
                required = alwaysAvailable || tool.name in usedToolNames,
                enabled = alwaysAvailable || tool.name in usedToolNames || relevance > 0f,
                estimatedTokens = ContextComposer.estimateTextTokens(schemaText) +
                    ContextComposer.estimateTextTokens(prompt) + 8,
            )
        }
        val toolSlot = activeSlot("tool_contract")
        val toolWorkflowItems = requestTools.mapIndexedNotNull { index, tool ->
            // A hint cannot introduce or retain a tool that would not actually be dispatched.
            if (tool.name !in turn.toolRegistry.alwaysAvailable && tool.name !in usedToolNames) {
                return@mapIndexedNotNull null
            }
            tool.workflowContextItem(modelHistory, toolSlot, toolItems.size + index)
        }
        val toolContract = ContextLayer(
            kind = ContextLayerKind.TOOL_CONTRACT,
            source = "active_tool_registry",
            selectionReason = "assistant/model/workspace scoped tools ranked for this task",
            enabled = toolItems.isNotEmpty(),
            tokenBudget = (totalBudget / 4).coerceIn(2_000, 16_000),
            items = toolItems + toolWorkflowItems,
        ).withSlot(toolSlot).let { layer ->
            if (profile?.toolTokens ==
                null) {
                layer
            } else {
                layer.copy(tokenBudget = minOf(profile.toolTokens, layer.tokenBudget ?: Int.MAX_VALUE))
            }
        }

        val runtimeDirectory = turn.toolRegistry.tools.any { it.name == "infoset_tool_directory" }
        fun runtimeGuidance(hint: String?): String? = if (onDemandClock)
            listOfNotNull(hint, ON_DEMAND_CLOCK_GUIDANCE).joinToString("\n") else hint
        // With the real directory available, all interaction-result guidance can be
        // expressed as an invariant conditional; do not repeatedly move user-specific
        // guidance before the previous cache boundary. Non-directory catalog guidance
        // still follows the existing query-specific path.
        val genericUi = if (turn.toolRegistry.wake == null)
            me.rerere.rikkahub.data.ai.intelligent.uiHint(runtimeDirectory, "") else null
        val stableDirectoryUi = if (onDemandClock && runtimeDirectory)
            listOfNotNull(genericUi, "If the latest message starts with 交互结果, " +
                me.rerere.rikkahub.data.ai.intelligent.uiHint(true, "交互结果\n")).joinToString("\n") else genericUi
        val genericRuntimeHint = runtimeGuidance(stableDirectoryUi)
        val currentRuntimeHint = runtimeGuidance(if (onDemandClock && runtimeDirectory) stableDirectoryUi
            else if (turn.toolRegistry.wake == null)
                me.rerere.rikkahub.data.ai.intelligent.uiHint(runtimeDirectory, currentQuery) else null)
        val runtimePrompts = runtimePromptItems(
            turn.providerSetting.name, turn.model.modelId, turn.contextSegmentId, turn.model.id.toString(),
            genericRuntimeHint, currentRuntimeHint,
            if (!timeEnabled || onDemandClock) null else requestTime ?: runtimeTimeReminder(messages, liveRecall?.timeReminderIntervalMinutes ?: assistant.timeReminderIntervalMinutes),
            activeSlot("runtime_state"), anchoredRuntime,
        )
        val eventBudget = listOfNotNull(
            coreBondSlot?.contentLimitTokens(),
            activeSlot("runtime_state")?.contentLimitTokens()?.let { it - 8 },
            (totalBudget / 8).coerceIn(256, 1600),
        ).minOrNull() ?: 1600
        val events = state.fitting(eventBudget) { ContextComposer.estimateTextTokens(it) }
        val runtimeState = ContextLayer(
            kind = ContextLayerKind.RUNTIME_STATE,
            source = "request_runtime",
            selectionReason = "ephemeral request state; excluded from durable memory",
            items = listOfNotNull(
                pendingStateItem(coreBondSlot, events),
                liveSharedStateItem(coreBondSlot, state.selfContext, turn.contextSegmentId),
            ) + runtimePrompts,
        ).configured("runtime_state")

        val checkpoint = history.checkpoint.configured("checkpoint")
        val recentRaw = history.recentRaw.configured("recent_raw")
        val currentUserMessage = history.currentUserMessage.configured("current_user_message").copy(
            enabled = true,
            items = history.currentUserMessage.items.map { it.copy(required = true, enabled = true, priority = Int.MAX_VALUE) },
            insertionOrder = ContextLayerKind.CURRENT_USER_MESSAGE.insertionOrder,
        )

        val compiled = timedToolStage(ToolTiming.Stage.COMPILE) {
            ContextComposer.compile(
                layers = listOf(
                    coreIdentity,
                    coreBond,
                    userProfile,
                    styleProfile,
                    permissionLayer(me.rerere.rikkahub.data.runtime.TaskContextPolicy.CHAT,
                        activeProjectContext, activeAdultMode, activeSlot(PERMISSION_SLOT), activeSlot("project_context") != null),
                    customPrompts,
                    projectContext,
                    longTermSummary,
                    retrievedEvidence,
                    checkpoint,
                    recentRaw,
                    toolContract,
                    runtimeState,
                    currentUserMessage,
                ),
                totalTokenBudget = totalBudget,
            )
        }
        val selectedToolNames = compiled.selectedItems
            .filter { it.layer == ContextLayerKind.TOOL_CONTRACT && it.contentKind == ContextContentKind.TOOL }
            .mapTo(linkedSetOf()) { it.provenance.sourceId }
        val selectedTools = requestTools.filter { it.name in selectedToolNames }
        val projection = ContextProviderAdapter.project(
            compiled = compiled,
            provider = turn.providerSetting,
            selectedToolNames = selectedToolNames,
            explicitCacheModelId = turn.model.modelId.takeUnless {
                (assistant.customBodies + turn.model.customBodies).any { body ->
                    body.key in setOf("model", "input", "instructions", "previous_response_id", "conversation")
                }
            },
        )
        Log.d(
            TAG,
            "Context Composer v2: ${compiled.layers.map {
                it.kind to it.items.sumOf(
                    ContextItem::estimatedTokens
                )
            }}, " +
                "dropped=${compiled.droppedCandidates.size}, total=${compiled.estimatedTokens}/${compiled.tokenBudget}",
        )
        val requestMessages = transformProjection(projection.messages, turn, processingStatus)
        val params = TextGenerationParams(
            model = turn.model,
            temperature = assistant.temperature,
            topP = assistant.topP,
            // 旧 Assistant maxTokens 先兼容；新设置从 Provider/Model 高级页覆盖
            maxTokens = replyLimit,
            tools = selectedTools,
            reasoningLevel = turn.model.coerceReasoningLevel(profile?.reasoning ?: assistant.reasoningLevel),
            customHeaders = buildList {
                addAll(assistant.customHeaders)
                addAll(turn.model.customHeaders)
            },
            customBody = buildList {
                addAll(assistant.customBodies)
                addAll(turn.model.customBodies)
            },
            sessionId = turn.conversationId.toString(),
            providerId = turn.providerSetting.id,
            providerName = turn.providerSetting.name,
            contextSegmentId = turn.contextSegmentId,
            promptCacheAuthorizationVersion = if (selectedTools.isEmpty() && compiled.selectedItems.filter {
                    it.authority() in setOf(ContextSlotRole.SYSTEM, ContextSlotRole.DEVELOPER)
                }.all { it.source in setOf("assistant_system_prompt", "shared_state", "resolved_style_profile", "display_settings") }) {
                chatCacheAuthorizationVersion(turn.settings, assistant, configuration, turn.conversationId,
                    turn.contextSegmentId, turn.currentSharedState, turn.conversationSystemPrompt,
                    turn.workspaceCwd, turn.projectContext)
            } else null,
            contextBlocks = compiled.toSnapshots(projection.mappings),
        )
        // A muted, budget-dropped or transformed-away event remains pending.
        events.delivery?.let { batch ->
            if (compiled.selectedItems.any { it.id == "aire-state:" + batch.batchId } &&
                requestMessages.any { message -> message.parts.any { it is UIMessagePart.Text && events.context in it.text } }
            ) onSelected(batch)
        }
        retain?.invoke(projection.messages, params)
        return StepRequest(requestMessages, params, toolSelectionApplied = true)
    }

    private suspend fun transformProjection(
        projected: List<UIMessage>,
        turn: ChatTurnContext,
        processingStatus: MutableStateFlow<String?>,
    ) = projected.transforms(
            transformers = projectionTransformers,
            context = context,
            model = turn.model,
            assistant = turn.assistant,
            settings = turn.settings,
            processingStatus = processingStatus,
            workspaceCwd = turn.workspaceCwd,
        ).expandNotices().projectRepeatedResults()

    /**
     * A once-scoped slot belongs to the current user turn. The immutable turn snapshot keeps it
     * active across tool steps/retries; the persisted switch is cleared for the following turn.
     */
    private suspend fun consumeOneRequestSlots(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        effectiveSlots: List<ContextSlot>,
    ) {
        val onceIds = effectiveSlots.filter { it.scope.once && it.enabled && !it.locked }.map(ContextSlot::id)
        if (onceIds.isEmpty()) return
        val turnKey = messages.lastOrNull { it.role == MessageRole.USER }?.id?.toString()
            ?: "${turn.conversationId}:${turn.contextSegmentId}"
        val newlyConsumed = onceIds.filter { consumedOnceSlots.add("$turnKey:$it") }
        if (newlyConsumed.isEmpty()) return
        if (consumedOnceSlots.size > 2_048) consumedOnceSlots.clear()
        settingsStore.update { settings ->
            val owner = turn.assistant.id
            val current = settings.contextFor(owner)
            fun write(contextConfiguration: ContextConfiguration) =
                if (owner.toString() in settings.assistantContexts) settings.saveContextFor(owner, contextConfiguration)
                else settings.copy(contextConfiguration = contextConfiguration)
            val existing = current.slots.associateBy(ContextSlot::id)
            val applicable = newlyConsumed.filter { id -> existing[id]?.scope?.once == true }
            if (applicable.isEmpty()) {
                settings
            } else {
                write(
                    contextConfiguration = current.changed(
                        actor = "runtime",
                        reason = "临时一次请求 Slot 已使用",
                        source = "one_request_scope",
                    ) { config ->
                        config.copy(slots = config.slots.map { slot ->
                            if (slot.id in applicable) {
                                slot.copy(
                                    enabled = false,
                                    scope = slot.scope.copy(once = false),
                                    updatedAt = System.currentTimeMillis(),
                                    version = slot.version + 1,
                                )
                            } else {
                                slot
                            }
                        })
                    }
                )
            }
        }
    }

    private suspend fun workspaceContextPrompt(
        turn: ChatTurnContext,
        processingStatus: MutableStateFlow<String?>,
    ): String? {
        val projected = listOf(UIMessage.system("").copy(isSynthetic = true)).transforms(
            transformers = listOf(workspaceContextTransformer),
            context = context,
            model = turn.model,
            assistant = turn.assistant,
            settings = turn.settings,
            processingStatus = processingStatus,
            workspaceCwd = turn.workspaceCwd,
        )
        return projected
            .flatMap(UIMessage::parts)
            .filterIsInstance<UIMessagePart.Text>()
            .joinToString("\n") { it.text }
            .trim()
            .takeIf(String::isNotBlank)
    }
}

/** The inbox is independent of a custom bond text. Never truncate a notification and then receipt it. */
internal fun pendingStateItem(slot: ContextSlot?, state: PartnerState): ContextItem? {
    val batch = state.delivery ?: return null
    if (slot == null || !slot.enabled) return null
    val limit = slot.contentLimitTokens()
    if (limit != null && ContextComposer.estimateTextTokens(state.context) > limit) return null
    return ContextComposer.item(
        id = "aire-state:" + batch.batchId,
        layer = ContextLayerKind.RUNTIME_STATE,
        contentKind = ContextContentKind.RAW,
        source = "aire_pending_events",
        selectionReason = "pending events for the bound partner",
        provenance = ContextProvenance("aire_pending_events", batch.batchId),
        slotId = "runtime_state",
        insertionPoint = ContextInsertionPoint.BEFORE_CURRENT_USER,
        mappedRole = ContextSlotRole.USER,
        cachePolicy = ContextCachePolicy.NO_CACHE,
        messages = listOf(UIMessage.user(state.context).copy(isSynthetic = true)),
    )
}

/** Mood and activity are observations, never part of the stable developer prefix.
 * Respect the original bond switch, explicit override and the runtime layer's own budget. */
internal fun liveSharedStateItem(slot: ContextSlot?, state: String, segment: String): ContextItem? {
    if (slot == null || !slot.enabled || slot.content.isNotBlank()) return null
    val live = state.limitContextSlot(slot.contentLimitTokens()).takeIf(String::isNotBlank) ?: return null
    return ContextComposer.item(
        id = "shared-state:$segment",
        layer = ContextLayerKind.RUNTIME_STATE,
        contentKind = ContextContentKind.RAW,
        source = "live_shared_state",
        selectionReason = "current visible mood and activity",
        provenance = ContextProvenance("live_shared_state", segment),
        slotId = "runtime_state",
        mappedRole = ContextSlotRole.USER,
        cachePolicy = ContextCachePolicy.NO_CACHE,
        messages = listOf(UIMessage.user(live).copy(isSynthetic = true)),
    )
}

private fun String.limitContextSlot(maxTokens: Int?): String {
    val limit = maxTokens?.coerceAtLeast(0) ?: return this
    if (limit == 0) return ""
    if (ContextComposer.estimateTextTokens(this) <= limit) return this
    // Match the compiler's mixed-language estimate and never split a surrogate pair.
    val suffix = "…"
    var low = 0
    var high = length
    while (low < high) {
        val mid = (low + high + 1) / 2
        if (ContextComposer.estimateTextTokens(take(mid) + suffix) <= limit) low = mid else high = mid - 1
    }
    if (low > 0 && this[low - 1].isHighSurrogate()) low--
    return take(low).trimEnd().takeIf { it.isNotEmpty() }?.plus(suffix).orEmpty()
}

private fun ContextSlot.contentLimitTokens(): Int? = listOfNotNull(maxTokens, tokenBudget).minOrNull()

private fun List<UIMessage>.activeTurnToolNames(): Set<String> =
    asReversed().takeWhile { it.role != MessageRole.USER }
        .flatMap(UIMessage::getTools).mapTo(mutableSetOf()) { it.toolName }

private fun ChatTurnContext.toolRequirements(messages: List<UIMessage>): Set<ModelAbility> {
    val tools = toolRegistry.tools
    if (tools.isEmpty()) return emptySet()
    val query = messages.lastOrNull { it.role == MessageRole.USER }?.toText().orEmpty()
    val used = messages.activeTurnToolNames()
    val usesTools =
        toolRegistry.alwaysAvailable.isNotEmpty() ||
            tools.any { it.name in used || toolRelevance(it, query, projectContext != null) > 0f }
    return if (usesTools) setOf(ModelAbility.TOOL) else emptySet()
}

private fun ChatTurnContext.withModel(model: Model, providerSetting: ProviderSetting, projectContext: ProjectContext? = this.projectContext) = ChatTurnContext(
    settings = settings,
    assistant = assistant,
    model = model,
    providerSetting = providerSetting,
    conversationId = conversationId,
    conversationSystemPrompt = conversationSystemPrompt,
    workspaceCwd = workspaceCwd,
    memories = memories,
    decision = decision,
    atomicMemoryActive = atomicMemoryActive,
    passiveSurface = passiveSurface,
    archiveRecall = archiveRecall,
    toolRegistry = if (ModelAbility.TOOL in model.abilities) toolRegistry else ChatToolRegistry(wake = toolRegistry.wake),
    currentSharedState = currentSharedState,
    projectContext = projectContext,
    resolvedStyleProfile = if (projectContext == this.projectContext) resolvedStyleProfile else {
        StyleProfileResolver.resolve(
            userDefault = settings.styleProfile,
            conversationMode = assistant.styleProfileOverride,
            projectOverride = projectContext?.styleOverride,
            currentTaskOverride = projectContext?.taskStyleOverride,
        )
    },
    recallQuery = recallQuery,
    contextSegmentId = contextSegmentId,
    contextMode = contextMode,
    windowTokenBudget = windowTokenBudget,
)

/** Both the workbench and request assembly use the same project body and authorities. */
internal fun ProjectContext.projectItems(conversationId: String, offset: Int = 0): List<ContextItem> = buildList {
    this@projectItems.copy(
        instructions = ""
    ).asContextText().takeIf(String::isNotBlank)?.let { projectPrompt ->
        add(
            ContextComposer.item(
                id = "project:${this@projectItems.projectId}",
                layer = ContextLayerKind.PROJECT_CONTEXT,
                contentKind = ContextContentKind.RAW,
                source = "conversation.projectContext",
                selectionReason = "active conversation project scope",
                provenance = ContextProvenance(
                    sourceType = "project",
                    sourceId = this@projectItems.projectId,
                    conversationId = conversationId,
                ),
                messages = listOf(UIMessage.system(projectPrompt).copy(isSynthetic = true)),
                insertionOrder = offset + size,
            )
        )
    }
    this@projectItems.instructions.takeIf(String::isNotBlank)?.let { instructions ->
        add(
            ContextComposer.item(
                id = "project-instructions:${this@projectItems.projectId}",
                layer = ContextLayerKind.PROJECT_CONTEXT,
                contentKind = ContextContentKind.RULE,
                source = "conversation.projectContext.instructions",
                scope = "project:" + this@projectItems.projectId,
                mappedRole = ContextSlotRole.DEVELOPER,
                selectionReason = "active project instructions",
                provenance = ContextProvenance(
                    "project_instructions",
                    this@projectItems.projectId,
                    conversationId = conversationId
                ),
                content = instructions,
                messages = listOf(
                    UIMessage.system(
                        "<project_instructions>\n$instructions\n</project_instructions>"
                    ).copy(isSynthetic = true)
                ),
                insertionOrder = offset + size,
            )
        )
    }
}

/** Let a short continuity summary survive even when the full directory does not fit. */
internal fun memoryOverviewLayer(overview: MemoryOverview?, assistantId: String, memoryId: String): ContextLayer {
    val memoryItems = buildList<ContextItem> {
        fun addSummary(id: String, source: String, prompt: String, primary: Boolean) {
            if (prompt.isBlank()) return
            add(ContextComposer.item(
                id = "$id:$assistantId",
                layer = ContextLayerKind.LONG_TERM_MEMORY_SUMMARY,
                contentKind = ContextContentKind.SUMMARY,
                source = source,
                selectionReason = if (primary) "durable relationship and project descriptions" else "file discovery",
                provenance = ContextProvenance("memory_store", memoryId),
                messages = listOf(UIMessage.system(prompt).copy(isSynthetic = true)),
                insertionOrder = size,
                relevance = if (primary) 1f else 0f,
            ))
        }
        if (overview != null) {
            addSummary("long-term-summary", "memory_continuity", overview.continuity, true)
            addSummary("memory-index", "memory_listing", overview.index, false)
        }
    }
    return ContextLayer(
        kind = ContextLayerKind.LONG_TERM_MEMORY_SUMMARY,
        source = "memory_listing",
        selectionReason = "bounded continuity and file index; prefer original evidence",
        enabled = memoryItems.isNotEmpty(),
        items = memoryItems,
    )
}

/**
 * Slot v1 is the unedited system UI default. Respect a user-moved or re-saved slot,
 * its cache override, its scope and the existing layer budget. Do not add any
 * provider-specific cache extension opt-in just because internal evidence is volatile.
 */
internal fun ContextItem.defaultDynamicEvidence(slot: ContextSlot?): ContextItem {
    if (slot == null || slot.managedBy != ContextSlotManager.SYSTEM || slot.version != 1 ||
        slot.insertionPoint != ContextInsertionPoint.SYSTEM_END) return this
    val implicit = slot.cachePolicy == ContextCachePolicy.FOLLOW_PROVIDER
    return copy(
        insertionPoint = ContextInsertionPoint.AFTER_RECENT,
        cachePolicy = if (implicit) ContextCachePolicy.NO_CACHE else cachePolicy,
        implicitNoCache = implicit,
    )
}

/** Request guidance shares the tool slot's policy, but never defines a callable tool. */
internal fun Tool.workflowContextItem(
    messages: List<UIMessage>,
    slot: ContextSlot?,
    order: Int,
): ContextItem? {
    val hint = requestWorkflowPrompt(messages).trim().takeIf(String::isNotBlank) ?: return null
    return ContextComposer.item(
        id = "tool-workflow:$name",
        layer = ContextLayerKind.TOOL_CONTRACT,
        contentKind = ContextContentKind.RULE,
        source = "active_tool_workflow",
        selectionReason = "workflow guidance for an authorized active tool",
        provenance = ContextProvenance("tool_workflow", name),
        messages = listOf(UIMessage.system(hint).copy(isSynthetic = true)),
        priority = ContextLayerKind.TOOL_CONTRACT.retentionPriority,
        insertionOrder = order,
        required = true,
    ).defaultDynamicEvidence(slot)
}

/** The standing authorised ledger decision is independent of query overview.
 * Keep authorised overview and index together: the index deliberately omits paths
 * already described in the overview. Budget them and wake notes in the SAME slot.
 * It is possible to revoke the decision in a subsequent request; never retain revoked data
 * merely to make an earlier provider prefix cacheable.
 */
internal fun memorySummaryForRequest(
    decision: String?,
    overview: MemoryOverview?,
    wakeNotes: String,
    assistantId: String,
    memoryId: String,
    slot: ContextSlot?,
): ContextLayer {
    val stable = decision?.takeIf(String::isNotBlank)?.let {
        "<memory_decision>\n以下是长期背景资料，冲突时以当前原话为准。\n$it\n</memory_decision>"
    }
    val base = memoryOverviewLayer(
        if (stable == null) null else MemoryOverview(stable, ""),
        assistantId, memoryId,
    )
    val dynamic = memoryOverviewLayer(
        overview, assistantId, memoryId,
    ).items.map { item ->
        item.copy(
            id = if (item.source == "memory_continuity") "memory-overview:$assistantId" else item.id,
            insertionOrder = item.insertionOrder + base.items.size,
            relevance = if (item.relevance == 1f) .8f else item.relevance,
        ).defaultDynamicEvidence(slot)
    }
    val wake = memoryOverviewLayer(MemoryOverview(wakeNotes, ""), assistantId, memoryId)
        .items.map { item ->
            item.copy(id = "memory-wake:$assistantId", source = "memory_wake_notes",
                selectionReason = "current eligible wake notes, not durable instructions",
                insertionOrder = base.items.size + dynamic.size, relevance = .7f,
            ).defaultDynamicEvidence(slot)
        }
    val selected = base.items + dynamic + wake
    return base.copy(enabled = selected.isNotEmpty(), items = selected).withSlot(slot)
}

internal fun ContextLayer.withSlot(slot: ContextSlot?): ContextLayer {
    if (slot == null) return copy(enabled = false)
    val fixedOrder = kind in setOf(ContextLayerKind.CHECKPOINT, ContextLayerKind.RECENT_RAW,
        ContextLayerKind.CURRENT_USER_MESSAGE)
    return copy(
        priority = slot.priority,
        insertionOrder = slot.order,
        tokenBudget = listOfNotNull(slot.maxTokens, slot.tokenBudget, tokenBudget).minOrNull(),
        enabled = enabled && slot.enabled,
        items = items.map { item ->
            // Child mode/lore slots own their placement. SYSTEM_END is also the historical
            // default of built-in slots, whose transport anchors must remain intact.
            if (item.slotId != null && item.slotId != slot.id) item else item.copy(
                priority = if (kind == ContextLayerKind.RETRIEVED_EVIDENCE) item.priority else slot.dropPriority,
                slotId = slot.id,
                mappedRole = item.mappedRole ?: slot.role,
                insertionPoint = item.insertionPoint ?: slot.insertionPoint.takeUnless {
                    fixedOrder || it == ContextInsertionPoint.SYSTEM_END
                },
                depth = if (fixedOrder) item.depth else slot.depth,
                cachePolicy = if (item.cachePolicy == ContextCachePolicy.NO_CACHE) item.cachePolicy else slot.cachePolicy,
                scope = item.scope ?: slot.scope.toString(),
            )
        },
    )
}

private fun ProjectContext.asContextText(): String = buildString {
    val hasContext = listOf(
        projectId,
        instructions,
        currentState,
        currentTask,
        retrievalScope,
    ).any(String::isNotBlank) || activeDocumentRefs.isNotEmpty()
    if (!hasContext) return ""
    appendLine("<project_context>")
    projectId.takeIf(String::isNotBlank)?.let { appendLine("project_id=$it") }
    instructions.takeIf(String::isNotBlank)?.let {
        appendLine("instructions:")
        appendLine(it)
    }
    currentState.takeIf(String::isNotBlank)?.let {
        appendLine("current_state:")
        appendLine(it)
    }
    currentTask.takeIf(String::isNotBlank)?.let {
        appendLine("current_task:")
        appendLine(it)
    }
    retrievalScope.takeIf(String::isNotBlank)?.let { appendLine("retrieval_scope=$it") }
    if (activeDocumentRefs.isNotEmpty()) {
        appendLine("active_documents:")
        activeDocumentRefs.forEach { appendLine("- $it") }
    }
    append("</project_context>")
}

internal fun toolRelevance(tool: Tool, query: String, projectActive: Boolean): Float {
    val normalizedQuery = query.lowercase()
    if (normalizedQuery.isBlank()) return 0f
    val searchable = "${tool.name.replace('_', ' ')} ${tool.description}".lowercase()
    val latinTerms = Regex("[a-z0-9_-]{2,}").findAll(normalizedQuery).map { it.value }.toList()
    val cjkTerms = Regex("[\\u3400-\\u9fff]+")
        .findAll(normalizedQuery)
        .flatMap { match ->
            val value = match.value
            if (value.length <= 2) sequenceOf(value) else value.windowedSequence(2)
        }
        .toList()
    val terms = (latinTerms + cjkTerms).distinct()
    val lexical = if (terms.isEmpty()) 0f else terms.count(searchable::contains).toFloat() / terms.size
    val category = when {
        tool.name == "get_screen_time" && SCREEN_TIME_CUES.any(normalizedQuery::contains) -> 1f
        tool.name == QuestionnaireToolNames.PRESENT && QUESTIONNAIRE_CUES.any(normalizedQuery::contains) -> 1f
        tool.name == "window_remove" &&
            listOf("删除窗口", "删窗口", "删掉窗口", "删除旧窗口", "恢复窗口", "删除这些窗口").any(normalizedQuery::contains) -> 1f
        tool.name == "memory_atom_batch" && listOf("批量修改记忆", "批量调整记忆", "批量改记忆").any(normalizedQuery::contains) -> 1f
        tool.name == "memory_atom_exchange" && listOf("导出记忆", "导入记忆原子", "搬记忆原子").any(normalizedQuery::contains) -> 1f
        tool.name == "discover_history_sources" &&
            listOf("导入", "搬进", "搬过来", "旧信", "未来信", "以前的聊天", "以前写的", "信息来源", "旧动态", "历史文件").any(
                normalizedQuery::contains
            ) -> 1f
        tool.name == "github_project_files" &&
            listOf(
                "整理仓库",
                "重整仓库",
                "仓库重新整理",
                "仓库文件",
                "分支文件",
                "github 文件",
                "文件去重",
                "更新索引"
            ).any(normalizedQuery::contains) -> 1f
        tool.name == "webdav_historical_import" && listOf(
            "webdav",
            "nas",
            "网盘",
            "远程目录"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "workspace_historical_import" && "工作区" in normalizedQuery &&
            listOf("导入", "搬", "找", "旧", "历史").any(normalizedQuery::contains) -> 1f
        tool.name == "mailbox_query" && listOf(
            "收件箱",
            "已寄",
            "以前寄",
            "可拆",
            "到期的信",
            "我寄的信"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "activity_journal" && listOf(
            "活动账本",
            "活动日志",
            "自主活动",
            "心跳间隔",
            "活动额度"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "memory_graph_edge" &&
            listOf("星系关系", "星图关系", "图谱关系", "连线", "关系权重", "置顶关系", "节点证据").any(normalizedQuery::contains) -> 1f
        tool.name == "memory_galaxy_transfer" &&
            listOf("合并星系", "拆分星系", "星系拆分", "星系合并", "重新分组").any(normalizedQuery::contains) -> 1f
        tool.name == "project_context" &&
            listOf("项目映射", "项目文件", "项目指令", "项目状态", "项目范围", "项目任务").any(normalizedQuery::contains) -> 1f
        tool.name == "model_routing" &&
            listOf(
                "模型路由",
                "备用模型",
                "主模型",
                "模型池",
                "压缩模型",
                "翻译模型",
                "后台模型",
                "fallback"
            ).any(normalizedQuery::contains) -> 1f
        tool.name == "domain_snapshot" && listOf(
            "快照",
            "备份信箱",
            "恢复备份",
            "备份聊天",
            "备份记忆"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "infoset_shared_state" &&
            listOf("当前心情", "我的心情", "伴侣心情", "伴侣状态", "以往心情", "心情记录", "历史状态", "此刻状态").any(normalizedQuery::contains) -> 1f
        tool.name == "task_runtime_profile" && listOf("工作模式", "工作配置", "日常模式", "最强的脑子", "别烧太多钱",
            "上下文", "推理程度", "本次任务", "模型池", "工作预算", "省钱模式", "deep work").any(normalizedQuery::contains) -> 1f
        tool.name == "window_timeline_visibility" && (
            listOf("隐藏", "藏起来", "收起来", "恢复", "重新显示", "放回来", "放回", "显示回来").any(normalizedQuery::contains) &&
                listOf("时间线", "窗口", "聊天", "消息", "记录").any(normalizedQuery::contains)
            ) -> 1f
        tool.name == "memory_segment" && listOf(
            "记忆段落",
            "成段记忆",
            "段落来源",
            "memory segment"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "memory_atom_split" && listOf(
            "拆分原子",
            "拆分记忆",
            "撤销拆分",
            "split atom"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "memory_atom_merge" && listOf(
            "合并原子",
            "合并记忆",
            "撤销合并",
            "merge atom"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "memory_atom_revision" &&
            listOf("记忆历史版本", "撤销记忆编辑", "atom revision").any(normalizedQuery::contains) -> 1f
        tool.name == "archive_source_purge" &&
            listOf("清除整个来源", "按来源永久删除", "撤销来源清除", "purge archive source").any(normalizedQuery::contains) -> 1f
        tool.name == "archive_purge" && listOf(
            "永久删除",
            "永久清除",
            "撤销清除",
            "purge archive"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "archive_source_visibility" &&
            listOf(
                "按来源隐藏",
                "隐藏来源",
                "恢复来源",
                "hide archive source",
                "restore archive source"
            ).any(normalizedQuery::contains) -> 1f
        tool.name == "archive_relocate" && listOf(
            "跨窗口",
            "迁移窗口",
            "移动原文",
            "move archive"
        ).any(normalizedQuery::contains) -> 1f
        tool.name == "archive_rebuild_search" &&
            listOf("重建搜索索引", "重建全文索引", "rebuild search index").any(normalizedQuery::contains) -> 1f
        tool.name in ARCHIVE_IMPORT_TOOLS && ARCHIVE_IMPORT_CUES.any(normalizedQuery::contains) -> 1f
        tool.name == ContextWorkbenchToolNames.MANAGE && CONTEXT_TOOL_CUES.any(normalizedQuery::contains) -> 1f
        tool.name.startsWith(
            "workspace_"
        ) && (projectActive || PROJECT_TOOL_CUES.any(normalizedQuery::contains)) -> 0.8f
        (tool.name.contains(
            "search"
        ) || tool.name.contains("web")) && SEARCH_TOOL_CUES.any(normalizedQuery::contains) -> 0.8f
        tool.name.contains("memory") && MEMORY_TOOL_CUES.any(normalizedQuery::contains) -> 0.8f
        tool.name.lowercase() in normalizedQuery -> 1f
        else -> 0f
    }
    return maxOf(lexical, category).coerceIn(0f, 1f)
}

private val ARCHIVE_IMPORT_TOOLS =
    setOf(
        "archive_bulk_patch",
        "archive_batch_rollback",
        "archive_batch_visibility",
        "archive_import_receipt",
        "archive_bulk_insert",
        "memory_import_github_archive"
    )
private val ARCHIVE_IMPORT_CUES =
    listOf("导入", "批次结果", "导入回执", "隐藏批次", "恢复批次", "修正原文", "修改历史消息", "调整顺序", "拆分批次", "合并批次", "撤销导入", "回滚批次", "rollback", "import receipt", "搬进", "插到", "插入", "旧窗口", "旧聊天", "历史聊天", "import archive")
private val SCREEN_TIME_CUES = listOf("屏幕时间", "屏幕使用", "应用使用时长", "亮屏时间", "螢幕時間", "螢幕使用", "screen time")
private val QUESTIONNAIRE_CUES = listOf("问卷", "問卷", "选择卡", "選擇卡", "选项卡片", "单选题", "多选题", "questionnaire", "poll")
private val PROJECT_TOOL_CUES = listOf("file", "code", "repo", "project", "文件", "代码", "项目", "仓库")
private val SEARCH_TOOL_CUES = listOf("search", "find", "latest", "news", "搜索", "查", "最新", "新闻")
private val MEMORY_TOOL_CUES = listOf("remember", "memory", "past", "以前", "记得", "记住", "记忆", "过去")
private val CONTEXT_TOOL_CUES = listOf(
    "context", "prompt", "preset", "上下文", "提示词", "插槽", "编排", "最小上下文", "预算", "作用域",
)

private const val ATOMIC_EVIDENCE_CONTRACT =
    "Always follow the current user message over historical evidence. Use older facts only when they directly answer this request."

private const val CONTINUATION_HINT =
    "The conversation history before this point was replaced by the summary above. " +
        "If a task was in progress, continue it from where it left off: do not reply to the summary itself, " +
        "and do not ask the user to repeat anything."

/**
 * 检查点后面不是用户消息时（一轮中途压缩，后面直接是助手的回复或什么都没有），告诉模型接着干活，
 * 否则它会把摘要当成用户发来的内容去回应。
 *
 * 按"后面不是用户消息"而不是"在末尾"判断：这一轮之后的请求里检查点仍然带着这段话，前缀不变，不影响提示词缓存。
 */
internal fun List<UIMessage>.withContinuationHint(): List<UIMessage> {
    val live = if (any { it.isPermanentlyDeleted }) withoutPermanentlyDeleted() else this
    val index = live.indexOfLast { it.isContextCheckpoint }
    if (index < 0 || live.getOrNull(index + 1)?.role == MessageRole.USER) return live
    val checkpoint = live[index]
    return live.toMutableList().also {
        it[index] = checkpoint.copy(parts = checkpoint.parts + UIMessagePart.Text(CONTINUATION_HINT))
    }
}

/**
 * 取出压缩请求回复里的摘要正文。
 *
 * 指令要求不调用工具，模型仍可能发起调用。这时附带的文本只是"我先看看文件"之类的说明，
 * 当成摘要保存会让之后的请求丢掉全部历史，所以返回 null 交给调用方报错。
 * 压缩请求不经过输出转换器，正文开头的 <think> 思考内容也要在这里剥掉，否则会存进摘要。
 */
internal fun UIMessage.compressionSummaryOrNull(): String? {
    if (getTools().isNotEmpty()) return null
    return listOf(this)
        .transformThinkTags(now = Clock.System.now(), generationFinished = true)
        .single()
        .toText()
        .trim()
}

/**
 * 输出转换只处理这一步新生成的 part：之前步骤的内容已经处理过，再处理一遍会让正则这类改写叠加，
 * 也能让每一步开头的 <think> 都被识别出来。
 */
internal suspend fun UIMessage.transformNewParts(
    newPartsFrom: Int,
    transform: suspend (List<UIMessage>) -> List<UIMessage>,
): UIMessage {
    val transformed = transform(listOf(copy(parts = parts.drop(newPartsFrom)))).single()
    return transformed.copy(parts = parts.take(newPartsFrom) + transformed.parts)
}

/** 标题、建议、记忆整理这类后台请求的参数：只带模型自己的自定义请求头和请求体 */
internal fun backgroundTextGenerationParams(
    model: Model,
    sessionId: Uuid,
    reasoningLevel: ReasoningLevel = ReasoningLevel.AUTO,
): TextGenerationParams = TextGenerationParams(
    model = model,
    reasoningLevel = model.coerceReasoningLevel(reasoningLevel).let { effective ->
        if (effective == ReasoningLevel.OFF && model.modelId.contains("gpt-6.3-astra", true))
            ReasoningLevel.LOW else effective
    },
    customHeaders = model.customHeaders,
    customBody = model.customBodies,
    sessionId = sessionId.toString(),
)

/** Keep vendor-specific model settings, but a summary cannot override its data envelope
 * or requested output limit via a generic custom body. Runtime applies the task effort and isolation. */
internal fun compressionTextGenerationParams(
    model: Model,
    conversationId: Uuid,
    reasoningLevel: ReasoningLevel,
    output: Int,
): TextGenerationParams = backgroundTextGenerationParams(model, conversationId, reasoningLevel).copy(
    maxTokens = output,
    tools = emptyList(),
    customBody = model.customBodies.filterNot {
        it.key.trim().lowercase() in setOf(
            "model", "modelid", "model_id", "messages", "input", "prompt", "contents",
            "system", "instructions", "systeminstruction", "system_instruction", "tools",
            "tool_choice", "tool_config", "toolconfig", "previous_response_id", "previous_interaction_id",
            "conversation", "session_id", "context", "cachedcontent", "cached_content",
            "assistant_id", "thread_id", "developer", "history", "prompt_cache_key",
            "max_tokens", "max_completion_tokens", "max_output_tokens", "maxoutputtokens",
            "maxoutputlength", "generationconfig", "generation_config", "response_format",
            "response_mime_type", "responsemimetype", "response_schema", "responseschema",
            "stream", "n", "modalities", "thinking", "reasoning", "reasoning_effort",
            "enable_thinking", "thinking_budget", "thinking_mode", "thinkingconfig", "thinking_config",
        )
    },
)

internal fun Settings.retryPolicy() =
    if (networkSetting.enableAutoRetry) RetryPolicy.NETWORK else RetryPolicy.NONE

internal fun summaryRequest(messages: List<UIMessage>, instructions: String): List<UIMessage> {
    // Only the summary transcript shares references across turns. Never reuse a result
    // outside this request, across tools, or after a change in arguments or output.
    val firstResults = hashMapOf<Triple<String, String, String>, Int>()
    var toolNumber = 0
    val transcript = buildString {
        for (source in messages) {
            if (source.developerInstruction || (!source.isContextCheckpoint &&
                    (source.isSynthetic || source.role == MessageRole.SYSTEM))) continue
            val message = source.asModelHistoryVersion().normalizeGitHubArchiveMarkdownEnvelope().projectPartnerReads()
            val label = if (message.isContextCheckpoint) "previous summary" else message.role.name.lowercase()
            appendLine("[$label]")
            for (part in message.parts) when (part) {
                is UIMessagePart.Text -> appendLine(part.text)
                is UIMessagePart.Tool -> {
                    if (part.isProtectedVaultInvocation()) {
                        appendLine("[private operation omitted]")
                    } else {
                        val number = ++toolNumber
                        appendLine("[tool ${part.toolName} #$number]")
                        val only = part.output.singleOrNull() as? UIMessagePart.Text
                        val first = if (only != null && only.metadata == null && only.text.length >= 384) {
                            firstResults.getOrPut(Triple(part.toolName, part.input, only.text)) { number }
                        } else number
                        val projected = part.boundedFileReadPreview()
                        if (first != number) {
                            val description = if (projected != part) "identical result, preview in tool" else "identical result to tool"
                            appendLine("[$description #$first]")
                        } else {
                            for (output in projected.output) if (output is UIMessagePart.Text) appendLine(output.text)
                        }
                    }
                }
                is UIMessagePart.Reasoning -> Unit
                else -> appendLine("[non-text part]")
            }
        }
    }
    return listOf(
        UIMessage.system(instructions + "\n" + NARRATION_PERSPECTIVE).copy(isSynthetic = true),
        UIMessage.user(transcript).copy(isSynthetic = true),
    )
}

internal fun isBoundedCompressionSummary(value: String): Boolean =
    ContextComposer.estimateTextTokens(value) <= 3072

internal fun isStructuredSummary(value: String): Boolean {
    val headings = summarySections
    val lines = value.trim().lines()
    if (lines.firstOrNull()?.trim() != "[Summary of previous conversation]") return false
    var heading = 0
    var body = false
    for (line in lines.drop(1)) {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) continue
        if (trimmed.startsWith("## ") && trimmed.removePrefix("## ") in headings) {
            if (heading >= headings.size || trimmed != "## " + headings[heading] || (heading > 0 && !body)) return false
            heading++
            body = false
        } else {
            if (heading == 0) return false
            body = true
        }
    }
    return heading == headings.size && body
}
