package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal fun galaxyTransferTool(assistant: Assistant, service: GalaxyTransferService, home: DaddyHomeRepository) = Tool(
    name = "memory_galaxy_transfer",
    description = "合并或拆分星系，撤销本次分组。Use memory_galaxy_manage to find ids first. Merge moves every member to target and removes the empty source. Split moves the selected subset to target or a new galaxy called newName. Original atoms and archive messages are preserved.",
    needsApproval = { true },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type","string"); put("enum", JsonArray(listOf("merge","split","rollback").map(::JsonPrimitive))) })
        for (key in listOf("source","target","newName","receipt")) put(key, buildJsonObject { put("type","string") })
        put("atoms", buildJsonObject { put("type","array"); put("items", buildJsonObject { put("type","string") }) })
    }, listOf("action")) },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_WRITE)
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        val action = arg("action")
        val result = buildJsonObject {
            if (action == "rollback") {
                service.undo(assistant.memoryId, assistant.id.toString(), requireNotNull(arg("receipt")))
                put("status","rolled_back")
            } else {
                require(action in setOf("merge","split"))
                val atoms = if (action == "split") args.getValue("atoms").jsonArray.map { it.jsonPrimitive.content }.toSet() else null
                val (receipt, target) = service.transfer(assistant.memoryId, assistant.id.toString(), requireNotNull(arg("source")),
                    arg("target"), arg("newName"), atoms)
                put("receipt", receipt); put("target", target)
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
