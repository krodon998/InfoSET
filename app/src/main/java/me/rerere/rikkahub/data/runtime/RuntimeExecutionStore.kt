package me.rerere.rikkahub.data.runtime

import android.content.Context
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.Modality
import me.rerere.rikkahub.data.datastore.ModelCandidateRef
import me.rerere.rikkahub.data.datastore.ModelOperation
import me.rerere.rikkahub.utils.JsonInstant

@Serializable
enum class RuntimeExecutionStatus {
    RUNNING,
    WAITING_MODEL,
    WAITING_TOOL,
    WAITING_PERMISSION,
    READY_TO_RESUME,
    COMPLETED,
    FAILED,
    CANCELLED,
}

@Serializable
enum class ModelAttemptStatus { RUNNING, SUCCEEDED, FAILED, CANCELLED }

@Serializable
data class ModelRoutingSnapshot(
    val operation: ModelOperation,
    val policyVersion: Long,
    val candidatePoolVersion: Long,
    /** Set semantics: order is deliberately not a user priority list. */
    val candidates: List<ModelCandidateRef>,
    val createdAt: Long,
    val preferredCandidate: ModelCandidateRef? = null,
    val priority: List<ModelCandidateRef> = emptyList(),
    val requiredAbilities: List<ModelAbility> = emptyList(),
    val requiredInputModalities: List<Modality> = emptyList(),
)

@Serializable
data class RuntimeTaskExecution(
    val taskId: String,
    val operation: ModelOperation,
    val currentStepKey: String,
    val status: RuntimeExecutionStatus,
    val routingSnapshot: ModelRoutingSnapshot,
    /** Canonical business object/checkpoint identity only; no copied message/Vault/tool payload. */
    val checkpointRef: String? = null,
    /** Optional live capability gate; old snapshots never freeze authorization. */
    val requiredCapability: String? = null,
    val currentAttemptId: String? = null,
    val waitingReason: String? = null,
    val waitingFingerprint: String? = null,
    /** Failed attempts are only excluded inside the current epoch. A real recovery increments it. */
    val attemptEpoch: Int = 0,
    val resumeClaimId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val conversationId: kotlin.uuid.Uuid? = null,
    val completedStepKeys: List<String> = emptyList(),
    val waitingToolKey: String? = null,
    val waitingToolName: String? = null,
    val toolAutoRetryAllowed: Boolean = false,
    val activeToolKey: String? = null,
    val activeToolName: String? = null,
    val profileChanges: List<TaskProfileChange> = emptyList(),
    // Unique per dispatch, including consecutive invocations of the same directory tool.
    val activeToolLease: String? = null,
)

@Serializable
data class ModelAttemptFact(
    val id: String,
    val taskId: String,
    val stepKey: String,
    val sequence: Int,
    val attemptEpoch: Int = 0,
    val providerId: String,
    val modelId: String,
    val modelName: String,
    val status: ModelAttemptStatus,
    val decisionReason: String,
    val fallbackReason: String? = null,
    val failureReason: String? = null,
    val failureDetail: String? = null,
    val usageRecordId: Long? = null,
    val startedAt: Long,
    val endedAt: Long? = null,
)

@Serializable
data class ToolAvailabilityFact(
    val toolKey: String,
    val available: Boolean,
    val reason: String? = null,
    val changedAt: Long,
)

@Serializable
data class RuntimePersistedState(
    val tasks: List<RuntimeTaskExecution> = emptyList(),
    val attempts: List<ModelAttemptFact> = emptyList(),
    val tools: List<ToolAvailabilityFact> = emptyList(),
)

/**
 * Small process-death checkpoint store. It intentionally lives under no-backup storage: canonical
 * app data is backed up separately, while stale in-flight executions must not be resurrected on a
 * different device. The file contains ids/statuses only, never Provider secrets or private payloads.
 */
class RuntimeExecutionStore private constructor(
    root: File,
) {
    private val directory = File(root, "runtime")
    private val file = File(directory, "runtime-state.json")
    private val mutex = Mutex()
    private val _state = MutableStateFlow(readState())
    // PROCESS_START can run after the first new chat job. Only immutable task instances
    // actually loaded from disk are candidates for process-death recovery.
    private val startupTasks = _state.value.tasks.filter { it.status == RuntimeExecutionStatus.RUNNING }
        .associateBy { it.taskId }

    internal fun interruptedAtStartup(task: RuntimeTaskExecution): Boolean =
        startupTasks[task.taskId] === task

    val state: StateFlow<RuntimePersistedState> = _state.asStateFlow()

    suspend fun update(
        transform: (RuntimePersistedState) -> RuntimePersistedState,
    ): RuntimePersistedState = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity { mutex.withLock {
        val previous = _state.value
        val changed = transform(previous)
        if (changed === previous) return@withLock previous
        val next = changed.trimHistory()
        withContext(Dispatchers.IO) {
            writeState(next)
            // Cancellation on return from IO must not leave memory behind an already
            // committed disk image. The mutex still excludes the next writer here.
            _state.value = next
        }
        next
    } }

    internal suspend fun startTool(
        taskId: String,
        toolName: String,
        toolKey: String,
        autoRetryAllowed: Boolean,
        conversationId: kotlin.uuid.Uuid?,
    ): RuntimeTaskExecution = changeTool(taskId) { task ->
        if (task.activeToolKey != null || task.activeToolLease != null || task.currentAttemptId != null ||
            (conversationId != null && (task.conversationId != conversationId || task.operation != ModelOperation.CHAT))
        ) throw CancellationException("Tool turn already claimed or changed")
        task.copy(
            activeToolKey = toolKey,
            activeToolName = toolName,
            activeToolLease = UUID.randomUUID().toString(),
            toolAutoRetryAllowed = autoRetryAllowed,
            waitingToolKey = null,
            waitingToolName = null,
            waitingReason = null,
            updatedAt = System.currentTimeMillis(),
        )
    }

    internal suspend fun finishTool(taskId: String, toolKey: String, lease: String): RuntimeTaskExecution =
        changeTool(taskId) { task ->
            if (task.activeToolKey != toolKey || task.activeToolLease != lease)
                throw CancellationException("Tool result no longer owns the turn")
            task.copy(
                activeToolKey = null,
                activeToolName = null,
                activeToolLease = null,
                toolAutoRetryAllowed = false,
                updatedAt = System.currentTimeMillis(),
            )
        }

    // Validate and reserve under the same writer lock. An expired callback must never
    // recreate a missing task or switch a waiting/cancelled task back to RUNNING.
    private suspend fun changeTool(
        taskId: String,
        transform: (RuntimeTaskExecution) -> RuntimeTaskExecution,
    ): RuntimeTaskExecution {
        val next = update { current ->
            val task = current.tasks.singleOrNull { it.taskId == taskId }
            if (task == null || task.status != RuntimeExecutionStatus.RUNNING)
                throw CancellationException("Tool turn expired")
            val updated = transform(task)
            current.copy(tasks = current.tasks.map { if (it === task) updated else it })
        }
        return next.tasks.firstOrNull { it.taskId == taskId }
            ?: throw CancellationException("Tool turn expired")
    }

    suspend fun upsertTask(task: RuntimeTaskExecution) = update { old ->
        old.copy(tasks = old.tasks.filterNot { it.taskId == task.taskId } + task)
    }

    suspend fun appendAttempt(attempt: ModelAttemptFact) = update { old ->
        old.copy(attempts = old.attempts + attempt)
    }

    suspend fun updateAttempt(
        id: String,
        transform: (ModelAttemptFact) -> ModelAttemptFact,
    ) = update { old ->
        old.copy(attempts = old.attempts.map { if (it.id == id) transform(it) else it })
    }

    suspend fun setToolAvailability(fact: ToolAvailabilityFact) = update { old ->
        old.copy(tools = old.tools.filterNot { it.toolKey == fact.toolKey } + fact)
    }

    fun task(taskId: String): RuntimeTaskExecution? =
        _state.value.tasks.firstOrNull { it.taskId == taskId }

    fun attempts(taskId: String, stepKey: String? = null): List<ModelAttemptFact> =
        _state.value.attempts.filter { it.taskId == taskId && (stepKey == null || it.stepKey == stepKey) }

    private fun RuntimePersistedState.trimHistory(): RuntimePersistedState {
        val activeIds = tasks.filterNot {
            it.status in setOf(
                RuntimeExecutionStatus.COMPLETED,
                RuntimeExecutionStatus.FAILED,
                RuntimeExecutionStatus.CANCELLED,
            )
        }.mapTo(HashSet()) { it.taskId }
        val recentFinished = tasks.filter { it.taskId !in activeIds }
            .sortedByDescending { it.updatedAt }
            .take(MAX_FINISHED_TASKS)
        val keptTasks = tasks.filter { it.taskId in activeIds } + recentFinished
        val keptIds = keptTasks.mapTo(HashSet()) { it.taskId }
        val keptAttempts = attempts.filter { it.taskId in keptIds }
            .sortedByDescending { it.startedAt }
            .take(MAX_ATTEMPTS)
            .sortedBy { it.startedAt }
        return copy(tasks = keptTasks, attempts = keptAttempts)
    }

    private fun readState(): RuntimePersistedState = runCatching {
        if (!file.isFile) return@runCatching RuntimePersistedState()
        JsonInstant.decodeFromString<RuntimePersistedState>(file.readText(Charsets.UTF_8))
    }.getOrElse { RuntimePersistedState() }

    private fun writeState(state: RuntimePersistedState) {
        if (!directory.exists()) check(directory.mkdirs() || directory.isDirectory)
        val temp = File(directory, ".runtime-state-${UUID.randomUUID()}.tmp")
        temp.writeText(JsonInstant.encodeToString(RuntimePersistedState.serializer(), state), Charsets.UTF_8)
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            check(temp.delete() || !temp.exists())
        }
    }

    companion object {
        private const val MAX_FINISHED_TASKS = 128
        private const val MAX_ATTEMPTS = 2048

        fun create(context: Context) = RuntimeExecutionStore(context.noBackupFilesDir)

        internal fun inDirectory(root: File) = RuntimeExecutionStore(root)
    }
}
