package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.memory.universe.ActorNotAllowed
import me.rerere.rikkahub.data.memory.universe.GalaxyResolution
import me.rerere.rikkahub.data.memory.universe.LockedByUser
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.NeedsUserConfirmation
import me.rerere.rikkahub.data.memory.universe.ReviewRequiresUser
import me.rerere.rikkahub.data.memory.universe.StaleRevision
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.memoryId

object MemoryGalaxyToolNames {
    const val MANAGE = "memory_galaxy_manage"
    const val ASSIGN = "memory_galaxy_assign"
}

fun buildMemoryGalaxyTools(
    assistant: Assistant,
    repository: MemoryGalaxyRepository,
    service: MemoryGalaxyService,
    organizeOnly: Boolean = false,
    home: DaddyHomeRepository? = null,
    allowedAtoms: Set<String>? = null,
): List<Tool> {
    val actor: UniverseActor =
        if (organizeOnly) {
            UniverseActor.Auto(assistant.id.toString(), "consolidation")
        } else {
            UniverseActor.Aire(assistant.id.toString())
        }
    return listOf(
        manageTool(assistant, repository, service, actor, organizeOnly, home),
        assignTool(assistant, service, actor, organizeOnly, home, allowedAtoms),
    )
}

private fun manageTool(
    assistant: Assistant,
    repository: MemoryGalaxyRepository,
    service: MemoryGalaxyService,
    actor: UniverseActor,
    organizeOnly: Boolean,
    home: DaddyHomeRepository?,
) =
    Tool(
        name = MemoryGalaxyToolNames.MANAGE,
        description =
        if (organizeOnly) {
            "List ACTIVE memory galaxies. Background consolidation may only add supported memberships and never creates galaxies."
        } else {
            "Manage InfoSET memory galaxies through the shared MemoryGalaxyService. Actions: list, create, update, delete (archive), restore, lock, unlock, resolve. Galaxy deletion is archival and reversible."
        },
        parameters = {
            InputSchema.Obj(
                properties =
                buildJsonObject {
                    put(
                        "action",
                        if (organizeOnly) {
                            enumSchema("list")
                        } else {
                            enumSchema("list", "create", "update", "delete", "restore", "lock", "unlock", "resolve")
                        },
                    )
                    put("galaxy_id", stringSchema("Galaxy id or a resolvable former name."))
                    put("name", stringSchema("Galaxy display name."))
                    put("description", stringSchema("Optional short galaxy description."))
                    put("color_key", stringSchema("Optional stable visual color key."))
                    put("form_hint", stringSchema("Optional structural form hint."))
                    put("reason", stringSchema("Reason for the operation. Required for Aire create/archive."))
                    put("lock_level", enumSchema("CONFIRM", "FIXED"))
                    put("expected_revision", integerSchema("Observed galaxy revision for optimistic concurrency."))
                    put("atom_ids", arraySchema("MemoryAtom ids to add when creating a galaxy."))
                    put("include_archived", booleanSchema())
                    put("include_review", booleanSchema())
                },
                required = listOf("action"),
            )
        },
        execute = { raw ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val args = raw.jsonObject
            val action = args.string("action")
            home?.requireCapability(
                if (action in setOf("list", "resolve")) DaddyCapability.MEMORY_READ else DaddyCapability.MEMORY_WRITE
            )
            service.ensureUniverseBootstrap(assistant.memoryId)
            galaxyToolOutput {
                when (action) {
                    "list" -> {
                        val all =
                            if (organizeOnly) {
                                repository.observe(assistant.memoryId).first()
                            } else {
                                repository.observeAll(assistant.memoryId).first().filter { galaxy ->
                                    when (galaxy.status) {
                                        "ACTIVE" -> true
                                        "REVIEW" -> args.boolean("include_review")
                                        "ARCHIVED" -> args.boolean("include_archived")
                                        else -> false
                                    }
                                }
                            }
                        buildJsonObject {
                            put("status", "ok")
                            put(
                                "galaxies",
                                buildJsonArray {
                                    for (galaxy in all) {
                                        add(
                                            buildJsonObject {
                                                put("id", galaxy.id)
                                                put("name", galaxy.name)
                                                galaxy.description?.let { put("description", it) }
                                                galaxy.colorKey?.let { put("color_key", it) }
                                                put("atom_count", galaxy.atomIds.size)
                                                put("status", galaxy.status)
                                                galaxy.seedKey?.let { put("seed_key", it) }
                                                put("lock", galaxy.lockLevel)
                                                put("revision", galaxy.revision)
                                                put(
                                                    "aliases",
                                                    JsonArray(
                                                        service.aliases(
                                                            assistant.memoryId,
                                                            galaxy.id
                                                        ).map(::JsonPrimitive)
                                                    ),
                                                )
                                            }
                                        )
                                    }
                                },
                            )
                        }
                    }

                    "create" -> {
                        check(!organizeOnly)
                        val receipt =
                            service.create(
                                library = assistant.memoryId,
                                actor = actor,
                                name = args.string("name"),
                                description = args.optionalString("description"),
                                colorKey = args.optionalString("color_key"),
                                formHint = args.optionalString("form_hint"),
                                atomIds = args.stringListOrEmpty("atom_ids"),
                                reason = args.optionalString("reason") ?: "explicit memory_galaxy_manage create",
                            )
                        receiptJson("created", receipt)
                    }

                    "update" -> {
                        check(!organizeOnly)
                        val id = args.string("galaxy_id")
                        val current =
                            when (val resolution = service.resolve(assistant.memoryId, id)) {
                                is GalaxyResolution.Resolved -> resolution.galaxy
                                is GalaxyResolution.Split -> error("split galaxy requires a child selection")
                            }
                        val expectedRevision =
                            args.int("expected_revision")
                                ?: error("expected_revision is required for update; list the galaxy first")
                        val receipt =
                            service.updateDetails(
                                library = assistant.memoryId,
                                actor = actor,
                                galaxyId = id,
                                name = args.optionalString("name") ?: current.name,
                                description =
                                if ("description" in
                                    args) {
                                    args.optionalString("description")
                                } else {
                                    current.description
                                },
                                colorKey =
                                if ("color_key" in args) args.optionalString("color_key") else current.colorKey,
                                expectedRevision = expectedRevision,
                                reason = args.optionalString("reason"),
                            )
                        receiptJson("updated", receipt)
                    }

                    "delete" -> {
                        check(!organizeOnly)
                        val receipt =
                            service.archive(
                                library = assistant.memoryId,
                                actor = actor,
                                galaxyId = args.string("galaxy_id"),
                                expectedRevision = args.int("expected_revision"),
                                reason = args.optionalString("reason"),
                            )
                        receiptJson(
                            "archived",
                            receipt,
                            message = "已归档，可恢复；星系不会被物理删除",
                        )
                    }

                    "restore" -> {
                        check(!organizeOnly)
                        receiptJson(
                            "restored",
                            service.restore(
                                library = assistant.memoryId,
                                actor = actor,
                                galaxyId = args.string("galaxy_id"),
                                expectedRevision = args.int("expected_revision"),
                                reason = args.optionalString("reason"),
                            ),
                        )
                    }

                    "lock" -> {
                        check(!organizeOnly)
                        receiptJson(
                            "locked",
                            service.lock(
                                library = assistant.memoryId,
                                actor = actor,
                                galaxyId = args.string("galaxy_id"),
                                level = args.string("lock_level"),
                                expectedRevision = args.int("expected_revision"),
                                note = args.optionalString("reason"),
                            ),
                        )
                    }

                    "unlock" -> {
                        check(!organizeOnly)
                        receiptJson(
                            "unlocked",
                            service.unlock(
                                library = assistant.memoryId,
                                actor = actor,
                                galaxyId = args.string("galaxy_id"),
                                expectedRevision = args.int("expected_revision"),
                                note = args.optionalString("reason"),
                            ),
                        )
                    }

                    "resolve" -> {
                        check(!organizeOnly)
                        when (val resolution = service.resolve(assistant.memoryId, args.string("galaxy_id"))) {
                            is GalaxyResolution.Resolved ->
                                buildJsonObject {
                                    put("status", "resolved")
                                    put("galaxy_id", resolution.galaxy.id)
                                    put("galaxy_status", resolution.galaxy.status)
                                    resolution.resolvedFrom?.let { put("resolved_from", it) }
                                    put("revision", resolution.galaxy.revision)
                                }

                            is GalaxyResolution.Split ->
                                buildJsonObject {
                                    put("status", "split")
                                    put("galaxy_id", resolution.source.id)
                                    put("children", JsonArray(resolution.children.map { JsonPrimitive(it.id) }))
                                }
                        }
                    }

                    else -> error("Unsupported galaxy action")
                }
            }
        },
    )

private fun assignTool(
    assistant: Assistant,
    service: MemoryGalaxyService,
    actor: UniverseActor,
    organizeOnly: Boolean,
    home: DaddyHomeRepository?,
    allowedAtoms: Set<String>?,
) =
    Tool(
        name = MemoryGalaxyToolNames.ASSIGN,
        description =
        if (organizeOnly) {
            "Add supported memberships to existing ACTIVE galaxies. Existing memberships are preserved; REVIEW and archived galaxies are unavailable."
        } else {
            "Maintain one or many MemoryAtom galaxy memberships. mode=replace/add/remove; legacy atom_id + galaxy_ids remains supported. One atom may belong to many galaxies and at most one ACTIVE membership is ANCHOR."
        },
        parameters = {
            InputSchema.Obj(
                properties =
                buildJsonObject {
                    put("atom_id", stringSchema("Legacy single MemoryAtom id."))
                    put("atom_ids", arraySchema("MemoryAtom ids, maximum 500."))
                    put("galaxy_ids", arraySchema("Galaxy ids."))
                    put("mode", enumSchema("replace", "add", "remove"))
                    put("anchor_galaxy_id", stringSchema("Optional ACTIVE anchor galaxy id."))
                    put("reason", stringSchema("Evidence or reason for the assignment."))
                },
            )
        },
        execute = { raw ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            home?.requireCapability(DaddyCapability.MEMORY_WRITE)
            val args = raw.jsonObject
            service.ensureUniverseBootstrap(assistant.memoryId)
            val atomIds =
                (args.stringListOrEmpty("atom_ids") + listOfNotNull(args.optionalString("atom_id")))
                    .distinct()
            require(atomIds.isNotEmpty() && atomIds.size <= 500) { "atom_ids must contain 1..500 ids" }
            require(allowedAtoms == null || allowedAtoms.containsAll(atomIds)) { "只能整理当前批次的原子" }
            val galaxyIds = args.stringListOrEmpty("galaxy_ids").distinct()
            val mode = args.optionalString("mode") ?: if (organizeOnly) "add" else "replace"
            if (organizeOnly) require(mode == "add") { "background organization may only add memberships" }
            val anchor = args.optionalString("anchor_galaxy_id")
            if (anchor != null) require(anchor in galaxyIds) { "anchor_galaxy_id must be in galaxy_ids" }
            galaxyToolOutput {
                val receipts = mutableListOf<String>()
                val resolvedFrom = linkedSetOf<String>()
                when (mode) {
                    "replace" -> {
                        for (atomId in atomIds) {
                            val receipt =
                                service.setMemberships(
                                    library = assistant.memoryId,
                                    actor = actor,
                                    atomId = atomId,
                                    galaxyIds = galaxyIds,
                                    anchorId = anchor,
                                    reason = args.optionalString("reason"),
                                )
                            receipts += receipt.changeId
                            receipt.resolvedFrom?.let { resolvedFrom += it }
                        }
                    }

                    "add" -> {
                        for (galaxyId in galaxyIds) {
                            val receipt =
                                service.assign(
                                    library = assistant.memoryId,
                                    actor = actor,
                                    atomIds = atomIds,
                                    galaxyId = galaxyId,
                                    anchor = galaxyId == anchor,
                                    reason = args.optionalString("reason"),
                                )
                            receipts += receipt.changeId
                            receipt.resolvedFrom?.let { resolvedFrom += it }
                        }
                    }

                    "remove" -> {
                        for (galaxyId in galaxyIds) {
                            val receipt =
                                service.unassign(
                                    library = assistant.memoryId,
                                    actor = actor,
                                    atomIds = atomIds,
                                    galaxyId = galaxyId,
                                    reason = args.optionalString("reason"),
                                )
                            receipts += receipt.changeId
                            receipt.resolvedFrom?.let { resolvedFrom += it }
                        }
                    }

                    else -> error("Unsupported assign mode")
                }
                buildJsonObject {
                    put("status", "assigned")
                    put("mode", mode)
                    put("atom_ids", JsonArray(atomIds.map(::JsonPrimitive)))
                    put("galaxy_ids", JsonArray(galaxyIds.map(::JsonPrimitive)))
                    anchor?.let { put("anchor_galaxy_id", it) }
                    put("change_ids", JsonArray(receipts.filter(String::isNotEmpty).map(::JsonPrimitive)))
                    resolvedFrom.firstOrNull()?.let { put("resolved_from", it) }
                    if (resolvedFrom.size > 1) {
                        put("resolved_from_ids", JsonArray(resolvedFrom.map(::JsonPrimitive)))
                    }
                }
            }
        },
    )

private suspend fun galaxyToolOutput(block: suspend () -> JsonObject): List<UIMessagePart> {
    val result =
        try {
            block()
        } catch (error: StaleRevision) {
            buildJsonObject {
                put("status", "stale")
                put("galaxy_id", error.galaxyId)
                put("current_revision", error.currentRevision)
            }
        } catch (error: NeedsUserConfirmation) {
            buildJsonObject {
                put("status", "needs_user")
                put("proposal_id", error.proposalId)
            }
        } catch (error: ReviewRequiresUser) {
            buildJsonObject {
                put("status", "review_requires_user")
                put("galaxy_id", error.galaxyId)
            }
        } catch (error: LockedByUser) {
            buildJsonObject {
                put("status", "locked_by_user")
                put("galaxy_id", error.galaxyId)
            }
        } catch (error: ActorNotAllowed) {
            buildJsonObject {
                put("status", "actor_not_allowed")
                put("operation", error.operation.name)
            }
        }
    return listOf(galaxyToolText(result))
}

private fun receiptJson(
    status: String,
    receipt: me.rerere.rikkahub.data.memory.universe.ChangeReceipt,
    message: String? = null,
) =
    buildJsonObject {
        put("status", status)
        put("change_id", receipt.changeId)
        receipt.galaxyId?.let { put("galaxy_id", it) }
        receipt.revision?.let { put("revision", it) }
        receipt.resolvedFrom?.let { put("resolved_from", it) }
        receipt.proposalId?.let { put("proposal_id", it) }
        message?.let { put("message", it) }
    }

private fun JsonObject.string(key: String): String =
    optionalString(key) ?: error("$key is required")

private fun JsonObject.optionalString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

private fun JsonObject.stringListOrEmpty(key: String): List<String> =
    (get(key) as? JsonArray)?.mapNotNull {
        (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
    }.orEmpty()

private fun JsonObject.boolean(key: String): Boolean =
    (get(key) as? JsonPrimitive)?.booleanOrNull ?: false

private fun JsonObject.int(key: String): Int? =
    (get(key) as? JsonPrimitive)?.intOrNull

private fun stringSchema(description: String) =
    buildJsonObject {
        put("type", "string")
        put("description", description)
    }

private fun integerSchema(description: String) =
    buildJsonObject {
        put("type", "integer")
        put("description", description)
    }

private fun booleanSchema() =
    buildJsonObject {
        put("type", "boolean")
    }

private fun arraySchema(description: String) =
    buildJsonObject {
        put("type", "array")
        put("description", description)
        put("items", stringSchema("id"))
    }

private fun enumSchema(vararg values: String) =
    buildJsonObject {
        put("type", "string")
        put("enum", JsonArray(values.map(::JsonPrimitive)))
    }
