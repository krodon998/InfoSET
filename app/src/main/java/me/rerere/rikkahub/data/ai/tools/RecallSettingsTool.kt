package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.editRecallPolicy
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.RecallWeights
import me.rerere.rikkahub.data.model.RecallPolicy
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import kotlin.uuid.Uuid

private val recallJson = Json { encodeDefaults = true }

internal fun recallSettingsTool(id: Uuid, store: SettingsStore, home: DaddyHomeRepository) =
    buildRecallSettingsTool(id, store::awaitLoaded, store::update) { home.requireCapability(it) }

internal fun buildRecallSettingsTool(
    id: Uuid,
    load: suspend () -> Settings,
    update: suspend ((Settings) -> Settings) -> Unit,
    requireCapability: suspend (DaddyCapability) -> Unit,
) = Tool(
    name = "memory_recall_settings",
    description = "Read, export, import, update or undo this assistant's recall defaults. Export returns a portable preferences document; import requires the current revision. includeGalaxyLedgers recalls relevant galaxy ledger entries independently of atoms and chat history. includeSegments controls summary segments; evidencePreference gives RAW or SUMMARY evidence priority when space is tight. Read first and pass revision to update/undo. topK and tokenBudget accept null to restore automatic limits. threshold and weights apply to both atoms and galaxy ledger entries. Patch individual weights (0 to 1). chronology weights the original event date; preferRecent ranges from older (0) to newer (1).",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            for (name in listOf("action", "revision")) put(name, buildJsonObject { put("type", "string") })
            for (name in listOf("topK", "tokenBudget")) put(name, buildJsonObject {
                put("type", buildJsonArray { add("integer"); add("null") })
            })
            put("threshold", buildJsonObject { put("type", "number") })
            put("evidencePreference", buildJsonObject { put("type", "string"); put("enum", JsonArray(
                me.rerere.rikkahub.data.model.EvidencePreference.entries.map { JsonPrimitive(it.name) })) })
            put("document", buildJsonObject { put("type", "object") })
            for (name in listOf("includeArchive", "includeAtoms", "includeSegments", "includeGalaxyLedgers")) {
                put(name, buildJsonObject { put("type", "boolean") })
            }
            put("weights", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    recallJson.encodeToJsonElement(RecallWeights.serializer(), RecallWeights()).jsonObject.keys.forEach { key ->
                        put(key, buildJsonObject { put("type", "number"); put("minimum", 0); put("maximum", 1) })
                    }
                })
                put("additionalProperties", false)
            })
        }, listOf("action"))
    },
    execute = { raw ->
        val args = raw.jsonObject
        requireCapability(DaddyCapability.TOOL_EXECUTE)
        requireCapability(DaddyCapability.MEMORY_READ)
        val action = args.getValue("action").jsonPrimitive.content
        require(action in setOf("read", "export", "import", "update", "undo"))
        fun nullableInt(key: String, fallback: Int?) =
            if (key in args) args.getValue(key).takeUnless { it == JsonNull }?.jsonPrimitive?.int else fallback
        var assistant = load().assistants.first { it.id == id }
        if (action !in setOf("read", "export")) {
            requireCapability(DaddyCapability.CONTEXT_TUNE)
            requireCapability(DaddyCapability.SETTINGS_WRITE)
            val revision = args.getValue("revision").jsonPrimitive.content
            update { settings ->
                settings.editRecallPolicy(id) { policy ->
                    val prefs = policy.current
                    if (action == "import") policy.change(revision, recallJson.decodeFromJsonElement(
                        me.rerere.rikkahub.data.model.RecallPreferences.serializer(), args.getValue("document")))
                    else if (action == "undo") policy.undo(revision) else policy.change(revision, prefs.copy(
                        topK = nullableInt("topK", prefs.topK),
                        tokenBudget = nullableInt("tokenBudget", prefs.tokenBudget),
                        threshold = args["threshold"]?.jsonPrimitive?.double ?: prefs.threshold,
                        includeSegments = args["includeSegments"]?.jsonPrimitive?.boolean ?: prefs.includeSegments,
                        evidencePreference = args["evidencePreference"]?.jsonPrimitive?.content?.let {
                            me.rerere.rikkahub.data.model.EvidencePreference.valueOf(it)
                        } ?: prefs.evidencePreference,
                        includeAtoms = args["includeAtoms"]?.jsonPrimitive?.boolean ?: prefs.includeAtoms,
                        includeGalaxyLedgers = args["includeGalaxyLedgers"]?.jsonPrimitive?.boolean ?: prefs.includeGalaxyLedgers,
                        weights = args["weights"]?.jsonObject?.let { patch ->
                            val current = recallJson.encodeToJsonElement(RecallWeights.serializer(), prefs.weights).jsonObject
                            recallJson.decodeFromJsonElement(RecallWeights.serializer(), JsonObject(current + patch))
                        } ?: prefs.weights,
                        includeArchive = args["includeArchive"]?.jsonPrimitive?.boolean ?: prefs.includeArchive,
                    ))
                }.also { assistant = it.assistants.first { updated -> updated.id == id } }
            }
        }
        listOf(UIMessagePart.Text(buildJsonObject {
            if (action == "export") put("document", recallJson.encodeToJsonElement(
                me.rerere.rikkahub.data.model.RecallPreferences.serializer(), assistant.recallPolicy.current))
            put("policy", recallJson.encodeToJsonElement(RecallPolicy.serializer(), assistant.recallPolicy))
            put("effectiveTokenBudget", assistant.recallPolicy.current.budget(assistant.contextRecallTokenBudget))
        }.toString()))
    },
)
