package me.rerere.rikkahub.data.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import me.rerere.ai.core.TokenUsage
import me.rerere.ai.core.merge
import me.rerere.ai.ui.StreamChunk
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Provider
import me.rerere.ai.provider.TextGenerationParams
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.providers.openai.requireOfficialProcessingProvider
import me.rerere.rikkahub.data.ai.UsageRecorder
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.ai.adultPermissionEnabled
import me.rerere.rikkahub.data.ai.withAdultSourcePermission
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.datastore.TaskModelKey
import me.rerere.rikkahub.data.datastore.taskModelProfile

data class RuntimePreparedModelStep(
    val execution: RuntimeTaskExecution,
    val attempt: ModelAttemptFact,
    val model: Model,
    val providerSetting: ProviderSetting,
    val provider: Provider<ProviderSetting>,
    val fallbackFromModel: String? = null,
)

class RuntimeExecutionWaitingException(
    val execution: RuntimeTaskExecution,
    val failedAttempts: List<ModelAttemptFact> = emptyList(),
    private val skippedReasons: List<String> = emptyList(),
) : IllegalStateException("Runtime execution is waiting: ${execution.status} / ${execution.waitingReason}") {
    override val message: String?
        get() = if (execution.operation == ModelOperation.COMPRESSION) guidance ?: super.message else super.message

    val guidance: String?
        get() {
            val operation = when (execution.operation) {
                ModelOperation.CHAT -> "聊天"
                ModelOperation.COMPRESSION -> "上下文压缩"
                ModelOperation.MEMORY_EXTRACT -> "记忆提取"
                ModelOperation.MEMORY_ORGANIZE -> "记忆整理"
                else -> return null
            }
            return waitingGuidance(
                operation,
                execution.waitingReason,
                execution.routingSnapshot.candidates.isEmpty(),
                skippedReasons,
                failedAttempts,
            )
        }

    val failureSummary: String?
        get() = failedAttempts
            .sortedBy(ModelAttemptFact::startedAt)
            .joinToString("；") { attempt ->
                val detail = attempt.failureDetail?.takeIf(String::isNotBlank)
                    ?: attempt.failureReason?.takeIf(String::isNotBlank)
                    ?: "unknown_failure"
                "${attempt.modelName}: $detail"
            }
            .takeIf(String::isNotBlank)
            ?.take(2400)
}

/**
 * The only app-layer bridge that turns a Runtime model decision into a concrete Provider call.
 * Policy snapshots stay in [ModelRoutingEngine]; Provider authorization is checked live there.
 */
class RuntimeModelExecutor(
    private val providerManager: ProviderManager,
    private val usageRecorder: UsageRecorder,
    private val routingEngine: ModelRoutingEngine,
    private val runtimeFacts: RuntimeFactStore,
    private val settingsStore: SettingsStore,
    private val meter: MemoryMeter? = null,
) {
    val state: StateFlow<RuntimePersistedState> get() = routingEngine.state

    fun activeTask(operation: ModelOperation, checkpointRef: String): RuntimeTaskExecution? =
        routingEngine.activeTask(operation, checkpointRef)

    suspend fun claimResume(taskId: String): RuntimeTaskExecution? =
        routingEngine.claimResume(taskId)

    suspend fun changeRequestProfile(taskId: String, conversationId: kotlin.uuid.Uuid, profile: TaskRequestProfile?) =
        routingEngine.changeRequestProfile(taskId, conversationId, profile)

    suspend fun taskDetail(taskId: String) = runtimeFacts.taskDetail(taskId)

    suspend fun effectiveRequestProfile(task: RuntimeTaskExecution) = routingEngine.effectiveRequestProfile(task)

    suspend fun prepareStep(
        taskId: String,
        operation: ModelOperation,
        stepKey: String,
        checkpointRef: String?,
        usageTag: UsageTag,
        preferredCandidate: ModelCandidateRef? = null,
        requiredAbilities: Set<ModelAbility> = emptySet(),
        requiredInputModalities: Set<Modality> = emptySet(),
        initialProfile: TaskRequestProfile? = null,
    ): RuntimePreparedModelStep = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
        // Wake is a genuine existing activity conversation; preserve CHAT recovery, while its
        // explicitly tagged work selects the BACKGROUND configuration, not narration defaults.
        val configurationOperation = if (operation == ModelOperation.CHAT &&
            usageTag.source == UsageSource.BACKGROUND && usageTag.conversationId != null)
            ModelOperation.BACKGROUND else operation
        routingEngine.startTask(
            taskId = taskId,
            operation = operation,
            stepKey = stepKey,
            checkpointRef = checkpointRef,
            conversationId = usageTag.conversationId,
            preferredCandidate = preferredCandidate,
            requiredAbilities = requiredAbilities,
            requiredInputModalities = requiredInputModalities,
            initialProfile = initialProfile,
            assistantId = usageTag.assistantId,
            memoryStage = usageTag.memoryStage,
            configurationOperation = configurationOperation,
        )
        val selection = routingEngine.selectNext(taskId)
        val attempt = selection.attempt ?: throw waitingException(selection)
        val model = selection.model ?: run {
            routingEngine.finishAttempt(
                attemptId = attempt.id,
                succeeded = false,
                failureKind = ModelFailureKind.MODEL_UNAVAILABLE,
            )
            throw waitingException(routingEngine.selectNext(taskId))
        }
        val providerSetting = selection.providerSetting ?: run {
            routingEngine.finishAttempt(
                attemptId = attempt.id,
                succeeded = false,
                failureKind = ModelFailureKind.MODEL_UNAVAILABLE,
            )
            throw waitingException(routingEngine.selectNext(taskId))
        }
        val diagnostic = java.util.concurrent.atomic.AtomicReference<MemoryWireDiagnostic?>(null)
        val providerDelegate = providerManager.getProviderByType(providerSetting)
        val recordedTag = usageTag.copy(runtimeAttemptId = attempt.id)
        val recorded = if (usageTag.source == UsageSource.MEMORY)
            usageRecorder.wrapMemory(providerDelegate, recordedTag) { diagnostic.set(it) }
        else usageRecorder.wrap(providerDelegate, recordedTag)
        // Apply the latest task policy at dispatch, including fallbacks, streaming and approvals.
        val initialSettings = settingsStore.awaitLoaded()
        val secretary = initialSettings.assistants.singleOrNull { it.id == usageTag.assistantId }?.isSecretary == true
        val policy = if (secretary && operation == ModelOperation.CHAT) TaskContextPolicy.TOOL else operation.contextPolicy()
        val taskKey = TaskModelKey.forRequest(configurationOperation, usageTag.memoryStage, taskId, secretary)
        fun dispatch(
            messages: List<UIMessage>,
            params: TextGenerationParams,
        ): Pair<List<UIMessage>, TextGenerationParams> {
            val current = settingsStore.settingsFlow.value
            if (secretary && current.assistants.none { it.id == usageTag.assistantId && it.isSecretary && it.secretaryEnabled })
                throw TaskProfileBoundaryException("秘书已停用；未发送请求。")
            val adultPermissionEnabled = current.contextConfiguration.adultPermissionEnabled()
            val original = messages.withAdultSourcePermission(policy, adultPermissionEnabled)
            policy.validate(original)
            val profile = current.taskModelProfile(usageTag.assistantId, taskKey)
            profile?.checkCandidate(ModelCandidateRef(providerSetting.id, model.id))
            val scoped = profile?.projectInstructions(taskKey, original, params.model) ?: original
            policy.validate(scoped)
            val effort = routingEngine.limitEffort(configurationOperation, params, usageTag.assistantId, usageTag.memoryStage, taskId)
            val limited = profile?.applyRequestLimits(effort, providerSetting) ?: effort
            val bounded = if (configurationOperation == ModelOperation.COMPRESSION)
                limited.maxTokens?.let { limited.enforceOutputTokenCap(providerSetting, it) } ?: limited
                else limited
            bounded.model.requireOfficialProcessingProvider(providerSetting)
            val effective = policy.textParams(bounded, taskId)
            profile?.checkContextBudget(scoped, effective)
            return scoped to if (usageTag.source == UsageSource.MEMORY) effective.copy(singleDispatch = true) else effective
        }
        val spending = meter?.takeIf { usageTag.source == UsageSource.MEMORY }
        val meterKey = "${providerSetting.id}/${model.id}/${model.modelId}"
        val stage = usageTag.memoryStage ?: when {
            taskId.startsWith("galaxy-review/") -> "星系复核"
            taskId.startsWith("atomize/") -> "原子提取"
            operation == ModelOperation.MEMORY_EMBED -> "向量"
            operation == ModelOperation.MEMORY_EXTRACT -> "提取"
            else -> "整理"
        }
        val work = usageTag.memoryTask ?: taskId
        val provider = object : Provider<ProviderSetting> by recorded {
            override suspend fun generateEmbedding(
                providerSetting: ProviderSetting, params: me.rerere.ai.provider.EmbeddingGenerationParams,
            ): me.rerere.ai.provider.EmbeddingGenerationResult {
                val input = policy.embeddingParams(params).let {
                    if (usageTag.source == UsageSource.MEMORY) it.copy(singleDispatch = true) else it
                }
                val profile = settingsStore.settingsFlow.value.taskModelProfile(usageTag.assistantId, taskKey)
                profile?.checkCandidate(ModelCandidateRef(providerSetting.id, model.id))
                profile?.contextTokens?.let { cap ->
                    if (input.input.sumOf { me.rerere.rikkahub.data.ai.ContextComposer.estimateTextTokens(it) } > cap)
                        throw TaskProfileBoundaryException("向量任务输入超过配置预算；原文未截断、未发送。")
                }
                if (spending == null) return recorded.generateEmbedding(providerSetting, input)
                val key = spending.before(work, stage, meterKey,
                    input.input.sumOf { it.toByteArray().size + 16 }, 0)
                var done = false
                try {
                    return recorded.generateEmbedding(providerSetting, input).also { done = true }
                } finally {
                    // No usage in EmbeddingGenerationResult. Keep the reservation pending verification.
                    spending.finish(key, null, !done)
                }
            }

            override suspend fun generateText(
                providerSetting: ProviderSetting, messages: List<UIMessage>, params: TextGenerationParams,
            ): me.rerere.ai.provider.TextGenerationResult {
                val (input, effective) = dispatch(messages, params)
                if (spending == null) {
                    runtimeFacts.annotateDispatchedParameters(attempt.id, effective)
                    if (usageTag.source != UsageSource.MEMORY) return recorded.generateText(providerSetting, input, effective)
                    val observed = MemoryWorkObserver.begin(settingsStore.settingsFlow.value, usageTag,
                        attempt.id, stage, model.displayName.ifBlank { model.modelId }, input, streaming = false)
                    var done = false
                    try {
                        return recorded.generateText(providerSetting, input, effective).also {
                            done = true
                            MemoryWorkObserver.finish(observed, settingsStore.settingsFlow.value, it.message)
                        }
                    } finally {
                        if (!done) MemoryWorkObserver.finish(observed, settingsStore.settingsFlow.value, failed = true)
                    }
                }
                val bounded = spending.bounded(effective, providerSetting)
                runtimeFacts.annotateDispatchedParameters(attempt.id, bounded)
                val key = spending.before(work, stage, meterKey, spending.textInput(input, bounded),
                    bounded.maxTokens ?: model.maxOutputTokens ?: 8192, MemoryCostPolicy.forText(providerSetting, bounded))
                val observed = MemoryWorkObserver.begin(settingsStore.settingsFlow.value, usageTag,
                    attempt.id, stage, model.displayName.ifBlank { model.modelId }, input, streaming = false)
                var usage: TokenUsage? = null
                var done = false
                var differentActualModel = false
                try {
                    return recorded.generateText(providerSetting, input, bounded).also {
                        usage = it.usage
                        differentActualModel = me.rerere.rikkahub.data.ai.reportedModelDiffers(
                            it.model, it.modelEvidenceSource, bounded.model.modelId)
                        done = true
                        MemoryWorkObserver.finish(observed, settingsStore.settingsFlow.value, it.message)
                    }
                } finally {
                    if (!done) MemoryWorkObserver.finish(observed, settingsStore.settingsFlow.value, failed = true)
                    spending.finish(key, usage, !done, differentActualModel, diagnostic.get())
                }
            }

            override suspend fun streamText(
                providerSetting: ProviderSetting, messages: List<UIMessage>, params: TextGenerationParams,
            ): kotlinx.coroutines.flow.Flow<StreamChunk> {
                val (input, effective) = dispatch(messages, params)
                if (spending == null) {
                    runtimeFacts.annotateDispatchedParameters(attempt.id, effective)
                    if (usageTag.source != UsageSource.MEMORY) return recorded.streamText(providerSetting, input, effective)
                    return flow {
                        val observed = MemoryWorkObserver.begin(settingsStore.settingsFlow.value, usageTag,
                            attempt.id, stage, model.displayName.ifBlank { model.modelId }, input, streaming = true)
                        var done = false
                        try {
                            recorded.streamText(providerSetting, input, effective).collect { chunk ->
                                MemoryWorkObserver.delta(observed, settingsStore.settingsFlow.value, chunk)
                                emit(chunk)
                            }
                            done = true
                        } finally {
                            MemoryWorkObserver.finish(observed, settingsStore.settingsFlow.value, failed = !done)
                        }
                    }
                }
                return flow {
                    val bounded = spending.bounded(effective, providerSetting)
                    runtimeFacts.annotateDispatchedParameters(attempt.id, bounded)
                    val key = spending.before(work, stage, meterKey, spending.textInput(input, bounded),
                        bounded.maxTokens ?: model.maxOutputTokens ?: 8192, MemoryCostPolicy.forText(providerSetting, bounded))
                    val observed = MemoryWorkObserver.begin(settingsStore.settingsFlow.value, usageTag,
                        attempt.id, stage, model.displayName.ifBlank { model.modelId }, input, streaming = true)
                    var usage: TokenUsage? = null
                    var done = false
                    var differentActualModel = false
                    try {
                        recorded.streamText(providerSetting, input, bounded).collect { chunk ->
                            if (chunk is StreamChunk.Usage) usage = usage.merge(chunk.usage)
                            if (chunk is StreamChunk.Finish && me.rerere.rikkahub.data.ai.reportedModelDiffers(
                                    chunk.model, chunk.modelEvidenceSource, bounded.model.modelId))
                                differentActualModel = true
                            MemoryWorkObserver.delta(observed, settingsStore.settingsFlow.value, chunk)
                            emit(chunk)
                        }
                        done = true
                    } finally {
                        MemoryWorkObserver.finish(observed, settingsStore.settingsFlow.value, failed = !done)
                        spending.finish(key, usage, !done, differentActualModel, diagnostic.get())
                    }
                }
            }
        }
        val fallbackFromModel = state.value.attempts
            .filter { previous ->
                previous.taskId == attempt.taskId &&
                    previous.stepKey == attempt.stepKey &&
                    previous.attemptEpoch == attempt.attemptEpoch &&
                    previous.status == ModelAttemptStatus.FAILED &&
                    previous.startedAt <= attempt.startedAt
            }
            .maxByOrNull(ModelAttemptFact::startedAt)
            ?.modelName
        RuntimePreparedModelStep(
            execution = selection.task,
            attempt = attempt,
            model = model,
            providerSetting = providerSetting,
            provider = provider,
            fallbackFromModel = fallbackFromModel,
        )
    }

    suspend fun <T> executeSingleStep(
        taskId: String,
        operation: ModelOperation,
        checkpointRef: String,
        usageTag: UsageTag,
        preferredCandidate: ModelCandidateRef? = null,
        requiredAbilities: Set<ModelAbility> = emptySet(),
        requiredInputModalities: Set<Modality> = emptySet(),
        allowFallbackAfterRequestFailure: Boolean = true,
        request: suspend (RuntimePreparedModelStep) -> T,
        commit: suspend (T) -> Unit = {},
    ): T {
        while (true) {
            val prepared = prepareStep(
                taskId = taskId,
                operation = operation,
                stepKey = "model:0",
                checkpointRef = checkpointRef,
                usageTag = usageTag,
                preferredCandidate = preferredCandidate,
                requiredAbilities = requiredAbilities,
                requiredInputModalities = requiredInputModalities,
            )
            val value = try {
                request(prepared)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeExecutionWaitingException) {
                throw e
            } catch (e: Throwable) {
                finishFailed(prepared.attempt.id, e)
                if (operation == ModelOperation.COMPRESSION &&
                    e is me.rerere.rikkahub.data.ai.CompressionUnknownDispatchException) {
                    routingEngine.failTask(taskId, "compression_unknown_dispatch")
                    throw e
                }
                if (e is MemoryBudgetStop) {
                    routingEngine.failTask(taskId, "memory_budget")
                    throw e
                }
                if (!allowFallbackAfterRequestFailure) {
                    routingEngine.failTask(taskId, "review_request_unconfirmed")
                    throw e
                }
                continue
            }

            try {
                commit(value)
            } catch (e: CancellationException) {
                // Keep the attempt running: process/start recovery can safely replay from the same
                // business checkpoint because commit completion was not observed.
                throw e
            } catch (e: Throwable) {
                // The Provider call succeeded; the business projection did not. Record those facts
                // separately instead of misclassifying the model as failed and falling back.
                routingEngine.finishAttempt(attemptId = prepared.attempt.id, succeeded = true)
                routingEngine.failTask(taskId, "business_commit_failed:${e::class.simpleName ?: "unknown"}")
                throw e
            }
            routingEngine.finishAttempt(attemptId = prepared.attempt.id, succeeded = true)
            routingEngine.finishTask(taskId)
            return value
        }
    }

    private fun waitingException(selection: RuntimeModelSelection): RuntimeExecutionWaitingException {
        val execution = selection.task
        val failedAttempts = state.value.attempts.filter { attempt ->
            attempt.taskId == execution.taskId &&
                attempt.stepKey == execution.currentStepKey &&
                attempt.attemptEpoch == execution.attemptEpoch &&
                attempt.status == ModelAttemptStatus.FAILED
        }
        return RuntimeExecutionWaitingException(execution, failedAttempts, selection.skipped.map { it.reason })
    }

    suspend fun annotateAttempt(
        attemptId: String,
        params: me.rerere.ai.provider.TextGenerationParams,
        configuredModel: String = params.model.modelId,
        fallbackFrom: String? = null,
        assistantId: kotlin.uuid.Uuid? = null,
    ) {
        val taskId = state.value.attempts.firstOrNull { it.id == attemptId }?.taskId
        val op = state.value.tasks.firstOrNull { it.taskId == taskId }?.operation
        runtimeFacts.annotateAttempt(attemptId, op?.let { routingEngine.limitEffort(it, params, assistantId) } ?: params,
            configuredModel, fallbackFrom)
    }

    suspend fun recordProviderEvidence(
        attemptId: String,
        evidence: me.rerere.ai.ui.ModelCallEvidence,
    ) {
        runtimeFacts.recordProviderEvidence(attemptId, evidence)
    }

    suspend fun finishSingleStepSucceeded(
        taskId: String,
        attemptId: String,
    ) {
        routingEngine.finishAttempt(attemptId = attemptId, succeeded = true)
        routingEngine.finishTask(taskId)
    }

    suspend fun finishSucceeded(
        taskId: String,
        attemptId: String,
        nextStepKey: String,
    ) {
        routingEngine.finishAttempt(attemptId = attemptId, succeeded = true)
        routingEngine.completeStep(taskId = taskId, nextStepKey = nextStepKey)
    }

    suspend fun finishFailed(attemptId: String, error: Throwable) {
        if (error is CancellationException) throw error
        routingEngine.finishAttempt(
            attemptId = attemptId,
            succeeded = false,
            failureKind = classifyFailure(error),
            failureDetail = buildFailureDetail(error),
        )
        // Flex errors never enter the generic candidate fallback loop: another route may cost more.
        if (error is me.rerere.ai.provider.providers.openai.DiscountedProcessingException ||
            error is TaskProfileBoundaryException) {
            val taskId = state.value.attempts.firstOrNull { it.id == attemptId }?.taskId
            taskId?.let { routingEngine.failTask(it, if (error is TaskProfileBoundaryException) "task_profile_boundary" else "discounted_processing_stopped") }
            throw error
        }
    }

    suspend fun ensureChatTask(taskId: String, conversationId: kotlin.uuid.Uuid, checkpoint: String, assistantId: kotlin.uuid.Uuid? = null) {
        routingEngine.startTask(taskId, ModelOperation.CHAT, "model:0", checkpoint, conversationId = conversationId, assistantId = assistantId)
    }

    suspend fun markToolStarted(
        taskId: String,
        toolName: String,
        toolKey: String,
        autoRetryAllowed: Boolean,
        conversationId: kotlin.uuid.Uuid,
    ) = routingEngine.markToolStarted(taskId, toolName, toolKey, autoRetryAllowed, conversationId)

    suspend fun markToolFinished(taskId: String, toolKey: String, lease: String) =
        routingEngine.markToolFinished(taskId, toolKey, lease)

    suspend fun acceptRecoveredDecision(taskId: String, conversationId: kotlin.uuid.Uuid) {
        val task = state.value.tasks.firstOrNull { it.taskId == taskId } ?: return
        if (task.conversationId == conversationId && task.operation == ModelOperation.CHAT &&
            task.status == RuntimeExecutionStatus.WAITING_TOOL &&
            task.waitingReason == "process_interrupted_tool_confirmation"
        ) routingEngine.readyInterruptedTool(taskId, claimedByApproval = true)
    }

    suspend fun cancelWaitingApproval(taskId: String, conversationId: kotlin.uuid.Uuid) {
        val task = state.value.tasks.firstOrNull { it.taskId == taskId } ?: return
        if (task.operation != ModelOperation.CHAT || task.conversationId != conversationId) return
        if (task.status == RuntimeExecutionStatus.RUNNING ||
            (task.status == RuntimeExecutionStatus.WAITING_TOOL &&
                task.waitingReason == "process_interrupted_tool_confirmation")
        ) routingEngine.failTask(taskId, "user_stopped", cancelled = true)
    }

    suspend fun readyInterruptedTool(taskId: String) =
        routingEngine.readyInterruptedTool(taskId)

    suspend fun waitForModelDependency(
        taskId: String,
        dependencyTaskId: String,
    ): RuntimeTaskExecution = routingEngine.waitForModel(
        taskId = taskId,
        reason = "dependency_wait:$dependencyTaskId",
    )

    suspend fun waitForTool(
        taskId: String,
        toolKey: String,
        reason: String,
        autoRetryAllowed: Boolean,
        toolName: String? = null,
    ): RuntimeTaskExecution = routingEngine.waitForTool(
        taskId = taskId,
        toolKey = toolKey,
        reason = reason,
        autoRetryAllowed = autoRetryAllowed,
        toolName = toolName,
    )

    suspend fun endChatTask(taskId: String, cancelled: Boolean = false) {
        val task = state.value.tasks.firstOrNull { it.taskId == taskId } ?: return
        if (task.operation == ModelOperation.CHAT && task.status == RuntimeExecutionStatus.RUNNING) {
            routingEngine.failTask(taskId, if (cancelled) "user_stopped" else "chat_failed", cancelled)
        }
    }

    suspend fun completeTask(taskId: String) {
        routingEngine.finishTask(taskId)
    }

    /**
     * End a non-chat auxiliary Runtime task after the caller deliberately skips the work.
     * A terminal task lets the same checkpoint start a fresh attempt epoch later.
     */
    suspend fun abandonTask(taskId: String, reason: String) {
        routingEngine.failTask(taskId, reason)
    }

    private fun buildFailureDetail(error: Throwable): String = buildString {
        append(error::class.qualifiedName ?: error.javaClass.name)
        error.message?.takeIf { it.isNotBlank() }?.let { message ->
            append(": ")
            append(message.replace(Regex("\\s+"), " ").trim())
        }
    }.take(1200)

    private fun classifyFailure(error: Throwable): ModelFailureKind {
        // A protocol path such as input[401] is not a transport status.
        val message = when (error) {
            is me.rerere.ai.provider.providers.openai.OfficialResponsesFailure,
            is me.rerere.ai.provider.providers.openai.OfficialTextHttpFailure,
            is me.rerere.ai.provider.providers.openai.DiscountedProcessingException ->
                error.message.orEmpty().substringBefore(" param=")
            else -> error.message.orEmpty()
        }.lowercase()
        val type = error::class.simpleName.orEmpty().lowercase()
        return when {
            "401" in message || "403" in message || "auth" in type || "unauthorized" in message ->
                ModelFailureKind.AUTH
            "429" in message || "rate" in type || "rate limit" in message ->
                ModelFailureKind.RATE_LIMIT
            "timeout" in type || "network" in type || "connect" in type ||
                "timeout" in message || "connection" in message ->
                ModelFailureKind.NETWORK
            "model" in message && ("unavailable" in message || "not found" in message) ->
                ModelFailureKind.MODEL_UNAVAILABLE
            else -> ModelFailureKind.UNKNOWN
        }
    }
}
