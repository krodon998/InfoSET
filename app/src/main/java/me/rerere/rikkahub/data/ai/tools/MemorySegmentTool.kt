package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.SegmentOutputDraft
import me.rerere.rikkahub.data.repository.MemorySegmentService
import me.rerere.rikkahub.data.skills.SkillFrontmatterParser

internal fun memorySegmentTool(library: String, service: MemorySegmentService, home: DaddyHomeRepository) = Tool(
    name = "memory_segment",
    description = "Read, write, delete, undo or look up a receipt for a source-linked segment in this memory library. Search with optional query, limit (1-50) and after (next page cursor). Omit query to list. Use /segments/name.md. Write takes body, sourceAtomIds and ifVersion (new or the last observed version). Use policy with scope (library, assistant:id, conversation:id or project:id), dormant, eligible or importance to change injection. Use change_sources with path, ifVersion, addAtomIds and/or removeAtomIds to edit just the source membership. At least one source must remain. Undo and receipt take operationId. For merge or split, inputs are existing {path,ifVersion} objects and outputs are new {path,body,sourceAtomIds} objects. Merge combines all sources. Split must cover all original atom IDs. Undo restores the entire group. Use revision with a write operationId to inspect the version before that edit.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("merge", "split") },
    parameters = {
        InputSchema.Obj(buildJsonObject {
            for (key in listOf("action", "path", "body", "title", "ifVersion", "operationId", "query", "after", "scope"))
                put(key, buildJsonObject { put("type", "string") })
            for (key in listOf("sourceAtomIds", "addAtomIds", "removeAtomIds"))
                put(key, buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
            for (key in listOf("inputs", "outputs")) put(key, buildJsonObject {
                put("type", "array")
                put("items", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("path", buildJsonObject { put("type", "string") })
                        if (key == "inputs") put("ifVersion", buildJsonObject { put("type", "string") })
                        else {
                            put("body", buildJsonObject { put("type", "string") })
                            put("sourceAtomIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
                        }
                    })
                    put("required", JsonArray(listOf("path", if (key == "inputs") "ifVersion" else "body").map(::JsonPrimitive)))
                })
            })
            put("limit", buildJsonObject { put("type", "integer"); put("minimum", 1); put("maximum", 50) })
            put("dormant", buildJsonObject { put("type", "boolean") })
            put("eligible", buildJsonObject { put("type", "boolean") })
            put("importance", buildJsonObject { put("type", "number"); put("minimum", 0); put("maximum", 1) })
        }, listOf("action"))
    },
    execute = { raw ->
        val args = raw.jsonObject
        fun string(key: String) = args.getValue(key).jsonPrimitive.content
        val action = string("action")
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(if (action in setOf("read", "receipt", "search", "revision")) DaddyCapability.MEMORY_READ else DaddyCapability.MEMORY_WRITE)
        val response = when (action) {
            "policy" -> {
                val (receipt, file) = service.changePolicy(library, string("path"), string("ifVersion"),
                    args["scope"]?.jsonPrimitive?.content, args["dormant"]?.jsonPrimitive?.boolean,
                    args["eligible"]?.jsonPrimitive?.boolean, args["importance"]?.jsonPrimitive?.double)
                segmentOutput(receipt, file)
            }
            "search" -> {
                val limit = args["limit"]?.jsonPrimitive?.int ?: 20
                val matches = service.search(library, args["query"]?.jsonPrimitive?.content.orEmpty(),
                    args["after"]?.jsonPrimitive?.content, limit)
                val page = matches.take(limit)
                buildJsonObject {
                    put("operationId", service.recordRead(library, "/segments/", matches.isNotEmpty()))
                    put("segments", buildJsonArray {
                        for (file in page) add(buildJsonObject {
                            put("path", file.path)
                            put("title", file.title)
                            put("version", file.version)
                            put("eligible", file.segmentEligible)
                        })
                    })
                    if (matches.size > limit) put("next", page.last().path)
                }
            }
            "read" -> {
                val path = string("path")
                val file = service.read(library, path)
                segmentOutput(service.recordRead(library, path, file != null), file)
            }
            "revision" -> {
                val reference = string("operationId")
                val snapshot = service.revision(library, reference)
                val operation = service.recordRead(library, reference, snapshot != null)
                val previous = snapshot?.let {
                    MemoryFile(it.path, requireNotNull(it.before), it.beforeUpdatedAt ?: 0L)
                }
                segmentOutput(operation, previous, includeUpdatedAt = snapshot?.beforeUpdatedAt != null)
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
            "merge", "split" -> {
                home.requireCapability(DaddyCapability.MEMORY_READ)
                val inputs = args.getValue("inputs").jsonArray.map { it.jsonObject }.map {
                    it.getValue("path").jsonPrimitive.content to it.getValue("ifVersion").jsonPrimitive.content
                }
                require(inputs.distinctBy { it.first }.size == inputs.size)
                val drafts = args.getValue("outputs").jsonArray.map { row ->
                    val obj = row.jsonObject
                    val body = obj.getValue("body").jsonPrimitive.content
                    require(findForbiddenMemoryContent(body) == null) { "Sensitive segment content" }
                    SegmentOutputDraft(obj.getValue("path").jsonPrimitive.content, body,
                        obj["sourceAtomIds"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content })
                }
                val (id, output) = service.reshape(library, action, inputs.toMap(), drafts)
                buildJsonObject {
                    put("operationId", id)
                    put("files", buildJsonArray { output.forEach { add(segmentOutput(id, it)) } })
                }
            }
            "write", "delete", "undo", "change_sources" -> {
                val (operation, file) = when (action) {
                    "write" -> {
                        val body = string("body")
                        val title = args["title"]?.jsonPrimitive?.content
                        require(findForbiddenMemoryContent(listOfNotNull(title, body).joinToString("\n")) == null) { "Sensitive segment content" }
                        service.write(library, string("path"), string("ifVersion"), body,
                            args.getValue("sourceAtomIds").jsonArray.map { it.jsonPrimitive.content }, title,
                            args["importance"]?.jsonPrimitive?.double, args["eligible"]?.jsonPrimitive?.boolean)
                    }
                    "change_sources" -> {
                        home.requireCapability(DaddyCapability.MEMORY_READ)
                        fun ids(key: String) = args[key]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
                        service.changeSources(library, string("path"), string("ifVersion"), ids("addAtomIds"), ids("removeAtomIds"))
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

internal fun segmentOutput(operation: String, file: MemoryFile?, includeUpdatedAt: Boolean = true) = buildJsonObject {
    put("operationId", operation)
    put("hasFile", file != null)
    if (file != null) {
        val meta = SkillFrontmatterParser.parse(file.content)
        put("path", file.path); put("version", file.version); put("body", file.body)
        if (includeUpdatedAt) put("updatedAt", file.updatedAt)
        put("eligible", file.segmentEligible)
        (meta.toMap()["createdAt"] as? Number)?.let { put("createdAt", it.toLong()) }
        (meta.toMap()["importance"] as? Number)?.let { put("importance", it.toDouble()) }
        put("scope", meta["scope"])
        put("dormant", meta.toMap()["dormant"] == true)
        for (key in listOf("generatedByModel", "promptVersion")) meta.toMap()[key]?.let { put(key, it.toString()) }
        for (key in listOf("sourceAtomIds", "sourceArchiveRefs", "sourceRefs")) {
            put(key, JsonArray(meta.getList(key).map(::JsonPrimitive)))
        }
    }
}
