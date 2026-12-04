package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*

internal fun galaxyTransferTool(assistant: Assistant, service: GalaxyTransferService, home: DaddyHomeRepository) = Tool(
    name = "memory_galaxy_transfer",
    description = "合并、拆分或按主题重新聚类，并可撤销。plan 返回当前分组提议。recluster 传回原 plan，星图随成员数据自动重绘。Use memory_galaxy_manage to find ids first. Merge moves every member to target and removes the empty source. Split moves the selected subset to target or a new galaxy called newName. Original atoms and archive messages are preserved.",
    needsApproval = { true },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type","string"); put("enum", JsonArray(listOf("merge","split","plan","recluster","rollback").map(::JsonPrimitive))) })
        for (key in listOf("source","target","newName","receipt")) put(key, buildJsonObject { put("type","string") })
        put("plan", buildJsonObject { put("type","object") })
        put("atoms", buildJsonObject { put("type","array"); put("items", buildJsonObject { put("type","string") }) })
    }, listOf("action")) },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        val action = arg("action")
        home.requireCapability(if (action == "plan") DaddyCapability.MEMORY_READ else DaddyCapability.MEMORY_WRITE)
        val result = buildJsonObject {
            if (action == "plan" || action == "recluster") {
                val source = requireNotNull(arg("source"))
                if (action == "plan") {
                    val groups = service.plan(assistant.memoryId, source)
                    put("plan", buildJsonObject { groups.forEach { (name, ids) -> put(name, JsonArray(ids.map(::JsonPrimitive))) } })
                } else {
                    val expected = args.getValue("plan").jsonObject.mapValues { (_, v) -> v.jsonArray.map { it.jsonPrimitive.content } }
                    put("receipt", service.recluster(assistant.memoryId, assistant.id.toString(), source, expected))
                }
                return@buildJsonObject
            }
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
