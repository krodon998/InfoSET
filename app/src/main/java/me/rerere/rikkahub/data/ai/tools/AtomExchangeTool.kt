package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.isPermanentlyDeleted
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

@Serializable
internal data class AtomExchangeDocument(val format: String, val rows: List<AtomRevision>)

internal fun atomExchangeTool(
    assistant: Assistant, service: AtomMergeService, archive: ConversationRepository,
    files: MemoryRepository, home: DaddyHomeRepository, conversationId: Uuid, uploads: java.io.File,
    attachments: me.rerere.rikkahub.data.files.FilesManager,
) = Tool(
    name = "memory_atom_exchange",
    description = "按 atomIds 导出选中的记忆与全部来源为 JSON，生成 JSON 附件。导入时用 discover_history_sources 定位用户上传的 attachmentId，或传 document，导回同一个库。重复导入跳过相同版本，冲突会中止整个批次。undo 使用导入回执 operationId。",
    needsApproval = { true },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type","string"); put("enum",JsonArray(listOf("export","import","undo").map(::JsonPrimitive))) })
        put("atomIds", buildJsonObject { put("type","array"); put("items",buildJsonObject { put("type","string") }) })
        put("document", buildJsonObject { put("type","object") })
        put("attachmentId", buildJsonObject { put("type","string") })
        put("operationId", buildJsonObject { put("type","string") })
    }, listOf("action")) },
    execute = { raw ->
        val args = raw.jsonObject
        val library = assistant.memoryId
        val format = "infoset-memory-atoms-v1"
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val result = when (args.getValue("action").jsonPrimitive.content) {
            "export" -> {
                home.requireCapability(DaddyCapability.MEMORY_READ)
                val ids = args.getValue("atomIds").jsonArray.map { it.jsonPrimitive.content }
                val rows = service.exportSelection(library, ids)
                home.recordAudit("memory_atom_export", DaddyCapability.MEMORY_READ, library, library,
                    "SUCCEEDED", "count=" + rows.size, "CHAT_TOOL")
                val bytes = Json.encodeToString(AtomExchangeDocument.serializer(), AtomExchangeDocument(format, rows)).toByteArray()
                require(bytes.size <= 32 * 1024 * 1024) { "Split the export into smaller selections" }
                val name = "InfoSET-memory-atoms.json"
                val uri = attachments.createChatFilesByByteArrays(listOf(bytes), name, "application/json").single()
                return@Tool listOf(UIMessagePart.Document(url = uri.toString(), fileName = name, mime = "application/json"))
            }
            "import" -> {
                home.requireCapability(DaddyCapability.MEMORY_WRITE)
                require(("document" in args) != ("attachmentId" in args))
                val doc = if ("attachmentId" in args) {
                    home.requireCapability(DaddyCapability.ARCHIVE_READ)
                    val docs = sourceDocuments(assistant, conversationId, archive)
                    val file = sourceDocumentFile(docs.getValue(args.getValue("attachmentId").jsonPrimitive.content), uploads)
                    require(file.length() in 1L..32L * 1024 * 1024)
                    Json.decodeFromString(AtomExchangeDocument.serializer(), file.readText())
                } else Json.decodeFromJsonElement(AtomExchangeDocument.serializer(), args.getValue("document"))
                require(doc.format == format && doc.rows.none { row ->
                    val a = row.atom
                    findForbiddenMemoryContent((listOfNotNull(a.statement, a.place, a.topic, a.event, a.reflection,
                        a.change, a.sourceExcerpt) + a.tags + a.people).joinToString("\n")) != null
                })
                val (op, count) = service.importSelection(library, doc.rows) { kind, ref ->
                    validateAtomSource(assistant, archive, files, home, kind, ref)
                }
                buildJsonObject { put("inserted", count); put("existing", doc.rows.size - count); put("operationId", op) }
            }
            "undo" -> {
                home.requireCapability(DaddyCapability.MEMORY_WRITE)
                val op = service.undo(library, args.getValue("operationId").jsonPrimitive.content, "memory_atom_import")
                buildJsonObject { put("operationId", op) }
            }
            else -> error("Unknown memory exchange action")
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)

internal suspend fun validateAtomSource(assistant: Assistant, archive: ConversationRepository, files: MemoryRepository,
    home: DaddyHomeRepository, kind: String, ref: String) {
    require(ref.isNotBlank() && kind.isNotBlank() && kind == kind.uppercase())
    when (kind) {
        AtomicMemoryRepository.CHAT_SOURCE -> {
            home.requireCapability(DaddyCapability.ARCHIVE_READ)
            val chat = requireNotNull(archive.getConversationById(Uuid.parse(ref.substringBefore('#'))))
            require(chat.assistantId == assistant.id)
            if ('#' in ref) require(chat.messageNodes.any { node -> node.messages.any {
                it.id.toString() == ref.substringAfter('#') && !it.isPermanentlyDeleted
            } })
        }
        AtomicMemoryRepository.MARKDOWN_SOURCE -> {
            home.requireCapability(DaddyCapability.MEMORY_READ)
            requireNotNull(files.getFile(assistant.memoryId, ref))
        }
        else -> Unit
    }
}
