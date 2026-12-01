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
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository

fun buildMemoryGalaxyTools(
    memoryId: String,
    actorId: String,
    galaxies: MemoryGalaxyRepository,
    atoms: AtomicMemoryRepository,
): List<Tool> = listOf(
    Tool(
        name = "memory_galaxy",
        description = """
            Maintain the visible Galaxy classification for one InfoSET memory library.
            Actions: list, create, rename, delete, add_atom, remove_atom.
            Galaxy membership never copies or edits MemoryAtom content. One atom may belong to multiple galaxies.
            Deleting a galaxy deletes only its memberships; MemoryAtoms remain untouched.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", enumSchema("list", "create", "rename", "delete", "add_atom", "remove_atom"))
                    put("galaxy_id", stringSchema("Existing galaxy id."))
                    put("name", stringSchema("Galaxy name."))
                    put("color_index", buildJsonObject {
                        put("type", "integer")
                        put("minimum", 0)
                        put("maximum", MemoryGalaxyRepository.GALAXY_COLOR_COUNT - 1)
                    })
                    put("atom_id", stringSchema("Stable MemoryAtom id."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            val obj = args.jsonObject
            when (obj.string("action")) {
                "list" -> {
                    val snapshot = galaxies.snapshot(memoryId)
                    val allAtoms = atoms.getAtoms(memoryId)
                    val assigned = snapshot.memberships.mapTo(hashSetOf()) { it.atomId }
                    result(buildJsonObject {
                        put("status", "ok")
                        put("galaxies", buildJsonArray {
                            snapshot.galaxies.forEach { galaxy ->
                                add(buildJsonObject {
                                    put("id", galaxy.id)
                                    put("name", galaxy.name)
                                    put("color_index", galaxy.colorIndex)
                                    put("atom_ids", buildJsonArray {
                                        snapshot.memberships
                                            .asSequence()
                                            .filter { it.galaxyId == galaxy.id }
                                            .forEach { add(JsonPrimitive(it.atomId)) }
                                    })
                                })
                            }
                        })
                        put("unassigned_atom_ids", buildJsonArray {
                            allAtoms.filter { it.id !in assigned }.forEach { add(JsonPrimitive(it.id)) }
                        })
                    })
                }

                "create" -> {
                    val galaxy = galaxies.createGalaxy(
                        memoryId = memoryId,
                        name = obj.string("name"),
                        colorIndex = obj.optionalInt("color_index") ?: 0,
                        actorId = actorId,
                    )
                    simple("created", galaxy.id)
                }

                "rename" -> {
                    val id = obj.string("galaxy_id")
                    val current = galaxies.snapshot(memoryId).galaxies.firstOrNull { it.id == id }
                        ?: error("galaxy not found")
                    galaxies.updateGalaxy(
                        memoryId = memoryId,
                        galaxyId = id,
                        name = obj.optionalString("name") ?: current.name,
                        colorIndex = obj.optionalInt("color_index") ?: current.colorIndex,
                        actorId = actorId,
                    )
                    simple("updated", id)
                }

                "delete" -> {
                    val id = obj.string("galaxy_id")
                    galaxies.deleteGalaxy(memoryId, id, actorId)
                    simple("deleted_galaxy_only", id)
                }

                "add_atom" -> {
                    val id = obj.string("galaxy_id")
                    val atomId = obj.string("atom_id")
                    galaxies.addAtom(memoryId, id, atomId, actorId)
                    result(buildJsonObject {
                        put("status", "membership_added")
                        put("galaxy_id", id)
                        put("atom_id", atomId)
                    })
                }

                "remove_atom" -> {
                    val id = obj.string("galaxy_id")
                    val atomId = obj.string("atom_id")
                    galaxies.removeAtom(memoryId, id, atomId, actorId)
                    result(buildJsonObject {
                        put("status", "membership_removed")
                        put("galaxy_id", id)
                        put("atom_id", atomId)
                    })
                }

                else -> error("Unsupported memory_galaxy action")
            }
        },
    )
)

private fun result(json: kotlinx.serialization.json.JsonObject): List<UIMessagePart> =
    listOf(UIMessagePart.Text(json.toString()))

private fun simple(status: String, galaxyId: String): List<UIMessagePart> =
    result(buildJsonObject {
        put("status", status)
        put("galaxy_id", galaxyId)
    })

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun enumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
}

private fun kotlinx.serialization.json.JsonObject.string(key: String): String =
    get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        ?: error("$key is required")

private fun kotlinx.serialization.json.JsonObject.optionalString(key: String): String? =
    get(key)?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun kotlinx.serialization.json.JsonObject.optionalInt(key: String): Int? =
    get(key)?.jsonPrimitive?.intOrNull
