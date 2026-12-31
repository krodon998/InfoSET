package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.Serializable
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.Modality
import kotlin.uuid.Uuid

/** Stable Provider/Model identity used by routing and policy snapshots. */
@Serializable
data class ModelCandidateRef(
    val providerId: Uuid,
    val modelId: Uuid,
)

@Serializable
enum class ModelOperation {
    CHAT,
    TITLE,
    SUGGESTION,
    OCR,
    MEMORY,
    MEMORY_EXTRACT,
    MEMORY_ORGANIZE,
    MEMORY_EMBED,
    TOOL_REASONING,
    BACKGROUND,
    TRANSLATION,
    COMPRESSION,
}

@Serializable
data class OperationModelPool(
    val operation: ModelOperation,
    /** User-authorized candidates. Runtime chooses order inside this set. */
    val allowedCandidates: List<ModelCandidateRef> = emptyList(),
    /** Per-operation generation; a task freezes this together with the global policy version. */
    val version: Long = 1L,
    val priority: List<ModelCandidateRef> = emptyList(),
)

@Serializable
data class ModelRoutingPolicy(
    /** Monotonic version captured when a task starts. */
    val version: Long = 1L,
    val pools: List<OperationModelPool> = emptyList(),
    val effort: Map<ModelOperation, EffortRange> = emptyMap(),
    val decisionPool: OperationModelPool? = null,
    val decisionEffort: EffortRange? = null,
    // Additive: old provider/model/task records continue to decode with no task-specific override.
    val taskProfiles: Map<TaskModelKey, TaskModelProfile> = emptyMap(),
)

data class ResolvedModelCandidate(
    val ref: ModelCandidateRef,
    val model: Model,
    val providerEnabled: Boolean,
)

fun Model.supportsOperation(operation: ModelOperation): Boolean = when (operation) {
    ModelOperation.MEMORY_EMBED -> type == ModelType.EMBEDDING
    ModelOperation.OCR -> type == ModelType.CHAT && Modality.IMAGE in inputModalities
    ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE, ModelOperation.MEMORY ->
        type == ModelType.CHAT
    ModelOperation.TOOL_REASONING -> type == ModelType.CHAT && ModelAbility.TOOL in abilities
    else -> type == ModelType.CHAT
}

/**
 * Resolve the allowed pool against current Provider/Model records.
 *
 * An explicit pool stays authoritative even when every member is temporarily unavailable. A
 * missing pool falls back to the legacy role model so existing installs keep working.
 */
fun Settings.effectiveModelPool(operation: ModelOperation): OperationModelPool? =
    modelRoutingPolicy.pools.firstOrNull { it.operation == operation }
        ?: if (operation == ModelOperation.MEMORY_EXTRACT || operation == ModelOperation.MEMORY_ORGANIZE)
            modelRoutingPolicy.pools.firstOrNull { it.operation == ModelOperation.MEMORY } else null

fun Settings.resolveModelCandidates(operation: ModelOperation): List<ResolvedModelCandidate> {
    val explicit = effectiveModelPool(operation)
    val refs = explicit?.allowedCandidates ?: legacyCandidate(operation)?.let(::listOf).orEmpty()
    return refs.mapNotNull { ref ->
        val provider = providers.firstOrNull { it.id == ref.providerId } ?: return@mapNotNull null
        val model = provider.models.firstOrNull { it.id == ref.modelId } ?: return@mapNotNull null
        model.takeIf { it.supportsOperation(operation) }?.let {
            ResolvedModelCandidate(ref, it, provider.enabled)
        }
    }
}

/** Provider enablement is a live availability gate; auth/health are checked by Runtime. */
fun Settings.enabledModelCandidates(operation: ModelOperation): List<ResolvedModelCandidate> =
    resolveModelCandidates(operation).filter(ResolvedModelCandidate::providerEnabled)

fun Settings.withOperationModelPool(
    operation: ModelOperation,
    candidates: List<ModelCandidateRef>,
): Settings {
    val normalized = candidates.distinct()
    val existing = modelRoutingPolicy.pools.firstOrNull { it.operation == operation }
    if (existing?.allowedCandidates == normalized) return this
    return copy(
        modelRoutingPolicy = modelRoutingPolicy.copy(
            version = modelRoutingPolicy.version + 1L,
            pools = modelRoutingPolicy.pools.filterNot { it.operation == operation } +
                OperationModelPool(
                    operation = operation,
                    allowedCandidates = normalized,
                    priority = existing?.priority.orEmpty().filter { it in normalized },
                    version = (existing?.version ?: 0L) + 1L,
                ),
        )
    )
}

internal fun Settings.withOrderedPool(op: ModelOperation, allowed: List<ModelCandidateRef>, priority: List<ModelCandidateRef>): Settings {
    require(priority.distinct() == priority && priority.all { it in allowed })
    val configured = withOperationModelPool(op, allowed)
    val pool = configured.modelRoutingPolicy.pools.first { it.operation == op }
    if (pool.priority == priority) return configured
    return configured.copy(modelRoutingPolicy = configured.modelRoutingPolicy.copy(
        version = configured.modelRoutingPolicy.version + 1,
        pools = configured.modelRoutingPolicy.pools.map {
            if (it.operation == op) it.copy(priority = priority, version = it.version + 1) else it
        },
    ))
}

fun Settings.withoutOperationModelPool(operation: ModelOperation): Settings {
    if (modelRoutingPolicy.pools.none { it.operation == operation }) return this
    return copy(
        modelRoutingPolicy = modelRoutingPolicy.copy(
            version = modelRoutingPolicy.version + 1L,
            pools = modelRoutingPolicy.pools.filterNot { it.operation == operation },
        )
    )
}

private fun Settings.legacyCandidate(operation: ModelOperation): ModelCandidateRef? {
    val modelId = when (operation) {
        ModelOperation.CHAT -> chatModelId
        ModelOperation.TITLE,
        ModelOperation.SUGGESTION,
        ModelOperation.BACKGROUND,
        ModelOperation.COMPRESSION,
        -> fastModelId
        ModelOperation.OCR -> ocrModelId
        ModelOperation.MEMORY_EMBED -> return null
        ModelOperation.MEMORY_EXTRACT, ModelOperation.MEMORY_ORGANIZE, ModelOperation.MEMORY,
        ModelOperation.TOOL_REASONING,
        -> memoryModelId ?: fastModelId
        ModelOperation.TRANSLATION -> translateModeId
    }
    val provider = providers.firstOrNull { candidate -> candidate.models.any { it.id == modelId } } ?: return null
    return ModelCandidateRef(provider.id, modelId)
}

/** Role-local task settings; memory stages and the pinned private-model route deliberately remain separate. */
internal val assistantTaskOperations = listOf(
    ModelOperation.CHAT, ModelOperation.TOOL_REASONING, ModelOperation.COMPRESSION,
    ModelOperation.BACKGROUND, ModelOperation.TITLE, ModelOperation.SUGGESTION,
    ModelOperation.OCR, ModelOperation.TRANSLATION,
)

/** Project only the actual executing assistant's policy onto the shared defaults. Explicit empty
 * pools remain authoritative; a deleted or absent owner cannot borrow another assistant's policy. */
internal fun Settings.routingForAssistant(ownerId: Uuid?, operation: ModelOperation): Settings {
    if (operation !in assistantTaskOperations || ownerId == null) return this
    val actor = assistants.singleOrNull { it.id == ownerId } ?: return this
    val local = actor.taskRouting
    // A secretary never inherits Aire/global candidate permissions.
    if (actor.isSecretary) {
        val own = local.pools.firstOrNull { it.operation == operation }
        val selected = actor.chatModelId?.let { id ->
            providers.firstOrNull { it.models.any { model -> model.id == id } }
                ?.let { provider -> ModelCandidateRef(provider.id, id) }
        }
        val pool = if (actor.secretaryEnabled && operation == ModelOperation.CHAT) {
            own ?: OperationModelPool(operation, listOfNotNull(selected), priority = listOfNotNull(selected))
        } else OperationModelPool(operation)
        return copy(modelRoutingPolicy = local.copy(pools = listOf(pool)))
    }
    val pools = local.pools.filter { it.operation in assistantTaskOperations }
    val overridden = pools.mapTo(hashSetOf()) { it.operation }
    val effective = modelRoutingPolicy.copy(
        version = modelRoutingPolicy.version + local.version - 1L,
        pools = modelRoutingPolicy.pools.filterNot { it.operation in overridden } + pools,
        effort = modelRoutingPolicy.effort + local.effort.filterKeys { it in assistantTaskOperations },
    )
    val complete = copy(modelRoutingPolicy = effective, chatModelId = actor.chatModelId ?: chatModelId)
    if (operation == ModelOperation.BACKGROUND && complete.effectiveModelPool(operation) == null) {
        // An unconfigured autonomous activity follows the same assistant's narration, not the
        // unrelated fast model. A configured shared or local candidate pool still takes priority.
        val narration = complete.effectiveModelPool(ModelOperation.CHAT)
        if (narration != null) return complete.copy(modelRoutingPolicy = effective.copy(
            pools = effective.pools + narration.copy(operation = ModelOperation.BACKGROUND),
        ))
        return complete.copy(fastModelId = actor.chatModelId ?: chatModelId)
    }
    return complete
}

internal fun Settings.withAssistantPool(owner: Uuid, op: ModelOperation, ordered: List<ModelCandidateRef>?): Settings {
    require(op in assistantTaskOperations)
    val actor = assistants.single { it.id == owner }
    val old = actor.taskRouting
    val existing = old.pools.firstOrNull { it.operation == op }
    val unique = ordered?.distinct()
    require(ordered == null || ordered == unique)
    if (unique == null && existing == null) return this
    if (unique != null && existing?.allowedCandidates == unique && existing?.priority == unique) return this
    val next = old.copy(
        version = old.version + 1,
        pools = old.pools.filterNot { it.operation == op } + listOfNotNull(unique?.let {
            OperationModelPool(op, it, (existing?.version ?: 0L) + 1L, it)
        }),
    )
    return copy(assistants = assistants.map { if (it.id == owner) it.copy(taskRouting = next) else it })
}

internal fun Settings.withAssistantEffort(owner: Uuid, op: ModelOperation, range: EffortRange?): Settings {
    require(op in assistantTaskOperations)
    val actor = assistants.single { it.id == owner }
    val old = actor.taskRouting
    if (old.effort[op] == range) return this
    val next = old.copy(
        version = old.version + 1,
        effort = if (range == null) old.effort - op else old.effort + (op to range),
    )
    return copy(assistants = assistants.map { if (it.id == owner) it.copy(taskRouting = next) else it })
}

/** Only the final decision request uses this projection. Ledger/galaxy work still follows organization. */
internal fun Settings.routingForMemoryStage(operation: ModelOperation, memoryStage: String?): Settings {
    if (operation != ModelOperation.MEMORY_ORGANIZE || memoryStage != "总决策") return this
    val local = modelRoutingPolicy.decisionPool
    val effort = modelRoutingPolicy.decisionEffort
    if (local == null && effort == null) return this
    return copy(modelRoutingPolicy = modelRoutingPolicy.copy(
        pools = if (local == null) modelRoutingPolicy.pools else modelRoutingPolicy.pools.filterNot { it.operation == operation } + local,
        effort = if (effort == null) modelRoutingPolicy.effort else modelRoutingPolicy.effort + (operation to effort),
    ))
}

internal fun Settings.withDecisionPool(refs: List<ModelCandidateRef>?): Settings {
    val current = modelRoutingPolicy.decisionPool
    if (refs == null && current == null) return this
    require(refs == null || refs == refs.distinct())
    val next = refs?.let { OperationModelPool(ModelOperation.MEMORY_ORGANIZE, it, (current?.version ?: 0L) + 1L, it) }
    return copy(modelRoutingPolicy = modelRoutingPolicy.copy(version = modelRoutingPolicy.version + 1, decisionPool = next))
}

internal fun Settings.withDecisionEffort(range: EffortRange?): Settings =
    if (modelRoutingPolicy.decisionEffort == range) this else copy(modelRoutingPolicy = modelRoutingPolicy.copy(
        version = modelRoutingPolicy.version + 1, decisionEffort = range,
    ))

/** A missing range preserves the task's own preference. Equal bounds request a fixed effort. */
@Serializable
data class EffortRange(val min: ReasoningLevel, val max: ReasoningLevel) {
    fun resolve(requested: ReasoningLevel, supported: List<ReasoningLevel>): ReasoningLevel {
        val available = supported.filter { it != ReasoningLevel.AUTO && it >= min && it <= max }
        if (available.isEmpty()) return ReasoningLevel.OFF
        val target = if (requested == ReasoningLevel.AUTO) max else requested
        return available.filter { it <= target }.maxOrNull() ?: available.minOrNull() ?: ReasoningLevel.OFF
    }
}

internal fun Settings.withTaskEffort(op: ModelOperation, range: EffortRange?): Settings {
    if (modelRoutingPolicy.effort[op] == range) return this
    return copy(modelRoutingPolicy = modelRoutingPolicy.copy(
        version = modelRoutingPolicy.version + 1,
        effort = if (range == null) modelRoutingPolicy.effort - op else modelRoutingPolicy.effort + (op to range),
    ))
}

internal fun Settings.withDefaultChoice(op: ModelOperation, model: Model): Settings {
    if (!model.supportsOperation(op)) return this
    val base = when (op) {
        ModelOperation.CHAT -> copy(chatModelId = model.id)
        ModelOperation.MEMORY -> copy(memoryModelId = model.id)
        ModelOperation.OCR -> copy(ocrModelId = model.id)
        ModelOperation.TRANSLATION -> copy(translateModeId = model.id)
        else -> return this
    }
    val pool = effectiveModelPool(op) ?: return base
    val owner = providers.singleOrNull { p -> p.models.any { it.id == model.id } } ?: return this
    val ref = ModelCandidateRef(owner.id, model.id)
    val candidates = (listOf(ref) + pool.priority + pool.allowedCandidates).distinct()
    return base.withOrderedPool(op, candidates, candidates)
}

internal fun Settings.saveTaskOrder(op: ModelOperation, refs: List<ModelCandidateRef>): Settings {
    val ordered = withOrderedPool(op, refs, refs)
    val id = refs.firstOrNull()?.modelId ?: return ordered
    return when (op) {
        ModelOperation.CHAT -> ordered.copy(chatModelId = id)
        ModelOperation.MEMORY -> ordered.copy(memoryModelId = id)
        ModelOperation.OCR -> ordered.copy(ocrModelId = id)
        ModelOperation.TRANSLATION -> ordered.copy(translateModeId = id)
        else -> ordered
    }
}

internal fun Settings.displayChoice(op: ModelOperation, fallback: Uuid?): Uuid? {
    val pool = effectiveModelPool(op) ?: return fallback
    return pool.priority.firstOrNull()?.modelId ?: pool.allowedCandidates.firstOrNull()?.modelId
}
