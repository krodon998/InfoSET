package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.MemorySegmentService
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser

internal fun memorySegmentTool(library: String, service: MemorySegmentService, home: DaddyHomeRepository) = Tool(
    name = "memory_segment",
    description = "Read, write, delete, undo or look up a receipt for a source-linked segment in this memory library. Use /segments/name.md. Write takes body, sourceAtomIds and ifVersion (new or the last observed version). Undo and receipt take operationId.",
    parameters = {
        InputSchema.Obj(buildJsonObject {
            for (key in listOf("action", "path", "body", "title", "ifVersion", "operationId"))
                put(key, buildJsonObject { put("type", "string") })
            put("sourceAtomIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
            put("eligible", buildJsonObject { put("type", "boolean") })
            put("importance", buildJsonObject { put("type", "number"); put("minimum", 0); put("maximum", 1) })
        }, listOf("action"))
    },
    execute = { raw ->
        val args = raw.jsonObject
        fun string(key: String) = args.getValue(key).jsonPrimitive.content
        val action = string("action")
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(if (action in setOf("read", "receipt")) DaddyCapability.MEMORY_READ else DaddyCapability.MEMORY_WRITE)
        val response = when (action) {
            "read" -> {
                val path = string("path")
                val file = service.read(library, path)
                segmentOutput(service.recordRead(library, path, file != null), file)
            }
            "receipt" -> {
                val id = string("operationId")
                val event = service.inspect(library, id)
                buildJsonObject {
                    put("operationId", service.recordRead(library, id, event != null))
                    put("found", event != null)
                    event?.let {
                        put("receiptId", it.id); put("action", it.action); put("actor", it.actorId)
                        put("source", it.executionSource); put("target", it.targetRef); put("occurredAt", it.occurredAt)
                        put("result", it.result)
                    }
                }
            }
            "write", "delete", "undo" -> {
                val (operation, file) = when (action) {
                    "write" -> {
                        val body = string("body")
                        val title = args["title"]?.jsonPrimitive?.content
                        require(findForbiddenMemoryContent(listOfNotNull(title, body).joinToString("\n")) == null) { "Sensitive segment content" }
                        service.write(library, string("path"), string("ifVersion"), body,
                            args.getValue("sourceAtomIds").jsonArray.map { it.jsonPrimitive.content }, title,
                            args["importance"]?.jsonPrimitive?.double, args["eligible"]?.jsonPrimitive?.boolean)
                    }
                    "delete" -> service.remove(library, string("path"), string("ifVersion"))
                    else -> service.undo(library, string("operationId"))
                }
                segmentOutput(operation, file)
            }
            else -> error("Unknown segment action")
        }
        listOf(UIMessagePart.Text(response.toString()))
    },
)

private fun segmentOutput(operation: String, file: MemoryFile?) = buildJsonObject {
    put("operationId", operation)
    put("hasFile", file != null)
    if (file != null) {
        val meta = SkillFrontmatterParser.parse(file.content)
        put("path", file.path); put("version", file.version); put("body", file.body); put("updatedAt", file.updatedAt)
        put("eligible", file.segmentEligible)
        (meta.toMap()["createdAt"] as? Number)?.let { put("createdAt", it.toLong()) }
        (meta.toMap()["importance"] as? Number)?.let { put("importance", it.toDouble()) }
        put("scope", meta["scope"])
        for (key in listOf("sourceAtomIds", "sourceArchiveRefs")) put(key, JsonArray(meta.getList(key).map(::JsonPrimitive)))
    }
}
