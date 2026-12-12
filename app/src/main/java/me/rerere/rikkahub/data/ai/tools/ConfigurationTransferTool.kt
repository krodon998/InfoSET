package me.rerere.rikkahub.data.ai.tools

import java.io.File
import kotlin.uuid.Uuid
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository

private enum class ConfigSection(val handler: String, val field: String) {
    PROJECT("project_context", "project"),
    ROUTING("model_routing", "configuredPool"),
    RECALL("memory_recall_settings", "document"),
    SLOTS("infoset_context_workbench", "slots"),
    RUNTIME("task_runtime_profile", "document"),
}

internal fun configurationTransferTool(
    actor: Assistant, chat: Uuid, archive: ConversationRepository, uploads: File, files: FilesManager,
    home: DaddyHomeRepository, handlers: List<Tool>,
) = Tool(
    name = "configuration_transfer",
    description = "把当前项目、一个任务类型的模型路由、召回设置、自定义插槽或本任务运行配置导出为 JSON 附件。import/inspect 只接受本聊天选中的 attachmentId，必须指定匹配的 section。导出路由用 operation，插槽用 slotIds。导入路由、召回或插槽须给出目标配置当前的 revision。",
    needsApproval = { true },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", buildJsonArray { add("export"); add("inspect"); add("import") }) })
        put("section", buildJsonObject { put("type", "string"); put("enum", JsonArray(ConfigSection.entries.map { JsonPrimitive(it.name) })) })
        for (key in listOf("attachmentId", "operation", "revision")) put(key, buildJsonObject { put("type", "string") })
        put("slotIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
    }, listOf("section", "action")) },
    execute = { input ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = input.jsonObject
        val section = ConfigSection.valueOf(args.getValue("section").jsonPrimitive.content)
        val tool = handlers.single { it.name == section.handler }
        val action = args.getValue("action").jsonPrimitive.content
        val format = "infoset-configuration-v1"
        if (action == "export") {
            val query = buildJsonObject {
                put("action", if (section == ConfigSection.SLOTS) "export_slots" else "export")
                if (section == ConfigSection.ROUTING) put("operation", args.getValue("operation"))
                if (section == ConfigSection.SLOTS) put("slot_ids", args.getValue("slotIds"))
            }
            val response = (tool.execute(query).single() as UIMessagePart.Text).text
            val data = Json.parseToJsonElement(response).jsonObject.getValue(section.field)
            val bytes = buildJsonObject {
                put("format", format)
                put("section", section.name)
                if (section == ConfigSection.ROUTING) put("operation", args.getValue("operation"))
                put("value", data)
            }.toString().toByteArray()
            require(bytes.size in 1..8_388_608)
            val name = "InfoSET-${section.name.lowercase()}.json"
            val uri = files.createChatFilesByByteArrays(listOf(bytes), name, "application/json").single()
            home.recordAudit("configuration_export", DaddyCapability.TOOL_EXECUTE, actor.id.toString(), section.name,
                "SUCCEEDED", executionSource = "CHAT_TOOL")
            listOf(UIMessagePart.Document(url = uri.toString(), fileName = name, mime = "application/json"))
        } else {
            require(action == "inspect" || action == "import")
            home.requireCapability(DaddyCapability.ARCHIVE_READ)
            val items = sourceDocuments(actor, chat, archive)
            val file = sourceDocumentFile(items.getValue(args.getValue("attachmentId").jsonPrimitive.content), uploads)
            require(file.length() in 1L..8_388_608L)
            val doc = Json.parseToJsonElement(file.readText()).jsonObject
            require(doc.getValue("format").jsonPrimitive.content == format && doc.getValue("section").jsonPrimitive.content == section.name)
            val value = doc.getValue("value")
            if (action == "inspect") listOf(UIMessagePart.Text(doc.toString())) else {
                val command = buildJsonObject {
                    put("action", when {
                        section == ConfigSection.SLOTS -> "import_slots"
                        section == ConfigSection.PROJECT && value == JsonNull -> "clear"
                        else -> "import"
                    })
                    put(section.field, value)
                    when (section) {
                        ConfigSection.ROUTING -> {
                            put("operation", doc.getValue("operation"))
                            put("policyVersion", args.getValue("revision").jsonPrimitive.long)
                        }
                        ConfigSection.RECALL -> put("revision", args.getValue("revision"))
                        ConfigSection.SLOTS -> put("version", args.getValue("revision").jsonPrimitive.int)
                        else -> Unit
                    }
                }
                tool.execute(command)
            }
        }
    },
)
