package me.rerere.rikkahub.data.datastore

import kotlinx.serialization.Serializable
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
