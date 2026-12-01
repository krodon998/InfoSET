package me.rerere.rikkahub.data.ai

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import me.rerere.ai.agent.AgentHooks
import me.rerere.ai.agent.AgentRequest
import me.rerere.ai.agent.RetryPolicy
import me.rerere.ai.agent.StepRequest
import me.rerere.ai.agent.expandNotices
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.provider.coerceReasoningLevel
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.withoutPermanentlyDeleted
import me.rerere.ai.ui.asModelHistoryVersion
import me.rerere.ai.ui.ContextBlockSnapshot
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.prompts.buildMemoryPrompt
import me.rerere.rikkahub.data.ai.prompts.buildAtomicMemoryPrompt
import me.rerere.rikkahub.data.ai.tools.ChatToolFactory
import me.rerere.rikkahub.data.ai.transformers.Base64ImageToLocalFileTransformer
import me.rerere.rikkahub.data.ai.transformers.DocumentAsPromptTransformer
import me.rerere.rikkahub.data.ai.transformers.InputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.MessageBreakContractTransformer
import me.rerere.rikkahub.data.ai.transformers.OcrTransformer
import me.rerere.rikkahub.data.ai.transformers.OutputMessageTransformer
import me.rerere.rikkahub.data.ai.transformers.PlaceholderTransformer
import me.rerere.rikkahub.data.ai.transformers.PromptInjectionTransformer
import me.rerere.rikkahub.data.ai.transformers.RegexOutputTransformer
import me.rerere.rikkahub.data.ai.transformers.ReplyReferenceTransformer
import me.rerere.rikkahub.data.ai.transformers.TemplateTransformer
import me.rerere.rikkahub.data.ai.transformers.ThinkTagTransformer
import me.rerere.rikkahub.data.ai.transformers.TimeReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.WorkspaceReminderTransformer
import me.rerere.rikkahub.data.ai.transformers.onGenerationFinish
import me.rerere.rikkahub.data.ai.transformers.transformThinkTags
import me.rerere.rikkahub.data.ai.transformers.transforms
import me.rerere.rikkahub.data.ai.transformers.visualTransforms
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.findProvider
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.MemoryRecallResult
import me.rerere.rikkahub.data.model.effectiveContextTokenBudget
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.data.repository.SharedStateRepository
import me.rerere.rikkahub.data.repository.WorkspaceRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.data.runtime.RuntimeModelExecutor
import me.rerere.rikkahub.data.runtime.RuntimePreparedModelStep
import kotlin.time.Clock
import kotlin.uuid.Uuid

private const val TAG = "ChatRequestFactory"

/**
 * 一轮对话的请求上下文，按会话固定的配置解析一次。
 *
 * 正常对话和压缩用同一份上下文组装请求，系统提示词、工具定义、参数和 sessionId 都相同，
 * 压缩请求的前缀才能和上一轮对话一致，命中提示词缓存。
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
    val tools: List<Tool>,
    val currentSharedState: String,
    val contextSegmentId: String,
)

/** 把会话变成发给模型的请求：系统提示词、上下文裁剪、输入输出转换都在这里 */
class ChatRequestFactory(
    private val context: Context,
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val chatToolFactory: ChatToolFactory,
    private val memoryRepository: MemoryRepository,
    private val atomicMemoryRepository: AtomicMemoryRepository,
    private val sharedStateRepository: SharedStateRepository,
    private val runtimeModelExecutor: RuntimeModelExecutor,
    templateTransformer: TemplateTransformer,
    workspaceRepository: WorkspaceRepository,
) {
    private val inputTransformers: List<InputMessageTransformer> = listOf(
        ReplyReferenceTransformer,
        MessageBreakContractTransformer,
        TimeReminderTransformer,
        PromptInjectionTransformer,
        PlaceholderTransformer,
        DocumentAsPromptTransformer,
        OcrTransformer,
        templateTransformer,
        WorkspaceReminderTransformer(workspaceRepository),
    )

    private val outputTransformers: List<OutputMessageTransformer> = listOf(
        ThinkTagTransformer,
        Base64ImageToLocalFileTransformer,
        RegexOutputTransformer,
    )

    /** 解析本轮的助手、模型、记忆和工具；MCP 服务名不合法时抛出 InvalidMcpServerNamesException */
    suspend fun createContext(settings: Settings, conversation: Conversation): ChatTurnContext {
        // 模型、思考级别、搜索、工具等以会话上固定的配置为准
        val assistant = settings.getAssistantOf(conversation)
        val model = settings.getChatModelOf(conversation)
            ?: throw IllegalStateException("No chat model selected")
        val provider = model.findProvider(settings.providers) ?: error("Provider not found")
        val memoryId = assistant.memoryId
        val legacyMemories = if (assistant.enableMemory) memoryRepository.getFiles(memoryId) else emptyList()
        val recallQuery = conversation.currentMessages.withoutPermanentlyDeleted().lastOrNull {
            it.role == MessageRole.USER && !it.isContextCheckpoint
        }
        var atoms = if (assistant.enableMemory) atomicMemoryRepository.getAtoms(memoryId) else emptyList()
        if (assistant.enableMemory && atoms.isEmpty() && legacyMemories.isNotEmpty()) {
            atomicMemoryRepository.importMarkdownFiles(memoryId, legacyMemories)
            atoms = atomicMemoryRepository.getAtoms(memoryId)
        }
        val passiveSurface = recallQuery?.takeIf { atoms.isNotEmpty() && it.toText().isNotBlank() }?.let { cue ->
            val atomicBudget = (
                assistant.contextRecallTokenBudget -
                    ContextComposer.estimateTextTokens(buildAtomicMemoryPrompt(""))
                ).coerceAtLeast(0)
            atomicMemoryRepository.passiveSurface(
                memoryId = memoryId,
                query = cue.toText(),
                tokenBudget = atomicBudget,
                conversationId = conversation.id.toString(),
                traceKey = "${conversation.id}:${cue.id}:${conversation.config?.activeSegmentId}",
            )
        }
        val configuredSharedState = conversation.config?.currentSharedState
            ?.takeIf { it.isNotBlank() }
            ?: assistant.currentSharedState
        val sharedState = sharedStateRepository.contextForAssistant(assistant.id.toString())
        return ChatTurnContext(
            settings = settings,
            assistant = assistant,
            model = model,
            providerSetting = provider,
            conversationId = conversation.id,
            conversationSystemPrompt = conversation.customSystemPrompt,
            workspaceCwd = conversation.workspaceCwd,
            memories = legacyMemories,
            atomicMemoryActive = atoms.isNotEmpty(),
            passiveSurface = passiveSurface,
            tools = chatToolFactory.createTools(
                settings = settings,
                assistant = assistant,
                model = model,
                conversationId = conversation.id,
                workspaceCwd = conversation.workspaceCwd,
            ),
            currentSharedState = listOf(configuredSharedState, sharedState)
                .filter { it.isNotBlank() }
                .joinToString("\n\n"),
            contextSegmentId = conversation.config?.activeSegmentId ?: conversation.id.toString(),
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
    ): Pair<AgentRequest, AgentHooks> {
        val request = AgentRequest(
            provider = usageRecorder.wrap(
                providerManager.getProviderByType(turn.providerSetting),
                UsageTag(UsageSource.CHAT, turn.assistant.id, turn.conversationId),
            ),
            providerSetting = turn.providerSetting,
            messages = messages,
            tools = turn.tools,
            stream = turn.assistant.streamOutput,
            // Runtime fallback treats each exhausted Provider request as one ModelAttempt. Legacy
            // callers keep the existing network retry policy.
            retry = if (runtimeTaskId == null) turn.settings.retryPolicy() else RetryPolicy.NONE,
            runtimeTaskId = runtimeTaskId,
        )
        var routedAttemptId: String? = null
        var routedStepIndex = 0
        var activeTurn = turn
        val hooks = object : AgentHooks {
            override suspend fun prepareStep(messages: List<UIMessage>): StepRequest {
                if (runtimeTaskId == null) {
                    activeTurn = turn
                    Log.i(TAG, "prepareStep: ${turn.model.id}")
                    return buildStep(turn, messages, processingStatus)
                }
                val prepared = runtimeModelExecutor.prepareStep(
                    taskId = runtimeTaskId,
                    operation = ModelOperation.CHAT,
                    stepKey = "model:$routedStepIndex",
                    checkpointRef = runtimeCheckpointRef,
                    usageTag = UsageTag(UsageSource.CHAT, turn.assistant.id, turn.conversationId),
                    preferredCandidate = ModelCandidateRef(turn.providerSetting.id, turn.model.id),
                    requiredAbilities = if (turn.tools.isEmpty()) emptySet() else setOf(ModelAbility.TOOL),
                    requiredInputModalities = if (messages.any { message ->
                            message.parts.any { it is UIMessagePart.Image }
                        }
                    ) setOf(Modality.IMAGE) else emptySet(),
                )
                routedStepIndex = prepared.execution.currentStepKey
                    .substringAfter("model:", missingDelimiterValue = "")
                    .toIntOrNull()
                    ?: routedStepIndex
                routedAttemptId = prepared.attempt.id
                activeTurn = turn.withModel(prepared.model, prepared.providerSetting)
                onRuntimeModelSelected(prepared)
                Log.i(TAG, "prepareStep(runtime): ${prepared.model.id}")
                val step = buildStep(activeTurn, messages, processingStatus)
                runtimeModelExecutor.annotateAttempt(prepared.attempt.id, step.params)
                return step.copy(
                    provider = prepared.provider,
                    providerSetting = prepared.providerSetting,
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
                val taskId = runtimeTaskId ?: return
                val attemptId = routedAttemptId ?: return
                commitRuntimeState(message)
                routedStepIndex += 1
                runtimeModelExecutor.finishSucceeded(
                    taskId = taskId,
                    attemptId = attemptId,
                    nextStepKey = "model:$routedStepIndex",
                )
                routedAttemptId = null
            }

            override suspend fun onToolExecutionStarted(
                toolName: String,
                toolKey: String,
                autoRetryAllowed: Boolean,
            ) {
                val taskId = runtimeTaskId ?: return
                runtimeModelExecutor.markToolStarted(taskId, toolName, toolKey, autoRetryAllowed)
            }

            override suspend fun onToolExecutionCommitted(
                message: UIMessage,
                toolName: String,
                toolKey: String,
            ) {
                val taskId = runtimeTaskId ?: return
                commitRuntimeState(message)
                runtimeModelExecutor.markToolFinished(taskId, toolKey)
            }

            override suspend fun previewStep(message: UIMessage, newPartsFrom: Int) =
                message.transformNewParts(newPartsFrom) {
                    it.visualTransforms(outputTransformers, context, activeTurn.model, activeTurn.assistant, activeTurn.settings)
                }

            override suspend fun finishStep(message: UIMessage, newPartsFrom: Int) =
                message.transformNewParts(newPartsFrom) {
                    it.transforms(outputTransformers, context, activeTurn.model, activeTurn.assistant, activeTurn.settings)
                        .visualTransforms(outputTransformers, context, activeTurn.model, activeTurn.assistant, activeTurn.settings)
                        .onGenerationFinish(outputTransformers, context, activeTurn.model, activeTurn.assistant, activeTurn.settings)
                }

            override suspend fun pendingParts() = takePendingParts()

            override suspend fun shouldPause(message: UIMessage) = pauseAfterTools(message)
        }
        return request to hooks
    }

    /**
     * 生成压缩摘要。
     *
     * 请求按正常对话组装（系统提示词、工具定义、参数和 sessionId 都相同），只在末尾追加压缩指令，
     * 前缀与上一轮对话一致，可以命中提示词缓存，模型也能看到工具调用和结果。
     * 工具定义必须保留：它属于请求前缀，去掉或改动 tool_choice 都会让缓存失效。
     */
    suspend fun generateCompressionSummary(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        compressPrompt: String,
        runtimeCheckpointRef: String,
        commit: suspend (String) -> Unit,
    ): String {
        // 组装请求要把全部历史过一遍输入转换器，长对话要算好几秒：不能放在调用方的主线程上，
        // 这段纯计算里也检查不到取消。放进独立的协程，调用方取消时 await 立刻返回、不用等它算完；
        // 没算完的那份同时被取消，在下一个挂起点停下，最迟在发出请求之前。
        val work = CoroutineScope(Dispatchers.IO).async {
            requestCompressionSummary(
                turn = turn,
                messages = messages,
                compressPrompt = compressPrompt,
                runtimeCheckpointRef = runtimeCheckpointRef,
                commit = commit,
            )
        }
        return try {
            work.await()
        } finally {
            work.cancel()
        }
    }

    private suspend fun requestCompressionSummary(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        compressPrompt: String,
        runtimeCheckpointRef: String,
        commit: suspend (String) -> Unit,
    ): String {
        val preferred = ModelCandidateRef(turn.providerSetting.id, turn.model.id)
        return runtimeModelExecutor.executeSingleStep(
            taskId = runtimeCheckpointRef,
            operation = ModelOperation.COMPRESSION,
            checkpointRef = runtimeCheckpointRef,
            usageTag = UsageTag(UsageSource.COMPRESSION, turn.assistant.id, turn.conversationId),
            preferredCandidate = preferred,
            requiredAbilities = if (turn.tools.isEmpty()) emptySet() else setOf(ModelAbility.TOOL),
            request = { prepared ->
                val activeTurn = turn.withModel(prepared.model, prepared.providerSetting)
                val (requestMessages, params) = buildStep(
                    turn = activeTurn,
                    messages = messages,
                    contextTokenBudgetOverride = prepared.model.contextLength.takeIf { it > 0 },
                )
                val requestParams = params.copy(maxTokens = null)
                runtimeModelExecutor.annotateAttempt(prepared.attempt.id, requestParams)
                // 压缩指令不经过输入转换器，模板转换器会把其中的花括号当成模板语法。
                val result = prepared.provider.generateText(
                    providerSetting = prepared.providerSetting,
                    messages = requestMessages + UIMessage.user(compressPrompt),
                    params = requestParams,
                )
                val summary = result.message.compressionSummaryOrNull()
                    ?: error(context.getString(R.string.chat_page_compress_tool_call_response))
                summary.ifBlank { error("Failed to generate compressed summary") }
            },
            commit = commit,
        )
    }

    /** 一步请求实际发出的消息和参数；正常对话和压缩共用，二者的请求前缀必须一致才能命中提示词缓存 */
    private suspend fun buildStep(
        turn: ChatTurnContext,
        messages: List<UIMessage>,
        processingStatus: MutableStateFlow<String?> = MutableStateFlow(null),
        contextTokenBudgetOverride: Int? = null,
    ): StepRequest {
        val assistant = turn.assistant
        val effectiveSystemPrompt =
            if (assistant.allowConversationSystemPrompt && !turn.conversationSystemPrompt.isNullOrBlank()) {
                turn.conversationSystemPrompt
            } else {
                assistant.systemPrompt
            }
        val coreBond = effectiveSystemPrompt
            .takeIf { it.isNotBlank() }
            ?.let { UIMessage.system(it).copy(isSynthetic = true) }
        val currentState = turn.currentSharedState
            .takeIf { it.isNotBlank() }
            ?.let {
                UIMessage.system("[Current Shared State]\n$it").copy(isSynthetic = true)
            }
        val optionalRecall = if (assistant.enableMemory) {
            (if (turn.atomicMemoryActive) {
                buildAtomicMemoryPrompt(turn.passiveSurface?.injectedContent.orEmpty())
            } else {
                buildMemoryPrompt(turn.memories)
            })
                .takeIf { it.isNotBlank() }
                ?.let { UIMessage.system("[Passive Memory Surface]\n$it").copy(isSynthetic = true) }
        } else {
            null
        }
        val modelHistory = messages.map { it.asModelHistoryVersion() }
        val toolPrompt = buildString {
            turn.tools.forEach { tool ->
                if (isNotEmpty()) appendLine()
                append(tool.systemPrompt(turn.model, modelHistory))
            }
        }.takeIf { it.isNotBlank() }
            ?.let { UIMessage.system(it).copy(isSynthetic = true) }
        val composed = ContextComposer.compose(
            coreBond = coreBond,
            currentSharedState = currentState,
            optionalRecall = optionalRecall,
            toolContract = toolPrompt,
            recentRaw = modelHistory.withContinuationHint(),
            totalTokenBudget = contextTokenBudgetOverride ?: assistant.effectiveContextTokenBudget(),
            recallTokenBudget = assistant.contextRecallTokenBudget,
            minimumRecentTurns = assistant.contextMinimumRecentTurns,
            legacyMessageLimit = assistant.contextMessageLimit,
        )
        Log.d(TAG, "Context Composer: ${composed.blocks}, total=${composed.estimatedTokens}")
        val requestMessages = composed.messages.transforms(
            transformers = inputTransformers,
            context = context,
            model = turn.model,
            assistant = assistant,
            settings = turn.settings,
            processingStatus = processingStatus,
            workspaceCwd = turn.workspaceCwd,
        ).expandNotices()
        val params = TextGenerationParams(
            model = turn.model,
            temperature = assistant.temperature,
            topP = assistant.topP,
            // 旧 Assistant maxTokens 先兼容；新设置从 Provider/Model 高级页覆盖
            maxTokens = assistant.maxTokens ?: turn.model.maxOutputTokens,
            tools = turn.tools,
            reasoningLevel = turn.model.coerceReasoningLevel(assistant.reasoningLevel),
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
            contextBlocks = composed.blocks.map {
                ContextBlockSnapshot(it.kind.name, it.estimatedTokens, it.messageCount)
            },
        )
        return StepRequest(requestMessages, params)
    }
}

private fun ChatTurnContext.withModel(model: Model, providerSetting: ProviderSetting) = ChatTurnContext(
    settings = settings,
    assistant = assistant,
    model = model,
    providerSetting = providerSetting,
    conversationId = conversationId,
    conversationSystemPrompt = conversationSystemPrompt,
    workspaceCwd = workspaceCwd,
    memories = memories,
    atomicMemoryActive = atomicMemoryActive,
    passiveSurface = passiveSurface,
    tools = tools,
    currentSharedState = currentSharedState,
    contextSegmentId = contextSegmentId,
)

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
    val index = indexOfLast { it.isContextCheckpoint }
    if (index < 0 || getOrNull(index + 1)?.role == MessageRole.USER) return this
    val checkpoint = this[index]
    return toMutableList().also {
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
    reasoningLevel = model.coerceReasoningLevel(reasoningLevel),
    customHeaders = model.customHeaders,
    customBody = model.customBodies,
    sessionId = sessionId.toString(),
)

internal fun Settings.retryPolicy() =
    if (networkSetting.enableAutoRetry) RetryPolicy.NETWORK else RetryPolicy.NONE
