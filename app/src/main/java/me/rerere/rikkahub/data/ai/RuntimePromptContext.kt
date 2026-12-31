package me.rerere.rikkahub.data.ai

import me.rerere.ai.ui.UIMessage

/**
 * Stable route facts are not live observations. Keep the original role, but let
 * the unedited default place them before recent history. Only truly current
 * time/query guidance travels with the live user turn. Explicitly configured
 * slots or custom slots anchored around runtime retain their original placement.
 */
internal fun defaultRuntimeAnchor(slot: ContextSlot?, explicitlyAnchored: Boolean): Boolean =
    slot != null && slot.managedBy == ContextSlotManager.SYSTEM && slot.version == 1 &&
        slot.insertionPoint == ContextInsertionPoint.BEFORE_CURRENT_USER &&
        slot.cachePolicy == ContextCachePolicy.FOLLOW_PROVIDER && !explicitlyAnchored

internal const val ON_DEMAND_CLOCK_GUIDANCE =
    "Message timestamps describe recorded local send times, not the current clock. For the current date/time, timezone, elapsed time, or after a long wait or approval, call the authorized get_time_info tool; never infer now from old timestamps. The user may revoke tool access."

internal fun runtimePromptItems(
    provider: String,
    model: String,
    segment: String,
    modelId: String,
    genericHint: String?,
    currentHint: String?,
    requestTime: String?,
    slot: ContextSlot?,
    explicitlyAnchored: Boolean,
): List<ContextItem> {
    val split = defaultRuntimeAnchor(slot, explicitlyAnchored)
    fun item(id: String, body: String, point: ContextInsertionPoint?) =
        ContextComposer.item(
            id = id, layer = ContextLayerKind.RUNTIME_STATE, contentKind = ContextContentKind.RUNTIME,
            source = "request_runtime", selectionReason = if (point == ContextInsertionPoint.BEFORE_RECENT)
                "stable route facts scoped to current conversation" else "ephemeral request state",
            provenance = ContextProvenance("runtime", segment),
            insertionPoint = point,
            messages = listOf(UIMessage.system("<runtime_state>\n$body\n</runtime_state>").copy(isSynthetic = true)),
        ).copy(stableRuntimeRoute = split && point == ContextInsertionPoint.BEFORE_RECENT)
    val routeFacts = "provider=$provider\nmodel=$model\ncontext_segment=$segment"
    val id = "runtime:$segment:$modelId"
    if (!split) {
        val combined = listOfNotNull(routeFacts, currentHint, requestTime).joinToString("\n")
        return listOf(item(id, combined, null))
    }
    val stable = listOfNotNull(routeFacts, genericHint).joinToString("\n")
    // Do not keep a previous turn's clock or special interaction request for cache.
    val live = listOfNotNull(
        currentHint?.takeUnless { it == genericHint }?.let { "Current-request UI guidance:\n$it" },
        requestTime,
    ).filter { it.isNotBlank() }.joinToString("\n")
    return listOfNotNull(
        item(id, stable, ContextInsertionPoint.BEFORE_RECENT),
        live.takeIf { it.isNotBlank() }?.let { item("$id:live", it, ContextInsertionPoint.BEFORE_CURRENT_USER) },
    )
}
