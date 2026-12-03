package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.bindConfig
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.sync.importer.ArchiveInputMessage
import me.rerere.rikkahub.data.sync.importer.archiveInputWindow
import java.util.UUID

internal fun archiveBulkInsertTool(assistant: Assistant, settings: SettingsStore, archive: ConversationRepository, home: DaddyHomeRepository) = Tool(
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
        val bound = batch.bindConfig(settings.awaitLoaded())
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
    description = "Look up the committed result of archive_bulk_insert by its operationId.",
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
                put("conversationId", receipt.targetRef)
                put("occurredAt", receipt.occurredAt)
                put("result", receipt.result)
                put("counts", receipt.detail)
            }
        }.toString()))
    } },
)
