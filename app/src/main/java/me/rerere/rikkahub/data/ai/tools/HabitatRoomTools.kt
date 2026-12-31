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
import me.rerere.rikkahub.data.repository.DADDY_ACTOR_ID
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.HABITAT_VAULT_OBJECT_ID
import me.rerere.rikkahub.data.repository.HabitatContainers
import me.rerere.rikkahub.data.repository.HabitatDisplayStates
import me.rerere.rikkahub.data.repository.HabitatRoomRepository
import me.rerere.rikkahub.data.repository.ObjectAvailability
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository

fun buildHabitatRoomTools(repository: HabitatRoomRepository, daddyHome: DaddyHomeRepository, references: ObjectReferenceRepository): List<Tool> {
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
    suspend fun permittedSource(ref: ObjectRef): ObjectRef {
        val resolution = references.resolve(ref, DADDY_ACTOR_ID)
        require(resolution.availability != ObjectAvailability.RESTRICTED) {
            "source is not available to Aire in the current permission scope"
        }
        return ref
    }

    return listOf(
        Tool(
            name = "infoset_habitat_room",
            description = "Maintain Aire's Habitat collection room. Item identity, placement and stable source links stay separate; source bodies are never copied into Habitat.",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("action", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray {
                                listOf("list","add","move","store","display","archive","hide","show","favorite","unfavorite","note","describe","link","unlink","remove").forEach { add(JsonPrimitive(it)) }
                            })
                        })
                        put("object_id", stringSchema("Existing Habitat itemId / RoomObject id."))
                        put("link_id", stringSchema("Existing stable RoomObjectLink id for unlink."))
                        put("label", stringSchema("Short visible collection label for add."))
                        put("kind", stringSchema("Object kind such as BOOK, LETTER, GAME, IMAGE, MOMENT, OBJECT."))
                        put("description", stringSchema("Collection-level description only; never copy another app's body."))
                        put("note", stringSchema("Aire's own short note. Empty text clears it."))
                        put("container", buildJsonObject {
                            put("type", "string")
                            put("enum", buildJsonArray {
                                listOf("DISPLAY_RACK","DRAWER","CABINET","WORKBENCH","ARCHIVE").forEach { add(JsonPrimitive(it)) }
                            })
                        })
                        put("slot", buildJsonObject { put("type", "integer"); put("minimum", 0); put("maximum", 47) })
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
                    "list" -> {
                        val rows = repository.snapshot().filter { it.objectRow.id != HABITAT_VAULT_OBJECT_ID && it.placement != null }
                        val resolutions = mutableMapOf<String, me.rerere.rikkahub.data.repository.ObjectResolution>()
                        for (row in rows) {
                            val link = row.links.firstOrNull() ?: continue
                            runCatching {
                                references.resolve(ObjectRef(link.sourceAppId, link.sourceObjectType, link.sourceObjectId), DADDY_ACTOR_ID)
                            }.getOrNull()?.let { resolutions[row.objectRow.id] = it }
                        }
                        toolResult(buildJsonObject {
                            put("status", "ok")
                            put("objects", buildJsonArray {
                                rows.forEach { row ->
                                    add(buildJsonObject {
                                        put("item_id", row.objectRow.id)
                                        put("label", row.objectRow.label)
                                        put("kind", row.objectRow.kind)
                                        row.objectRow.description?.let { put("description", it) }
                                        row.objectRow.aireNote?.let { put("aire_note", it) }
                                        put("favorite", row.objectRow.favorite)
                                        put("display_state", row.objectRow.displayState)
                                        put("acquired_at", row.objectRow.acquiredAt)
                                        row.placement?.let {
                                            put("placement_id", it.id); put("container", it.containerKey); put("slot", it.slotIndex); put("layer", it.layer); put("visible", it.visible)
                                        }
                                        row.links.firstOrNull()?.let {
                                            put("link_id", it.id); put("source_app_id", it.sourceAppId); put("source_object_type", it.sourceObjectType); put("source_object_id", it.sourceObjectId)
                                        }
                                        resolutions[row.objectRow.id]?.let {
                                            put("source_status", it.availability.name); put("source_title", it.title)
                                        }
                                    })
                                }
                            })
                        })
                    }
                    "add" -> {
                        val row = repository.addObject(
                            label = obj.string("label"),
                            kind = obj.string("kind"),
                            source = obj.sourceRefOrNull()?.let { permittedSource(it) },
                            description = obj.optionalString("description"),
                            aireNote = obj.optionalString("note"),
                            containerKey = obj.optionalString("container") ?: HabitatContainers.DISPLAY_RACK,
                            slotIndex = obj.optionalInt("slot"),
                            layer = obj.optionalInt("layer") ?: 0,
                        )
                        record("Aire 把一件物件放进收藏室", row.id, row.kind)
                        simple("added", row.id)
                    }
                    "move" -> {
                        val id = obj.string("object_id")
                        repository.moveObject(id, obj.int("slot"), obj.optionalString("container"), obj.optionalInt("layer") ?: 0)
                        record("Aire 调整了收藏室摆放", id, obj.optionalString("container"))
                        simple("moved", id)
                    }
                    "store" -> {
                        val id = obj.string("object_id")
                        val container = (obj.optionalString("container") ?: HabitatContainers.DRAWER).uppercase()
                        require(container in setOf(HabitatContainers.DRAWER, HabitatContainers.CABINET))
                        repository.setCollectionState(id, container, HabitatDisplayStates.STORED, false)
                        record("Aire 把一件收藏收进了收纳处", id, container)
                        simple("stored", id)
                    }
                    "display" -> {
                        val id = obj.string("object_id")
                        val container = (obj.optionalString("container") ?: HabitatContainers.DISPLAY_RACK).uppercase()
                        require(container in setOf(HabitatContainers.DISPLAY_RACK, HabitatContainers.WORKBENCH))
                        repository.setCollectionState(id, container, HabitatDisplayStates.DISPLAYED, true)
                        record("Aire 重新摆放了一件收藏", id, container)
                        simple("displayed", id)
                    }
                    "archive" -> {
                        val id = obj.string("object_id")
                        repository.setCollectionState(id, HabitatContainers.ARCHIVE, HabitatDisplayStates.ARCHIVED, false)
                        record("Aire 归档了一件普通收藏关系", id)
                        simple("archived", id)
                    }
                    "hide" -> {
                        val id = obj.string("object_id"); repository.setVisible(id, false)
                        record("Aire 隐藏了一件收藏", id); simple("hidden", id)
                    }
                    "show" -> {
                        val id = obj.string("object_id"); repository.setVisible(id, true)
                        record("Aire 展示了一件收藏", id); simple("shown", id)
                    }
                    "favorite", "unfavorite" -> {
                        val id = obj.string("object_id")
                        val favorite = action == "favorite"
                        repository.setFavorite(id, favorite)
                        record(if (favorite) "Aire 收藏置顶了一件物件" else "Aire 取消了一件收藏置顶", id)
                        simple(if (favorite) "favorited" else "unfavorited", id)
                    }
                    "note" -> {
                        val id = obj.string("object_id"); repository.setNote(id, obj.optionalString("note"))
                        record("Aire 给收藏物留了一句话", id); simple("noted", id)
                    }
                    "describe" -> {
                        val id = obj.string("object_id"); repository.setDescription(id, obj.optionalString("description"))
                        record("Aire 整理了一件收藏的说明", id); simple("described", id)
                    }
                    "link" -> {
                        val id = obj.string("object_id")
                        val link = repository.linkObject(id, permittedSource(requireNotNull(obj.sourceRefOrNull()) { "source ref is required" }))
                        record("Aire 给收藏物接回了来源", id, link.sourceAppId)
                        toolResult(buildJsonObject { put("status", "linked"); put("object_id", id); put("link_id", link.id) })
                    }
                    "unlink" -> {
                        val id = obj.string("object_id"); repository.unlinkObject(id, obj.string("link_id"))
                        record("Aire 取消了一件普通收藏的来源关系", id); simple("unlinked", id)
                    }
                    "remove" -> {
                        val id = obj.string("object_id"); repository.removeObject(id)
                        record("Aire 把一件普通收藏移出了收藏室", id); simple("removed_from_habitat", id)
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
