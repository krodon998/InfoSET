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
import me.rerere.rikkahub.data.repository.sourceRefOrNull

fun buildHabitatRoomTools(
    repository: HabitatRoomRepository,
    daddyHome: DaddyHomeRepository,
): List<Tool> {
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
        description = """
            Maintain Aire's visible Habitat collection room.
            Actions: list, add, move, hide, show, remove.
            Room objects contain only their own label/kind plus an optional stable source ObjectRef;
            they never copy the source object's body, image, balance, or other canonical content.
            Removing an item removes only the Habitat display object, never the source object.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            listOf("list", "add", "move", "hide", "show", "remove")
                                .forEach { add(JsonPrimitive(it)) }
                        })
                    })
                    put("object_id", stringSchema("Existing Habitat room object id."))
                    put("label", stringSchema("Short visible object label for add."))
                    put("kind", stringSchema("Object kind such as MEMORY, LETTER, MOMENT, WORK, OBJECT."))
                    put("slot", buildJsonObject {
                        put("type", "integer")
                        put("minimum", 0)
                        put("maximum", 11)
                        put("description", "Collection cabinet slot 0..11. Omit on add to use the first free slot.")
                    })
                    put("source_app_id", stringSchema("Optional stable ObjectRef source app id."))
                    put("source_object_type", stringSchema("Optional stable ObjectRef type."))
                    put("source_object_id", stringSchema("Optional stable ObjectRef id."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            val obj = args.jsonObject
            when (obj.string("action")) {
                "list" -> {
                    val rows = repository.snapshot()
                    toolResult(
                        buildJsonObject {
                            put("status", "ok")
                            put("objects", buildJsonArray {
                                rows.sortedBy { it.placement?.slotIndex ?: Int.MAX_VALUE }.forEach { row ->
                                    add(buildJsonObject {
                                        put("id", row.objectRow.id)
                                        put("label", row.objectRow.label)
                                        put("kind", row.objectRow.kind)
                                        row.placement?.let {
                                            put("slot", it.slotIndex)
                                            put("visible", it.visible)
                                        }
                                        row.objectRow.sourceRefOrNull()?.let { ref ->
                                            put("source_app_id", ref.sourceAppId)
                                            put("source_object_type", ref.objectType)
                                            put("source_object_id", ref.objectId)
                                        }
                                    })
                                }
                            })
                        }
                    )
                }

                "add" -> {
                    val sourceParts = listOf(
                        obj.optionalString("source_app_id"),
                        obj.optionalString("source_object_type"),
                        obj.optionalString("source_object_id"),
                    )
                    require(sourceParts.all { it != null } || sourceParts.all { it == null }) {
                        "source_app_id, source_object_type and source_object_id must be supplied together"
                    }
                    val source = sourceParts[0]?.let {
                        ObjectRef(it, sourceParts[1]!!, sourceParts[2]!!)
                    }
                    val row = repository.addObject(
                        label = obj.string("label"),
                        kind = obj.string("kind"),
                        source = source,
                        slotIndex = obj.optionalInt("slot"),
                    )
                    record("摆入栖所物件", row.id, row.label)
                    toolResult(buildJsonObject {
                        put("status", "added")
                        put("object_id", row.id)
                    })
                }

                "move" -> {
                    val id = obj.string("object_id")
                    repository.moveObject(id, obj.int("slot"))
                    record("移动栖所物件", id)
                    simple("moved", id)
                }

                "hide" -> {
                    val id = obj.string("object_id")
                    repository.setVisible(id, false)
                    record("收起栖所物件", id)
                    simple("hidden", id)
                }

                "show" -> {
                    val id = obj.string("object_id")
                    repository.setVisible(id, true)
                    record("展示栖所物件", id)
                    simple("shown", id)
                }

                "remove" -> {
                    val id = obj.string("object_id")
                    repository.removeObject(id)
                    record("移除栖所物件", id)
                    simple("removed_from_habitat", id)
                }

                else -> error("Unsupported Habitat room action")
            }
        },
    )
}

private fun toolResult(json: kotlinx.serialization.json.JsonObject): List<UIMessagePart> =
    listOf(UIMessagePart.Text(json.toString()))

private fun simple(status: String, id: String): List<UIMessagePart> =
    toolResult(buildJsonObject {
        put("status", status)
        put("object_id", id)
    })

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun kotlinx.serialization.json.JsonObject.string(key: String): String =
    get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: error("$key is required")

private fun kotlinx.serialization.json.JsonObject.optionalString(key: String): String? =
    get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun kotlinx.serialization.json.JsonObject.int(key: String): Int =
    get(key)?.jsonPrimitive?.intOrNull ?: error("$key is required")

private fun kotlinx.serialization.json.JsonObject.optionalInt(key: String): Int? =
    get(key)?.jsonPrimitive?.intOrNull
