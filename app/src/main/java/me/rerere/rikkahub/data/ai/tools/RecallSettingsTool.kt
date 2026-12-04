package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.editRecallPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.RecallPolicy
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import kotlin.uuid.Uuid

private val recallJson = Json { encodeDefaults = true }

internal fun recallSettingsTool(id: Uuid, store: SettingsStore, home: DaddyHomeRepository) = Tool(
    name = "memory_recall_settings",
    description = "Read, update or undo this assistant's recall defaults. Read first and pass revision to update/undo. topK and tokenBudget accept null to restore automatic limits. threshold applies to atoms.",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            for (name in listOf("action", "revision")) put(name, buildJsonObject { put("type", "string") })
            for (name in listOf("topK", "tokenBudget")) put(name, buildJsonObject {
                put("type", buildJsonArray { add("integer"); add("null") })
            })
            put("threshold", buildJsonObject { put("type", "number") })
            put("includeArchive", buildJsonObject { put("type", "boolean") })
        }, listOf("action"))
    },
    execute = { raw ->
        val args = raw.jsonObject
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_READ)
        val action = args.getValue("action").jsonPrimitive.content
        require(action in setOf("read", "update", "undo"))
        fun nullableInt(key: String, fallback: Int?) =
            if (key in args) args.getValue(key).takeUnless { it == JsonNull }?.jsonPrimitive?.int else fallback
        var assistant = store.awaitLoaded().assistants.first { it.id == id }
        if (action != "read") {
            home.requireCapability(DaddyCapability.CONTEXT_TUNE)
            home.requireCapability(DaddyCapability.SETTINGS_WRITE)
            val revision = args.getValue("revision").jsonPrimitive.content
            store.update { settings ->
                settings.editRecallPolicy(id) { policy ->
                    val prefs = policy.current
                    if (action == "undo") policy.undo(revision) else policy.change(revision, prefs.copy(
                        topK = nullableInt("topK", prefs.topK),
                        tokenBudget = nullableInt("tokenBudget", prefs.tokenBudget),
                        threshold = args["threshold"]?.jsonPrimitive?.double ?: prefs.threshold,
                        includeArchive = args["includeArchive"]?.jsonPrimitive?.boolean ?: prefs.includeArchive,
                    ))
                }.also { assistant = it.assistants.first { updated -> updated.id == id } }
            }
        }
        listOf(UIMessagePart.Text(buildJsonObject {
            put("policy", recallJson.encodeToJsonElement(RecallPolicy.serializer(), assistant.recallPolicy))
            put("effectiveTokenBudget", assistant.recallPolicy.current.budget(assistant.contextRecallTokenBudget))
        }.toString()))
    },
)
