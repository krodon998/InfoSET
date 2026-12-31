package me.rerere.rikkahub.data.ai.tools

import me.rerere.rikkahub.data.ai.adultPermissionEnabled

import me.rerere.rikkahub.data.datastore.promptView
import me.rerere.rikkahub.data.datastore.saveContextFor

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import me.rerere.rikkahub.data.ai.importCustomSlots
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.ContextActivationCondition
import me.rerere.rikkahub.data.ai.ContextActivationKind
import me.rerere.rikkahub.data.ai.ContextCachePolicy
import me.rerere.rikkahub.data.ai.ContextInsertionPoint
import me.rerere.rikkahub.data.ai.ContextPreset
import me.rerere.rikkahub.data.ai.ContextPresetSlotState
import me.rerere.rikkahub.data.ai.PresetProblem
import me.rerere.rikkahub.data.ai.editPreset
import me.rerere.rikkahub.data.ai.presetDocument
import me.rerere.rikkahub.data.ai.previewSlots
import me.rerere.rikkahub.data.ai.ContextSlot
import me.rerere.rikkahub.data.ai.ContextSlotManager
import me.rerere.rikkahub.data.ai.ContextSlotRole
import me.rerere.rikkahub.data.ai.ContextSlotScope
import me.rerere.rikkahub.data.ai.removeEditableSlot
import me.rerere.rikkahub.data.ai.changed
import me.rerere.rikkahub.data.ai.rollbackLast
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository

object ContextWorkbenchToolNames {
    const val MANAGE = "infoset_context_workbench"
}

/** Owner-authorized, versioned access to the same ContextConfiguration used by Context Composer. */
fun buildContextWorkbenchTools(
    assistant: Assistant,
    settingsStore: SettingsStore,
    home: DaddyHomeRepository,
    lastCompiled: suspend () -> List<me.rerere.ai.ui.ContextBlockSnapshot> = { emptyList() },
): List<Tool> = listOf(
    Tool(
        name = ContextWorkbenchToolNames.MANAGE,
        description = """
            Inspect and maintain InfoSET Runtime Context Slots. Changes are versioned, immediately
            visible to the next request, and can be rolled back. Locked system slots cannot be
            disabled, moved, deleted, or overwritten. Use list before editing.
            Use preset_id and the listed version for rename_preset (also name), delete_preset or export_preset_md.
            Approved Markdown export includes the selected preset's slot configuration and full static prompts, excluding live context.
            Deleting the active preset restores the base configuration.
        """.trimIndent().replace("\n", " "),
        needsApproval = { it.jsonObject.text("action") in setOf("delete", "export_slots", "import_slots", "delete_preset", "export_preset_md") },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", enumSchema("list", "export_slots", "import_slots", "inspect_compiled", "update", "create", "delete", "save_preset", "activate_preset", "rename_preset", "export_preset_md", "delete_preset", "rollback", "reload"))
                    put("slot_ids", buildJsonObject { put("type","array"); put("items",buildJsonObject { put("type","string") }) })
                    put("slots", buildJsonObject { put("type","array"); put("items",buildJsonObject { put("type","object") }) })
                    put("version", integerSchema("Expected configuration version for import, preset rename, export or deletion."))
                    put("slot_id", stringSchema("Slot id for update."))
                    put("name", stringSchema("Slot or preset name."))
                    put("content", stringSchema("Editable prompt body."))
                    put("enabled", booleanSchema("Enable or disable an editable slot."))
                    put("order", integerSchema("Actual Context Composer order."))
                    put("drop_priority", integerSchema("Drop priority when fitting the request budget."))
                    put("token_budget", integerSchema("Layer budget; 0 clears this limit."))
                    put("max_tokens", integerSchema("Per-slot token limit. Use 0 to clear the limit."))
                    put("insertion_point", enumSchema(*ContextInsertionPoint.entries.map { it.name }.toTypedArray()))
                    put("role", enumSchema(*ContextSlotRole.entries.map { it.name }.toTypedArray()))
                    put("cache_policy", enumSchema(*ContextCachePolicy.entries.map { it.name }.toTypedArray()))
                    put("scope_kind", enumSchema("global", "assistant", "conversation", "project", "mode", "provider", "model", "once"))
                    put("scope_value", stringSchema("Stable id required by scoped kinds except global/once."))
                    put("activation_kind", enumSchema(*ContextActivationKind.entries.map { it.name }.toTypedArray()))
                    put("activation_value", stringSchema("Optional activation target."))
                    put("preset_id", stringSchema("Stable preset id from list."))
                    put("reason", stringSchema("Short reason recorded in configuration history."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            suspend fun updateOwned(edit: (me.rerere.rikkahub.data.datastore.Settings) -> me.rerere.rikkahub.data.datastore.Settings) {
                settingsStore.update { live ->
                    val current = live.promptView(assistant.id)
                    val next = edit(current).contextConfiguration
                    require(next.adultPermissionEnabled() == current.contextConfiguration.adultPermissionEnabled()) {
                        "共用授权需在权限设置中修改"
                    }
                    live.saveContextFor(assistant.id, next)
                }
            }
            val obj = args.jsonObject
            val action = obj.text("action") ?: error("action is required")
            if (action !in setOf("list", "inspect_compiled", "export_slots", "export_preset_md")) {
                check(home.hasCapability(DaddyCapability.CONTEXT_TUNE)) { "Context tuning capability is not granted" }
                check(home.hasCapability(DaddyCapability.SETTINGS_WRITE)) { "Settings write capability is not granted" }
            }
            when (action) {
                "list" -> {
                    val config = settingsStore.awaitLoaded().promptView(assistant.id).contextConfiguration
                    buildJsonObject {
                        put("status", "listed")
                        put("version", config.version)
                        put("minimal_mode", config.minimalMode)
                        config.activePresetId?.let { put("active_preset_id", it) }
                        put("slots", buildJsonArray {
                            config.slots.sortedBy(ContextSlot::order).forEach { slot -> add(slot.toToolJson()) }
                        })
                        put("presets", buildJsonArray {
                            config.presets.forEach { preset ->
                                add(buildJsonObject {
                                    put("id", preset.id)
                                    put("name", preset.name)
                                    put("slot_state_count", preset.slots.size)
                                })
                            }
                        })
                    }.asToolResult()
                }

                "export_slots" -> {
                    home.requireCapability(DaddyCapability.CONTEXT_TUNE)
                    val current = settingsStore.awaitLoaded().promptView(assistant.id).contextConfiguration
                    val ids = obj.getValue("slot_ids").jsonArray.map { it.jsonPrimitive.content }.toSet()
                    val slots = current.slots.filter { it.id in ids && it.editable && !it.locked &&
                        it.sourceType == me.rerere.rikkahub.data.ai.ContextSlotSourceType.CUSTOM_PROMPT }
                    require(ids.isNotEmpty() && slots.size == ids.size)
                    buildJsonObject {
                        put("version", current.version)
                        put("slots", JsonArray(slots.map { Json.encodeToJsonElement(ContextSlot.serializer(), it) }))
                    }.asToolResult()
                }
                "import_slots" -> {
                    val slots = obj.getValue("slots").jsonArray.map { Json.decodeFromJsonElement(ContextSlot.serializer(), it) }
                    val version = requireNotNull(obj.integer("version"))
                    updateOwned { it.copy(contextConfiguration = it.contextConfiguration.importCustomSlots(
                        slots, version, assistant.name.ifBlank { "Aire" })) }
                    ok("imported")
                }
                "inspect_compiled" -> {
                    home.requireCapability(DaddyCapability.CONTEXT_TUNE)
                    val blocks = lastCompiled()
                    buildJsonObject {
                        put("status", if (blocks.isEmpty()) "no_recorded_request" else "recorded_request")
                        put("layers", buildJsonArray { for (block in blocks) add(buildJsonObject {
                            put("kind", block.kind)
                            put("estimated_tokens", block.estimatedTokens)
                            put("selected", buildJsonArray { for (item in block.items) add(buildJsonObject {
                                put("slot", item.slotId); put("source", item.provenance.sourceType)
                                put("tokens", item.estimatedTokens); put("role", item.mappedRole)
                            }) })
                            put("dropped", buildJsonArray { for (item in block.droppedCandidates) add(buildJsonObject {
                                put("source", item.provenance.sourceType); put("reason", item.reason); put("tokens", item.estimatedTokens)
                            }) })
                        }) })
                    }.asToolResult()
                }
                "delete" -> {
                    val id = obj.text("slot_id") ?: error("slot_id is required")
                    updateOwned { settings ->
                        settings.copy(contextConfiguration = settings.contextConfiguration.changed(
                            actor = assistant.name.ifBlank { "Aire" },
                            reason = obj.text("reason") ?: "删除自定义插槽",
                            source = "aire_context_workbench",
                        ) { it.removeEditableSlot(id) })
                    }
                    ok("deleted", id)
                }
                "update" -> {
                    val id = obj.text("slot_id") ?: error("slot_id is required")
                    updateOwned { settings ->
                        val current = settings.contextConfiguration
                        val original = current.slots.find { it.id == id } ?: error("Slot not found: $id")
                        check(!original.locked) { "Slot is locked" }
                        check(original.editable || (!obj.containsKey("name") && !obj.containsKey("content"))) {
                            "Runtime-managed slot body is read-only; its switch, order and budget remain adjustable"
                        }
                        val updated = original.copy(
                            name = obj.text("name")?.take(120) ?: original.name,
                            content = obj.textPreserveBlank("content") ?: original.content,
                            enabled = obj.boolean("enabled") ?: original.enabled,
                            order = obj.integer("order") ?: original.order,
                            dropPriority = obj.integer("drop_priority") ?: original.dropPriority,
                            tokenBudget = if ("token_budget" in obj) obj.integer("token_budget")?.takeIf { it > 0 } else original.tokenBudget,
                            maxTokens = obj.integer("max_tokens")?.takeIf { it > 0 } ?: if (obj.containsKey("max_tokens")) null else original.maxTokens,
                            insertionPoint = obj.enumOrNull<ContextInsertionPoint>("insertion_point") ?: original.insertionPoint,
                            role = obj.enumOrNull<ContextSlotRole>("role") ?: original.role,
                            cachePolicy = obj.enumOrNull<ContextCachePolicy>("cache_policy") ?: original.cachePolicy,
                            scope = obj.scopeOrNull() ?: original.scope,
                            activationCondition = obj.activationOrNull() ?: original.activationCondition,
                            updatedAt = System.currentTimeMillis(),
                            version = original.version + 1,
                        )
                        settings.copy(
                            contextConfiguration = current.changed(
                                actor = assistant.name.ifBlank { "Aire" },
                                reason = obj.text("reason") ?: "Aire 调整 Context Slot",
                                source = "aire_context_workbench",
                            ) { config -> config.copy(slots = config.slots.map { if (it.id == id) updated else it }) }
                        )
                    }
                    ok("updated", id)
                }

                "create" -> {
                    val name = obj.text("name") ?: error("name is required")
                    val content = obj.textPreserveBlank("content") ?: error("content is required")
                    var createdId = ""
                    updateOwned { settings ->
                        val current = settings.contextConfiguration
                        val slot = ContextSlot(
                            name = name.take(120),
                            content = content,
                            dropPriority = obj.integer("drop_priority") ?: 500,
                            tokenBudget = obj.integer("token_budget")?.takeIf { it > 0 },
                            order = obj.integer("order") ?: ((current.slots.maxOfOrNull(ContextSlot::order) ?: 100) + 10),
                            maxTokens = obj.integer("max_tokens")?.takeIf { it > 0 },
                            insertionPoint = obj.enumOrNull<ContextInsertionPoint>("insertion_point") ?: ContextInsertionPoint.SYSTEM_END,
                            role = obj.enumOrNull<ContextSlotRole>("role") ?: ContextSlotRole.SYSTEM,
                            cachePolicy = obj.enumOrNull<ContextCachePolicy>("cache_policy") ?: ContextCachePolicy.FOLLOW_PROVIDER,
                            scope = obj.scopeOrNull() ?: ContextSlotScope(),
                            activationCondition = obj.activationOrNull() ?: ContextActivationCondition(),
                            managedBy = ContextSlotManager.AIRE,
                        )
                        createdId = slot.id
                        settings.copy(
                            contextConfiguration = current.changed(
                                actor = assistant.name.ifBlank { "Aire" },
                                reason = obj.text("reason") ?: "Aire 新建 Context Slot",
                                source = "aire_context_workbench",
                            ) { config -> config.copy(slots = config.slots + slot) }
                        )
                    }
                    ok("created", createdId)
                }

                "rename_preset", "delete_preset", "export_preset_md" -> {
                    home.requireCapability(DaddyCapability.CONTEXT_TUNE)
                    try {
                        val id = obj.text("preset_id") ?: throw PresetProblem("PRESET_NOT_FOUND")
                        val expected = obj.integer("version") ?: throw PresetProblem("VERSION_REQUIRED")
                        if (action == "export_preset_md") {
                            val config = settingsStore.awaitLoaded().promptView(assistant.id).contextConfiguration
                            val file = config.presetDocument(id, expected)
                            buildJsonObject {
                                put("status", "preset_exported")
                                put("id", id)
                                put("version", config.version)
                                put("filename", file.fileName)
                                put("mime_type", "text/markdown")
                                put("markdown", file.markdown)
                            }.asToolResult()
                        } else {
                            val name = if (action == "rename_preset") {
                                obj.text("name") ?: throw PresetProblem("INVALID_NAME")
                            } else null
                            updateOwned { settings ->
                                settings.copy(contextConfiguration = settings.contextConfiguration.editPreset(
                                    id, expected, assistant.name.ifBlank { "Aire" }, name, obj.text("reason"),
                                ))
                            }
                            val saved = settingsStore.awaitLoaded().promptView(assistant.id).contextConfiguration
                            val found = saved.presets.singleOrNull { it.id == id }
                            if (if (name == null) found != null || saved.activePresetId == id else found?.name != name) {
                                throw PresetProblem("WRITE_UNCONFIRMED")
                            }
                            buildJsonObject {
                                put("status", if (name == null) "preset_deleted" else "preset_renamed")
                                put("id", id)
                                put("version", saved.version)
                                found?.let { put("name", it.name) }
                                saved.activePresetId?.let { put("active_preset_id", it) }
                            }.asToolResult()
                        }
                    } catch (failure: PresetProblem) {
                        buildJsonObject {
                            put("status", "error")
                            put("code", failure.code)
                            put("next_step", "list")
                        }.asToolResult()
                    }
                }

                "save_preset" -> {
                    val name = obj.text("name") ?: error("name is required")
                    var presetId = ""
                    updateOwned { settings ->
                        val current = settings.contextConfiguration
                        check(current.presets.size < 100) { "已达 100 个预设上限" }
                        val base = current.slots.associateBy { it.id }
                        val preset = ContextPreset(
                            name = name.take(80),
                            slots = current.previewSlots().map { slot ->
                                ContextPresetSlotState(slot.id, slot.enabled, slot.order, slot.tokenBudget, slot.maxTokens,
                                    slot.scope.takeIf { it != base[slot.id]?.scope },
                                    slot.cachePolicy.takeIf { it != base[slot.id]?.cachePolicy })
                            },
                        )
                        presetId = preset.id
                        settings.copy(
                            contextConfiguration = current.changed(
                                actor = assistant.name.ifBlank { "Aire" },
                                reason = obj.text("reason") ?: "Aire 保存 Context Preset",
                                source = "aire_context_workbench",
                                preset = preset.name,
                            ) { config -> config.copy(presets = config.presets + preset, activePresetId = preset.id) }
                        )
                    }
                    ok("preset_saved", presetId)
                }

                "activate_preset" -> {
                    val id = obj.text("preset_id") ?: error("preset_id is required")
                    updateOwned { settings ->
                        val current = settings.contextConfiguration
                        val preset = current.presets.find { it.id == id } ?: error("Preset not found: $id")
                        settings.copy(
                            contextConfiguration = current.changed(
                                actor = assistant.name.ifBlank { "Aire" },
                                reason = obj.text("reason") ?: "Aire 切换 Context Preset",
                                source = "aire_context_workbench",
                                preset = preset.name,
                            ) { it.copy(activePresetId = id) }
                        )
                    }
                    ok("preset_activated", id)
                }

                "rollback" -> {
                    updateOwned { settings ->
                        settings.copy(contextConfiguration = settings.contextConfiguration.rollbackLast(assistant.name.ifBlank { "Aire" }))
                    }
                    ok("rolled_back")
                }

                "reload" -> {
                    updateOwned { settings ->
                        val current = settings.contextConfiguration
                        settings.copy(contextConfiguration = current.changed(
                            actor = assistant.name.ifBlank { "Aire" },
                            reason = obj.text("reason") ?: "Aire 强制重新装配上下文",
                            source = "aire_context_workbench",
                        ) { it.copy(reloadGeneration = it.reloadGeneration + 1) })
                    }
                    ok("reloaded")
                }

                else -> error("Unsupported context workbench action")
            }
        },
    )
)

private fun ContextSlot.toToolJson() = buildJsonObject {
    put("id", id)
    put("name", name)
    put("enabled", enabled)
    put("locked", locked)
    put("editable", editable)
    put("source_type", sourceType.name)
    put("order", order)
    put("drop_priority", dropPriority)
    tokenBudget?.let { put("token_budget", it) }
    put("role", role.name)
    put("insertion_point", insertionPoint.name)
    put("estimated_tokens", if (content.isBlank()) 0 else (content.length + 3) / 4)
    maxTokens?.let { put("max_tokens", it) }
    put("cache_policy", cachePolicy.name)
    put("scope", scope.toString())
    put("activation", activationCondition.kind.name)
    if (editable) put("content", content)
}

private fun kotlinx.serialization.json.JsonObject.scopeOrNull(): ContextSlotScope? {
    val kind = text("scope_kind") ?: return null
    val value = text("scope_value")
    return when (kind) {
        "global" -> ContextSlotScope()
        "assistant" -> ContextSlotScope(global = false, assistantId = value ?: error("scope_value is required"))
        "conversation" -> ContextSlotScope(global = false, conversationId = value ?: error("scope_value is required"))
        "project" -> ContextSlotScope(global = false, projectId = value ?: error("scope_value is required"))
        "mode" -> ContextSlotScope(global = false, modeId = value ?: error("scope_value is required"))
        "provider" -> ContextSlotScope(global = false, providerId = value ?: error("scope_value is required"))
        "model" -> ContextSlotScope(global = false, modelId = value ?: error("scope_value is required"))
        "once" -> ContextSlotScope(global = false, once = true)
        else -> error("Unsupported scope_kind")
    }
}

private fun kotlinx.serialization.json.JsonObject.activationOrNull(): ContextActivationCondition? {
    val kind = enumOrNull<ContextActivationKind>("activation_kind") ?: return null
    return ContextActivationCondition(kind, text("activation_value"))
}

private inline fun <reified T : Enum<T>> kotlinx.serialization.json.JsonObject.enumOrNull(key: String): T? =
    text(key)?.let { enumValueOf<T>(it) }

private fun kotlinx.serialization.json.JsonObject.text(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

private fun kotlinx.serialization.json.JsonObject.textPreserveBlank(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull

private fun kotlinx.serialization.json.JsonObject.boolean(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

private fun kotlinx.serialization.json.JsonObject.integer(key: String): Int? =
    (get(key) as? JsonPrimitive)?.intOrNull

private fun ok(status: String, id: String? = null) = buildJsonObject {
    put("status", status)
    id?.let { put("id", it) }
}.asToolResult()

private fun kotlinx.serialization.json.JsonObject.asToolResult() = listOf(UIMessagePart.Text(toString()))

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun booleanSchema(description: String) = buildJsonObject {
    put("type", "boolean")
    put("description", description)
}

private fun integerSchema(description: String) = buildJsonObject {
    put("type", "integer")
    put("description", description)
}

private fun enumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}
