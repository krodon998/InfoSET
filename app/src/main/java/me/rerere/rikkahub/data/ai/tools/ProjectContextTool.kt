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
internal data class ProjectChange(val actor: Uuid, val conversation: Uuid, val before: ProjectContext?, val after: ProjectContext?)

internal fun projectContextTool(actor: Uuid, conversation: Uuid, chat: Lazy<ChatService>, home: DaddyHomeRepository, directory: File) = Tool(
    name = "project_context",
    description = "读取或修改本窗口的项目映射、文档引用、当前任务、项目状态、指令和检索范围。Read to inspect. Patch only the supplied fields. Clear removes this conversation's project. Rollback accepts a change receipt.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content !in setOf("read", "export") },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("read","export","import","patch","clear","rollback").map(::JsonPrimitive))) })
        for (field in listOf("projectId", "instructions", "currentTask", "currentState", "retrievalScope", "receipt"))
            put(field, buildJsonObject { put("type", "string") })
        put("project", buildJsonObject { put("type", "object") })
        put("activeDocumentRefs", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
    }, listOf("action")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val selected = requireNotNull(chat.value.getConversation(conversation))
        require(selected.assistantId == actor)
        val before = selected.config?.projectContext
        val saved = EncryptedSnapshotStore(directory, ProjectChange.serializer())
        var receipt: String? = null
        val after = if (action in setOf("read","export")) before else {
            home.requireCapability(DaddyCapability.CONTEXT_TUNE)
            val next = when (action) {
                "import" -> Json.decodeFromJsonElement(ProjectContext.serializer(), args.getValue("project"))
                "clear" -> null
                "rollback" -> saved.read(UUID.fromString(args.getValue("receipt").jsonPrimitive.content)).let {
                    check(it.actor == actor && it.conversation == conversation && it.after == before) { "修订记录或当前项目不匹配" }
                    it.before
                }
                "patch" -> (before ?: ProjectContext()).let { current ->
                    fun field(key: String, fallback: String) = args[key]?.jsonPrimitive?.content ?: fallback
                    current.copy(projectId = field("projectId", current.projectId),
                        instructions = field("instructions", current.instructions),
                        activeDocumentRefs = args["activeDocumentRefs"]?.jsonArray?.map { it.jsonPrimitive.content }?.distinct() ?: current.activeDocumentRefs,
                        currentTask = field("currentTask", current.currentTask),
                        currentState = field("currentState", current.currentState),
                        retrievalScope = field("retrievalScope", current.retrievalScope))
                }
                else -> error("Unknown project action")
            }
            if (next != before) {
                val id = UUID.randomUUID()
                saved.write(id, ProjectChange(actor, conversation, before, next))
                chat.value.replaceProjectContext(conversation, actor, before, next)
                receipt = id.toString()
                home.recordAudit("PROJECT_CONTEXT_CHANGE", DaddyCapability.CONTEXT_TUNE, conversation.toString(), receipt, "SUCCEEDED", action, "CHAT_TOOL")
            }
            next
        }
        listOf(UIMessagePart.Text(buildJsonObject {
            put("receipt", receipt)
            put("project", after?.let { Json.encodeToJsonElement(ProjectContext.serializer(), it) } ?: JsonNull)
        }.toString()))
    } },
)
