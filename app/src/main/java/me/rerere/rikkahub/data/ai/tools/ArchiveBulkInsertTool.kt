package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.ArchiveVisibilityScope
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.sync.importer.ArchiveInputMessage
import me.rerere.rikkahub.data.sync.importer.archiveInputWindow
import java.util.UUID

internal fun archiveBulkInsertTool(assistant: Assistant, loadSettings: suspend () -> Settings, archive: ConversationRepository, home: DaddyHomeRepository) = Tool(
    name = "archive_bulk_insert",
    description = "Append historical messages to a stable source window. Reuse source and conversationId on subsequent calls. Sequence is the original ordinal within the whole window. occurredAt is epoch milliseconds of the event or best known anchor. Supply sourceTime for DATE, RANGE or WINDOW_ANCHOR. Omit occurredAt for UNKNOWN. Only new source messages are inserted.",
    parameters = {
        fun typed(type: String) = buildJsonObject { put("type", type) }
        val row = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                for (key in listOf("sourceMessageId", "role", "content", "timePrecision", "sourceTime", "parentId", "branchId", "model", "author")) put(key, typed("string"))
                for (key in listOf("sequence", "occurredAt")) put(key, typed("integer"))
                put("metadata", typed("object"))
                for (key in listOf("attachmentRefs", "toolRefs")) put(key, buildJsonObject {
                    put("type", "array")
                    put("items", typed("string"))
                })
            })
            put("required", JsonArray(listOf("role", "sequence", "content").map(::JsonPrimitive)))
        }
        InputSchema.Obj(properties = buildJsonObject {
            for (key in listOf("source", "conversationId", "title")) put(key, typed("string"))
            put("messages", buildJsonObject { put("type", "array"); put("items", row) })
        }, required = listOf("source", "conversationId", "messages"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_APPEND)
        val obj = args.jsonObject
        val window = obj.getValue("conversationId").jsonPrimitive.content
        val op = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val batch = archiveInputWindow(assistant.id, obj.getValue("source").jsonPrimitive.content, window,
            obj["title"]?.jsonPrimitive?.content ?: window,
            Json.decodeFromJsonElement<List<ArchiveInputMessage>>(obj.getValue("messages")), op, now)
        val bound = batch.bindConfig(loadSettings())
        home.requireCapability(DaddyCapability.ARCHIVE_APPEND)
        val result = archive.appendArchiveToolBatch(bound, op, now)
        listOf(UIMessagePart.Text(buildJsonObject {
            put("operationId", op)
            put("conversationId", bound.id.toString())
            put("inserted", result.newMessages)
            put("existing", result.existingMessages)
            put("importedAt", now)
        }.toString()))
    } },
)

internal fun archiveImportReceiptTool(
    assistant: Assistant,
    archive: ConversationRepository,
    home: DaddyHomeRepository,
) = Tool(
    name = "archive_import_receipt",
    description = "Look up an archive import or batch visibility operation by its operationId.",
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            put("operationId", buildJsonObject { put("type", "string") })
        }, required = listOf("operationId"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        val id = args.jsonObject.getValue("operationId").jsonPrimitive.content
        val receipt = archive.archiveImportReceipt(assistant.id, id)
        home.recordAudit(
            action = "archive_import_receipt", capability = DaddyCapability.ARCHIVE_READ,
            sourceRef = assistant.id.toString(), targetRef = receipt?.id,
            result = if (receipt == null) "NOT_FOUND" else "SUCCEEDED", executionSource = "CHAT_TOOL",
        )
        listOf(UIMessagePart.Text(buildJsonObject {
            put("found", receipt != null)
            if (receipt != null) {
                put("operationId", receipt.id)
                put("actor", receipt.actorId)
                put("source", receipt.executionSource)
                if (receipt.action == "archive_bulk_insert") {
                    put("rollbackInputState", archive.inspectArchiveRollback(assistant.id, id))
                }
                put("action", receipt.action)
                if (receipt.action in setOf("archive_purge", "archive_undo_purge", "archive_relocate", "archive_undo_relocation", "archive_rebuild_search", "archive_bulk_insert", "archive_bulk_patch", "archive_undo_patch")) put("conversationId", receipt.targetRef)
                else if (receipt.action.startsWith("archive_source_")) put("archiveSource", receipt.targetRef)
                else put("batchId", receipt.targetRef)
                put("occurredAt", receipt.occurredAt)
                put("result", receipt.result)
                receipt.detail?.let { put(if (receipt.action.endsWith("purge") || receipt.action.startsWith("archive_source_") || receipt.action.endsWith("patch") || receipt.action == "archive_rebuild_search" || receipt.action == "archive_undo_relocation" || it.startsWith("sourceBatch=") || receipt.action in setOf("archive_batch_hide", "archive_batch_restore")) "detail" else "counts", it) }
            }
        }.toString()))
    } },
)

internal fun archivePurgeTool(
    assistant: Assistant, home: DaddyHomeRepository, chat: Lazy<me.rerere.rikkahub.service.ChatService>,
) = Tool(
    name = "archive_purge",
    description = "Remove archived message content from a closed window and search. An encrypted rollback snapshot remains on this device. Supply an import operationId and scope (message, batch, window), or the purge operationId with scope undo. Use scope finalize with the purge operationId only after restoration is no longer wanted; finalize discards the rollback snapshot and reclaims unreferenced managed attachments.",
    needsApproval = { true },
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            for (key in listOf("scope", "operationId", "messageId")) put(key, buildJsonObject { put("type", "string") })
        }, required = listOf("scope", "operationId"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_PURGE)
        val obj = args.jsonObject
        val reference = obj.getValue("operationId").jsonPrimitive.content
        val scope = obj.getValue("scope").jsonPrimitive.content
        val id = obj["messageId"]?.jsonPrimitive?.content?.let { kotlin.uuid.Uuid.parse(it) }
        if (scope == "finalize") {
            require(id == null)
            val reclaimed = chat.value.finalizeArchivePurge(assistant.id, reference)
            listOf(UIMessagePart.Text(buildJsonObject {
                put("finalized", reference)
                put("reclaimedAttachments", reclaimed)
            }.toString()))
        } else {
            val result = chat.value.purgeArchive(assistant.id, reference, scope, id)
            listOf(UIMessagePart.Text(buildJsonObject { put("operationId", result) }.toString()))
        }
    } },
)

internal fun archiveSourcePurgeTool(
    assistant: Assistant, home: DaddyHomeRepository, chat: Lazy<me.rerere.rikkahub.service.ChatService>,
) = Tool(
    name = "archive_source_purge",
    description = "Clear archive content and search results for one exact source across this assistant's closed windows. Supply source to purge, undoOperationId to restore, or finalizeOperationId after restoration is no longer wanted. Finalize discards local rollback snapshots and reclaims managed attachments that have no remaining chat references.",
    needsApproval = { true },
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            for (key in listOf("source", "undoOperationId", "finalizeOperationId")) put(key, buildJsonObject { put("type", "string") })
        })
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_PURGE)
        val obj = args.jsonObject
        val source = obj["source"]?.jsonPrimitive?.content
        val undo = obj["undoOperationId"]?.jsonPrimitive?.content
        val finalize = obj["finalizeOperationId"]?.jsonPrimitive?.content
        require(listOfNotNull(source, undo, finalize).size == 1) {
            "Specify exactly one of source, undoOperationId or finalizeOperationId"
        }
        if (finalize != null) {
            val reclaimed = chat.value.finalizeArchiveSourcePurge(assistant.id, finalize)
            listOf(UIMessagePart.Text(buildJsonObject {
                put("finalized", finalize)
                put("reclaimedAttachments", reclaimed)
            }.toString()))
        } else {
            val result = chat.value.purgeArchiveSource(assistant.id, source, undo)
            listOf(UIMessagePart.Text(buildJsonObject { put("operationId", result) }.toString()))
        }
    } },
)

internal fun archiveSourceVisibilityTool(
    assistant: Assistant, home: DaddyHomeRepository, chat: Lazy<me.rerere.rikkahub.service.ChatService>,
) = Tool(
    name = "archive_source_visibility",
    description = "Hide archived messages from one exact source across this assistant's windows, or restore messages hidden by this operation type. Affected windows must be closed. Returns a queryable receipt.",
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            put("source", buildJsonObject { put("type", "string") })
            put("hidden", buildJsonObject { put("type", "boolean") })
        }, required = listOf("source", "hidden"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        home.requireCapability(DaddyCapability.ARCHIVE_TOMBSTONE)
        val source = args.jsonObject.getValue("source").jsonPrimitive.content
        val hidden = args.jsonObject.getValue("hidden").jsonPrimitive.boolean
        val operation = chat.value.setArchiveSourceHidden(assistant.id, source, hidden)
        listOf(UIMessagePart.Text(buildJsonObject { put("operationId", operation) }.toString()))
    } },
)

internal fun archiveBatchVisibilityTool(
    assistant: Assistant,
    home: DaddyHomeRepository,
    chat: Lazy<me.rerere.rikkahub.service.ChatService>,
) = Tool(
    name = "archive_batch_visibility",
    description = "Hide an imported batch from the reading timeline, or restore messages hidden by that batch. Preserves source content and other batches. Use the original archive_bulk_insert operationId to select the window. Select at most one of maintenanceGroup, source, messageId (local UUID), or wholeWindow=true. All selections apply only to archived messages in the selected window. Omit selectors for the import batch.",
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            put("operationId", buildJsonObject { put("type", "string") })
            for (key in listOf("maintenanceGroup", "source", "messageId"))
                put(key, buildJsonObject { put("type", "string") })
            put("wholeWindow", buildJsonObject { put("type", "boolean") })
            put("hidden", buildJsonObject { put("type", "boolean") })
        }, required = listOf("operationId", "hidden"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_TOMBSTONE)
        val batchId = UUID.fromString(args.jsonObject.getValue("operationId").jsonPrimitive.content).toString()
        val obj = args.jsonObject
        val scopes = setOf("maintenanceGroup", "source", "messageId", "wholeWindow")
        require(obj.keys.all { it in scopes || it == "operationId" || it == "hidden" }) { "Unknown visibility argument" }
        val selectors = scopes.filter(obj::containsKey)
        require(selectors.size <= 1) { "Choose one visibility scope" }
        val key = selectors.singleOrNull()
        val value = key?.let { obj.getValue(it).jsonPrimitive.content }
        require(value == null || value.isNotBlank())
        val scope = when (key) {
            "maintenanceGroup" -> ArchiveVisibilityScope.Group(requireNotNull(value))
            "source" -> ArchiveVisibilityScope.Source(requireNotNull(value))
            "messageId" -> ArchiveVisibilityScope.Message(kotlin.uuid.Uuid.parse(requireNotNull(value)))
            "wholeWindow" -> {
                require(obj.getValue(key).jsonPrimitive.boolean)
                ArchiveVisibilityScope.Window
            }
            else -> ArchiveVisibilityScope.Batch
        }
        val hidden = args.jsonObject.getValue("hidden").jsonPrimitive.boolean
        val operationId = UUID.randomUUID().toString()
        suspend fun record(result: String) = home.recordArchiveVisibility(
            operationId, assistant.id.toString(), batchId, hidden, result, key?.let { "$it=$value" },
        )
        record("STARTED")
        try {
            chat.value.setArchiveBatchHidden(assistant.id, batchId, hidden, scope)
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            record("FAILED")
            throw failure
        }
        record("SUCCEEDED")
        listOf(UIMessagePart.Text(buildJsonObject {
            put("operationId", operationId)
            put("batchId", batchId)
            key?.let { put(it, obj.getValue(it)) }
            put("hidden", hidden)
        }.toString()))
    } },
)

internal fun archiveRollbackTool(
    assistant: Assistant,
    home: DaddyHomeRepository,
    chat: Lazy<me.rerere.rikkahub.service.ChatService>,
) = Tool(
    name = "archive_batch_rollback",
    description = "Roll back an unchanged import in a closed archive window, or restore its device-local snapshot. Pass the original import operationId. Referenced batches return a conflict.",
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            put("operationId", buildJsonObject { put("type", "string") })
            put("restore", buildJsonObject { put("type", "boolean") })
        }, required = listOf("operationId", "restore"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_EDIT_VERSIONED)
        val batchId = UUID.fromString(args.jsonObject.getValue("operationId").jsonPrimitive.content).toString()
        val restore = args.jsonObject.getValue("restore").jsonPrimitive.boolean
        val id = chat.value.changeArchiveRollback(assistant.id, batchId, restore)
        listOf(UIMessagePart.Text(buildJsonObject {
            put("operationId", id)
            put("batchId", batchId)
            put("restored", restore)
        }.toString()))
    } },
)

internal fun archiveRebuildSearchTool(
    assistant: Assistant, archive: ConversationRepository, home: DaddyHomeRepository,
) = Tool(
    name = "archive_rebuild_search",
    description = "Rebuild the full-text search index of one imported window from its stored messages. Pass its original import operationId.",
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            put("operationId", buildJsonObject { put("type", "string") })
        }, required = listOf("operationId"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        home.requireCapability(DaddyCapability.ARCHIVE_EDIT_VERSIONED)
        val batch = args.jsonObject.getValue("operationId").jsonPrimitive.content
        val operation = archive.rebuildArchiveSearch(assistant.id, batch)
        listOf(UIMessagePart.Text(buildJsonObject { put("operationId", operation) }.toString()))
    } },
)

internal fun archiveRelocateTool(assistant: Assistant, home: DaddyHomeRepository,
                                chat: Lazy<me.rerere.rikkahub.service.ChatService>) = Tool(
    name = "archive_relocate",
    description = "Move all or selected imported messages between two closed archive windows belonging to this assistant. Use their import receipts. To undo, supply the same receipts and undoOperationId.",
    parameters = {
        InputSchema.Obj(properties = buildJsonObject {
            for (key in listOf("sourceBatch", "destinationBatch", "undoOperationId"))
                put(key, buildJsonObject { put("type", "string") })
            put("sourceMessageIds", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject { put("type", "string") })
            })
        }, required = listOf("sourceBatch", "destinationBatch"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        home.requireCapability(DaddyCapability.ARCHIVE_EDIT_VERSIONED)
        val obj = args.jsonObject
        val operation = chat.value.relocateArchiveNodes(assistant.id, obj.getValue("sourceBatch").jsonPrimitive.content,
            obj.getValue("destinationBatch").jsonPrimitive.content,
            obj["sourceMessageIds"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet(),
            obj["undoOperationId"]?.jsonPrimitive?.content)
        listOf(UIMessagePart.Text(buildJsonObject { put("operationId", operation) }.toString()))
    } },
)

internal fun archiveBulkPatchTool(
    assistant: Assistant,
    home: DaddyHomeRepository,
    chat: Lazy<me.rerere.rikkahub.service.ChatService>,
) = Tool(
    name = "archive_bulk_patch",
    description = "Correct imported messages in a closed window by sourceMessageId. Besides content/source/time/order metadata, repair source parent/children/branch ids and selected-branch state without changing the stable local message/node ids. clearParent removes a parent; empty childIds/branchIds clears those lists. Assign maintenanceGroup to regroup imported records. Undo restores the complete pre-patch source graph and content from the encrypted receipt.",
    parameters = {
        fun typed(type: String) = buildJsonObject { put("type", type) }
        InputSchema.Obj(properties = buildJsonObject {
            put("operationId", typed("string"))
            put("undo", typed("boolean"))
            put("changes", buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        for (key in listOf("sourceMessageId", "source", "content", "timePrecision", "sourceTime", "parentId", "maintenanceGroup")) put(key, typed("string"))
                        for (key in listOf("sequence", "occurredAt")) put(key, typed("integer"))
                        for (key in listOf("clearParent", "selectedBranch")) put(key, typed("boolean"))
                        for (key in listOf("childIds", "branchIds")) put(key, buildJsonObject {
                            put("type", "array")
                            put("items", typed("string"))
                        })
                        put("metadata", typed("object"))
                    })
                    put("required", JsonArray(listOf(JsonPrimitive("sourceMessageId"))))
                })
            })
        }, required = listOf("operationId"))
    },
    execute = { args -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_EDIT_VERSIONED)
        val obj = args.jsonObject
        val reference = UUID.fromString(obj.getValue("operationId").jsonPrimitive.content).toString()
        val undo = obj["undo"]?.jsonPrimitive?.boolean ?: false
        require(undo == ("changes" !in obj))
        val changes = obj["changes"]?.let {
            Json.decodeFromJsonElement<List<me.rerere.rikkahub.data.archive.ArchiveMessagePatch>>(it)
        }
        val operation = chat.value.changeArchivePatch(assistant.id, reference, changes)
        listOf(UIMessagePart.Text(buildJsonObject {
            put("operationId", operation)
            put("reference", reference)
            put("undone", undo)
        }.toString()))
    } },
)
