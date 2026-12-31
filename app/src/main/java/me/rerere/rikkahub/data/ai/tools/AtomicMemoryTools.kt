package me.rerere.rikkahub.data.ai.tools

import java.util.UUID
import androidx.room.withTransaction
import me.rerere.rikkahub.data.repository.AtomMergeService
import me.rerere.rikkahub.data.repository.AtomSnapshotStore
import me.rerere.rikkahub.data.repository.AtomEditSnapshot
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ActorAuditEventEntity
import me.rerere.rikkahub.data.repository.DADDY_ACTOR_ID
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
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

internal fun buildAtomicMemoryTools(
    repository: AtomicMemoryRepository,
    memoryId: String,
    chatSourceRef: String,
    database: AppDatabase,
    home: DaddyHomeRepository,
    snapshots: AtomSnapshotStore,
): List<Tool> {
    val receipt = Tool(
        name = "memory_atom_receipt",
        description = "Read an atom operation receipt by operationId in this memory library.",
        parameters = {
            InputSchema.Obj(buildJsonObject { put("operationId", stringSchema("Atom operation ID.")) }, listOf("operationId"))
        },
        execute = { args ->
            val id = args.jsonObject.requiredString("operationId")
            val event = database.daddyHomeDao().atomOperationReceipt(memoryId, DADDY_ACTOR_ID, id)
            atomToolOutput {
                put("status", if (event == null) "not_found" else "ok")
                event?.let {
                    put("receiptId", it.id)
                    put("action", it.action)
                    put("actor", it.actorId)
                    put("source", it.executionSource)
                    put("occurredAt", it.occurredAt)
                    put("result", it.result)
                    if (it.action == "memory_atom_merge") put("mergedAtomIds", Json.parseToJsonElement(requireNotNull(it.detail)))
                    if (it.action == "memory_atom_split") put("createdAtomIds", Json.parseToJsonElement(requireNotNull(it.detail)))
                    if (it.action in setOf("memory_atom_undo_merge", "memory_atom_undo_split")) put("reversedOperationId", it.detail)
                    it.targetRef?.let { target -> put(if (it.action == "memory_recall") "conversationId" else "atom_id", target) }
                }
            }
        },
    )
    val revision = Tool(
        name = "memory_atom_revision",
        description = "Inspect the previous version of an edited atom by update operationId, or set restore=true to reverse the edit, including its source links.",
        parameters = {
            InputSchema.Obj(buildJsonObject {
                put("operationId", stringSchema("Operation ID from memory_atom_write update."))
                put("restore", buildJsonObject { put("type", "boolean") })
            }, listOf("operationId"))
        },
        execute = { args ->
            val id = args.jsonObject.requiredString("operationId")
            val event = requireNotNull(database.daddyHomeDao().atomOperationReceipt(memoryId, DADDY_ACTOR_ID, id))
            require(event.action == "memory_atom_update" && event.result == "SUCCEEDED")
            val current = repository.revision(memoryId, requireNotNull(event.targetRef))
            val snapshot = snapshots.read(UUID.fromString(id))
            require(snapshot.before.atom.id == current.atom.id && snapshot.before.atom.memoryId == memoryId)
            check(current.atom.state != MemoryAtomState.TOMBSTONED && current.sources.containsAll(snapshot.before.sources)) {
                "Atom or original source was removed"
            }
            if (args.jsonObject.optionalBoolean("restore") == true) {
                check(current == snapshot.after) { "Atom or provenance changed since this edit" }
                val restored = repository.restoreRevision(snapshot.before, current)
                atomOutput(restored, snapshot.before.sources.toList())
            } else atomOutput(snapshot.before.atom, snapshot.before.sources.toList())
        },
    )
    return (atomReadWriteTools(repository, memoryId, chatSourceRef) + listOf(receipt, revision)).map { tool ->
        tool.copy(execute = { args ->
            database.withTransaction {
                home.requireCapability(DaddyCapability.TOOL_EXECUTE)
                val restoring = tool.name == "memory_atom_revision" && args.jsonObject.optionalBoolean("restore") == true
                val capability = if (tool.name == "memory_atom_write" || restoring) DaddyCapability.MEMORY_WRITE else DaddyCapability.MEMORY_READ
                home.requireCapability(capability)
                val action = when {
                    tool.name == "memory_atom_write" -> "memory_atom_" + args.jsonObject.requiredString("action").lowercase()
                    restoring -> "memory_atom_restore"
                    else -> tool.name
                }
                val restoreReference = if (restoring) args.jsonObject.requiredString("operationId") else null
                if (restoreReference != null) {
                    database.daddyHomeDao().restoredAtomRevision(memoryId, DADDY_ACTOR_ID, restoreReference)?.let { prior ->
                        return@withTransaction atomToolOutput {
                            put("status", "already_restored")
                            put("operationId", prior.id)
                            put("atom_id", prior.targetRef)
                        }
                    }
                }
                val before = if (action == "memory_atom_update")
                    repository.revision(memoryId, args.jsonObject.requiredString("atom_id")) else null
                val response = tool.execute(args).single() as UIMessagePart.Text
                val result = Json.parseToJsonElement(response.text).jsonObject
                val operationId = UUID.randomUUID()
                if (before != null) {
                    val snapshot = AtomEditSnapshot(before, repository.revision(memoryId, before.atom.id))
                    snapshots.write(operationId, snapshot)
                    check(snapshots.read(operationId) == snapshot)
                }
                database.daddyHomeDao().upsertAuditEvent(ActorAuditEventEntity(
                    id = operationId.toString(), actorId = DADDY_ACTOR_ID, action = action, capability = capability.name,
                    executionSource = "CHAT_TOOL", sourceRef = memoryId, targetRef = result.optionalString("atom_id"),
                    result = if (result.optionalString("status") == "not_found") "NOT_FOUND" else "SUCCEEDED",
                    detail = restoreReference, occurredAt = System.currentTimeMillis(),
                ))
                atomToolOutput {
                    result.forEach { (key, value) -> put(key, value) }
                    put("operationId", operationId.toString())
                }
            }
        })
    }
}

internal fun atomBatchTool(
    memoryId: String, source: String, repository: AtomicMemoryRepository,
    service: AtomMergeService, home: DaddyHomeRepository,
): Tool {
    val write = atomReadWriteTools(repository, memoryId, source).single { it.name == "memory_atom_write" }
    return Tool(
        name = "memory_atom_batch",
        description = "批量调整选中的记忆原子。Pass patches, one per atom, using memory_atom_write update fields including atom_id and expected_updated_at from a read. All edits commit together. Undo the entire selection with undoOperationId.",
        needsApproval = { true },
        parameters = {
            val fields = (write.parameters() as InputSchema.Obj).properties - "action"
            InputSchema.Obj(buildJsonObject {
                put("patches", buildJsonObject {
                    put("type", "array")
                    put("items", buildJsonObject {
                        put("type", "object"); put("properties", JsonObject(fields))
                        put("required", JsonArray(listOf("atom_id", "expected_updated_at").map(::JsonPrimitive)))
                        put("additionalProperties", false)
                    })
                })
                put("undoOperationId", stringSchema("Restore the whole batch."))
            })
        },
        execute = { raw ->
            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
            home.requireCapability(DaddyCapability.MEMORY_WRITE)
            val args = raw.jsonObject
            val operation = if ("undoOperationId" in args) {
                require(args.keys == setOf("undoOperationId"))
                service.undo(memoryId, args.requiredString("undoOperationId"), "memory_atom_batch")
            } else {
                val fields = (write.parameters() as InputSchema.Obj).properties.keys - "action"
                val patches = (args.getValue("patches") as JsonArray).map { it.jsonObject }
                val ids = patches.map { row ->
                    require(row.keys.all { it in fields } && row.keys.size > 2)
                    requireNotNull(row.optionalLong("expected_updated_at"))
                    row.requiredString("atom_id")
                }
                val byId = ids.zip(patches).toMap()
                service.editSelection(memoryId, ids) { id ->
                    write.execute(JsonObject(byId.getValue(id) + ("action" to JsonPrimitive("update"))))
                }
            }
            atomToolOutput { put("operationId", operation) }
        },
    )
}

internal fun atomMergeTool(memoryId: String, merge: AtomMergeService, home: DaddyHomeRepository) = Tool(
    name = "memory_atom_merge",
    description = "Merge editable atoms into targetAtomId using the given statement. Preserves provenance, redirects incoming atom relations and combines galaxy memberships. Supply undoOperationId alone to restore the whole change set.",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            put("targetAtomId", stringSchema("Stable surviving atom ID."))
            put("donorAtomIds", stringArraySchema("Other editable atom IDs in the same library."))
            put("statement", stringSchema("The merged statement."))
            put("undoOperationId", stringSchema("Merge receipt to reverse."))
        })
    },
    execute = { args ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_WRITE)
        val obj = args.jsonObject
        val undo = obj.optionalString("undoOperationId")
        val operation = if (undo != null) {
            require(obj.keys == setOf("undoOperationId"))
            merge.undo(memoryId, undo, "memory_atom_merge")
        } else {
            val statement = obj.requiredString("statement")
            guardAtomContent(obj, statement)
            val donors = obj.getValue("donorAtomIds") as JsonArray
            merge.merge(memoryId, obj.requiredString("targetAtomId"), donors.map {
                requireNotNull((it as? JsonPrimitive)?.contentOrNull).also { id -> require(id.isNotBlank()) }
            }, statement)
        }
        atomToolOutput { put("operationId", operation) }
    },
)

internal fun atomSplitTool(memoryId: String, service: AtomMergeService, home: DaddyHomeRepository) = Tool(
    name = "memory_atom_split",
    description = "Split one editable atom into distinct statements. The first retains the original ID; others inherit the sources and groups. The receipt lists createdAtomIds. Supply undoOperationId alone to reverse.",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            put("atomId", stringSchema("Source atom in the current library."))
            put("statements", stringArraySchema("Two or more replacement statements, in order."))
            put("undoOperationId", stringSchema("Split receipt to reverse."))
        })
    },
    execute = { args ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_WRITE)
        val obj = args.jsonObject
        val undo = obj.optionalString("undoOperationId")
        val operation = if (undo != null) {
            require(obj.keys == setOf("undoOperationId"))
            service.undo(memoryId, undo, "memory_atom_split")
        } else {
            val statements = (obj.getValue("statements") as JsonArray).map {
                requireNotNull((it as? JsonPrimitive)?.contentOrNull).also { line -> guardAtomContent(obj, line) }
            }
            service.split(memoryId, obj.requiredString("atomId"), statements)
        }
        atomToolOutput { put("operationId", operation) }
    },
)

internal fun atomReadWriteTools(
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
                val sources = repository.sourcesOf(memoryId, id)
                atomOutput(atom, sources)
            }
        },
    ),
    Tool(
        name = "memory_atom_write",
        needsApproval = { it.jsonObject.optionalString("action") in setOf("purge", "delete") },
        description = """
            Create or update one concise stable long-term memory atom.
            Use create for a durable fact, preference, relationship detail, decision, or project state worth recalling later.
            Use update only when you know the stable atom_id. Delete or purge permanently erases the statement and clears provenance while retaining only a tombstone ID for history. Do not copy whole chat passages.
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
                            add(JsonPrimitive("purge"))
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
                    put("activation", buildJsonObject { put("type", "number"); put("minimum", 0); put("maximum", 1) })
                    put("state", stringSchema("ACTIVE, COOLING, or DORMANT. Use delete for a tombstone."))
                    put("event", stringSchema("Optional event description."))
                    put("reflection", stringSchema("Optional reflection or feeling."))
                    put("expected_updated_at", buildJsonObject {
                        put("type", "integer")
                        put("description", "For update/delete, reject if this atom changed since it was read.")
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
                    val configured = obj.withAtomAttributes(atom)
                    if (configured != atom) repository.upsert(configured)
                    atomOutput(configured)
                }

                "update" -> {
                    val atomId = obj.requiredString("atom_id")
                    val current = repository.getAtom(memoryId, atomId)
                        ?: error("memory atom not found")
                    obj.checkExpectedRevision(current)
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
                        updatedAt = maxOf(System.currentTimeMillis(), current.updatedAt + 1),
                    ).let(obj::withAtomAttributes)
                    repository.upsert(next)
                    atomOutput(next)
                }

                "delete", "purge" -> {
                    val atomId = obj.requiredString("atom_id")
                    val current = repository.getAtom(memoryId, atomId)
                        ?: error("memory atom not found")
                    obj.checkExpectedRevision(current)
                    check(current.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) {
                        "Markdown-projected atoms must be deleted through their source file"
                    }
                    check(repository.delete(atomId))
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
 * Background consolidation writes directly to the canonical atomic store. Every cited message
 * must come from the exact batch and same assistant, so provenance cannot point at arbitrary history.
 */
fun buildMemoryConsolidationAtomTools(
    repository: AtomicMemoryRepository,
    memoryId: String,
    chatSourcesByMessageId: Map<String, String>,
    actorByMessageId: Map<String, String>,
    database: AppDatabase,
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
            source_message_id is the primary exact message in this batch. Use source_message_ids for any
            additional messages needed to resolve references or support a fact. All must be in this batch.
            Call memory_atom_find first. Update a known atom when later user evidence changes the same fact;
            otherwise create once. Do not copy whole passages.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("atom_id", stringSchema("Existing stable atom id to update; omit to create."))
                    put("source_message_id", stringSchema("Primary exact message_id shown in <new_turns>."))
                    put("source_message_ids", stringArraySchema("Up to 7 additional exact message_ids in this batch; cite contextual evidence when one message is ambiguous."))
                    put("statement", stringSchema("Concise standalone durable fact, paraphrase unless exact wording itself matters; original evidence is linked separately."))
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
            val ids = (listOf(sourceMessageId) + (if ("source_message_ids" in obj) {
                val array = obj["source_message_ids"] as? JsonArray ?: error("source_message_ids must be an array")
                require(array.size <= 7)
                array.map { value ->
                    require(value is JsonPrimitive && value.isString)
                    requireNotNull(value.contentOrNull).also { require(it.isNotBlank()) }
                }
            } else emptyList())).distinct()
            val sourceRef = chatSourcesByMessageId[sourceMessageId]
                ?: error("source_message_id is not part of this consolidation batch")
            val statement = obj.requiredString("statement").trim()
            require(statement.isNotEmpty()) { "statement must not be blank" }
            guardAtomContent(obj, statement)
            val importance = obj.optionalDouble("importance")?.also(::requireImportance)
            val atomId = obj.optionalString("atom_id")
            val actorId = actorByMessageId[sourceMessageId]
                ?: error("source_message_id has no consolidation assistant")
            val sources = ids.mapTo(linkedSetOf()) { id ->
                require(actorByMessageId[id] == actorId) { "Evidence must belong to the same consolidation assistant" }
                AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(chatSourcesByMessageId[id]) {
                    "Evidence is outside the consolidation batch"
                }
            }
            val atom =
                database.withTransaction {
                    val persisted =
                        if (atomId == null) {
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
                            ).let { created ->
                                val initial = repository.revision(memoryId, created.id)
                                if (initial.sources.containsAll(sources)) created
                                else repository.replaceRevision(initial.copy(sources = initial.sources + sources), initial)
                            }
                        } else {
                            val previous = repository.revision(memoryId, atomId)
                            val current = previous.atom
                            check(previous.scope == "library") { "Background consolidation cannot rewrite scoped atoms" }
                            check(!current.pinned) { "Background consolidation cannot rewrite pinned atoms" }
                            check(current.state != MemoryAtomState.TOMBSTONED) { "tombstoned atoms cannot be reused" }
                            check(current.sourceKind != AtomicMemoryRepository.MARKDOWN_SOURCE) {
                                "Markdown-projected atoms remain owned by their compatibility source file"
                            }
                            current.copy(
                                statement = statement,
                                occurredAt =
                                    if ("occurred_at_ms" in obj) {
                                        obj.optionalLong("occurred_at_ms")
                                    } else {
                                        current.occurredAt
                                    },
                                people = if ("people" in obj) obj.stringList("people") else current.people,
                                place = if ("place" in obj) obj.optionalString("place") else current.place,
                                topic = if ("topic" in obj) obj.optionalString("topic") else current.topic,
                                sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                                sourceRef = sourceRef,
                                // A primary quote from the previous source must never appear
                                // as a quote from the new primary message.
                                sourceExcerpt = current.sourceExcerpt.takeIf { current.sourceRef == sourceRef },
                                importance = if ("importance" in obj) importance else current.importance,
                                tags = if ("tags" in obj) obj.stringList("tags") else current.tags,
                                relations =
                                    if ("relations" in obj) {
                                        repository.validateRelations(memoryId, current.id, obj.stringList("relations"))
                                    } else {
                                        current.relations
                                    },
                                updatedAt = System.currentTimeMillis(),
                            ).let { edited ->
                                repository.replaceRevision(previous.copy(atom = edited, sources = previous.sources + sources), previous)
                            }
                        }
                    database.daddyHomeDao().upsertAuditEvent(
                        ActorAuditEventEntity(
                            id = UUID.randomUUID().toString(),
                            actorId = actorId,
                            action =
                                if (atomId == null) {
                                    "memory_atom_consolidate_create"
                                } else {
                                    "memory_atom_consolidate_update"
                                },
                            capability = DaddyCapability.MEMORY_WRITE.name,
                            executionSource = "BACKGROUND_CONSOLIDATION",
                            sourceRef = memoryId,
                            targetRef = persisted.id,
                            result = "SUCCEEDED",
                            detail =
                                buildJsonObject {
                                    put("source_message_id", sourceMessageId)
                                    put("source_ref", sourceRef)
                                    put("source_message_ids", JsonArray(ids.map(::JsonPrimitive)))
                                }.toString(),
                            occurredAt = System.currentTimeMillis(),
                        )
                    )
                    persisted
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

private fun JsonObject.checkExpectedRevision(atom: MemoryAtom) {
    if ("expected_updated_at" in this) {
        check(optionalLong("expected_updated_at") == atom.updatedAt) { "Memory atom changed; read its current revision" }
    }
}

private fun JsonObject.withAtomAttributes(atom: MemoryAtom): MemoryAtom {
    val activation = if ("activation" in this) {
        requireNotNull(optionalDouble("activation")).also { require(it in 0.0..1.0) }
    } else atom.activation
    val state = if ("state" in this) {
        MemoryAtomState.valueOf(requiredString("state").uppercase()).also {
            require(it != MemoryAtomState.TOMBSTONED) { "Use the delete action to remove atom content" }
        }
    } else atom.state
    val event = if ("event" in this) optionalString("event") else atom.event
    val reflection = if ("reflection" in this) optionalString("reflection") else atom.reflection
    findForbiddenMemoryContent(listOfNotNull(event, reflection).joinToString("\n"))?.let {
        error("Refused: the memory atom looks like it contains $it")
    }
    return atom.copy(activation = activation, state = state, event = event, reflection = reflection)
}

private fun atomOutput(atom: MemoryAtom, sources: List<Pair<String, String>>? = null): List<UIMessagePart> = atomToolOutput {
    sources?.let { refs ->
        put("sources", buildJsonArray {
            refs.forEach { (kind, ref) -> add(buildJsonObject { put("kind", kind); put("ref", ref) }) }
        })
    }
    atom.event?.let { put("event", it) }
    atom.reflection?.let { put("reflection", it) }
    put("state", atom.state.name)
    put("activation", atom.activation)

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
