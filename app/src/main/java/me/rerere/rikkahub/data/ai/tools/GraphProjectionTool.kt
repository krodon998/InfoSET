package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.projectMemoryStars

internal fun graphProjectionTool(
    library: String,
    atoms: AtomicMemoryRepository,
    galaxies: MemoryGalaxyRepository,
    home: DaddyHomeRepository,
) =
    Tool(
        name = "memory_graph_projection",
        description =
            "Rebuild the current memory graph projection from atoms, ACTIVE galaxy memberships and sources. Optional galaxyId focuses one ACTIVE galaxy. Returns structure only and never visual coordinates.",
        parameters = {
            InputSchema.Obj(
                buildJsonObject {
                    put("galaxyId", buildJsonObject { put("type", "string") })
                    for (key in listOf("offset", "limit")) {
                        put(key, buildJsonObject { put("type", "integer") })
                    }
                }
            )
        },
        execute = { raw ->
            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
            home.requireCapability(DaddyCapability.MEMORY_READ)
            val args = raw.jsonObject
            val offset = args["offset"]?.jsonPrimitive?.int ?: 0
            val limit = args["limit"]?.jsonPrimitive?.int ?: 50
            require(offset >= 0 && limit in 1..100)
            val current = galaxies.observe(library).first()
            val byGalaxy = current.associateBy { it.id }
            val focus = args["galaxyId"]?.jsonPrimitive?.content
            require(focus == null || focus in byGalaxy)
            val groups = projectMemoryStars(atoms.getAtoms(library), current, focus)
            val rows =
                groups.galaxies.flatMap { galaxy ->
                    groups.members.getValue(galaxy.id).map { galaxy.id to it }
                } + groups.unassigned.map { null to it }
            val visible = rows.mapTo(hashSetOf()) { it.second.id }
            val anchorByAtom =
                rows.map { it.second.id }.distinct().associateWith { atomId ->
                    galaxies.membershipsForAtom(atomId).singleOrNull { it.role == "ANCHOR" }?.galaxyId
                }
            val result =
                buildJsonObject {
                    put("totalPlacements", rows.size)
                    put(
                        "nodes",
                        buildJsonArray {
                            for ((group, atom) in rows.drop(offset).take(limit)) {
                                add(
                                    buildJsonObject {
                                        put("id", atom.id)
                                        put("galaxyId", group)
                                        put("galaxyStatus", group?.let { byGalaxy[it]?.status } ?: "ROGUE")
                                        put("anchor", group != null && anchorByAtom[atom.id] == group)
                                        put("time", atom.occurredAt ?: atom.importedAt ?: atom.createdAt)
                                        put(
                                            "relations",
                                            JsonArray(
                                                atom.relations.filter { it in visible }.map(::JsonPrimitive)
                                            ),
                                        )
                                        put(
                                            "sources",
                                            buildJsonArray {
                                                for ((kind, ref) in atoms.sourcesOf(library, atom.id)) {
                                                    add(
                                                        buildJsonObject {
                                                            put("kind", kind)
                                                            put("ref", ref)
                                                        }
                                                    )
                                                }
                                            },
                                        )
                                    }
                                )
                            }
                        },
                    )
                }
            listOf(UIMessagePart.Text(result.toString()))
        },
    )
