package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.ContextBlockSnapshot
import me.rerere.ai.ui.ContextDroppedItemSnapshot
import me.rerere.ai.ui.ContextItemSnapshot
import me.rerere.ai.ui.ContextProvenanceSnapshot
import me.rerere.ai.ui.ContextResolutionSnapshot

internal fun CompiledContext.toSnapshots(providerMappings: Map<String, String>): List<ContextBlockSnapshot> {
    val selected = selectedItems.mapTo(hashSetOf()) { it.layer to it.id }
    val decisions = resolutions.groupBy { it.original.layer }
    return layers.sortedBy(ContextLayer::insertionOrder).map { layer ->
        val dropped = droppedCandidates.filter { it.item.layer == layer.kind }
        ContextBlockSnapshot(
            kind = layer.kind.name,
            estimatedTokens = layer.items.sumOf(ContextItem::estimatedTokens),
            messageCount = layer.items.sumOf { it.messages.size },
            source = layer.source,
            priority = layer.priority,
            insertionOrder = layer.insertionOrder,
            enabled = layer.enabled,
            selectionReason = layer.selectionReason,
            tokenBudget = layer.tokenBudget,
            resolutions = decisions[layer.kind].orEmpty().map { decision ->
                ContextResolutionSnapshot(
                    status = decision.status.label,
                    semanticKey = decision.original.semanticKey,
                    source = decision.original.provenance.toSnapshot(),
                    retainedSource = decision.retained.provenance.toSnapshot(),
                    reason = decision.reason,
                    savedTokens = decision.savedTokens,
                    retainedInRequest = (decision.retained.layer to decision.retained.id) in selected,
                )
            },
            items = layer.items.map { item ->
                ContextItemSnapshot(
                    id = item.id,
                    contentKind = item.contentKind.name,
                    source = item.source,
                    estimatedTokens = item.estimatedTokens,
                    priority = item.priority,
                    insertionOrder = item.insertionOrder,
                    enabled = item.enabled,
                    selectionReason = item.selectionReason,
                    relevance = item.relevance,
                    providerTarget = providerMappings[item.id],
                    provenance = item.provenance.toSnapshot(),
                    // Canonical Archive raw text is opened through provenance instead of copied
                    // into every assistant message snapshot. Rules/summaries/runtime Slot bodies
                    // may be snapshotted so historical prompt configuration stays inspectable.
                    content = item.content.takeUnless { item.contentKind == ContextContentKind.RAW }.orEmpty(),
                    slotId = item.slotId,
                    insertionPoint = item.insertionPoint?.name,
                    mappedRole = item.authority()?.name ?: item.messages.map { it.role.name }.distinct().joinToString("/"),
                    scope = item.scope ?: item.provenance.conversationId ?: item.provenance.sourceType,
                    depth = item.depth,
                    cachePolicy = item.cachePolicy.name,
                    trimmedFromTokens = item.trimmedFromTokens,
                )
            },
            droppedCandidates = dropped.map { candidate ->
                ContextDroppedItemSnapshot(
                    id = candidate.item.id,
                    layer = candidate.item.layer.name,
                    source = candidate.item.source,
                    estimatedTokens = candidate.item.estimatedTokens,
                    relevance = candidate.item.relevance,
                    reason = candidate.reason,
                    provenance = candidate.item.provenance.toSnapshot(),
                )
            },
        )
    }
}

private fun ContextProvenance.toSnapshot() = ContextProvenanceSnapshot(
    sourceType = sourceType,
    sourceId = sourceId,
    conversationId = conversationId,
    nodeId = nodeId,
    messageId = messageId,
    partId = partId,
    fileRef = fileRef,
    branchIndex = branchIndex,
    selectedBranch = selectedBranch,
)
