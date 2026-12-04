package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal fun atomProvenanceTool(assistant: Assistant, service: AtomMergeService, archive: ConversationRepository,
    files: MemoryRepository, home: DaddyHomeRepository) = Tool(
    name = "memory_atom_provenance",
    description = "查或修改一组记忆的来源和召回范围。read with ids. For edit, versions maps atom IDs to observed updatedAt. Set scope to library, assistant:id, conversation:id or project:id. primary and remove contain {kind,ref}. Unremoved evidence is retained. undo requires operationId.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content != "read" },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type","string"); put("enum",JsonArray(listOf("read","edit","undo").map(::JsonPrimitive))) })
        put("scope", buildJsonObject { put("type","string") }); put("operationId",buildJsonObject { put("type","string") })
        put("ids", buildJsonObject { put("type","array"); put("items",buildJsonObject { put("type","string") }) })
        put("versions",buildJsonObject { put("type","object"); put("additionalProperties", buildJsonObject { put("type","integer") }) })
        val ref = buildJsonObject {
            put("type","object"); put("properties",buildJsonObject {
                for (name in listOf("kind","ref")) put(name, buildJsonObject { put("type","string") })
            }); put("required", JsonArray(listOf("kind","ref").map(::JsonPrimitive)))
        }
        put("primary",ref); put("remove",buildJsonObject { put("type","array"); put("items",ref) })
    }, listOf("action")) },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        val library = assistant.memoryId
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_READ)
        fun source(obj: JsonElement) = obj.jsonObject.getValue("kind").jsonPrimitive.content to obj.jsonObject.getValue("ref").jsonPrimitive.content
        val result = if (action == "read") {
            val rows = service.exportSelection(library, args.getValue("ids").jsonArray.map { it.jsonPrimitive.content })
            buildJsonArray { for (row in rows) add(buildJsonObject {
                put("id",row.atom.id); put("updatedAt",row.atom.updatedAt); put("scope",row.scope)
                put("sources", buildJsonArray { for ((kind,ref) in row.sources) add(buildJsonObject { put("kind",kind); put("ref",ref) }) })
            }) }
        } else {
            home.requireCapability(DaddyCapability.MEMORY_WRITE)
            val validate: suspend (String, String) -> Unit = { kind, ref -> validateAtomSource(assistant, archive, files, home, kind, ref) }
            val receipt = when (action) {
                "undo" -> service.undo(library, args.getValue("operationId").jsonPrimitive.content, "memory_atom_provenance", validate)
                "edit" -> service.changeProvenance(library, args.getValue("versions").jsonObject.mapValues { it.value.jsonPrimitive.long },
                    args["scope"]?.jsonPrimitive?.content, args["primary"]?.let(::source), args["remove"]?.jsonArray.orEmpty().map(::source).toSet(), validate)
                else -> error("Unknown provenance action")
            }
            buildJsonObject { put("operationId",receipt) }
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
