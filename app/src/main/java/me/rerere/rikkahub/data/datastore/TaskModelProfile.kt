package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.Serializable
import me.rerere.rikkahub.data.ai.ContextPreset
import me.rerere.ai.provider.providers.openai.OfficialOpenAITier
import kotlin.uuid.Uuid

/** Stable task identity; stored separately from the durable runtime operation/state machine. */
@Serializable
enum class TaskModelKey(val operation: ModelOperation) {
    CHAT(ModelOperation.CHAT), SECRETARY(ModelOperation.CHAT),
    FAST_DEFAULT(ModelOperation.TITLE), PRIVATE_VAULT(ModelOperation.CHAT),
    TITLE(ModelOperation.TITLE), SUGGESTION(ModelOperation.SUGGESTION), OCR(ModelOperation.OCR),
    TRANSLATION(ModelOperation.TRANSLATION), COMPRESSION(ModelOperation.COMPRESSION),
    TOOL_REASONING(ModelOperation.TOOL_REASONING), BACKGROUND(ModelOperation.BACKGROUND),
    MEMORY_DEFAULT(ModelOperation.MEMORY), ATOM_EXTRACT(ModelOperation.MEMORY_EXTRACT),
    MEMORY_BATCH_EXTRACT(ModelOperation.MEMORY_EXTRACT), MEMORY_ORGANIZE(ModelOperation.MEMORY_ORGANIZE),
    GALAXY_ASSIGN(ModelOperation.MEMORY_ORGANIZE), GALAXY_NAME(ModelOperation.MEMORY_ORGANIZE),
    GALAXY_REVIEW(ModelOperation.MEMORY_ORGANIZE), GALAXY_LEDGER(ModelOperation.MEMORY_ORGANIZE),
    MEMORY_DECISION(ModelOperation.MEMORY_ORGANIZE), DREAM(ModelOperation.MEMORY_ORGANIZE),
    SEGMENT_REWRITE(ModelOperation.MEMORY_ORGANIZE), MEMORY_EMBED(ModelOperation.MEMORY_EMBED);

    companion object {
        fun forRequest(operation: ModelOperation, memoryStage: String? = null, taskId: String = "",
                       secretary: Boolean = false): TaskModelKey = when (operation) {
            ModelOperation.CHAT -> if (secretary) SECRETARY else CHAT
            ModelOperation.TITLE -> TITLE
            ModelOperation.SUGGESTION -> SUGGESTION
            ModelOperation.OCR -> OCR
            ModelOperation.TRANSLATION -> TRANSLATION
            ModelOperation.COMPRESSION -> COMPRESSION
            ModelOperation.TOOL_REASONING -> TOOL_REASONING
            ModelOperation.BACKGROUND -> BACKGROUND
            ModelOperation.MEMORY -> MEMORY_DEFAULT
            ModelOperation.MEMORY_EMBED -> MEMORY_EMBED
            ModelOperation.MEMORY_EXTRACT -> when {
                memoryStage == "原子提取" || memoryStage == ATOM_EXTRACT.name ||
                    taskId.startsWith("atomize/") -> ATOM_EXTRACT
                else -> MEMORY_BATCH_EXTRACT
            }
            ModelOperation.MEMORY_ORGANIZE -> when (memoryStage) {
                "漂流归类", GALAXY_ASSIGN.name -> GALAXY_ASSIGN
                "星系命名", GALAXY_NAME.name -> GALAXY_NAME
                "星系复核", "复核", GALAXY_REVIEW.name -> GALAXY_REVIEW
                "星系账本", "星系写回", GALAXY_LEDGER.name -> GALAXY_LEDGER
                "总决策", MEMORY_DECISION.name -> MEMORY_DECISION
                "做梦", DREAM.name -> DREAM
                "记忆片段重写", SEGMENT_REWRITE.name -> SEGMENT_REWRITE
                else -> when {
                    taskId.startsWith("galaxy-review/") -> GALAXY_REVIEW
                    taskId.startsWith("galaxy-name/") || taskId.startsWith("memory-galaxy-name:") -> GALAXY_NAME
                    taskId.startsWith("memory-segment/") || taskId.startsWith("segment-rewrite/") || taskId.startsWith("segment:") -> SEGMENT_REWRITE
                    else -> MEMORY_ORGANIZE
                }
            }
        }
    }
}

/** Task-owned static instructions only. Dynamic retrieval/authorization remains in the task's
 * existing business flow; these cannot create capabilities or import another owner’s context. */
@Serializable
enum class TaskInstructionRole { SYSTEM, USER }

@Serializable
data class TaskContextInstruction(
    val id: String,
    val text: String,
    val role: TaskInstructionRole = TaskInstructionRole.SYSTEM,
    val enabled: Boolean = true,
    val modelIds: Set<String> = emptySet(),
    /** Optional instruction-only size gate (estimated tokens). Never truncates source material. */
    val tokenBudget: Int? = null,
)

@Serializable
data class TaskModelProfile(
    val pool: OperationModelPool? = null,
    val effort: EffortRange? = null,
    val maxOutputTokens: Int? = null,
    /** Estimated input budget; complete mandatory source is preserved or dispatch is refused. */
    val contextTokens: Int? = null,
    val instructions: List<TaskContextInstruction>? = null,
    val serviceTier: OfficialOpenAITier? = null,
    val revision: Long = 0,
    // Omitted on all existing records. A secretary owns the controls over her own instruction IDs.
    val secretaryPresets: List<ContextPreset> = emptyList(),
    val activeSecretaryPresetId: String? = null,
)

fun TaskModelKey.allowedInstructionRoles(): Set<TaskInstructionRole> = when (this) {
    // CHAT already has the full ContextWorkbench, not a second context editor.
    TaskModelKey.CHAT, TaskModelKey.MEMORY_EMBED, TaskModelKey.FAST_DEFAULT, TaskModelKey.PRIVATE_VAULT -> emptySet()
    TaskModelKey.TITLE, TaskModelKey.SUGGESTION, TaskModelKey.TRANSLATION -> setOf(TaskInstructionRole.USER)
    else -> setOf(TaskInstructionRole.SYSTEM, TaskInstructionRole.USER)
}

/** A missing owner profile inherits the shared task defaults only for non-secretary tasks.
 * A present profile's null fields follow those defaults independently; explicit empty pool or
 * instruction list is authoritative. A secretary never inherits anybody else's configuration. */
internal fun Settings.taskModelProfile(ownerId: Uuid?, key: TaskModelKey): TaskModelProfile? {
    val actor = if (ownerId == null) null else assistants.singleOrNull { it.id == ownerId } ?: return null
    if (key == TaskModelKey.PRIVATE_VAULT) {
        // Pinned private work may use only its owner's local budgets, never an inherited shared route.
        return actor?.takeUnless { it.isSecretary }?.taskRouting?.taskProfiles?.get(key)
    }
    if (key == TaskModelKey.SECRETARY && actor?.isSecretary != true) return null
    if (actor?.isSecretary == true) {
        if (key != TaskModelKey.SECRETARY || !actor.secretaryEnabled) return null
        return actor.taskRouting.taskProfiles[key]
    }
    val shared = modelRoutingPolicy.taskProfiles[key]
    val own = actor?.taskRouting?.taskProfiles?.get(key)
    val selected = when {
        own == null -> shared
        shared == null -> own
        else -> own.copy(pool = own.pool ?: shared.pool, effort = own.effort ?: shared.effort,
            maxOutputTokens = own.maxOutputTokens ?: shared.maxOutputTokens,
            contextTokens = own.contextTokens ?: shared.contextTokens,
            instructions = own.instructions ?: shared.instructions, serviceTier = own.serviceTier ?: shared.serviceTier)
    }
    // Fast is a task-local default for existing operations that already follow fastModelId.
    // An explicit per-operation pool or dedicated memory model always takes precedence.
    val followsFast = key in setOf(TaskModelKey.TITLE, TaskModelKey.SUGGESTION, TaskModelKey.COMPRESSION) ||
        (key == TaskModelKey.TOOL_REASONING || key == TaskModelKey.MEMORY_DEFAULT) && memoryModelId == null
    val fast = if (followsFast) taskModelProfile(ownerId, TaskModelKey.FAST_DEFAULT) else null
    val legacyFastPool = actor?.taskRouting?.pools?.firstOrNull { it.operation == key.operation }
        ?: modelRoutingPolicy.pools.firstOrNull { it.operation == key.operation }
    val legacyFastEffort = actor?.taskRouting?.effort?.get(key.operation)
        ?: modelRoutingPolicy.effort[key.operation]
    val fastPool = fast?.pool?.takeIf { legacyFastPool == null }?.copy(operation = key.operation)
    val fastEffort = fast?.effort?.takeIf { legacyFastEffort == null }
    if (fastPool != null || fastEffort != null) {
        return (selected ?: TaskModelProfile()).copy(pool = selected?.pool ?: fastPool,
            effort = selected?.effort ?: fastEffort)
    }
    // A memory default is a model/effort fallback only, never a foreign task prompt or service tier.
    // Keep existing explicit operation or final-decision pools authoritative during migration.
    val memoryTextStage = key.operation in setOf(ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE)
    if (!memoryTextStage) return selected
    val legacyPool = modelRoutingPolicy.pools.firstOrNull { it.operation == key.operation }
        ?: if (key == TaskModelKey.MEMORY_DECISION) modelRoutingPolicy.decisionPool else null
    val legacyEffort = modelRoutingPolicy.effort[key.operation]
        ?: if (key == TaskModelKey.MEMORY_DECISION) modelRoutingPolicy.decisionEffort else null
    val defaults = taskModelProfile(ownerId, TaskModelKey.MEMORY_DEFAULT)
    val defaultPool = defaults?.pool?.takeIf { legacyPool == null }?.copy(operation = key.operation)
    val defaultEffort = defaults?.effort?.takeIf { legacyEffort == null }
    if (defaultPool == null && defaultEffort == null) return selected
    return (selected ?: TaskModelProfile()).copy(pool = selected?.pool ?: defaultPool,
        effort = selected?.effort ?: defaultEffort)

}

/** Edit only the supplied owner's task record; null removes the override without overwriting defaults. */
internal fun Settings.withTaskModelProfile(ownerId: Uuid?, key: TaskModelKey, profile: TaskModelProfile?): Settings {
    val actor = if (ownerId == null) null else assistants.single { it.id == ownerId }
    require(if (actor?.isSecretary == true) key == TaskModelKey.SECRETARY else key != TaskModelKey.SECRETARY)
    require(key != TaskModelKey.PRIVATE_VAULT || actor != null && !actor.isSecretary)
    profile?.let { value ->
        require(value.maxOutputTokens == null || value.maxOutputTokens > 0)
        require(value.contextTokens == null || value.contextTokens > 0)
        require(value.effort == null || value.effort.min <= value.effort.max)
        value.pool?.let { pool ->
            require(pool.operation == key.operation)
            require(pool.allowedCandidates.distinct() == pool.allowedCandidates)
            require(pool.priority.distinct() == pool.priority && pool.priority.all { it in pool.allowedCandidates })
        }
        if (key == TaskModelKey.MEMORY_EMBED) require(value.effort == null && value.maxOutputTokens == null && value.serviceTier == null)
        if (key == TaskModelKey.PRIVATE_VAULT) require(value.pool == null && value.effort == null &&
            value.serviceTier == null && value.instructions.orEmpty().isEmpty())
        if (key == TaskModelKey.FAST_DEFAULT) require(value.maxOutputTokens == null && value.contextTokens == null &&
            value.serviceTier == null && value.instructions.orEmpty().isEmpty())
        value.validateSecretaryPresets(key)
        val instructions = value.instructions.orEmpty()
        require(instructions.size <= 32 && instructions.map { it.id }.distinct().size == instructions.size)
        require(instructions.all { it.id.isNotBlank() && it.text.isNotBlank() && it.text.length <= 64_000 &&
            it.role in key.allowedInstructionRoles() && (it.tokenBudget == null || it.tokenBudget > 0) })
    }
    val old = actor?.taskRouting ?: modelRoutingPolicy
    val previous = old.taskProfiles[key]
    if (profile == null && previous == null) return this
    if (profile != null && previous?.copy(revision = 0) == profile.copy(revision = 0)) return this
    val next = old.copy(version = old.version + 1,
        taskProfiles = if (profile == null) old.taskProfiles - key else old.taskProfiles +
            (key to profile.copy(revision = (previous?.revision ?: 0L) + 1L,
                pool = profile.pool?.let { nextPool ->
                    val priorPool = previous?.pool
                    if (priorPool != null && priorPool.allowedCandidates == nextPool.allowedCandidates &&
                        priorPool.priority == nextPool.priority) priorPool
                    else nextPool.copy(version = (priorPool?.version ?: 0L) + 1L)
                })))
    return if (actor == null) copy(modelRoutingPolicy = next) else copy(
        assistants = assistants.map { if (it.id == ownerId) it.copy(taskRouting = next) else it })
}

/** Project the specific task onto existing routing fields without changing the frozen runtime enum. */
internal fun Settings.routingForTaskProfile(ownerId: Uuid?, operation: ModelOperation,
                                             memoryStage: String?, taskId: String): Settings {
    val legacyStage = if (memoryStage == TaskModelKey.MEMORY_DECISION.name) "总决策" else memoryStage
    val initial = routingForAssistant(ownerId, operation).routingForMemoryStage(operation, legacyStage)
    val actor = assistants.singleOrNull { it.id == ownerId }
    val version = maxOf(initial.modelRoutingPolicy.version, modelRoutingPolicy.version + (actor?.taskRouting?.version ?: 1L) - 1L)
    val base = initial.copy(modelRoutingPolicy = initial.modelRoutingPolicy.copy(version = version))
    val key = TaskModelKey.forRequest(operation, memoryStage, taskId, actor?.isSecretary == true)
    val profile = taskModelProfile(ownerId, key) ?: return base
    val pool = profile.pool
    val effort = profile.effort
    return base.copy(modelRoutingPolicy = base.modelRoutingPolicy.copy(
        version = base.modelRoutingPolicy.version,
        pools = if (pool == null) base.modelRoutingPolicy.pools else
            base.modelRoutingPolicy.pools.filterNot { it.operation == operation } + pool.copy(operation = operation),
        effort = if (effort == null) base.modelRoutingPolicy.effort else base.modelRoutingPolicy.effort + (operation to effort),
    ))
}

internal fun Settings.localTaskModelProfile(ownerId: Uuid?, key: TaskModelKey): TaskModelProfile =
    (if (ownerId == null) modelRoutingPolicy else assistants.single { it.id == ownerId }.taskRouting)
        .taskProfiles[key] ?: TaskModelProfile()

internal fun Settings.withTaskProfilePool(ownerId: Uuid?, key: TaskModelKey,
                                          refs: List<ModelCandidateRef>?): Settings {
    require(refs == null || refs == refs.distinct())
    val local = localTaskModelProfile(ownerId, key)
    return withTaskModelProfile(ownerId, key, local.copy(
        pool = refs?.let { OperationModelPool(key.operation, it, priority = it) }))
}

internal fun Settings.withTaskProfileEffort(ownerId: Uuid?, key: TaskModelKey,
                                            range: EffortRange?): Settings =
    withTaskModelProfile(ownerId, key, localTaskModelProfile(ownerId, key).copy(effort = range))
