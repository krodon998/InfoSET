package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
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
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.ActorNotAllowed
import me.rerere.rikkahub.data.memory.universe.ChangeInspectorReadModel
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.NeedsUserConfirmation
import me.rerere.rikkahub.data.memory.universe.UndoConflict
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.memoryId

const val MEMORY_UNIVERSE_HISTORY_TOOL = "memory_universe_history"

fun memoryUniverseHistoryTool(
    assistant: Assistant,
    database: AppDatabase,
    service: MemoryGalaxyService,
    home: DaddyHomeRepository? = null,
): Tool =
    Tool(
        name = MEMORY_UNIVERSE_HISTORY_TOOL,
        description =
            "Read Memory Universe change history and projected events, or undo a change through the shared MemoryGalaxyService. " +
                "Actions: list, history, events, undo.",
        parameters = {
            InputSchema.Obj(
                properties =
                    buildJsonObject {
                        put("action", enumSchemaHistory("list", "history", "events", "undo"))
                        put("galaxy_id", stringSchemaHistory("Optional Galaxy id or former name."))
                        put("atom_id", stringSchemaHistory("Optional MemoryAtom id."))
                        put("change_id", stringSchemaHistory("Change id for undo."))
                        put("page", integerSchemaHistory("Zero-based page."))
                        put("limit", integerSchemaHistory("Page size, 1..100."))
                    },
                required = listOf("action"),
            )
        },
        execute = { raw ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val args = raw.jsonObject
            val action = args.historyString("action")
            home?.requireCapability(
                if (action == "undo") DaddyCapability.MEMORY_WRITE else DaddyCapability.MEMORY_READ
            )
            service.ensureUniverseBootstrap(assistant.memoryId)
            val output =
                when (action) {
                    "list", "history" -> historyOutput(assistant, service, args)
                    "events" -> eventOutput(assistant, database, args)
                    "undo" -> undoOutput(assistant, service, args)
                    else -> error("unsupported action")
                }
            listOf(UIMessagePart.Text(output.toString()))
        },
    )

private suspend fun historyOutput(
    assistant: Assistant,
    service: MemoryGalaxyService,
    args: JsonObject,
): JsonObject {
    val page = args.historyInt("page")?.coerceAtLeast(0) ?: 0
    val limit = (args.historyInt("limit") ?: 20).coerceIn(1, 100)
    val galaxyId = args.historyOptionalString("galaxy_id")
    val atomId = args.historyOptionalString("atom_id")
    val model = ChangeInspectorReadModel(service)
    val changes =
        service.history(
            library = assistant.memoryId,
            galaxyId = galaxyId,
            atomId = atomId,
            page = page,
            pageSize = limit,
        )
    return buildJsonObject {
        put("status", "ok")
        put("page", page)
        put("limit", limit)
        put(
            "changes",
            buildJsonArray {
                changes.forEach { change ->
                    val item = model.toItem(change)
                    add(
                        buildJsonObject {
                            put("summary", item.headline)
                            put("kind", item.kind)
                            put("actor", item.actorLabel)
                            put("time", item.createdAt)
                            item.reason?.let { put("reason", it) }
                            put("undoable", item.undoable)
                            put("change_id", item.id)
                            put("affected_count", item.affectedAtomCount)
                            put("source_facts", JsonArray(item.basisLines.map(::JsonPrimitive)))
                            if (item.conversationIds.isNotEmpty()) {
                                put("conversation_ids", JsonArray(item.conversationIds.map(::JsonPrimitive)))
                            }
                        }
                    )
                }
            },
        )
    }
}

private suspend fun eventOutput(
    assistant: Assistant,
    database: AppDatabase,
    args: JsonObject,
): JsonObject {
    val page = args.historyInt("page")?.coerceAtLeast(0) ?: 0
    val limit = (args.historyInt("limit") ?: 20).coerceIn(1, 100)
    val events =
        database.memoryUniverseDao().events(
            memoryId = assistant.memoryId,
            through = Long.MAX_VALUE,
            limit = limit,
            offset = page * limit,
        )
    return buildJsonObject {
        put("status", "ok")
        put("page", page)
        put("limit", limit)
        put(
            "events",
            buildJsonArray {
                events.forEach { event ->
                    add(
                        buildJsonObject {
                            put("kind", event.kind)
                            put("time", event.occurredAt)
                            put("source_kind", event.sourceKind)
                            put("source_id", event.sourceId)
                            put("subject_kind", event.subjectKind)
                            put("subject_id", event.subjectId)
                            put("facts", JsonArray(eventFacts(event.payloadJson).map(::JsonPrimitive)))
                        }
                    )
                }
            },
        )
    }
}

private suspend fun undoOutput(
    assistant: Assistant,
    service: MemoryGalaxyService,
    args: JsonObject,
): JsonObject {
    val changeId = args.historyString("change_id")
    return try {
        val receipt =
            service.undo(
                library = assistant.memoryId,
                actor = UniverseActor.Aire(assistant.id.toString()),
                changeId = changeId,
                cascade = false,
            )
        buildJsonObject {
            put("status", "undone")
            put("change_id", changeId)
            put("undo_change_id", receipt.changeId)
            receipt.proposalId?.let { put("proposal_id", it) }
        }
    } catch (error: NeedsUserConfirmation) {
        buildJsonObject {
            put("status", "needs_user")
            put("change_id", changeId)
            put("proposal_id", error.proposalId)
        }
    } catch (error: UndoConflict) {
        buildJsonObject {
            put("status", "cascade_required")
            put("change_id", changeId)
            put("later_change_ids", JsonArray(error.laterChanges.map(::JsonPrimitive)))
        }
    } catch (error: ActorNotAllowed) {
        buildJsonObject {
            put("status", "actor_not_allowed")
            put("operation", error.operation.name)
        }
    }
}

private fun eventFacts(payload: String): List<String> {
    val parsed = runCatching { Json.parseToJsonElement(payload) }.getOrNull() ?: return emptyList()
    val facts = mutableListOf<String>()
    fun visit(value: JsonElement, path: String = "") {
        when (value) {
            is JsonObject -> value.forEach { (key, child) ->
                if (key.lowercase() !in VISUAL_KEYS) {
                    visit(child, if (path.isBlank()) key else "$path.$key")
                }
            }
            is JsonArray -> if (value.size <= 8) value.forEachIndexed { index, child -> visit(child, "$path[$index]") }
            is JsonPrimitive -> {
                val text = value.contentOrNull?.trim().orEmpty()
                if (text.isNotEmpty() && text.length <= 100 && path.isNotBlank()) facts += "$path：$text"
            }
        }
    }
    visit(parsed)
    return facts.distinct().take(10)
}

private val VISUAL_KEYS = setOf("x", "y", "z", "position", "positionx", "positiony", "positionz", "screenx", "screeny")

private fun JsonObject.historyString(key: String): String =
    historyOptionalString(key) ?: error("$key is required")

private fun JsonObject.historyOptionalString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

private fun JsonObject.historyInt(key: String): Int? =
    (get(key) as? JsonPrimitive)?.intOrNull

private fun stringSchemaHistory(description: String) =
    buildJsonObject {
        put("type", "string")
        put("description", description)
    }

private fun integerSchemaHistory(description: String) =
    buildJsonObject {
        put("type", "integer")
        put("description", description)
    }

private fun enumSchemaHistory(vararg values: String) =
    buildJsonObject {
        put("type", "string")
        put("enum", JsonArray(values.map(::JsonPrimitive)))
    }