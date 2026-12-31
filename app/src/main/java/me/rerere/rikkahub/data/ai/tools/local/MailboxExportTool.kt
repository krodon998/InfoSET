package me.rerere.rikkahub.data.ai.tools.local

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.files.FilesManager
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository

internal fun mailboxExportTool(
    actor: String,
    dao: MailboxLetterDAO,
    files: FilesManager,
    home: DaddyHomeRepository? = null,
) = Tool(
    name = "mailbox_export_opened",
    description = "把自己已经拆开的指定信件导出为 JSON 附件，保留原日期、收寄方向、正文和来源。先用 mailbox_query opened 查出 letterIds；只有已向本收件人解锁并拆开的信才能导出。",
    needsApproval = { true },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("letterIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
    }, listOf("letterIds")) },
    execute = { raw -> withContext(Dispatchers.IO) {
        home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val ids = raw.jsonObject.getValue("letterIds").jsonArray.map { it.jsonPrimitive.content }.distinct()
        require(ids.isNotEmpty() && ids.size <= 500)
        val rows = dao.openedForExport(ids, actor, System.currentTimeMillis()).associateBy { it.id }
        check(ids.all(rows::containsKey)) { "选中的信件包含未拆、未到期或其他收件人的记录" }
        val content = buildJsonObject {
            put("format", "infoset-opened-letters-v1")
            put("recipient", actor)
            put("letters", buildJsonArray {
                ids.forEach { add(Json.encodeToJsonElement(MailboxLetterEntity.serializer(), rows.getValue(it))) }
            })
        }.toString().toByteArray(Charsets.UTF_8)
        val filename = "InfoSET-opened-letters.json"
        val uri = files.createChatFilesByByteArrays(listOf(content), filename, "application/json").single()
        home?.recordAudit(
            action = "MAILBOX_EXPORT_OPENED",
            capability = DaddyCapability.TOOL_EXECUTE,
            sourceRef = actor,
            result = "SUCCEEDED",
            detail = "count=${ids.size}",
            executionSource = "CHAT_TOOL",
        )
        listOf(UIMessagePart.Document(url = uri.toString(), fileName = filename, mime = "application/json"))
    } },
)
