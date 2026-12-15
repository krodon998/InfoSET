package me.rerere.rikkahub.data.ai.tools

import kotlin.uuid.Uuid
import java.util.UUID
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.service.ChatService

internal fun windowRemoveTool(owner: Uuid, current: Uuid, service: Lazy<ChatService>, home: DaddyHomeRepository) = Tool(
    name = "window_remove",
    description = "从所有窗口删除选定旧窗口，按 batchId 恢复，或在确认不再恢复后 finalize。先用 window_timeline_visibility 搜索并核对。Generate a fresh UUID batchId before delete and reuse it on retry. Finalize discards encrypted removed-window snapshots and reclaims managed attachments with no remaining chat references.",
    needsApproval = { true },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type","string"); put("enum",JsonArray(listOf("list","delete","restore","finalize").map(::JsonPrimitive))) })
        put("batchId", buildJsonObject { put("type","string") })
        put("windowIds", buildJsonObject { put("type","array"); put("items",buildJsonObject { put("type","string") }) })
    }, listOf("action")) },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        home.requireCapability(DaddyCapability.ARCHIVE_PURGE)
        val args = raw.jsonObject
        if (args.getValue("action").jsonPrimitive.content == "list") {
            val rows = home.windowRemovalReceipts(owner.toString())
            return@Tool listOf(UIMessagePart.Text(buildJsonArray { for (event in rows) add(buildJsonObject {
                put("batchId", event.targetRef); put("time", event.occurredAt); put("source", event.executionSource)
            }) }.toString()))
        }
        val batch = UUID.fromString(args.getValue("batchId").jsonPrimitive.content)
        val count = when (args.getValue("action").jsonPrimitive.content) {
            "delete" -> {
                val ids = args.getValue("windowIds").jsonArray.map { Uuid.parse(it.jsonPrimitive.content) }
                require(current !in ids) { "请从另一个窗口删除这段正在进行的对话" }
                service.value.deleteSelectedWindows(owner, ids, batch, "CHAT_TOOL")
            }
            "restore" -> service.value.restoreSelectedWindows(owner, batch)
            "finalize" -> {
                val (windows, reclaimed) = service.value.finalizeSelectedWindows(owner, batch)
                return@Tool listOf(UIMessagePart.Text(buildJsonObject {
                    put("finalizedWindows", windows)
                    put("reclaimedAttachments", reclaimed)
                    put("batchId", batch.toString())
                }.toString()))
            }
            else -> error("Unknown window action")
        }
        listOf(UIMessagePart.Text(buildJsonObject { put("changed", count); put("batchId", batch.toString()) }.toString()))
    },
)
