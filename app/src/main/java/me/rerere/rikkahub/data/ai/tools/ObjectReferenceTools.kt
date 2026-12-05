package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.data.repository.sourceRef

object ObjectReferenceToolNames {
    const val MANAGE = "infoset_object_reference"
}

/** Reversible reference-edge operations. Source objects are never edited by this tool. */
fun buildObjectReferenceTools(
    assistant: Assistant,
    repository: ObjectReferenceRepository,
    home: DaddyHomeRepository? = null,
): List<Tool> = listOf(
    Tool(
        name = ObjectReferenceToolNames.MANAGE,
        description = """
            Link, inspect, list or unlink stable cross-app object references owned by you.
            A reference stores only source_app_id, source_object_type and source_object_id; source content
            remains in its source app and is resolved live. Unlink removes only the edge and never deletes
            the source object. Use one stable slot_key per attachment position.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", enumSchema("link", "resolve", "list", "unlink"))
                    put("edge_id", stringSchema("Existing edge id for resolve or unlink."))
                    put("owner_app_id", stringSchema("App that owns the reference edge."))
                    put("owner_object_type", stringSchema("Owner object type."))
                    put("owner_object_id", stringSchema("Owner object id."))
                    put("slot_key", stringSchema("Stable attachment slot or position key."))
                    put("source_app_id", stringSchema("Source app stable id."))
                    put("source_object_type", stringSchema("Source object type."))
                    put("source_object_id", stringSchema("Source object stable id."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = args.jsonObject
            val action = obj.string("action")
            val actorId = assistant.id.toString()
            val result = when (action) {
                "link" -> {
                    val edge = repository.link(
                        ownerActorId = actorId,
                        ownerAppId = obj.string("owner_app_id"),
                        ownerObjectType = obj.string("owner_object_type"),
                        ownerObjectId = obj.string("owner_object_id"),
                        slotKey = obj.string("slot_key"),
                        source = ObjectRef(
                            sourceAppId = obj.string("source_app_id"),
                            objectType = obj.string("source_object_type"),
                            objectId = obj.string("source_object_id"),
                        ),
                        requestingActorId = actorId,
                    )
                    buildJsonObject {
                        put("status", "linked")
                        put("edge_id", edge.id)
                        put("source_ref", edge.sourceRef().stableKey)
                    }
                }
                "resolve" -> {
                    val edgeId = obj.string("edge_id")
                    val edge = repository.listActorEdges(actorId).firstOrNull { it.id == edgeId }
                        ?: error("reference edge not found")
                    val resolution = repository.resolve(edge, actorId)
                    buildJsonObject {
                        put("status", resolution.availability.name.lowercase())
                        put("edge_id", edge.id)
                        put("source_ref", resolution.ref.stableKey)
                        put("title", resolution.title)
                        resolution.summary?.let { put("summary", it) }
                    }
                }
                "list" -> {
                    val edges = repository.listActorEdges(actorId)
                    buildJsonObject {
                        put("status", "listed")
                        put("edges", buildJsonArray {
                            edges.forEach { edge ->
                                add(buildJsonObject {
                                    put("edge_id", edge.id)
                                    put("owner", "${edge.ownerAppId}/${edge.ownerObjectType}/${edge.ownerObjectId}")
                                    put("slot_key", edge.slotKey)
                                    put("source_ref", edge.sourceRef().stableKey)
                                })
                            }
                        })
                    }
                }
                "unlink" -> {
                    val edgeId = obj.string("edge_id")
                    val removed = repository.unlink(edgeId, actorId)
                    buildJsonObject {
                        put("status", if (removed) "unlinked" else "not_found")
                        put("edge_id", edgeId)
                    }
                }
                else -> error("Unsupported object reference action")
            }
            if (action in setOf("link", "unlink")) {
                home?.recordAudit(
                    action = "OBJECT_REFERENCE_" + action.uppercase(),
                    capability = DaddyCapability.TOOL_EXECUTE,
                    sourceRef = actorId,
                    targetRef = result["edge_id"]?.jsonPrimitive?.contentOrNull,
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
            }
            listOf(UIMessagePart.Text(result.toString()))
        },
    )
)

private fun JsonObject.string(key: String): String =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        ?: error("$key is required")

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun enumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}
