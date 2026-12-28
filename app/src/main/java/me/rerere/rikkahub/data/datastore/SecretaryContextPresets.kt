package me.rerere.rikkahub.data.datastore

import me.rerere.rikkahub.data.ai.*

/**
 * Adapter to the context workbench's real preset engine. The only input domain here is this
 * secretary's literal instructions. Never call withRequiredDefaults()/resolvedSlots(): those
 * APIs materialize narration sources, which do not belong to a delegated task.
 */
internal fun TaskModelProfile.secretaryWorkbench() = ContextConfiguration(
    slots = instructions.orEmpty().mapIndexed { index, row -> row.toSecretarySlot(index) },
    presets = secretaryPresets, activePresetId = activeSecretaryPresetId,
)

private fun TaskContextInstruction.toSecretarySlot(order: Int) = ContextSlot(
    id = id, name = "工作说明", content = text, enabled = enabled, order = order,
    role = if (role == TaskInstructionRole.USER) ContextSlotRole.USER else ContextSlotRole.SYSTEM,
    tokenBudget = tokenBudget, createdAt = 0L,
)

internal fun TaskModelProfile.secretaryRows(): List<TaskContextInstruction> {
    if (activeSecretaryPresetId == null) return instructions.orEmpty()
    val source = instructions.orEmpty().associateBy { it.id }
    return secretaryWorkbench().previewSlots().sortedBy { it.order }.map { slot ->
        source.getValue(slot.id).copy(enabled = slot.enabled, tokenBudget = slot.tokenBudget)
    }
}

private fun TaskModelProfile.fromWorkbench(
    config: ContextConfiguration, rows: List<TaskContextInstruction> = instructions.orEmpty(),
): TaskModelProfile {
    val bodies = rows.associateBy { it.id }
    val base = config.slots.sortedBy { it.order }.map { slot ->
        bodies.getValue(slot.id).copy(enabled = slot.enabled, tokenBudget = slot.tokenBudget)
    }
    return copy(instructions = base, secretaryPresets = config.presets, activeSecretaryPresetId = config.activePresetId)
}

internal fun TaskModelProfile.withSecretaryRows(rows: List<TaskContextInstruction>): TaskModelProfile {
    val ids = rows.mapTo(hashSetOf()) { it.id }
    val before = secretaryWorkbench()
    val pruned = before.slots.filterNot { it.id in ids }.fold(before) { config, slot -> config.removeEditableSlot(slot.id) }
    val edited = rows.mapIndexed { index, row -> row.toSecretarySlot(index) }
    return fromWorkbench(pruned.applySlotEdits(edited), rows)
}

internal fun TaskModelProfile.saveSecretaryPreset(name: String): TaskModelProfile {
    val trimmed = name.trim()
    require(trimmed.isNotEmpty() && trimmed.length <= 80 && trimmed.none(Char::isISOControl))
    val config = secretaryWorkbench()
    return fromWorkbench(config.saveControlsAsPreset(config, trimmed))
}

internal fun TaskModelProfile.manageSecretaryPreset(id: String, name: String?): TaskModelProfile {
    val config = secretaryWorkbench()
    return fromWorkbench(config.editPreset(id, config.version, "user", name))
}

/** The shared preset structure is a list of switches, order and size overrides, never sources,
 * capabilities or bodies. Reject fields without an execution meaning for a secretary. */
internal fun TaskModelProfile.validateSecretaryPresets(key: TaskModelKey) {
    if (secretaryPresets.isEmpty() && activeSecretaryPresetId == null) return
    require(key == TaskModelKey.SECRETARY)
    val known = instructions.orEmpty().mapTo(hashSetOf()) { it.id }
    require(secretaryPresets.size <= 100 && secretaryPresets.map { it.id }.distinct().size == secretaryPresets.size)
    require(activeSecretaryPresetId == null || secretaryPresets.any { it.id == activeSecretaryPresetId })
    require(secretaryPresets.all { preset ->
        preset.id.isNotBlank() && preset.name.isNotBlank() && preset.name.length <= 80 &&
            preset.slots.size <= 32 && preset.slots.distinctBy { it.slotId }.size == preset.slots.size &&
            preset.slots.all { it.slotId in known && it.scopeOverride == null && it.cachePolicyOverride == null &&
                it.maxTokens == null && (it.tokenBudget == null || it.tokenBudget > 0) }
    })
}
