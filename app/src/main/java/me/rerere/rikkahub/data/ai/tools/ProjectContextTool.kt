package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.ProjectContext
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore
import me.rerere.rikkahub.service.ChatService

@Serializable
internal data class ProjectChange(
    val actor: Uuid,
    val conversation: Uuid,
    val before: ProjectContext?,
    val after: ProjectContext?,
)

@Serializable
internal data class ProjectBatchEntry(
    val conversation: Uuid,
    val before: ProjectContext?,
    val after: ProjectContext?,
)

@Serializable
internal data class ProjectBatchChange(
    val actor: Uuid,
    val entries: List<ProjectBatchEntry>,
)

internal fun projectContextTool(
    actor: Uuid,
    conversation: Uuid,
    chat: Lazy<ChatService>,
    home: DaddyHomeRepository,
    directory: File,
) = Tool(
    name = "project_context",
    description = """
        Read or maintain project mappings for this assistant's conversations.
        Omit conversationId to target the current window, or provide another owned conversation id.
        Patch only supplied fields; clear removes the project mapping; import replaces it from a ProjectContext document.
        Batch applies patch/clear/import to multiple owned windows and returns one rollback receipt.
        Rollback accepts either a single-change or batch receipt. All writes use ChatService, the same conversation source of truth as the UI.
    """.trimIndent().replace("\n", " "),
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content !in setOf("read", "export") },
    parameters = {
        InputSchema.Obj(buildJsonObject {
            put("action", buildJsonObject {
                put("type", "string")
                put("enum", JsonArray(listOf("read", "export", "import", "patch", "clear", "rollback", "batch", "batch_rollback").map(::JsonPrimitive)))
            })
            for (field in listOf("conversationId", "projectId", "instructions", "currentTask", "currentState", "retrievalScope", "receipt")) {
                put(field, buildJsonObject { put("type", "string") })
            }
            put("project", buildJsonObject {
                put("type", buildJsonArray { add("object"); add("null") })
            })
            put("activeDocumentRefs", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject { put("type", "string") })
            })
            put("changes", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("conversationId", buildJsonObject { put("type", "string") })
                        put("action", buildJsonObject {
                            put("type", "string")
                            put("enum", JsonArray(listOf("patch", "clear", "import").map(::JsonPrimitive)))
                        })
                        for (field in listOf("projectId", "instructions", "currentTask", "currentState", "retrievalScope")) {
                            put(field, buildJsonObject { put("type", "string") })
                        }
                        put("project", buildJsonObject {
                            put("type", buildJsonArray { add("object"); add("null") })
                        })
                        put("activeDocumentRefs", buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                        })
                    })
                    put("required", JsonArray(listOf("conversationId", "action").map(::JsonPrimitive)))
                })
            })
        }, listOf("action"))
    },
    execute = { raw -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val singles = EncryptedSnapshotStore(directory, ProjectChange.serializer())
        val batches = EncryptedSnapshotStore(File(directory, "batch"), ProjectBatchChange.serializer())

        suspend fun owned(id: Uuid) = requireNotNull(chat.value.getConversation(id)) {
            "Conversation not found: $id"
        }.also { require(it.assistantId == actor) { "Conversation belongs to another assistant" } }

        fun patch(current: ProjectContext?, obj: JsonObject): ProjectContext {
            val base = current ?: ProjectContext()
            fun field(key: String, fallback: String) = obj[key]?.jsonPrimitive?.content ?: fallback
            return base.copy(
                projectId = field("projectId", base.projectId),
                adultFiction = base.adultFiction && field("projectId", base.projectId) == base.projectId,
                instructions = field("instructions", base.instructions),
                activeDocumentRefs = obj["activeDocumentRefs"]?.jsonArray
                    ?.map { it.jsonPrimitive.content }?.distinct() ?: base.activeDocumentRefs,
                currentTask = field("currentTask", base.currentTask),
                currentState = field("currentState", base.currentState),
                retrievalScope = field("retrievalScope", base.retrievalScope),
            )
        }

        fun next(actionName: String, before: ProjectContext?, obj: JsonObject): ProjectContext? = when (actionName) {
            "patch" -> patch(before, obj)
            "clear" -> null
            "import" -> obj["project"]?.takeUnless { it == JsonNull }?.let {
                Json.decodeFromJsonElement(ProjectContext.serializer(), it)
            }
            else -> error("Unsupported project change: $actionName")
        }

        suspend fun apply(id: Uuid, expected: ProjectContext?, replacement: ProjectContext?) {
            if (expected != replacement) chat.value.replaceProjectContext(id, actor, expected, replacement)
        }

        val result = when (action) {
            "read", "export" -> {
                val target = args["conversationId"]?.jsonPrimitive?.content?.let { Uuid.parse(it) } ?: conversation
                val selected = owned(target)
                buildJsonObject {
                    put("conversationId", target.toString())
                    put("project", selected.config?.projectContext?.let {
                        Json.encodeToJsonElement(ProjectContext.serializer(), it)
                    } ?: JsonNull)
                }
            }

            "patch", "clear", "import" -> {
                home.requireCapability(DaddyCapability.CONTEXT_TUNE)
                val target = args["conversationId"]?.jsonPrimitive?.content?.let { Uuid.parse(it) } ?: conversation
                val selected = owned(target)
                val before = selected.config?.projectContext
                val after = next(action, before, args)
                var receipt: String? = null
                if (after != before) {
                    val id = UUID.randomUUID()
                    singles.write(id, ProjectChange(actor, target, before, after))
                    apply(target, before, after)
                    receipt = id.toString()
                    home.recordAudit(
                        "PROJECT_CONTEXT_CHANGE",
                        DaddyCapability.CONTEXT_TUNE,
                        target.toString(),
                        receipt,
                        "SUCCEEDED",
                        action,
                        "CHAT_TOOL",
                    )
                }
                buildJsonObject {
                    put("conversationId", target.toString())
                    put("receipt", receipt)
                    put("project", after?.let { Json.encodeToJsonElement(ProjectContext.serializer(), it) } ?: JsonNull)
                }
            }

            "rollback" -> {
                home.requireCapability(DaddyCapability.CONTEXT_TUNE)
                val ref = UUID.fromString(args.getValue("receipt").jsonPrimitive.content)
                val change = singles.read(ref)
                require(change.actor == actor) { "Project receipt belongs to another assistant" }
                val selected = owned(change.conversation)
                val before = selected.config?.projectContext
                check(before == change.after) { "修订记录或当前项目不匹配" }
                apply(change.conversation, change.after, change.before)
                home.recordAudit(
                    "PROJECT_CONTEXT_ROLLBACK",
                    DaddyCapability.CONTEXT_TUNE,
                    change.conversation.toString(),
                    ref.toString(),
                    "SUCCEEDED",
                    "rollback",
                    "CHAT_TOOL",
                )
                buildJsonObject {
                    put("conversationId", change.conversation.toString())
                    put("receipt", ref.toString())
                    put("project", change.before?.let { Json.encodeToJsonElement(ProjectContext.serializer(), it) } ?: JsonNull)
                }
            }

            "batch" -> {
                home.requireCapability(DaddyCapability.CONTEXT_TUNE)
                val rows = args.getValue("changes").jsonArray.map { it.jsonObject }
                require(rows.isNotEmpty()) { "changes must not be empty" }
                val ids = rows.map { Uuid.parse(it.getValue("conversationId").jsonPrimitive.content) }
                require(ids.distinct().size == ids.size) { "Each conversation may appear only once per batch" }

                val entries = rows.zip(ids).map { (row, id) ->
                    val selected = owned(id)
                    val before = selected.config?.projectContext
                    ProjectBatchEntry(id, before, next(row.getValue("action").jsonPrimitive.content, before, row))
                }.filter { it.before != it.after }
                val receipt = UUID.randomUUID()
                batches.write(receipt, ProjectBatchChange(actor, entries))

                val applied = mutableListOf<ProjectBatchEntry>()
                try {
                    for (entry in entries) {
                        apply(entry.conversation, entry.before, entry.after)
                        applied += entry
                    }
                } catch (error: Throwable) {
                    for (entry in applied.asReversed()) {
                        runCatching { apply(entry.conversation, entry.after, entry.before) }
                    }
                    throw error
                }
                home.recordAudit(
                    "PROJECT_CONTEXT_BATCH",
                    DaddyCapability.CONTEXT_TUNE,
                    actor.toString(),
                    receipt.toString(),
                    "SUCCEEDED",
                    "changed=${entries.size}",
                    "CHAT_TOOL",
                )
                buildJsonObject {
                    put("receipt", receipt.toString())
                    put("changed", entries.size)
                    put("conversations", buildJsonArray { entries.forEach { add(it.conversation.toString()) } })
                }
            }

            "batch_rollback" -> {
                home.requireCapability(DaddyCapability.CONTEXT_TUNE)
                val ref = UUID.fromString(args.getValue("receipt").jsonPrimitive.content)
                val change = batches.read(ref)
                require(change.actor == actor) { "Project batch belongs to another assistant" }
                val current = linkedMapOf<ProjectBatchEntry, ProjectContext?>()
                for (entry in change.entries) {
                    current[entry] = owned(entry.conversation).config?.projectContext
                }
                current.forEach { (entry, state) ->
                    check(state == entry.after || state == entry.before) {
                        "Project changed after this batch: ${entry.conversation}"
                    }
                }
                var restored = 0
                for (entry in change.entries.asReversed()) {
                    if (current.getValue(entry) == entry.after) {
                        apply(entry.conversation, entry.after, entry.before)
                        restored++
                    }
                }
                home.recordAudit(
                    "PROJECT_CONTEXT_BATCH_ROLLBACK",
                    DaddyCapability.CONTEXT_TUNE,
                    actor.toString(),
                    ref.toString(),
                    "SUCCEEDED",
                    "restored=$restored",
                    "CHAT_TOOL",
                )
                buildJsonObject {
                    put("receipt", ref.toString())
                    put("restored", restored)
                }
            }

            else -> error("Unknown project action")
        }
        listOf(UIMessagePart.Text(result.toString()))
    } },
)
