package me.rerere.rikkahub.data.repository

import kotlin.uuid.Uuid
import me.rerere.ai.provider.Model
import me.rerere.rikkahub.data.ai.ContextComposer
import me.rerere.rikkahub.data.datastore.*

internal fun reviewRouteSettings(settings: Settings, owner: Uuid): List<ResolvedModelCandidate> =
    settings.routingForTaskProfile(owner, ModelOperation.MEMORY_ORGANIZE, "星系复核", "galaxy-review/plan")
        .enabledModelCandidates(ModelOperation.MEMORY_ORGANIZE)

internal fun reviewExtraInstructionTokens(settings: Settings, owner: Uuid): Int =
    settings.taskModelProfile(owner, TaskModelKey.GALAXY_REVIEW)?.instructions.orEmpty()
        .filter { it.enabled }.sumOf { ContextComposer.estimateTextTokens(it.text) + 16 }

internal fun reviewRouteBudget(settings: Settings, owner: Uuid, source: MemoryGalaxy,
    catalog: List<MemoryGalaxy>, actualModel: Model? = null): ReviewPageBudget {
    val actor = requireNotNull(settings.getAssistantById(owner))
    val profile = settings.taskModelProfile(owner, TaskModelKey.GALAXY_REVIEW)
    val models = actualModel?.let { listOf(it) } ?: reviewRouteSettings(settings, owner).map { it.model }
    val limits = models.map { model -> minOf(model.contextLength, profile?.contextTokens ?: Int.MAX_VALUE) to
        listOfNotNull(model.maxOutputTokens?.takeIf { it > 0 }, profile?.maxOutputTokens?.takeIf { it > 0 }).minOrNull() }
    val fixed = ContextComposer.estimateTextTokens(galaxyAuditSystem(actor, true)) +
        ContextComposer.estimateTextTokens(galaxyAuditInput(source, catalog, emptyList(), "").toString()) +
        reviewExtraInstructionTokens(settings, owner) + 1_536 // optional permitted reference/lineage, rechecked at call
    return ReviewPageBudget.fromModels(limits, fixed)
}
