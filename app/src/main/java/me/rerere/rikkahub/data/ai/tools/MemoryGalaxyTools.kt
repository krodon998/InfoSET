package me.rerere.rikkahub.data.ai.tools

import me.rerere.rikkahub.data.repository.memoryId
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.primaryMemoryGalaxies
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository

object MemoryGalaxyToolNames {
    const val MANAGE = "memory_galaxy_manage"
    const val ASSIGN = "memory_galaxy_assign"
}

fun buildMemoryGalaxyTools(
    assistant: Assistant,
    repository: MemoryGalaxyRepository,
    atoms: AtomicMemoryRepository,
    organizeOnly: Boolean = false,
    home: DaddyHomeRepository? = null,
): List<Tool> = listOf(
    Tool(
        name = MemoryGalaxyToolNames.MANAGE,
        description = if (!organizeOnly) {
            """
                Manage real InfoSET memory galaxies for your own current memory library.
                Galaxies classify MemoryAtoms without changing atom text. Actions: list, create, update, delete.
                Deleting a galaxy only removes its memberships; the MemoryAtoms remain intact.
            """.trimIndent().replace("\n", " ")
        } else {
            "List the six canonical InfoSET primary memory galaxies. Background organization assigns atoms to them and never creates topic/source galaxies."
        },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put(
                        "action",
                        if (!organizeOnly) enumSchema("list", "create", "update", "delete")
                        else enumSchema("list")
                    )
                    put("galaxy_id", stringSchema("Existing galaxy id for update/delete."))
                    put("name", stringSchema("Galaxy display name."))
                    put("description", stringSchema("Optional short galaxy description."))
                    put("color_key", stringSchema("Optional stable visual color key."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            val obj = args.jsonObject
            val action = obj.string("action")
            val memoryId = assistant.memoryId
            val actorId = assistant.id.toString()
            if (organizeOnly) repository.ensurePrimaryGalaxies(memoryId)
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            home?.requireCapability(if (action == "list") DaddyCapability.MEMORY_READ else DaddyCapability.MEMORY_WRITE)
            val output = when (action) {
                "list" -> {
                    val allGalaxies = repository.observe(memoryId).first()
                    val galaxies = if (organizeOnly) primaryMemoryGalaxies(allGalaxies) else allGalaxies
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("status", "ok")
                                put("galaxies", buildJsonArray {
                                    galaxies.forEach { galaxy ->
                                        add(buildJsonObject {
                                            put("id", galaxy.id)
                                            put("name", galaxy.name)
                                            galaxy.description?.let { put("description", it) }
                                            galaxy.colorKey?.let { put("color_key", it) }
                                            put("atom_count", galaxy.atomIds.size)
                                        })
                                    }
                                })
                            }.toString()
                        )
                    )
                }

                "create" -> {
                    check(!organizeOnly) { "background memory organization cannot create first-level galaxies" }
                    val name = obj.string("name").trim()
                    val existing = repository.observe(memoryId).first().firstOrNull { it.name.equals(name, ignoreCase = true) }
                    val galaxy = existing ?: repository.create(
                        memoryId = memoryId,
                        name = name,
                        description = obj.optionalString("description"),
                        colorKey = obj.optionalString("color_key"),
                        actorId = actorId,
                    )
                    simpleGalaxyResult("created", galaxy.id, galaxy.name)
                }

                "update" -> {
                    check(!organizeOnly) { "background memory organization cannot update galaxies" }
                    val galaxyId = obj.string("galaxy_id")
                    val existing = repository.observe(memoryId).first().firstOrNull { it.id == galaxyId }
                        ?: error("galaxy is not in your current memory library")
                    val galaxy = repository.update(
                        galaxyId = galaxyId,
                        name = obj.optionalString("name") ?: existing.name,
                        description = if ("description" in obj) obj.optionalString("description") else existing.description,
                        colorKey = if ("color_key" in obj) obj.optionalString("color_key") else existing.colorKey,
                    )
                    simpleGalaxyResult("updated", galaxy.id, galaxy.name)
                }

                "delete" -> {
                    check(!organizeOnly) { "background memory organization cannot delete galaxies" }
                    val galaxyId = obj.string("galaxy_id")
                    val existing = repository.observe(memoryId).first().firstOrNull { it.id == galaxyId }
                        ?: error("galaxy is not in your current memory library")
                    check(repository.delete(galaxyId)) { "galaxy could not be deleted" }
                    simpleGalaxyResult("deleted", existing.id, existing.name)
                }

                else -> error("Unsupported galaxy action")
            }
            if (action != "list") {
                home?.recordAudit(
                    action = "MEMORY_GALAXY_" + action.uppercase(),
                    capability = DaddyCapability.MEMORY_WRITE,
                    sourceRef = memoryId,
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
            }
            output
        },
    ),
    Tool(
        name = MemoryGalaxyToolNames.ASSIGN,
        description = if (organizeOnly) "Add galaxy memberships for a supplied atom. Existing memberships are preserved." else """
            Replace one MemoryAtom's galaxy memberships in your own current memory library.
            One atom may belong to zero, one, or many galaxies. Passing an empty galaxy_ids array
            makes the atom an unassigned/free star. This never edits or deletes the atom itself.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("atom_id", stringSchema("MemoryAtom id from your current memory library."))
                    put("galaxy_ids", buildJsonObject {
                        put("type", "array")
                        put("items", stringSchema("Galaxy id from your current memory library."))
                    })
                },
                required = listOf("atom_id", "galaxy_ids"),
            )
        },
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            home?.requireCapability(DaddyCapability.MEMORY_WRITE)
            val obj = args.jsonObject
            val memoryId = assistant.memoryId
            val actorId = assistant.id.toString()
            val atomId = obj.string("atom_id")
            val atom = atoms.getAtoms(memoryId).firstOrNull { it.id == atomId }
                ?: error("atom is not in your current memory library")
            val requested = obj.stringList("galaxy_ids").toSet()
            val allowed = repository.observe(memoryId).first().associateBy { it.id }
            val invalid = requested - allowed.keys
            require(invalid.isEmpty()) { "galaxy_ids contain galaxies outside your current memory library" }
            if (organizeOnly) {
                requested.forEach { repository.addAtomToGalaxy(atomId, it, actorId) }
            } else repository.setAtomMemberships(
                atomId = atom.id,
                galaxyIds = requested,
                actorId = actorId,
            )
            home?.recordAudit(
                action = "MEMORY_GALAXY_ASSIGN",
                capability = DaddyCapability.MEMORY_WRITE,
                sourceRef = memoryId,
                targetRef = atom.id,
                result = "SUCCEEDED",
                executionSource = "CHAT_TOOL",
            )
            listOf(
                UIMessagePart.Text(
                    buildJsonObject {
                        put("status", "assigned")
                        put("atom_id", atom.id)
                        put("galaxy_ids", buildJsonArray { requested.forEach { add(JsonPrimitive(it)) } })
                    }.toString()
                )
            )
        },
    ),
)

private fun simpleGalaxyResult(status: String, id: String, name: String) = listOf(
    UIMessagePart.Text(
        buildJsonObject {
            put("status", status)
            put("galaxy_id", id)
            put("name", name)
        }.toString()
    )
)

private fun JsonObject.string(key: String): String =
    optionalString(key) ?: error("$key is required")

private fun JsonObject.optionalString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.stringList(key: String): List<String> =
    (get(key) as? JsonArray)?.mapNotNull {
        (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
    } ?: error("$key must be an array")

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun enumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}
