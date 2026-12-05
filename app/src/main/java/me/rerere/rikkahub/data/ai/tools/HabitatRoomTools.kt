package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.ActivityCategory
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.HabitatRoomRepository
import me.rerere.rikkahub.data.repository.ObjectRef

fun buildHabitatRoomTools(repository: HabitatRoomRepository, daddyHome: DaddyHomeRepository): List<Tool> {
    suspend fun record(title: String, objectId: String, summary: String? = null) {
        if (!daddyHome.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) return
        runCatching {
            daddyHome.recordInstantActivity(
                category = ActivityCategory.ROOM,
                title = title,
                summary = summary,
                executionSource = "INFOSET_TOOL",
                relatedKind = "HABITAT_ROOM_OBJECT",
                relatedRef = objectId,
            )
        }
    }
    return listOf(
        Tool(
            name = "infoset_habitat_room",
            description = "Maintain Aire's own Habitat room. RoomObject, RoomPlacement and RoomObjectLink remain separate stable records; links store only stable ObjectRef identity.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("action", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray {
                                listOf("list", "add", "move", "hide", "show", "link", "unlink", "remove").forEach { add(JsonPrimitive(it)) }
                            })
                        })
                        put("object_id", stringSchema("Existing Habitat RoomObject id."))
                        put("link_id", stringSchema("Existing RoomObjectLink id for unlink."))
                        put("label", stringSchema("Short visible label for add."))
                        put("kind", stringSchema("Object kind such as MEMORY, LETTER, MOMENT, WORK, OBJECT."))
                        put("slot", buildJsonObject { put("type", "integer"); put("minimum", 0); put("maximum", 11) })
                        put("layer", buildJsonObject { put("type", "integer"); put("minimum", 0) })
                        put("source_app_id", stringSchema("Stable ObjectRef source app id."))
                        put("source_object_type", stringSchema("Stable ObjectRef source type."))
                        put("source_object_id", stringSchema("Stable ObjectRef source id."))
                    },
                    required = listOf("action"),
                )
            },
            execute = { args ->
                daddyHome.requireCapability(DaddyCapability.TOOL_EXECUTE)
                val obj = args.jsonObject
                val action = obj.string("action")
                val output = when (action) {
                    "list" -> toolResult(buildJsonObject {
                        put("status", "ok")
                        put("objects", buildJsonArray {
                            repository.snapshot()
                                .filter { it.placement?.slotIndex in 0 until me.rerere.rikkahub.data.repository.HABITAT_COLLECTION_SLOTS }
                                .sortedBy { it.placement?.slotIndex ?: Int.MAX_VALUE }
                                .forEach { row ->
                                add(buildJsonObject {
                                    put("object_id", row.objectRow.id)
                                    put("label", row.objectRow.label)
                                    put("kind", row.objectRow.kind)
                                    row.placement?.let {
                                        put("placement_id", it.id); put("slot", it.slotIndex); put("layer", it.layer); put("visible", it.visible)
                                    }
                                    row.links.firstOrNull()?.let {
                                        put("link_id", it.id); put("source_app_id", it.sourceAppId)
                                        put("source_object_type", it.sourceObjectType); put("source_object_id", it.sourceObjectId)
                                    }
                                })
                            }
                        })
                    })
                    "add" -> {
                        val row = repository.addObject(
                            label = obj.string("label"),
                            kind = obj.string("kind"),
                            source = obj.sourceRefOrNull(),
                            slotIndex = obj.optionalInt("slot"),
                            layer = obj.optionalInt("layer") ?: 0,
                        )
                        record("摆入栖所物件", row.id, row.label)
                        simple("added", row.id)
                    }
                    "move" -> {
                        val id = obj.string("object_id"); repository.moveObject(id, obj.int("slot"), obj.optionalInt("layer") ?: 0)
                        record("移动栖所物件", id); simple("moved", id)
                    }
                    "hide" -> {
                        val id = obj.string("object_id"); repository.setVisible(id, false)
                        record("收起栖所物件", id); simple("hidden", id)
                    }
                    "show" -> {
                        val id = obj.string("object_id"); repository.setVisible(id, true)
                        record("展示栖所物件", id); simple("shown", id)
                    }
                    "link" -> {
                        val id = obj.string("object_id")
                        val link = repository.linkObject(id, requireNotNull(obj.sourceRefOrNull()) { "source ref is required" })
                        record("关联栖所物件", id, link.sourceAppId)
                        toolResult(buildJsonObject { put("status", "linked"); put("object_id", id); put("link_id", link.id) })
                    }
                    "unlink" -> {
                        val id = obj.string("object_id"); repository.unlinkObject(id, obj.string("link_id"))
                        record("取消栖所物件关联", id); simple("unlinked", id)
                    }
                    "remove" -> {
                        val id = obj.string("object_id"); repository.removeObject(id)
                        record("移出栖所物件", id); simple("removed_from_habitat", id)
                    }
                    else -> error("Unsupported Habitat room action")
                }
                if (action != "list") {
                    daddyHome.recordAudit(
                        action = "HABITAT_ROOM_" + action.uppercase(),
                        capability = DaddyCapability.TOOL_EXECUTE,
                        result = "SUCCEEDED",
                        executionSource = "CHAT_TOOL",
                    )
                }
                output
            },
        )
    )
}

private fun kotlinx.serialization.json.JsonObject.sourceRefOrNull(): ObjectRef? {
    val parts = listOf(optionalString("source_app_id"), optionalString("source_object_type"), optionalString("source_object_id"))
    require(parts.all { it != null } || parts.all { it == null }) {
        "source_app_id, source_object_type and source_object_id must be supplied together"
    }
    return parts[0]?.let { ObjectRef(it, parts[1]!!, parts[2]!!) }
}
private fun toolResult(json: kotlinx.serialization.json.JsonObject): List<UIMessagePart> = listOf(UIMessagePart.Text(json.toString()))
private fun simple(status: String, id: String): List<UIMessagePart> = toolResult(buildJsonObject { put("status", status); put("object_id", id) })
private fun stringSchema(description: String) = buildJsonObject { put("type", "string"); put("description", description) }
private fun kotlinx.serialization.json.JsonObject.string(key: String): String =
    get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() } ?: error("$key is required")
private fun kotlinx.serialization.json.JsonObject.optionalString(key: String): String? =
    get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
private fun kotlinx.serialization.json.JsonObject.int(key: String): Int =
    get(key)?.jsonPrimitive?.intOrNull ?: error("$key is required")
private fun kotlinx.serialization.json.JsonObject.optionalInt(key: String): Int? =
    get(key)?.jsonPrimitive?.intOrNull
