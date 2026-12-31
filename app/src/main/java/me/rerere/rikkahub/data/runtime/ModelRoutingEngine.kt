package me.rerere.rikkahub.data.runtime

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Modality
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.effectiveModelPool
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.ai.provider.supportedReasoningLevels
import me.rerere.rikkahub.data.datastore.resolveModelCandidates
import me.rerere.rikkahub.data.datastore.routingForAssistant
import me.rerere.rikkahub.data.datastore.routingForMemoryStage
import me.rerere.rikkahub.data.datastore.routingForTaskProfile
import me.rerere.rikkahub.data.datastore.supportsOperation
import me.rerere.rikkahub.data.db.dao.RuntimeModelMetric
import me.rerere.rikkahub.data.db.dao.UsageRecordDAO
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository

enum class RuntimeReconcileTrigger {
    PROCESS_START,
    APP_START,
    RESTORE,
    PROVIDER_CHANGED,
    LOGIN_CHANGED,
    PERMISSION_CHANGED,
    MANUAL,
}

enum class ModelFailureKind {
    AUTH,
    NETWORK,
    RATE_LIMIT,
    MODEL_UNAVAILABLE,
    TOOL,
    UNKNOWN,
}

data class SkippedModelCandidate(
    val ref: ModelCandidateRef,
    val reason: String,
)

data class RuntimeModelSelection(
    val task: RuntimeTaskExecution,
    val attempt: ModelAttemptFact?,
    val model: Model?,
    val providerSetting: ProviderSetting?,
    val skipped: List<SkippedModelCandidate>,
) {
    val waiting: Boolean get() = attempt == null
}

/**
 * Runtime model selection for a frozen task snapshot.
 *
 * The snapshot freezes user routing configuration only. Provider enablement, credentials and
 * Daddy capability grants are checked live before every attempt, so an old task can never bypass
 * a later revocation.
 */
class ModelRoutingEngine(
    private val settingsStore: SettingsStore,
    private val availability: ProviderAvailabilityRepository,
    private val quota: ProviderRuntimeQuotaRepository,
    private val usageDao: UsageRecordDAO,
    private val runtimeStore: RuntimeExecutionStore,
    private val runtimeFacts: RuntimeFactStore,
    private val daddyHome: DaddyHomeRepository,
) {
    val state: StateFlow<RuntimePersistedState> get() = runtimeStore.state

    internal fun limitEffort(
        operation: ModelOperation,
        params: me.rerere.ai.provider.TextGenerationParams,
        assistantId: kotlin.uuid.Uuid? = null,
        memoryStage: String? = null,
        taskId: String = "",
    ): me.rerere.ai.provider.TextGenerationParams {
        val limits = settingsStore.settingsFlow.value.routingForTaskProfile(assistantId, operation, memoryStage, taskId).modelRoutingPolicy.effort
        val range = limits[operation] ?: when (operation) {
            ModelOperation.MEMORY_ORGANIZE, ModelOperation.MEMORY_EXTRACT -> limits[ModelOperation.MEMORY]
            else -> null
        } ?: return params
        val supported = params.model.supportedReasoningLevels().filterNot {
            params.model.modelId.contains("deepseek", ignoreCase = true) &&
                it in setOf(me.rerere.ai.core.ReasoningLevel.MEDIUM, me.rerere.ai.core.ReasoningLevel.XHIGH)
        }
        return params.copy(
            reasoningLevel = range.resolve(params.reasoningLevel, supported),
            customBody = params.customBody.filterNot {
                it.key.lowercase() in setOf("thinking", "reasoning", "reasoning_effort", "enable_thinking",
                    "thinking_budget", "thinking_mode", "thinkingconfig", "thinking_config")
            },
        )
    }

    fun activeTask(operation: ModelOperation, checkpointRef: String): RuntimeTaskExecution? =
        runtimeStore.state.value.tasks.asSequence()
            .filter { it.operation == operation && it.checkpointRef == checkpointRef && it.status !in TERMINAL_STATUSES }
            .maxByOrNull { it.updatedAt }

    suspend fun changeRequestProfile(taskId: String, conversationId: kotlin.uuid.Uuid, profile: TaskRequestProfile?): RuntimeTaskExecution {
        daddyHome.requireCapability(DaddyCapability.CONTEXT_TUNE)
        if (profile?.model != null) daddyHome.requireCapability(DaddyCapability.MODEL_SWITCH)
        val state = runtimeStore.update { previous ->
            val task = previous.tasks.first { it.taskId == taskId }
            check(task.status == RuntimeExecutionStatus.RUNNING && task.operation == ModelOperation.CHAT && task.conversationId == conversationId)
            require(profile?.model == null || profile.model in task.routingSnapshot.candidates) { "Model outside task routing pool" }
            if (task.profileChanges.lastOrNull()?.profile == profile) previous else {
                val now = System.currentTimeMillis()
                val updated = task.copy(profileChanges = task.profileChanges + TaskProfileChange(now, profile), updatedAt = now)
                previous.copy(tasks = previous.tasks.map { if (it.taskId == taskId) updated else it })
            }
        }
        return state.tasks.first { it.taskId == taskId }
    }

    suspend fun effectiveRequestProfile(task: RuntimeTaskExecution): TaskRequestProfile? {
        if (task.status in TERMINAL_STATUSES) return null
        val profile = task.profileChanges.lastOrNull()?.profile ?: return null
        if (!daddyHome.hasCapability(DaddyCapability.CONTEXT_TUNE)) return null
        return if (profile.model != null && !daddyHome.hasCapability(DaddyCapability.MODEL_SWITCH))
            profile.copy(model = null) else profile
    }

    suspend fun startTask(
        taskId: String,
        operation: ModelOperation,
        stepKey: String,
        checkpointRef: String? = null,
        requiredCapability: DaddyCapability? = null,
        conversationId: kotlin.uuid.Uuid? = null,
        preferredCandidate: ModelCandidateRef? = null,
        requiredAbilities: Set<ModelAbility> = emptySet(),
        requiredInputModalities: Set<Modality> = emptySet(),
        initialProfile: TaskRequestProfile? = null,
        assistantId: kotlin.uuid.Uuid? = null,
        memoryStage: String? = null,
        configurationOperation: ModelOperation = operation,
    ): RuntimeTaskExecution {
        val previousTask = runtimeStore.task(taskId)
        // A manual summary retry reuses the same boundary ID. Refresh a stalled
        // selection, never the running snapshot inside executeSingleStep's fallback loop.
        if (previousTask != null && previousTask.status !in TERMINAL_STATUSES &&
            !previousTask.refreshCompressionRoute(operation, checkpointRef)
        ) return previousTask
        settingsStore.awaitLoaded()
        val settings = settingsStore.settingsFlow.value.routingForTaskProfile(assistantId, configurationOperation, memoryStage, taskId)
        val explicitPool = settings.effectiveModelPool(configurationOperation)
        val now = System.currentTimeMillis()
        val preference = configurationOperation.routingPreference(preferredCandidate)
        val candidates = buildList {
            addAll(settings.resolveModelCandidates(configurationOperation).map { it.ref })
            if (explicitPool == null && preference != null) add(preference)
        }.distinct()
        val task = RuntimeTaskExecution(
            taskId = taskId,
            operation = operation,
            currentStepKey = stepKey,
            status = RuntimeExecutionStatus.RUNNING,
            routingSnapshot = ModelRoutingSnapshot(
                operation = operation,
                policyVersion = settings.modelRoutingPolicy.version,
                candidatePoolVersion = explicitPool?.version ?: 0L,
                candidates = candidates,
                priority = taskPriority(configurationOperation, candidates, explicitPool?.priority.orEmpty(), preference),
                createdAt = now,
                preferredCandidate = preference?.takeIf { it in candidates },
                requiredAbilities = requiredAbilities.toList(),
                requiredInputModalities = requiredInputModalities.toList(),
            ),
            checkpointRef = checkpointRef,
            requiredCapability = requiredCapability?.name,
            profileChanges = initialProfile?.takeIf { daddyHome.hasCapability(DaddyCapability.CONTEXT_TUNE) }
                ?.let { listOf(TaskProfileChange(now, it)) }.orEmpty(),
            attemptEpoch = previousTask?.attemptEpoch?.plus(1) ?: 0,
            createdAt = now,
            updatedAt = now,
            conversationId = conversationId,
        )
        runtimeStore.upsertTask(task)
        daddyHome.recordAudit(
            action = "MODEL_POLICY_SNAPSHOT",
            capability = requiredCapability,
            sourceRef = "task:$taskId",
            targetRef = "operation:${operation.name}",
            result = "SUCCEEDED",
            detail = "policy=${task.routingSnapshot.policyVersion};pool=${task.routingSnapshot.candidatePoolVersion};candidates=${task.routingSnapshot.candidates.size}",
            executionSource = "RUNTIME",
        )
        return task
    }

    suspend fun selectNext(taskId: String): RuntimeModelSelection = withContext(Dispatchers.IO) {
        val initial = requireNotNull(runtimeStore.task(taskId)) { "Unknown runtime task $taskId" }
        val liveRunning = initial.currentAttemptId?.let { id ->
            runtimeStore.attempts(taskId, initial.currentStepKey)
                .firstOrNull { it.id == id && it.status == ModelAttemptStatus.RUNNING }
        }
        if (liveRunning != null) {
            val settings = settingsStore.settingsFlow.value
            val provider = resolveProvider(settings, liveRunning.providerId)
            val model = provider?.models?.firstOrNull { it.id.toString() == liveRunning.modelId }
            return@withContext RuntimeModelSelection(initial, liveRunning, model, provider, emptyList())
        }

        if (!hasLivePermission(initial)) {
            val waiting = markWaiting(initial, RuntimeExecutionStatus.WAITING_PERMISSION, "permission_revoked")
            return@withContext RuntimeModelSelection(waiting, null, null, null, emptyList())
        }

        val settings = settingsStore.settingsFlow.value
        val failedThisEpoch = runtimeStore.attempts(taskId, initial.currentStepKey)
            .filter { it.attemptEpoch == initial.attemptEpoch && it.status == ModelAttemptStatus.FAILED }
            .mapTo(HashSet()) { it.providerId to it.modelId }
        val skipped = mutableListOf<SkippedModelCandidate>()
        val quotaByProvider = mutableMapOf<kotlin.uuid.Uuid, ProviderRuntimeQuotaStatus>()
        for (ref in initial.routingSnapshot.candidates) {
            val provider = settings.providers.firstOrNull { it.id == ref.providerId } ?: continue
            if (provider.id !in quotaByProvider && availability.status(provider).ready) {
                quotaByProvider[provider.id] = quota.status(provider)
            }
        }
        val ready = initial.routingSnapshot.candidates.mapNotNull { ref ->
            val provider = settings.providers.firstOrNull { it.id == ref.providerId }
            if (provider == null) {
                skipped += SkippedModelCandidate(ref, "provider_removed")
                return@mapNotNull null
            }
            val providerStatus = availability.status(provider)
            if (!providerStatus.ready) {
                skipped += SkippedModelCandidate(ref, providerStatus.reason)
                return@mapNotNull null
            }
            val quotaStatus = quotaByProvider[provider.id]
            if (quotaStatus?.limitReached == true) {
                skipped += SkippedModelCandidate(ref, quotaStatus.reason)
                return@mapNotNull null
            }
            val model = provider.models.firstOrNull { it.id == ref.modelId }
            if (model == null) {
                skipped += SkippedModelCandidate(ref, "model_removed")
                return@mapNotNull null
            }
            if (!model.supportsOperation(initial.operation) ||
                initial.routingSnapshot.requiredAbilities.any { it !in model.abilities } ||
                initial.routingSnapshot.requiredInputModalities.any { it !in model.inputModalities }
            ) {
                skipped += SkippedModelCandidate(ref, "capability_mismatch")
                return@mapNotNull null
            }
            if ((ref.providerId.toString() to ref.modelId.toString()) in failedThisEpoch) {
                skipped += SkippedModelCandidate(ref, "already_failed_this_step")
                return@mapNotNull null
            }
            Triple(ref, provider, model)
        }

        if (ready.isEmpty()) {
            val reason = if (skipped.any { it.reason == "already_failed_this_step" }) {
                "all_candidates_exhausted"
            } else {
                "no_available_candidate"
            }
            val waiting = markWaiting(initial, RuntimeExecutionStatus.WAITING_MODEL, reason)
            auditDecision(waiting, null, skipped, reason)
            return@withContext RuntimeModelSelection(waiting, null, null, null, skipped)
        }

        val metrics = usageMetrics()
        val requested = effectiveRequestProfile(initial)?.model
        val preferred = initial.routingSnapshot.preferredCandidate
        val ranked = ready.sortedWith(
            compareBy<Triple<ModelCandidateRef, me.rerere.ai.provider.ProviderSetting, Model>> {
                if (it.first == requested) 0 else 1
            }.thenBy {
                initial.routingSnapshot.priority.indexOf(it.first).let { index -> if (index < 0) Int.MAX_VALUE else index }
            }.thenBy {
                if (it.first == preferred) 0 else 1
            }.thenBy {
                metrics[it.first.providerId.toString() to it.first.modelId.toString()]
                    ?.averageEstimatedCostMicros ?: Double.POSITIVE_INFINITY
            }.thenBy {
                metrics[it.first.providerId.toString() to it.first.modelId.toString()]
                    ?.averageDurationMs ?: Double.POSITIVE_INFINITY
            }.thenBy { it.first.providerId.toString() }
                .thenBy { it.first.modelId.toString() }
        )
        val chosen = ranked.first()
        val now = System.currentTimeMillis()
        val stepAttempts = runtimeStore.attempts(taskId, initial.currentStepKey)
        val sequence = stepAttempts.size + 1
        val fallbackReason = stepAttempts
            .lastOrNull { it.attemptEpoch == initial.attemptEpoch && it.status == ModelAttemptStatus.FAILED }
            ?.failureReason
        val attempt = ModelAttemptFact(
            id = UUID.randomUUID().toString(),
            taskId = taskId,
            stepKey = initial.currentStepKey,
            sequence = sequence,
            attemptEpoch = initial.attemptEpoch,
            providerId = chosen.first.providerId.toString(),
            modelId = chosen.first.modelId.toString(),
            modelName = chosen.third.modelId,
            status = ModelAttemptStatus.RUNNING,
            decisionReason = routingReason(
                metrics[chosen.first.providerId.toString() to chosen.first.modelId.toString()],
                quotaByProvider[chosen.first.providerId],
            ),
            fallbackReason = fallbackReason,
            startedAt = now,
        )
        var accepted = false
        val updatedState = runtimeStore.update { state ->
            val current = state.tasks.firstOrNull { it.taskId == taskId } ?: return@update state
            val alreadyRunning = current.currentAttemptId?.let { id ->
                state.attempts.any { it.id == id && it.status == ModelAttemptStatus.RUNNING }
            } == true
            if (current.status in TERMINAL_STATUSES || current.activeToolKey != null)
                throw kotlinx.coroutines.CancellationException("Model step no longer owns the turn")
            if (alreadyRunning || current.currentStepKey != initial.currentStepKey) return@update state
            accepted = true
            state.copy(
                tasks = state.tasks.map {
                    if (it.taskId == taskId) it.copy(
                        status = RuntimeExecutionStatus.RUNNING,
                        currentAttemptId = attempt.id,
                        waitingReason = null,
                        waitingFingerprint = null,
                        resumeClaimId = null,
                        waitingToolKey = null,
                        waitingToolName = null,
                        toolAutoRetryAllowed = false,
                        activeToolKey = null,
                        activeToolName = null,
                        activeToolLease = null,
                        updatedAt = now,
                    ) else it
                },
                attempts = state.attempts + attempt,
            )
        }
        if (!accepted) {
            val current = updatedState.tasks.first { it.taskId == taskId }
            val currentAttempt = current.currentAttemptId?.let { id ->
                updatedState.attempts.firstOrNull { it.id == id }
            }
            val provider = currentAttempt?.let { resolveProvider(settings, it.providerId) }
            val model = currentAttempt?.let { attempt ->
                provider?.models?.firstOrNull { it.id.toString() == attempt.modelId }
            }
            return@withContext RuntimeModelSelection(current, currentAttempt, model, provider, skipped)
        }
        val task = updatedState.tasks.first { it.taskId == taskId }
        runtimeFacts.recordAttemptStarted(
            task = task,
            attempt = attempt,
            providerName = chosen.second.name,
            modelDisplayName = chosen.third.displayName,
        )
        auditDecision(task, attempt, skipped, attempt.decisionReason)
        RuntimeModelSelection(task, attempt, chosen.third, chosen.second, skipped)
    }

    suspend fun finishAttempt(
        attemptId: String,
        succeeded: Boolean,
        failureKind: ModelFailureKind? = null,
        failureDetail: String? = null,
        usageRecordId: Long? = null,
    ) {
        val now = System.currentTimeMillis()
        var taskId: String? = null
        var providerId: String? = null
        var modelId: String? = null
        runtimeStore.update { state ->
            val attempt = state.attempts.firstOrNull { it.id == attemptId } ?: return@update state
            if (attempt.status != ModelAttemptStatus.RUNNING) return@update state
            taskId = attempt.taskId
            providerId = attempt.providerId
            modelId = attempt.modelId
            state.copy(
                attempts = state.attempts.map {
                    if (it.id == attemptId) it.copy(
                        status = if (succeeded) ModelAttemptStatus.SUCCEEDED else ModelAttemptStatus.FAILED,
                        failureReason = failureKind?.name,
                        failureDetail = failureDetail,
                        usageRecordId = usageRecordId,
                        endedAt = now,
                    ) else it
                },
                tasks = state.tasks.map {
                    if (it.taskId == attempt.taskId && it.currentAttemptId == attemptId) {
                        it.copy(currentAttemptId = null, updatedAt = now)
                    } else it
                },
            )
        }
        runtimeFacts.finishAttempt(
            attemptId = attemptId,
            status = if (succeeded) ModelAttemptStatus.SUCCEEDED else ModelAttemptStatus.FAILED,
            failureReason = failureKind?.name,
            finishedAt = now,
        )
        taskId?.let { id ->
            daddyHome.recordAudit(
                action = if (succeeded) "MODEL_ATTEMPT_SUCCEEDED" else "MODEL_ATTEMPT_FAILED",
                sourceRef = "task:$id",
                targetRef = "provider:$providerId/model:$modelId",
                result = if (succeeded) "SUCCEEDED" else "FAILED",
                detail = failureKind?.let { "reason=${it.name}" } ?: "completed",
                executionSource = "RUNTIME",
            )
        }
    }

    suspend fun completeStep(
        taskId: String,
        nextStepKey: String? = null,
        checkpointRef: String? = null,
    ): RuntimeTaskExecution {
        val now = System.currentTimeMillis()
        val state = runtimeStore.update { current ->
            current.copy(tasks = current.tasks.map { task ->
                if (task.taskId != taskId) task else task.copy(
                    currentStepKey = nextStepKey ?: task.currentStepKey,
                    status = if (nextStepKey == null) RuntimeExecutionStatus.COMPLETED else RuntimeExecutionStatus.RUNNING,
                    checkpointRef = checkpointRef ?: task.checkpointRef,
                    currentAttemptId = null,
                    waitingReason = null,
                    waitingFingerprint = null,
                    resumeClaimId = null,
                    waitingToolKey = null,
                    waitingToolName = null,
                    toolAutoRetryAllowed = false,
                    activeToolKey = null,
                    activeToolName = null,
                    activeToolLease = null,
                    attemptEpoch = if (nextStepKey == null) task.attemptEpoch else task.attemptEpoch + 1,
                    completedStepKeys = if (task.currentStepKey in task.completedStepKeys) {
                        task.completedStepKeys
                    } else {
                        task.completedStepKeys + task.currentStepKey
                    },
                    updatedAt = now,
                )
            })
        }
        return requireNotNull(state.tasks.firstOrNull { it.taskId == taskId })
    }

    suspend fun markToolStarted(
        taskId: String,
        toolName: String,
        toolKey: String,
        autoRetryAllowed: Boolean,
        conversationId: kotlin.uuid.Uuid? = null,
    ): RuntimeTaskExecution =
        runtimeStore.startTool(taskId, toolName, toolKey, autoRetryAllowed, conversationId)

    suspend fun markToolFinished(taskId: String, toolKey: String, lease: String): RuntimeTaskExecution =
        runtimeStore.finishTool(taskId, toolKey, lease)

    suspend fun waitForModel(
        taskId: String,
        reason: String,
    ): RuntimeTaskExecution {
        val task = requireNotNull(runtimeStore.task(taskId)) { "Unknown runtime task $taskId" }
        return markWaiting(task, RuntimeExecutionStatus.WAITING_MODEL, reason)
    }

    suspend fun waitForTool(
        taskId: String,
        toolKey: String,
        reason: String,
        autoRetryAllowed: Boolean,
        toolName: String? = null,
    ): RuntimeTaskExecution {
        val now = System.currentTimeMillis()
        val state = runtimeStore.update { current ->
            val owner = current.tasks.singleOrNull { it.taskId == taskId }
            if (owner == null || owner.status != RuntimeExecutionStatus.RUNNING ||
                (owner.activeToolKey != null && owner.activeToolKey != toolKey)
            ) throw kotlinx.coroutines.CancellationException("Tool wait no longer owns the turn")
            current.copy(tasks = current.tasks.map { task ->
                if (task.taskId != taskId) task else task.copy(
                    status = RuntimeExecutionStatus.WAITING_TOOL,
                    currentAttemptId = null,
                    waitingReason = reason,
                    waitingFingerprint = null,
                    resumeClaimId = null,
                    waitingToolKey = toolKey,
                    waitingToolName = toolName ?: task.activeToolName,
                    toolAutoRetryAllowed = autoRetryAllowed,
                    activeToolKey = null,
                    activeToolName = null,
                    activeToolLease = null,
                    updatedAt = now,
                )
            })
        }
        val task = state.tasks.firstOrNull { it.taskId == taskId }
            ?: throw kotlinx.coroutines.CancellationException("Tool wait expired")
        daddyHome.recordAudit(
            action = "TOOL_UNAVAILABLE",
            sourceRef = "task:$taskId",
            targetRef = "tool:$toolKey",
            result = "WAITING",
            detail = "reason=$reason;autoRetry=$autoRetryAllowed",
            executionSource = "RUNTIME",
        )
        return task
    }

    suspend fun updateToolAvailability(
        toolKey: String,
        available: Boolean,
        reason: String,
    ): List<String> {
        val previous = runtimeStore.state.value.tools.firstOrNull { it.toolKey == toolKey }
        if (previous?.available == available && previous.reason == reason) return emptyList()
        runtimeStore.setToolAvailability(
            ToolAvailabilityFact(
                toolKey = toolKey,
                available = available,
                reason = reason,
                changedAt = System.currentTimeMillis(),
            )
        )
        if (!available) return emptyList()

        val ready = mutableListOf<String>()
        runtimeStore.update { current ->
            current.copy(tasks = current.tasks.map { task ->
                if (task.status == RuntimeExecutionStatus.WAITING_TOOL &&
                    task.waitingToolKey == toolKey &&
                    task.toolAutoRetryAllowed
                ) {
                    ready += task.taskId
                    task.copy(
                        status = RuntimeExecutionStatus.READY_TO_RESUME,
                        waitingReason = null,
                        resumeClaimId = null,
                        attemptEpoch = task.attemptEpoch + 1,
                        updatedAt = System.currentTimeMillis(),
                    )
                } else {
                    task
                }
            })
        }
        ready.forEach { taskId ->
            daddyHome.recordAudit(
                action = "TOOL_RESUME_READY",
                sourceRef = "task:$taskId",
                targetRef = "tool:$toolKey",
                result = "SUCCEEDED",
                detail = "reason=$reason",
                executionSource = "RUNTIME",
            )
        }
        return ready
    }

    suspend fun failTask(
        taskId: String,
        reason: String,
        cancelled: Boolean = false,
    ): RuntimeTaskExecution {
        val now = System.currentTimeMillis()
        val state = runtimeStore.update { current ->
            val task = current.tasks.firstOrNull { it.taskId == taskId } ?: return@update current
            if (task.status in TERMINAL_STATUSES) return@update current
            current.copy(tasks = current.tasks.map { task ->
                if (task.taskId != taskId) task else task.copy(
                    status = if (cancelled) RuntimeExecutionStatus.CANCELLED else RuntimeExecutionStatus.FAILED,
                    currentAttemptId = null,
                    waitingReason = reason,
                    waitingFingerprint = null,
                    resumeClaimId = null,
                    waitingToolKey = null,
                    waitingToolName = null,
                    toolAutoRetryAllowed = false,
                    activeToolKey = null,
                    activeToolName = null,
                    activeToolLease = null,
                    updatedAt = now,
                )
            }, attempts = current.attempts.map { attempt ->
                if (attempt.taskId == taskId && attempt.status == ModelAttemptStatus.RUNNING)
                    attempt.copy(status = if (cancelled) ModelAttemptStatus.CANCELLED else ModelAttemptStatus.FAILED,
                        endedAt = now, failureReason = reason)
                else attempt
            })
        }
        daddyHome.recordAudit(
            action = if (cancelled) "RUNTIME_TASK_CANCELLED" else "RUNTIME_TASK_FAILED",
            sourceRef = "task:$taskId",
            result = if (cancelled) "CANCELLED" else "FAILED",
            detail = "reason=$reason",
            executionSource = "RUNTIME",
        )
        return requireNotNull(state.tasks.firstOrNull { it.taskId == taskId })
    }

    suspend fun finishTask(taskId: String): RuntimeTaskExecution {
        val now = System.currentTimeMillis()
        val state = runtimeStore.update { current ->
            current.copy(tasks = current.tasks.map { task ->
                if (task.taskId != taskId) task else task.copy(
                    status = RuntimeExecutionStatus.COMPLETED,
                    currentAttemptId = null,
                    waitingReason = null,
                    waitingFingerprint = null,
                    resumeClaimId = null,
                    waitingToolKey = null,
                    waitingToolName = null,
                    toolAutoRetryAllowed = false,
                    activeToolKey = null,
                    activeToolName = null,
                    activeToolLease = null,
                    updatedAt = now,
                )
            })
        }
        return requireNotNull(state.tasks.firstOrNull { it.taskId == taskId })
    }

    /**
     * Reconcile only changes a waiting task into READY_TO_RESUME. The business executor must claim
     * it separately, which makes repeated app opens/reconcile events idempotent.
     */
    suspend fun reconcile(trigger: RuntimeReconcileTrigger): List<String> {
        settingsStore.awaitLoaded()
        if (trigger == RuntimeReconcileTrigger.PROCESS_START) recoverInterruptedRunning()
        val current = runtimeStore.state.value
        val readyIds = mutableListOf<String>()
        for (task in current.tasks) {
            if (task.status !in setOf(
                    RuntimeExecutionStatus.WAITING_MODEL,
                    RuntimeExecutionStatus.WAITING_PERMISSION,
                )
            ) continue
            if (!hasLivePermission(task)) continue
            val fingerprint = availabilityFingerprint(task)
            val hasReady = hasLiveCandidate(task)
            if (!hasReady) continue
            val changed = task.waitingFingerprint != fingerprint
            val mayRetry = when {
                task.status == RuntimeExecutionStatus.WAITING_PERMISSION ->
                    trigger in setOf(
                        RuntimeReconcileTrigger.PERMISSION_CHANGED,
                        RuntimeReconcileTrigger.MANUAL,
                        RuntimeReconcileTrigger.PROCESS_START,
                        RuntimeReconcileTrigger.APP_START,
                    )

                task.waitingReason == "all_candidates_exhausted" ->
                    trigger in setOf(
                        RuntimeReconcileTrigger.PROVIDER_CHANGED,
                        RuntimeReconcileTrigger.LOGIN_CHANGED,
                        RuntimeReconcileTrigger.MANUAL,
                    ) && changed

                else -> changed || trigger == RuntimeReconcileTrigger.MANUAL ||
                    trigger == RuntimeReconcileTrigger.PROCESS_START
            }
            if (!mayRetry) continue
            val now = System.currentTimeMillis()
            runtimeStore.upsertTask(
                task.copy(
                    status = RuntimeExecutionStatus.READY_TO_RESUME,
                    waitingReason = null,
                    waitingFingerprint = null,
                    currentAttemptId = null,
                    attemptEpoch = task.attemptEpoch + 1,
                    updatedAt = now,
                )
            )
            daddyHome.recordAudit(
                action = "MODEL_RESUME_READY",
                sourceRef = "task:${task.taskId}",
                targetRef = "step:${task.currentStepKey}",
                result = "SUCCEEDED",
                detail = "trigger=${trigger.name}",
                executionSource = "RUNTIME",
            )
            readyIds += task.taskId
        }
        return readyIds
    }

    suspend fun readyInterruptedTool(taskId: String, claimedByApproval: Boolean = false): RuntimeTaskExecution? {
        var ready: RuntimeTaskExecution? = null
        runtimeStore.update { state ->
            state.copy(tasks = state.tasks.map { task ->
                if (task.taskId == taskId &&
                    task.status == RuntimeExecutionStatus.WAITING_TOOL &&
                    task.waitingReason == "process_interrupted_tool_confirmation"
                ) {
                    task.copy(
                        status = if (claimedByApproval) RuntimeExecutionStatus.RUNNING else RuntimeExecutionStatus.READY_TO_RESUME,
                        waitingReason = null,
                        waitingToolKey = null,
                        waitingToolName = null,
                        activeToolKey = null,
                        activeToolName = null,
                        activeToolLease = null,
                        toolAutoRetryAllowed = false,
                        resumeClaimId = null,
                        attemptEpoch = task.attemptEpoch + 1,
                        updatedAt = System.currentTimeMillis(),
                    ).also { ready = it }
                } else task
            })
        }
        return ready
    }

    private suspend fun recoverInterruptedRunning() {
        var interrupted = emptyList<RuntimeTaskExecution>()
        val now = System.currentTimeMillis()
        runtimeStore.update { state ->
            interrupted = state.tasks.filter(runtimeStore::interruptedAtStartup)
            if (interrupted.isEmpty()) return@update state
            val attemptIds = interrupted.mapNotNull { it.currentAttemptId }.toSet()
            state.copy(
                attempts = state.attempts.map { attempt ->
                    if (attempt.id in attemptIds && attempt.status == ModelAttemptStatus.RUNNING) {
                        attempt.copy(
                            status = ModelAttemptStatus.CANCELLED,
                            failureReason = "process_interrupted",
                            endedAt = now,
                        )
                    } else attempt
                },
                tasks = state.tasks.map { task ->
                    if (!runtimeStore.interruptedAtStartup(task)) return@map task
                    when {
                        task.currentAttemptId != null -> task.copy(
                            status = RuntimeExecutionStatus.WAITING_MODEL,
                            currentAttemptId = null,
                            waitingReason = "process_interrupted_model",
                            waitingFingerprint = null,
                            resumeClaimId = null,
                            updatedAt = now,
                        )
                        task.activeToolKey != null && task.toolAutoRetryAllowed -> task.copy(
                            status = RuntimeExecutionStatus.READY_TO_RESUME,
                            waitingReason = null,
                            waitingToolKey = null,
                            waitingToolName = null,
                            activeToolKey = null,
                            activeToolName = null,
                            activeToolLease = null,
                            resumeClaimId = null,
                            attemptEpoch = task.attemptEpoch + 1,
                            updatedAt = now,
                        )
                        task.activeToolKey != null -> task.copy(
                            status = RuntimeExecutionStatus.WAITING_TOOL,
                            waitingReason = "process_interrupted_tool_confirmation",
                            waitingToolKey = task.activeToolKey,
                            waitingToolName = task.activeToolName,
                            activeToolKey = null,
                            activeToolName = null,
                            activeToolLease = null,
                            resumeClaimId = null,
                            updatedAt = now,
                        )
                        else -> task.copy(
                            status = RuntimeExecutionStatus.READY_TO_RESUME,
                            resumeClaimId = null,
                            attemptEpoch = task.attemptEpoch + 1,
                            updatedAt = now,
                        )
                    }
                },
            )
        }
        interrupted.mapNotNull { it.currentAttemptId }.toSet().forEach { attemptId ->
            runtimeFacts.finishAttempt(
                attemptId = attemptId,
                status = ModelAttemptStatus.CANCELLED,
                failureReason = "process_interrupted",
                finishedAt = now,
            )
        }
        interrupted.forEach { task ->
            daddyHome.recordAudit(
                action = "PROCESS_RECOVERY",
                sourceRef = "task:${task.taskId}",
                targetRef = task.activeToolKey?.let { "tool:$it" } ?: "step:${task.currentStepKey}",
                result = "WAITING",
                detail = when {
                    task.currentAttemptId != null -> "model_interrupted"
                    task.activeToolKey != null && task.toolAutoRetryAllowed -> "safe_tool_resume"
                    task.activeToolKey != null -> "tool_confirmation_required"
                    else -> "step_resume"
                },
                executionSource = "RUNTIME",
            )
        }
    }

    /** Atomic resume claim: the same task can be claimed once per reconcile. */
    suspend fun claimResume(taskId: String): RuntimeTaskExecution? {
        var claimed: RuntimeTaskExecution? = null
        val claimId = UUID.randomUUID().toString()
        runtimeStore.update { state ->
            state.copy(tasks = state.tasks.map { task ->
                if (task.taskId != taskId || task.status != RuntimeExecutionStatus.READY_TO_RESUME) {
                    task
                } else {
                    task.copy(
                        status = RuntimeExecutionStatus.RUNNING,
                        resumeClaimId = claimId,
                        updatedAt = System.currentTimeMillis(),
                    ).also { claimed = it }
                }
            })
        }
        return claimed
    }

    private suspend fun hasLivePermission(task: RuntimeTaskExecution): Boolean {
        val capability = task.requiredCapability
            ?.let { runCatching { DaddyCapability.valueOf(it) }.getOrNull() }
            ?: return true
        return daddyHome.hasCapability(capability)
    }

    private fun hasLiveCandidate(task: RuntimeTaskExecution): Boolean {
        val settings = settingsStore.settingsFlow.value
        return task.routingSnapshot.candidates.any { ref ->
            val provider = settings.providers.firstOrNull { it.id == ref.providerId } ?: return@any false
            if (!availability.status(provider).ready) return@any false
            provider.models.any { model ->
                model.id == ref.modelId &&
                    model.supportsOperation(task.operation) &&
                    task.routingSnapshot.requiredAbilities.all { it in model.abilities } &&
                    task.routingSnapshot.requiredInputModalities.all { it in model.inputModalities }
            }
        }
    }

    private fun availabilityFingerprint(task: RuntimeTaskExecution): String {
        val settings = settingsStore.settingsFlow.value
        return task.routingSnapshot.candidates
            .sortedWith(compareBy<ModelCandidateRef> { it.providerId.toString() }.thenBy { it.modelId.toString() })
            .joinToString("|") { ref ->
                val provider = settings.providers.firstOrNull { it.id == ref.providerId }
                val state = provider?.let(availability::status)?.availability?.name ?: "REMOVED"
                "${ref.providerId}:${ref.modelId}:$state"
            }
    }

    private suspend fun markWaiting(
        task: RuntimeTaskExecution,
        status: RuntimeExecutionStatus,
        reason: String,
    ): RuntimeTaskExecution {
        val waiting = task.copy(
            status = status,
            currentAttemptId = null,
            waitingReason = reason,
            waitingFingerprint = availabilityFingerprint(task),
            resumeClaimId = null,
            waitingToolKey = null,
            waitingToolName = null,
            toolAutoRetryAllowed = false,
            activeToolKey = null,
            activeToolName = null,
            activeToolLease = null,
            updatedAt = System.currentTimeMillis(),
        )
        runtimeStore.upsertTask(waiting)
        daddyHome.recordAudit(
            action = when (status) {
                RuntimeExecutionStatus.WAITING_PERMISSION -> "WAITING_PERMISSION"
                else -> "WAITING_MODEL"
            },
            sourceRef = "task:${task.taskId}",
            targetRef = "step:${task.currentStepKey}",
            result = "WAITING",
            detail = "reason=$reason",
            executionSource = "RUNTIME",
        )
        return waiting
    }

    private suspend fun usageMetrics(): Map<Pair<String, String>, RuntimeModelMetric> {
        val since = System.currentTimeMillis() - ROUTING_HISTORY_MS
        return usageDao.getRuntimeModelMetrics(since).associateBy { it.providerId to it.modelId }
    }

    private fun routingReason(
        metric: RuntimeModelMetric?,
        quotaStatus: ProviderRuntimeQuotaStatus?,
    ): String = buildString {
        append(if (metric == null) "available_capable_no_history" else "available_capable_historical_estimate")
        if (quotaStatus?.known == true) {
            append("+")
            append(quotaStatus.reason)
        }
    }

    private suspend fun auditDecision(
        task: RuntimeTaskExecution,
        attempt: ModelAttemptFact?,
        skipped: List<SkippedModelCandidate>,
        reason: String,
    ) {
        daddyHome.recordAudit(
            action = if (attempt == null) "MODEL_SELECTION_WAIT" else "MODEL_SELECTED",
            sourceRef = "task:${task.taskId}",
            targetRef = attempt?.let { "provider:${it.providerId}/model:${it.modelId}" },
            result = if (attempt == null) "WAITING" else "SUCCEEDED",
            detail = buildString {
                append("reason=")
                append(reason)
                append(";policy=")
                append(task.routingSnapshot.policyVersion)
                append(";pool=")
                append(task.routingSnapshot.candidatePoolVersion)
                if (skipped.isNotEmpty()) {
                    append(";skipped=")
                    append(skipped.joinToString(",") { "${it.ref.providerId}/${it.ref.modelId}:${it.reason}" })
                }
            },
            executionSource = "RUNTIME",
        )
    }

    private fun resolveProvider(settings: Settings, providerId: String): ProviderSetting? =
        settings.providers.firstOrNull { it.id.toString() == providerId }

    private fun resolveModel(settings: Settings, providerId: String, modelId: String): Model? =
        resolveProvider(settings, providerId)
            ?.models?.firstOrNull { it.id.toString() == modelId }

    companion object {
        private val TERMINAL_STATUSES = setOf(
            RuntimeExecutionStatus.COMPLETED,
            RuntimeExecutionStatus.FAILED,
            RuntimeExecutionStatus.CANCELLED,
        )
        private const val ROUTING_HISTORY_MS = 30L * 24L * 60L * 60L * 1000L
    }
}

// Freeze a window's allowed selection first. Eligibility and failure checks still run on every attempt.
internal fun taskPriority(
    operation: ModelOperation,
    candidates: List<ModelCandidateRef>,
    priority: List<ModelCandidateRef>,
    preferred: ModelCandidateRef?,
): List<ModelCandidateRef> {
    val allowed = priority.filter { it in candidates }
    if (operation != ModelOperation.CHAT || preferred == null || preferred !in candidates) return allowed
    return listOf(preferred) + allowed.filterNot { it == preferred }
}

// The window identifies the evidence and usage owner. Only memory settings select a processing model.
internal fun RuntimeTaskExecution.refreshCompressionRoute(request: ModelOperation, boundary: String?): Boolean =
    request == ModelOperation.COMPRESSION && operation == request &&
        boundary != null && checkpointRef == boundary && currentAttemptId == null &&
        activeToolKey == null && resumeClaimId == null && requiredCapability == null &&
        (status == RuntimeExecutionStatus.READY_TO_RESUME ||
            (status == RuntimeExecutionStatus.WAITING_MODEL &&
                (waitingReason == "no_available_candidate" || waitingReason == "all_candidates_exhausted")))

internal fun ModelOperation.routingPreference(candidate: ModelCandidateRef?): ModelCandidateRef? = when (this) {
    ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE -> null
    else -> candidate
}
