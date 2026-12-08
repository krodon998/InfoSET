package me.rerere.rikkahub.data.ai.tools

import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.memory.universe.GalaxyResolution
import me.rerere.rikkahub.data.memory.universe.GalaxySplitGroup
import me.rerere.rikkahub.data.memory.universe.LockedByUser
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.NeedsUserConfirmation
import me.rerere.rikkahub.data.memory.universe.NotFound
import me.rerere.rikkahub.data.memory.universe.ReviewRequiresUser
import me.rerere.rikkahub.data.memory.universe.StaleRevision
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.GalaxyTransferService
import me.rerere.rikkahub.data.repository.memoryId

internal fun galaxyTransferTool(
    assistant: Assistant,
    service: MemoryGalaxyService,
    legacy: GalaxyTransferService,
    home: DaddyHomeRepository,
) =
    Tool(
        name = "memory_galaxy_transfer",
        description =
            "Merge or split memory galaxies through MemoryGalaxyService and roll back new changes or old pre-P2 receipts. plan/recluster are retired; use memory_universe_proposals when available.",
        needsApproval = {
            it.jsonObject["action"]?.jsonPrimitive?.contentOrNull in setOf("merge", "split")
        },
        parameters = {
            InputSchema.Obj(
                buildJsonObject {
                    put(
                        "action",
                        buildJsonObject {
                            put("type", "string")
                            put(
                                "enum",
                                JsonArray(
                                    listOf("merge", "split", "plan", "recluster", "rollback")
                                        .map(::JsonPrimitive)
                                ),
                            )
                        },
                    )
                    for (key in listOf("source", "target", "newName", "receipt", "reason")) {
                        put(key, buildJsonObject { put("type", "string") })
                    }
                    put(
                        "atoms",
                        buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                        },
                    )
                    put("plan", buildJsonObject { put("type", "object") })
                },
                listOf("action"),
            )
        },
        execute = { raw ->
            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val args = raw.jsonObject
            val action = args["action"]?.jsonPrimitive?.content ?: error("action is required")
            home.requireCapability(
                if (action in setOf("plan", "recluster")) DaddyCapability.MEMORY_READ else DaddyCapability.MEMORY_WRITE
            )
            val actor = UniverseActor.Aire(assistant.id.toString())
            val result =
                try {
                    when (action) {
                        "plan", "recluster" ->
                            buildJsonObject {
                                put("status", "retired")
                                put("hint", "use memory_universe_proposals after it is available")
                            }

                        "merge" -> {
                            val source = args.requiredString("source")
                            val target = args.requiredString("target")
                            val receipt =
                                service.merge(
                                    library = assistant.memoryId,
                                    actor = actor,
                                    sourceIds = listOf(source),
                                    targetId = target,
                                    reason = args.optionalString("reason") ?: "explicit legacy transfer merge",
                                )
                            buildJsonObject {
                                put("status", "merged")
                                put("receipt", receipt.changeId)
                                put("target", receipt.galaxyId ?: target)
                                receipt.resolvedFrom?.let { put("resolved_from", it) }
                            }
                        }

                        "split" -> {
                            val source = args.requiredString("source")
                            val atomIds =
                                args["atoms"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet()
                                    ?: error("atoms is required")
                            require(atomIds.isNotEmpty()) { "atoms must not be empty" }
                            val existingTarget = args.optionalString("target")
                            val childId = existingTarget ?: UUID.randomUUID().toString()
                            val childName =
                                if (existingTarget != null) {
                                    when (val resolved = service.resolve(assistant.memoryId, existingTarget)) {
                                        is GalaxyResolution.Resolved -> resolved.galaxy.name
                                        is GalaxyResolution.Split -> error("target resolves to a split galaxy")
                                    }
                                } else {
                                    args.requiredString("newName")
                                }
                            val receipt =
                                service.split(
                                    library = assistant.memoryId,
                                    actor = actor,
                                    galaxyId = source,
                                    groups = listOf(GalaxySplitGroup(childName, atomIds, id = childId)),
                                    retireSource = false,
                                    reason = args.optionalString("reason") ?: "explicit legacy transfer split",
                                )
                            buildJsonObject {
                                put("status", "split")
                                put("receipt", receipt.changeId)
                                put("target", childId)
                                receipt.resolvedFrom?.let { put("resolved_from", it) }
                            }
                        }

                        "rollback" -> {
                            val receipt = args.requiredString("receipt")
                            try {
                                service.undo(
                                    library = assistant.memoryId,
                                    actor = actor,
                                    changeId = receipt,
                                )
                            } catch (_: NotFound) {
                                legacy.undo(assistant.memoryId, assistant.id.toString(), receipt)
                            }
                            buildJsonObject {
                                put("status", "rolled_back")
                                put("receipt", receipt)
                            }
                        }

                        else -> error("unsupported galaxy transfer action")
                    }
                } catch (error: StaleRevision) {
                    buildJsonObject {
                        put("status", "stale")
                        put("current_revision", error.currentRevision)
                    }
                } catch (error: NeedsUserConfirmation) {
                    buildJsonObject {
                        put("status", "needs_user")
                        put("proposal_id", error.proposalId)
                    }
                } catch (error: LockedByUser) {
                    buildJsonObject {
                        put("status", "locked_by_user")
                        put("galaxy_id", error.galaxyId)
                    }
                } catch (error: ReviewRequiresUser) {
                    buildJsonObject {
                        put("status", "review_requires_user")
                        put("galaxy_id", error.galaxyId)
                    }
                }
            listOf(UIMessagePart.Text(result.toString()))
        },
    )

private fun kotlinx.serialization.json.JsonObject.requiredString(key: String): String =
    optionalString(key) ?: error("$key is required")

private fun kotlinx.serialization.json.JsonObject.optionalString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
