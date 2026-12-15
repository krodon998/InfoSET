package me.rerere.rikkahub.data.ai.tools

import android.net.Uri
import java.io.File
import kotlin.uuid.Uuid
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.DomainSnapshots

internal fun domainTransferTool(
    assistant: Assistant, conversationId: Uuid, archive: ConversationRepository, uploads: File,
    snapshots: DomainSnapshots, files: FilesManager, home: DaddyHomeRepository,
) = Tool(
    name = "domain_transfer",
    description = "导出单个应用的加密备份附件。Use export with snapshotId. Scan a user-provided attachmentId, then receive it with its sha256 to save the snapshot. Use domain_snapshot restore separately to apply it.",
    needsApproval = { true },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type","string"); put("enum",JsonArray(listOf("export","scan","receive").map(::JsonPrimitive))) })
        for (key in listOf("snapshotId", "attachmentId", "sha256")) put(key, buildJsonObject { put("type","string") })
    }, listOf("action")) },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.DOMAIN_TRANSFER)
        home.requireCapability(DaddyCapability.DOMAIN_SNAPSHOT)
        val actor = assistant.id
        if (action == "export") {
            val id = args.getValue("snapshotId").jsonPrimitive.content
            val payload = snapshots.exportFile(actor, id)
            val filename = "InfoSET-" + id + ".zip"
            val file = files.saveManagedFromUri(uploads.name, Uri.fromFile(payload), filename, "application/zip")
            home.recordAudit("domain_export", DaddyCapability.DOMAIN_TRANSFER, actor.toString(), id, "SUCCEEDED", executionSource = "CHAT_TOOL")
            listOf(UIMessagePart.Document(url = Uri.fromFile(files.getFile(file)).toString(), fileName = filename, mime = "application/zip"))
        } else {
            require(action in setOf("scan", "receive"))
            home.requireCapability(DaddyCapability.ARCHIVE_READ)
            val attachments = sourceDocuments(assistant, conversationId, archive)
            val source = sourceDocumentFile(attachments.getValue(args.getValue("attachmentId").jsonPrimitive.content), uploads)
            val hash = if (action == "receive") args.getValue("sha256").jsonPrimitive.content else null
            val entry = snapshots.receive(actor, source, hash)
            if (hash != null) home.recordAudit("domain_receive", DaddyCapability.DOMAIN_TRANSFER, actor.toString(), entry.id,
                "SUCCEEDED", entry.appId, "CHAT_TOOL")
            listOf(UIMessagePart.Text(buildJsonObject {
                put("appId",entry.appId); put("bytes",entry.bytes); put("sha256",entry.sha256); put("createdAt",entry.createdAt)
                if (hash != null) put("snapshotId",entry.id)
            }.toString()))
        }
    },
)
