package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.*

internal fun graphProjectionTool(
    library: String, atoms: AtomicMemoryRepository, galaxies: MemoryGalaxyRepository, home: DaddyHomeRepository,
) = Tool(
    name = "memory_graph_projection",
    description = "从当前库的原子、关系和成员重新构建首页星图。可按 galaxyId 缩小范围，分页读取节点和原文来源。一个原子可以出现在多个星系。",
    parameters = { InputSchema.Obj(buildJsonObject {
        put("galaxyId", buildJsonObject { put("type", "string") })
        for (key in listOf("offset", "limit")) put(key, buildJsonObject { put("type", "integer") })
    }) },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.MEMORY_READ)
        val args = raw.jsonObject
        val offset = args["offset"]?.jsonPrimitive?.int ?: 0
        val limit = args["limit"]?.jsonPrimitive?.int ?: 50
        require(offset >= 0 && limit in 1..100)
        val current = galaxies.observe(library).first()
        val focus = args["galaxyId"]?.jsonPrimitive?.content
        require(focus == null || current.any { it.id == focus })
        val groups = projectMemoryStars(atoms.getAtoms(library), current, focus)
        val rows = groups.galaxies.flatMap { galaxy -> groups.members.getValue(galaxy.id).map { galaxy.id to it } } +
            groups.unassigned.map { null to it }
        val visible = rows.mapTo(hashSetOf()) { it.second.id }
        val result = buildJsonObject {
            put("totalPlacements", rows.size)
            put("nodes", buildJsonArray {
                for ((group, atom) in rows.drop(offset).take(limit)) add(buildJsonObject {
                    put("id", atom.id)
                    put("galaxyId", group)
                    put("time", atom.occurredAt ?: atom.importedAt ?: atom.createdAt)
                    put("relations", JsonArray(atom.relations.filter { it in visible }.map(::JsonPrimitive)))
                    put("sources", buildJsonArray {
                        for ((kind, ref) in atoms.sourcesOf(library, atom.id)) add(buildJsonObject {
                            put("kind", kind)
                            put("ref", ref)
                        })
                    })
                })
            })
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
