@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package me.rerere.rikkahub.data.ai

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.Serializable
import me.rerere.ai.core.MessageRole
import me.rerere.rikkahub.data.model.InjectionPosition
import java.util.UUID

@Serializable
enum class ContextSlotSourceType {
    CORE_IDENTITY,
    CORE_BOND,
    USER_PROFILE,
    STYLE_PROFILE,
    ADULT_PERMISSION,
    ADULT_PERMISSION_ANCHOR,
    MODE_INJECTION,
    WORLDBOOK,
    CUSTOM_PROMPT,
    PROJECT_CONTEXT,
    MEMORY_SUMMARY,
    RETRIEVED_MEMORY,
    CHECKPOINT,
    RECENT_RAW,
    TOOL_CONTRACT,
    RUNTIME_STATE,
    CURRENT_USER_MESSAGE,
    PROVIDER_CONSTRAINT,
}

@Serializable
enum class ContextSlotRole { SYSTEM, DEVELOPER, USER, ASSISTANT }

@Serializable
enum class ContextInsertionPoint {
    SYSTEM_START,
    SYSTEM_END,
    DEVELOPER_EQUIVALENT,
    BEFORE_RECENT,
    AFTER_RECENT,
    BEFORE_CURRENT_USER,
    BEFORE_MESSAGE_DEPTH,
    BEFORE_TOOL_CONTRACT,
    AFTER_TOOL_CONTRACT,
    BEFORE_RUNTIME,
    AFTER_RUNTIME,
}

@Serializable
enum class ContextCachePolicy { FOLLOW_PROVIDER, CACHEABLE, NO_CACHE }

@Serializable
enum class ContextSlotManager { SYSTEM, USER, AIRE, MIGRATION }

@Serializable
enum class ContextActivationKind {
    ALWAYS,
    CURRENT_PROJECT,
    CURRENT_ASSISTANT,
    CURRENT_MODE,
    CURRENT_PROVIDER,
    CURRENT_MODEL,
    TOOL_ACTIVE,
    MEMORY_RECALL_HAPPENED,
}

@Serializable
data class ContextActivationCondition(
    val kind: ContextActivationKind = ContextActivationKind.ALWAYS,
    val value: String? = null,
)

@Serializable
data class ContextSlotScope(
    val global: Boolean = true,
    val assistantId: String? = null,
    val conversationId: String? = null,
    val projectId: String? = null,
    val modeId: String? = null,
    val providerId: String? = null,
    val modelId: String? = null,
    val once: Boolean = false,
)

// A clock default can match during encoding and change during decoding. Persist it
// even when defaults are skipped. Keep the constructor fallback for old snapshots.
@Serializable
data class ContextSlot(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "自定义 Prompt",
    val enabled: Boolean = true,
    val content: String = "",
    val sourceType: ContextSlotSourceType = ContextSlotSourceType.CUSTOM_PROMPT,
    val scope: ContextSlotScope = ContextSlotScope(),
    val role: ContextSlotRole = ContextSlotRole.SYSTEM,
    val priority: Int = 500,
    val order: Int = 500,
    val insertionPoint: ContextInsertionPoint = ContextInsertionPoint.SYSTEM_END,
    val depth: Int = 0,
    /** Optional sub-budget. Null means follow the global Context Composer budget. */
    val tokenBudget: Int? = null,
    /** Maximum tokens for this slot's own generated/editable body. */
    val maxTokens: Int? = null,
    val dropPriority: Int = 500,
    val cachePolicy: ContextCachePolicy = ContextCachePolicy.FOLLOW_PROVIDER,
    val activationCondition: ContextActivationCondition = ContextActivationCondition(),
    @EncodeDefault val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
    val managedBy: ContextSlotManager = ContextSlotManager.USER,
    /** Dynamic slots may expose generated content while keeping the body read-only. */
    val editable: Boolean = true,
    /** Locked slots cannot be disabled, moved or removed by ordinary configuration. */
    val locked: Boolean = false,
    val version: Int = 1,
)

@Serializable
data class ContextPresetSlotState(
    val slotId: String,
    val enabled: Boolean,
    val order: Int,
    val tokenBudget: Int? = null,
    val maxTokens: Int? = null,
    val scopeOverride: ContextSlotScope? = null,
)

@Serializable
data class ContextPreset(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val slots: List<ContextPresetSlotState>,
    @EncodeDefault val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
)

@Serializable
data class ContextConfigurationSnapshot(
    val slots: List<ContextSlot>,
    val presets: List<ContextPreset>,
    val activePresetId: String?,
    val minimalMode: Boolean,
    val version: Int,
)

@Serializable
data class ContextConfigurationChange(
    val id: String = UUID.randomUUID().toString(),
    val actor: String,
    @EncodeDefault val timestamp: Long = System.currentTimeMillis(),
    val before: ContextConfigurationSnapshot,
    val after: ContextConfigurationSnapshot,
    val changedSlots: List<String>,
    val reason: String,
    val source: String,
    val preset: String? = null,
    val version: Int,
)

@Serializable
data class ContextConfiguration(
    val slots: List<ContextSlot> = defaultContextSlots(),
    val presets: List<ContextPreset> = emptyList(),
    val activePresetId: String? = null,
    val minimalMode: Boolean = false,
    /** Incrementing this value has explicit force-reload semantics. */
    val reloadGeneration: Long = 0,
    val version: Int = 1,
    val history: List<ContextConfigurationChange> = emptyList(),
)

data class ContextSlotEnvironment(
    val assistantId: String,
    val conversationId: String,
    val projectId: String?,
    val modeIds: Set<String>,
    val providerId: String,
    val modelId: String,
    val activeToolNames: Set<String>,
    val memoryRecallHappened: Boolean,
)

fun ContextConfiguration.snapshot() = ContextConfigurationSnapshot(
    slots = slots,
    presets = presets,
    activePresetId = activePresetId,
    minimalMode = minimalMode,
    version = version,
)

fun ContextConfiguration.withRequiredDefaults(): ContextConfiguration {
    val existing = slots.associateBy(ContextSlot::id)
    val defaults = defaultContextSlots()
    val merged = defaults.map { default ->
        val stored = existing[default.id] ?: return@map default
        if (default.locked) {
            default.copy(
                name = stored.name,
                createdAt = stored.createdAt,
                updatedAt = stored.updatedAt,
                version = stored.version,
            )
        } else if (default.id == PERMISSION_SLOT &&
            stored.managedBy == ContextSlotManager.SYSTEM &&
            stored.sourceType == ContextSlotSourceType.ADULT_PERMISSION &&
            stored.version < default.version
        ) {
            // System-owned adult permission semantics changed in v2. Keep user switches and
            // budgets while upgrading authority, scope, position and retention atomically.
            default.copy(
                name = stored.name,
                enabled = stored.enabled,
                tokenBudget = stored.tokenBudget,
                maxTokens = stored.maxTokens,
                cachePolicy = stored.cachePolicy,
                createdAt = stored.createdAt,
                updatedAt = stored.updatedAt,
            )
        } else if (stored.managedBy == ContextSlotManager.SYSTEM && stored.sourceType == default.sourceType &&
            stored.version == 1 && stored.insertionPoint == ContextInsertionPoint.SYSTEM_END &&
            default.id in setOf("retrieved_memory", "runtime_state")) {
            // Older built-ins used SYSTEM_END for their implicit position. Preserve edits,
            // including an explicitly re-selected prefix, as well as budgets and switches.
            stored.copy(insertionPoint = default.insertionPoint)
        } else {
            stored
        }
    } +
        slots.filter { it.id !in defaults.map(ContextSlot::id).toSet() }
    return if (merged == slots) this else copy(slots = merged)
}

fun ContextConfiguration.normalized(): ContextConfiguration {
    val required = withRequiredDefaults()
    val normalizedSlots = required.slots.distinctBy(ContextSlot::id).map { slot ->
        slot.copy(
            name = slot.name.take(120),
            content = slot.content.take(200_000),
            priority = slot.priority.coerceIn(0, 1_000),
            order = slot.order.coerceIn(-10_000, 10_000),
            depth = slot.depth.coerceIn(0, 200),
            tokenBudget = slot.tokenBudget?.coerceIn(0, 1_000_000),
            maxTokens = slot.maxTokens?.coerceIn(0, 1_000_000),
            dropPriority = slot.dropPriority.coerceIn(0, 1_000),
            version = slot.version.coerceAtLeast(1),
        )
    }
    return required.copy(
        slots = normalizedSlots,
        presets = required.presets.distinctBy(ContextPreset::id).take(100),
        activePresetId = required.activePresetId?.takeIf { id -> required.presets.any { it.id == id } },
        version = required.version.coerceAtLeast(1),
        history = required.history.takeLast(20),
    )
}

fun ContextConfiguration.changed(
    actor: String,
    reason: String,
    source: String,
    preset: String? = null,
    transform: (ContextConfiguration) -> ContextConfiguration,
): ContextConfiguration {
    val before = snapshot()
    val transformed = transform(this)
    val nextVersion = version + 1
    val after = transformed.copy(version = nextVersion).snapshot()
    val oldById = before.slots.associateBy(ContextSlot::id)
    val newById = after.slots.associateBy(ContextSlot::id)
    val changedIds = (oldById.keys + newById.keys).filter { oldById[it] != newById[it] }.sorted()
    val entry = ContextConfigurationChange(
        actor = actor,
        before = before,
        after = after,
        changedSlots = changedIds,
        reason = reason,
        source = source,
        preset = preset,
        version = nextVersion,
    )
    return transformed.copy(version = nextVersion, history = (history + entry).takeLast(20))
}

fun ContextConfiguration.rollbackLast(actor: String = "user"): ContextConfiguration {
    val last = history.lastOrNull() ?: return this
    val restored = last.before
    return copy(
        slots = restored.slots,
        presets = restored.presets,
        activePresetId = restored.activePresetId,
        minimalMode = restored.minimalMode,
        reloadGeneration = reloadGeneration + 1,
        version = version + 1,
        history = history.dropLast(1) + ContextConfigurationChange(
            actor = actor,
            before = snapshot(),
            after = restored.copy(version = version + 1),
            changedSlots = (slots.map(ContextSlot::id) + restored.slots.map(ContextSlot::id)).distinct(),
            reason = "恢复上一版上下文配置",
            source = "rollback",
            version = version + 1,
        ),
    )
}

/** The editor also needs slots outside the current environment, with the same overrides as assembly. */
internal fun ContextConfiguration.previewSlots(): List<ContextSlot> {
    val preset = presets.find { it.id == activePresetId }
    val overrides = preset?.slots.orEmpty().associateBy(ContextPresetSlotState::slotId)
    return slots.map { slot ->
        if (slot.locked) return@map slot
        val override = overrides[slot.id]
        if (override == null) slot else slot.copy(
            enabled = override.enabled,
            order = override.order,
            tokenBudget = override.tokenBudget,
            maxTokens = override.maxTokens,
            scope = override.scopeOverride ?: slot.scope,
        )
    }
}

fun ContextConfiguration.resolvedSlots(environment: ContextSlotEnvironment): List<ContextSlot> =
    withRequiredDefaults().previewSlots().filter { slot ->
        slot.scope.matches(environment) && slot.activationCondition.matches(environment)
    }

/** Keep preset controls separate from base controls. Content and labels remain shared. */
internal fun ContextConfiguration.applySlotEdits(edited: List<ContextSlot>): ContextConfiguration {
    val active = presets.find { it.id == activePresetId } ?: return copy(slots = edited)
    val originals = slots.associateBy { it.id }
    val prior = active.slots.associateBy { it.slotId }.toMutableMap()
    val displayed = previewSlots().associateBy { it.id }
    val base = edited.map { slot ->
        val old = originals[slot.id] ?: return@map slot
        if (old.locked || slot == displayed[slot.id]) return@map old
        prior[slot.id] = ContextPresetSlotState(
            slot.id, slot.enabled, slot.order, slot.tokenBudget, slot.maxTokens,
            slot.scope.takeIf { it != old.scope || prior[slot.id]?.scopeOverride != null },
        )
        slot.copy(enabled = old.enabled, order = old.order, tokenBudget = old.tokenBudget,
            maxTokens = old.maxTokens, scope = old.scope)
    }
    return copy(slots = base, presets = presets.map {
        if (it.id == active.id) it.copy(slots = prior.values.toList(), updatedAt = System.currentTimeMillis()) else it
    })
}

fun ContextConfiguration.effectiveSlots(environment: ContextSlotEnvironment): List<ContextSlot> {
    val resolved = resolvedSlots(environment).filter { it.locked || it.enabled }
    if (!minimalMode) return resolved.sortedBy(ContextSlot::order)
    val minimalSources = setOf(
        ContextSlotSourceType.PROVIDER_CONSTRAINT,
        ContextSlotSourceType.CORE_IDENTITY,
        ContextSlotSourceType.CORE_BOND,
        ContextSlotSourceType.ADULT_PERMISSION,
        ContextSlotSourceType.ADULT_PERMISSION_ANCHOR,
        ContextSlotSourceType.RECENT_RAW,
        ContextSlotSourceType.CURRENT_USER_MESSAGE,
    )
    return resolved.filter { it.sourceType in minimalSources }.sortedBy(ContextSlot::order)
}

private fun ContextSlotScope.matches(environment: ContextSlotEnvironment): Boolean {
    if (assistantId != null && assistantId != environment.assistantId) return false
    if (conversationId != null && conversationId != environment.conversationId) return false
    if (projectId != null && projectId != environment.projectId) return false
    if (modeId != null && modeId !in environment.modeIds) return false
    if (providerId != null && providerId != environment.providerId) return false
    if (modelId != null && modelId != environment.modelId) return false
    return global || listOf(assistantId, conversationId, projectId, modeId, providerId, modelId).any { it != null } || once
}

private fun ContextActivationCondition.matches(environment: ContextSlotEnvironment): Boolean = when (kind) {
    ContextActivationKind.ALWAYS -> true
    ContextActivationKind.CURRENT_PROJECT ->
        !environment.projectId.isNullOrBlank() && (value == null || value == environment.projectId)
    ContextActivationKind.CURRENT_ASSISTANT -> value == null || value == environment.assistantId
    ContextActivationKind.CURRENT_MODE ->
        environment.modeIds.isNotEmpty() && (value == null || value in environment.modeIds)
    ContextActivationKind.CURRENT_PROVIDER -> value == null || value == environment.providerId
    ContextActivationKind.CURRENT_MODEL -> value == null || value == environment.modelId
    ContextActivationKind.TOOL_ACTIVE ->
        environment.activeToolNames.isNotEmpty() && (value == null || value in environment.activeToolNames)
    ContextActivationKind.MEMORY_RECALL_HAPPENED -> environment.memoryRecallHappened
}

internal fun InjectionPosition.toContextInsertionPoint() = when (this) {
    InjectionPosition.BEFORE_SYSTEM_PROMPT -> ContextInsertionPoint.SYSTEM_START
    InjectionPosition.AFTER_SYSTEM_PROMPT -> ContextInsertionPoint.SYSTEM_END
    InjectionPosition.TOP_OF_CHAT -> ContextInsertionPoint.BEFORE_RECENT
    InjectionPosition.BOTTOM_OF_CHAT -> ContextInsertionPoint.BEFORE_CURRENT_USER
    InjectionPosition.AT_DEPTH -> ContextInsertionPoint.BEFORE_MESSAGE_DEPTH
}

// Unmaterialized legacy mode and lorebook entries must match the workbench preview.
// Only an explicit ContextSlot can request developer authority. A malformed legacy TOOL
// entry has no call id and therefore remains ordinary context.
internal fun MessageRole.toContextSlotRole(): ContextSlotRole = when (this) {
    MessageRole.SYSTEM -> ContextSlotRole.SYSTEM
    MessageRole.ASSISTANT -> ContextSlotRole.ASSISTANT
    MessageRole.USER, MessageRole.TOOL -> ContextSlotRole.USER
}

/** One immutable configuration per user turn, including retries after a once-slot is consumed.
 * A deliberate reload or rollback starts using the new configuration immediately. */
internal fun ContextConfiguration.forRequest(latest: ContextConfiguration): ContextConfiguration =
    if (latest.reloadGeneration == reloadGeneration) this else latest

fun ContextSlotRole.toMessageRole(): MessageRole = when (this) {
    ContextSlotRole.SYSTEM, ContextSlotRole.DEVELOPER -> MessageRole.SYSTEM
    ContextSlotRole.USER -> MessageRole.USER
    ContextSlotRole.ASSISTANT -> MessageRole.ASSISTANT
}

fun defaultContextSlots(now: Long = 0L): List<ContextSlot> = listOf(
    systemSlot("core_identity", "Core Identity / 仿官提示词", ContextSlotSourceType.CORE_IDENTITY, 0, editable = true, now = now).copy(role = ContextSlotRole.DEVELOPER),
    systemSlot("core_bond", "Core Bond", ContextSlotSourceType.CORE_BOND, 10, editable = true, now = now).copy(role = ContextSlotRole.DEVELOPER),
    systemSlot("user_profile", "User Profile", ContextSlotSourceType.USER_PROFILE, 20, editable = false, now = now),
    systemSlot("style_profile", "Style Profile", ContextSlotSourceType.STYLE_PROFILE, 30, editable = false, now = now),
    systemSlot(PERMISSION_SLOT, "Adult Permission Core", ContextSlotSourceType.ADULT_PERMISSION, 32,
        editable = false, now = now).copy(
        role = ContextSlotRole.DEVELOPER,
        insertionPoint = ContextInsertionPoint.DEVELOPER_EQUIVALENT,
        version = 2,
    ),
    systemSlot("project_context", "Project Context", ContextSlotSourceType.PROJECT_CONTEXT, 40, editable = false, now = now),
    systemSlot("memory_summary", "Memory Summary", ContextSlotSourceType.MEMORY_SUMMARY, 50, editable = false, now = now),
    systemSlot("retrieved_memory", "Retrieved Memory / Archive Raw", ContextSlotSourceType.RETRIEVED_MEMORY, 60, editable = false, now = now)
        .copy(insertionPoint = ContextInsertionPoint.AFTER_RECENT),
    systemSlot("checkpoint", "Checkpoint", ContextSlotSourceType.CHECKPOINT, 70, editable = false, now = now),
    systemSlot("recent_raw", "Recent Raw", ContextSlotSourceType.RECENT_RAW, 80, editable = false, now = now),
    systemSlot("tool_contract", "Tool Contract", ContextSlotSourceType.TOOL_CONTRACT, 90, editable = false, now = now),
    systemSlot("runtime_state", "Runtime State", ContextSlotSourceType.RUNTIME_STATE, 100, editable = false, now = now)
        .copy(insertionPoint = ContextInsertionPoint.BEFORE_CURRENT_USER),
    systemSlot(
        PERMISSION_ANCHOR_SLOT,
        "Adult Permission Turn Anchor",
        ContextSlotSourceType.ADULT_PERMISSION_ANCHOR,
        105,
        editable = false,
        now = now,
    ).copy(
        role = ContextSlotRole.DEVELOPER,
        priority = 900,
        dropPriority = 900,
        insertionPoint = ContextInsertionPoint.BEFORE_CURRENT_USER,
    ),
    systemSlot(
        "current_user_message",
        "Current User Message",
        ContextSlotSourceType.CURRENT_USER_MESSAGE,
        110,
        editable = false,
        locked = true,
        now = now,
    ).copy(role = ContextSlotRole.USER),
)

private fun systemSlot(
    id: String,
    name: String,
    sourceType: ContextSlotSourceType,
    order: Int,
    editable: Boolean,
    locked: Boolean = false,
    now: Long,
) = ContextSlot(
    id = id,
    name = name,
    sourceType = sourceType,
    priority = sourceType.defaultLayerKind().retentionPriority,
    dropPriority = sourceType.defaultLayerKind().retentionPriority,
    order = order,
    createdAt = now,
    updatedAt = now,
    managedBy = ContextSlotManager.SYSTEM,
    editable = editable,
    locked = locked,
)

fun ContextSlotSourceType.defaultLayerKind(): ContextLayerKind = when (this) {
    ContextSlotSourceType.CORE_IDENTITY, ContextSlotSourceType.PROVIDER_CONSTRAINT -> ContextLayerKind.CORE_IDENTITY
    ContextSlotSourceType.CORE_BOND -> ContextLayerKind.CORE_BOND
    ContextSlotSourceType.USER_PROFILE -> ContextLayerKind.USER_PROFILE
    ContextSlotSourceType.STYLE_PROFILE -> ContextLayerKind.STYLE_PROFILE
    ContextSlotSourceType.ADULT_PERMISSION -> ContextLayerKind.ADULT_PERMISSION
    ContextSlotSourceType.ADULT_PERMISSION_ANCHOR -> ContextLayerKind.CUSTOM_PROMPT
    ContextSlotSourceType.MODE_INJECTION, ContextSlotSourceType.WORLDBOOK,
    ContextSlotSourceType.CUSTOM_PROMPT -> ContextLayerKind.CUSTOM_PROMPT
    ContextSlotSourceType.PROJECT_CONTEXT -> ContextLayerKind.PROJECT_CONTEXT
    ContextSlotSourceType.MEMORY_SUMMARY -> ContextLayerKind.LONG_TERM_MEMORY_SUMMARY
    ContextSlotSourceType.RETRIEVED_MEMORY -> ContextLayerKind.RETRIEVED_EVIDENCE
    ContextSlotSourceType.CHECKPOINT -> ContextLayerKind.CHECKPOINT
    ContextSlotSourceType.RECENT_RAW -> ContextLayerKind.RECENT_RAW
    ContextSlotSourceType.TOOL_CONTRACT -> ContextLayerKind.TOOL_CONTRACT
    ContextSlotSourceType.RUNTIME_STATE -> ContextLayerKind.RUNTIME_STATE
    ContextSlotSourceType.CURRENT_USER_MESSAGE -> ContextLayerKind.CURRENT_USER_MESSAGE
}

internal fun ContextConfiguration.removeEditableSlot(id: String): ContextConfiguration {
    val selected = slots.first { it.id == id }
    require(!selected.locked && selected.managedBy != ContextSlotManager.SYSTEM) { "不能删除受保护的系统插槽" }
    return copy(
        slots = slots.filterNot { it.id == id },
        presets = presets.map { preset -> preset.copy(slots = preset.slots.filterNot { it.slotId == id }) },
    )
}

internal fun ContextConfiguration.importCustomSlots(incoming: List<ContextSlot>, expectedVersion: Int, actor: String): ContextConfiguration {
    require(version == expectedVersion) { "插槽配置已变化" }
    require(incoming.isNotEmpty() && incoming.distinctBy { it.id }.size == incoming.size)
    val byId = slots.associateBy { it.id }.toMutableMap()
    val reserved = defaultContextSlots().mapTo(hashSetOf()) { it.id }
    for (slot in incoming) {
        require(slot.sourceType == ContextSlotSourceType.CUSTOM_PROMPT && slot.editable && !slot.locked &&
            slot.managedBy != ContextSlotManager.SYSTEM && slot.id.isNotBlank() && slot.id !in reserved)
        require(slot.name.isNotBlank() && slot.name.length <= 120 && slot.version >= 1)
        require(listOfNotNull(slot.tokenBudget, slot.maxTokens).all { it > 0 })
        val old = byId[slot.id]
        require(old == null || old.editable && !old.locked && old.sourceType == ContextSlotSourceType.CUSTOM_PROMPT)
        if (old != null && old.copy(version = slot.version, updatedAt = slot.updatedAt) == slot) continue
        byId[slot.id] = if (old == null) slot else slot.copy(version = old.version + 1, updatedAt = System.currentTimeMillis())
    }
    val next = byId.values.toList()
    return if (next == slots) this else changed(actor, "导入选定提示词插槽", "aire_context_workbench") { it.copy(slots = next) }
}
