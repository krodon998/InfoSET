package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.AtomicMemoryRecallEngine
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository

fun buildAtomicMemoryTools(
    repository: AtomicMemoryRepository,
    memoryId: String,
    chatSourceRef: String,
): List<Tool> = listOf(
    Tool(
        name = "memory_atom_read",
        description = "Read one stable long-term memory atom by atom_id.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("atom_id", stringSchema("Stable MemoryAtom id."))
                },
                required = listOf("atom_id"),
            )
        },
        execute = { args ->
            val id = args.jsonObject.requiredString("atom_id")
            val atom = repository.getAtom(memoryId, id)
            if (atom == null) {
                atomToolOutput {
                    put("status", "not_found")
                    put("atom_id", id)
                }
            } else {
                atomOutput(atom)
            }
        },
    ),
    Tool(
        name = "memory_atom_write",
        description = """
            Create or update one concise stable long-term memory atom.
            Use create for a durable fact, preference, relationship detail, decision, or project state worth recalling later.
            Use update only when you know the stable atom_id. Do not copy whole chat passages.
            Chat-created atoms keep a stable source reference to the current source message. Markdown-projected atoms are read-only here.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("create"))
                            add(JsonPrimitive("update"))
                            add(JsonPrimitive("delete"))
                        })
                    })
                    put("atom_id", stringSchema("Required for update/delete; omitted for create."))
                    put("statement", stringSchema("Concise durable statement. Required for create."))
                    put("topic", stringSchema("Optional topic/title. Empty string clears it on update."))
                    put("occurred_at_ms", buildJsonObject {
                        put("type", "integer")
                        put("description", "Optional real-world occurrence time in epoch milliseconds.")
                    })
                    put("people", stringArraySchema("Optional people/entities involved."))
                    put("place", stringSchema("Optional place. Empty string clears it on update."))
                    put("tags", stringArraySchema("Optional short tags."))
                    put("relations", stringArraySchema("Optional stable MemoryAtom ids directly related to this fact."))
                    put("importance", buildJsonObject {
                        put("type", "number")
                        put("minimum", 0)
                        put("maximum", 1)
                    })
                    put("pinned", buildJsonObject { put("type", "boolean") })
                    put("clear_fields", stringArraySchema("For update: metadata fields to clear: topic, occurred_at_ms, people, place, tags, relations, importance."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            val obj = args.jsonObject
            when (obj.requiredString("action").lowercase()) {
                "create" -> {
                    val statement = obj.requiredString("statement").trim()
                    require(statement.isNotEmpty()) { "statement must not be blank" }
                    val importance = obj.optionalDouble("importance")?.also(::requireImportance)
                    guardAtomContent(obj, statement)
                    val atom = repository.create(
                        memoryId = memoryId,
                        statement = statement,
                        occurredAt = obj.optionalLong("occurred_at_ms"),
                        people = obj.stringList("people"),
                        place = obj.optionalString("place"),
                        topic = obj.optionalString("topic"),
                        sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                        sourceRef = chatSourceRef,
                        importance = importance,
                        tags = obj.stringList("tags"),
                        relations = repository.validateRelations(memoryId, "", obj.stringList("relations")),
                        pinned = obj.optionalBoolean("pinned") ?: false,
                    )
                    atomOutput(atom)
                }

                "update" -> {
                    val atomId = obj.requiredString("atom_id")
                    val current = repository.getAtom(memoryId, atomId)
                        ?: error("memory atom not found")
                    check(current.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) {
                        "Markdown-projected atoms must be edited through their source file"
                    }
                    check(current.state != me.rerere.rikkahub.data.model.MemoryAtomState.TOMBSTONED) {
                        "A tombstoned memory atom cannot be edited; its source was permanently deleted"
                    }
                    val clear = obj.stringList("clear_fields").toSet()
                    val statement = if ("statement" in obj) {
                        obj.requiredString("statement").trim().also {
                            require(it.isNotEmpty()) { "statement must not be blank" }
                        }
                    } else {
                        current.statement
                    }
                    val topic = updateString(obj, "topic", current.topic, clear)
                    val place = updateString(obj, "place", current.place, clear)
                    val people = updateList(obj, "people", current.people, clear)
                    val tags = updateList(obj, "tags", current.tags, clear)
                    val relations = when {
                        "relations" in clear -> emptyList()
                        "relations" in obj -> repository.validateRelations(
                            memoryId,
                            current.id,
                            obj.stringList("relations"),
                        )
                        else -> current.relations
                    }
                    val occurredAt = when {
                        "occurred_at_ms" in clear -> null
                        "occurred_at_ms" in obj -> obj.optionalLong("occurred_at_ms")
                        else -> current.occurredAt
                    }
                    val importance = when {
                        "importance" in clear -> null
                        "importance" in obj -> obj.optionalDouble("importance")?.also(::requireImportance)
                        else -> current.importance
                    }
                    guardAtomContent(
                        obj,
                        listOfNotNull(statement, topic, place).plus(people).plus(tags).joinToString("\n"),
                    )
                    val next = current.copy(
                        statement = statement,
                        topic = topic,
                        occurredAt = occurredAt,
                        people = people,
                        place = place,
                        tags = tags,
                        relations = relations,
                        sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                        sourceRef = chatSourceRef,
                        sourceExcerpt = null,
                        importance = importance,
                        pinned = obj.optionalBoolean("pinned") ?: current.pinned,
                        updatedAt = System.currentTimeMillis(),
                    )
                    repository.upsert(next)
                    atomOutput(next)
                }

                "delete" -> {
                    val atomId = obj.requiredString("atom_id")
                    val current = repository.getAtom(memoryId, atomId)
                        ?: error("memory atom not found")
                    check(current.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) {
                        "Markdown-projected atoms must be deleted through their source file"
                    }
                    repository.delete(atomId)
                    atomToolOutput {
                        put("status", "tombstoned")
                        put("atom_id", atomId)
                    }
                }

                else -> error("action must be create, update, or delete")
            }
        },
    ),
)


/**
 * Background consolidation writes directly to the canonical atomic store. source_message_id must
 * come from the exact batch handed to the organizer, so provenance cannot point at arbitrary history.
 */
fun buildMemoryConsolidationAtomTools(
    repository: AtomicMemoryRepository,
    memoryId: String,
    chatSourcesByMessageId: Map<String, String>,
): List<Tool> = listOf(
    Tool(
        name = "memory_atom_find",
        description = "Find existing canonical MemoryAtoms before writing, so consolidation does not create duplicates.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("query", stringSchema("Short statement, person, topic, or phrase to match."))
                },
                required = listOf("query"),
            )
        },
        execute = { args ->
            val query = args.jsonObject.requiredString("query").trim()
            require(query.isNotEmpty()) { "query must not be blank" }
            val selection = AtomicMemoryRecallEngine.recall(
                atoms = repository.getAtoms(memoryId).filter { it.state != MemoryAtomState.TOMBSTONED },
                query = query,
                tokenBudget = 2_500,
            )
            atomToolOutput {
                put("atoms", buildJsonArray {
                    selection.candidates
                        .asSequence()
                        .filter { it.filteredReason == null }
                        .take(8)
                        .forEach { candidate ->
                            add(buildJsonObject {
                                put("atom_id", candidate.atom.id)
                                put("statement", candidate.atom.statement)
                                candidate.atom.topic?.let { put("topic", it) }
                                candidate.atom.sourceRef?.let { put("source_ref", it) }
                                put("score", candidate.totalScore)
                            })
                        }
                })
            }
        },
    ),
    Tool(
        name = "memory_atom_consolidate",
        description = """
            Create or update one canonical durable MemoryAtom extracted from the supplied new turns.
            source_message_id is required and must be one of the exact messages in this consolidation batch.
            Call memory_atom_find first. Update a known atom when later user evidence changes the same fact;
            otherwise create once. Do not copy whole passages.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("atom_id", stringSchema("Existing stable atom id to update; omit to create."))
                    put("source_message_id", stringSchema("Exact message_id shown in <new_turns> that states this fact."))
                    put("statement", stringSchema("Concise durable statement in the user's wording."))
                    put("topic", stringSchema("Optional short topic."))
                    put("occurred_at_ms", buildJsonObject {
                        put("type", "integer")
                        put("description", "Optional occurrence time in epoch milliseconds when explicitly known.")
                    })
                    put("people", stringArraySchema("Optional people/entities explicitly involved."))
                    put("place", stringSchema("Optional place explicitly stated."))
                    put("tags", stringArraySchema("Optional short organization tags."))
                    put("relations", stringArraySchema("Optional stable MemoryAtom ids directly related to this fact."))
                    put("importance", buildJsonObject {
                        put("type", "number")
                        put("minimum", 0)
                        put("maximum", 1)
                    })
                },
                required = listOf("source_message_id", "statement"),
            )
        },
        execute = { args ->
            val obj = args.jsonObject
            val sourceMessageId = obj.requiredString("source_message_id")
            val sourceRef = chatSourcesByMessageId[sourceMessageId]
                ?: error("source_message_id is not part of this consolidation batch")
            val statement = obj.requiredString("statement").trim()
            require(statement.isNotEmpty()) { "statement must not be blank" }
            guardAtomContent(obj, statement)
            val importance = obj.optionalDouble("importance")?.also(::requireImportance)
            val atomId = obj.optionalString("atom_id")
            val atom = if (atomId == null) {
                repository.create(
                    memoryId = memoryId,
                    statement = statement,
                    occurredAt = obj.optionalLong("occurred_at_ms"),
                    people = obj.stringList("people"),
                    place = obj.optionalString("place"),
                    topic = obj.optionalString("topic"),
                    sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                    sourceRef = sourceRef,
                    importance = importance,
                    tags = obj.stringList("tags"),
                    relations = repository.validateRelations(memoryId, "", obj.stringList("relations")),
                )
            } else {
                val current = repository.getAtom(memoryId, atomId) ?: error("memory atom not found")
                check(current.state != MemoryAtomState.TOMBSTONED) { "tombstoned atoms cannot be reused" }
                check(current.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) {
                    "Markdown-projected atoms remain owned by their compatibility source file"
                }
                current.copy(
                    statement = statement,
                    occurredAt = if ("occurred_at_ms" in obj) obj.optionalLong("occurred_at_ms") else current.occurredAt,
                    people = if ("people" in obj) obj.stringList("people") else current.people,
                    place = if ("place" in obj) obj.optionalString("place") else current.place,
                    topic = if ("topic" in obj) obj.optionalString("topic") else current.topic,
                    sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                    sourceRef = sourceRef,
                    importance = if ("importance" in obj) importance else current.importance,
                    tags = if ("tags" in obj) obj.stringList("tags") else current.tags,
                    relations = if ("relations" in obj) {
                        repository.validateRelations(memoryId, current.id, obj.stringList("relations"))
                    } else {
                        current.relations
                    },
                    updatedAt = System.currentTimeMillis(),
                ).also { repository.upsert(it) }
            }
            atomOutput(atom)
        },
    ),
)

fun UIMessagePart.Tool.memoryAtomWriteId(): String? {
    if (toolName != "memory_atom_consolidate" || !isExecuted) return null
    val result = runCatching {
        Json.parseToJsonElement(output.filterIsInstance<UIMessagePart.Text>().joinToString("") { it.text })
    }.getOrNull() as? JsonObject ?: return null
    if ((result["status"] as? JsonPrimitive)?.contentOrNull != "ok") return null
    return (result["atom_id"] as? JsonPrimitive)?.contentOrNull
}

private fun atomOutput(atom: MemoryAtom): List<UIMessagePart> = atomToolOutput {
    put("status", "ok")
    put("atom_id", atom.id)
    put("statement", atom.statement)
    atom.topic?.let { put("topic", it) }
    atom.occurredAt?.let { put("occurred_at_ms", it) }
    if (atom.people.isNotEmpty()) put("people", buildJsonArray { atom.people.forEach { add(JsonPrimitive(it)) } })
    atom.place?.let { put("place", it) }
    if (atom.tags.isNotEmpty()) put("tags", buildJsonArray { atom.tags.forEach { add(JsonPrimitive(it)) } })
    atom.importance?.let { put("importance", it) }
    put("pinned", atom.pinned)
    atom.sourceKind?.let { put("source_kind", it) }
    atom.sourceRef?.let { put("source_ref", it) }
    put("updated_at", atom.updatedAt)
}

private fun atomToolOutput(builder: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): List<UIMessagePart> =
    listOf(UIMessagePart.Text(buildJsonObject(builder).toString()))

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun stringArraySchema(description: String) = buildJsonObject {
    put("type", "array")
    put("items", buildJsonObject { put("type", "string") })
    put("description", description)
}

private fun JsonObject.requiredString(key: String): String =
    (this[key] as? JsonPrimitive)?.contentOrNull ?: error("$key is required")

private fun JsonObject.optionalString(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

private fun JsonObject.stringList(key: String): List<String> =
    (this[key] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
        ?.distinct()
        .orEmpty()

private fun JsonObject.optionalLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

private fun JsonObject.optionalDouble(key: String): Double? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull()

private fun JsonObject.optionalBoolean(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

private fun updateString(obj: JsonObject, key: String, current: String?, clear: Set<String>): String? = when {
    key in clear -> null
    key in obj -> obj.optionalString(key)
    else -> current
}

private fun updateList(obj: JsonObject, key: String, current: List<String>, clear: Set<String>): List<String> = when {
    key in clear -> emptyList()
    key in obj -> obj.stringList(key)
    else -> current
}

private fun requireImportance(value: Double) {
    require(value in 0.0..1.0) { "importance must be between 0 and 1" }
}

private fun guardAtomContent(obj: JsonObject, content: String) {
    val combined = buildString {
        append(content)
        obj.optionalString("topic")?.let { append('\n').append(it) }
        obj.optionalString("place")?.let { append('\n').append(it) }
        obj.stringList("people").forEach { append('\n').append(it) }
        obj.stringList("tags").forEach { append('\n').append(it) }
    }
    findForbiddenMemoryContent(combined)?.let { forbidden ->
        error("Refused: the memory atom looks like it contains $forbidden")
    }
}
