package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.universe.ActorNotAllowed
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.NeedsUserConfirmation
import me.rerere.rikkahub.data.memory.universe.PendingGalaxyOperation
import me.rerere.rikkahub.data.memory.universe.StaleRevision
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalysisRunner
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.rikkahub.utils.JsonInstant

const val MEMORY_UNIVERSE_PROPOSALS_TOOL = "memory_universe_proposals"

fun memoryUniverseProposalsTool(
    assistant: Assistant,
    database: AppDatabase,
    service: MemoryGalaxyService,
    runner: UniverseAnalysisRunner,
    home: DaddyHomeRepository? = null,
): Tool =
    Tool(
        name = MEMORY_UNIVERSE_PROPOSALS_TOOL,
        description =
            "Inspect and decide Memory Universe structural proposals, or run a dry analysis. " +
                "Actions: list, accept, reject, analyze. Analyze is dry-run and never writes proposals or galaxy structure.",
        parameters = {
            InputSchema.Obj(
                properties =
                    buildJsonObject {
                        put("action", enumSchema("list", "accept", "reject", "analyze"))
                        put("proposal_id", stringSchema("Proposal id for accept/reject."))
                        put("note", stringSchema("Required rejection note."))
                    },
                required = listOf("action"),
            )
        },
        execute = { raw ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val args = raw.jsonObject
            val action = args.string("action")
            home?.requireCapability(
                if (action in setOf("list", "analyze")) {
                    DaddyCapability.MEMORY_READ
                } else {
                    DaddyCapability.MEMORY_WRITE
                }
            )
            if (action != "analyze") {
                service.ensureUniverseBootstrap(assistant.memoryId)
            }
            val output =
                when (action) {
                    "list" ->
                        buildJsonObject {
                            put("status", "ok")
                            put(
                                "proposals",
                                buildJsonArray {
                                    database.memoryUniverseDao()
                                        .proposalsByStatus(assistant.memoryId, "PENDING")
                                        .forEach { add(proposalJson(it)) }
                                },
                            )
                        }

                    "analyze" -> {
                        val analysis = runner.analyzeDryRun(assistant.memoryId)
                        buildJsonObject {
                            put("status", "dry_run")
                            put("metrics", JsonInstant.encodeToJsonElement(
                                me.rerere.rikkahub.data.memory.universe.analyzer.UniverseAnalysisMetrics.serializer(),
                                analysis.metrics,
                            ))
                            put(
                                "candidate_clusters",
                                buildJsonArray {
                                    analysis.nebulae.forEach { nebula ->
                                        add(
                                            buildJsonObject {
                                                put("fingerprint", nebula.fingerprint)
                                                put("member_ids", JsonArray(nebula.memberIds.map(::JsonPrimitive)))
                                                put("runs_observed", nebula.runsObserved)
                                                put("first_seen_at", nebula.firstSeenAt)
                                                put("last_seen_at", nebula.lastSeenAt)
                                                put("reason", nebula.reason)
                                                put(
                                                    "metrics",
                                                    JsonInstant.encodeToJsonElement(
                                                        me.rerere.rikkahub.data.memory.universe.analyzer.ClusterMetrics.serializer(),
                                                        nebula.metrics,
                                                    ),
                                                )
                                            }
                                        )
                                    }
                                },
                            )
                            put(
                                "proposal_candidates",
                                buildJsonArray {
                                    analysis.proposals.forEach { proposal ->
                                        add(
                                            buildJsonObject {
                                                put("kind", proposal.kind.name)
                                                put("fingerprint", proposal.fingerprint)
                                                put("score", proposal.score)
                                                put("runs_observed", proposal.runsObserved)
                                                put("first_seen_at", proposal.firstSeenAt)
                                                put("last_seen_at", proposal.lastSeenAt)
                                                put("target_ids", targetIdsJson(proposal.payload.sourceIds, proposal.payload.targetId))
                                                put(
                                                    "basis",
                                                    JsonInstant.encodeToJsonElement(
                                                        me.rerere.rikkahub.data.memory.universe.analyzer.UniverseProposalBasis.serializer(),
                                                        proposal.basis,
                                                    ),
                                                )
                                            }
                                        )
                                    }
                                },
                            )
                        }
                    }

                    "accept" -> {
                        val proposalId = args.string("proposal_id")
                        val before = database.memoryUniverseDao().proposal(proposalId)
                        when {
                            before == null || before.memoryId != assistant.memoryId ->
                                buildJsonObject { put("status", "not_found") }
                            before.status != "PENDING" ->
                                buildJsonObject {
                                    put("status", "already_decided")
                                    put("proposal_id", proposalId)
                                    put("current_status", before.status)
                                }
                            else ->
                                proposalAction {
                                    val receipt =
                                        service.acceptProposal(
                                            library = assistant.memoryId,
                                            actor = UniverseActor.Aire(assistant.id.toString()),
                                            proposalId = proposalId,
                                        )
                                    buildJsonObject {
                                        put("status", "accepted")
                                        put("proposal_id", proposalId)
                                        put("change_id", receipt.changeId)
                                        receipt.galaxyId?.let { put("galaxy_id", it) }
                                    }
                                }
                        }
                    }

                    "reject" -> {
                        val proposalId = args.string("proposal_id")
                        val note = args.string("note")
                        require(note.isNotBlank()) { "note is required for Aire rejection" }
                        val before = database.memoryUniverseDao().proposal(proposalId)
                        when {
                            before == null || before.memoryId != assistant.memoryId ->
                                buildJsonObject { put("status", "not_found") }
                            before.status != "PENDING" ->
                                buildJsonObject {
                                    put("status", "already_decided")
                                    put("proposal_id", proposalId)
                                    put("current_status", before.status)
                                }
                            else ->
                                proposalAction {
                                    val receipt =
                                        service.rejectProposal(
                                            library = assistant.memoryId,
                                            actor = UniverseActor.Aire(assistant.id.toString()),
                                            proposalId = proposalId,
                                            note = note,
                                        )
                                    buildJsonObject {
                                        put("status", "rejected")
                                        put("proposal_id", proposalId)
                                        put("change_id", receipt.changeId)
                                    }
                                }
                        }
                    }

                    else -> error("unsupported action")
                }
            listOf(UIMessagePart.Text(output.toString()))
        },
    )

private suspend fun proposalAction(block: suspend () -> JsonObject): JsonObject =
    try {
        block()
    } catch (error: NeedsUserConfirmation) {
        buildJsonObject {
            put("status", "needs_user")
            put("proposal_id", error.proposalId)
        }
    } catch (error: StaleRevision) {
        buildJsonObject {
            put("status", "stale")
            put("galaxy_id", error.galaxyId)
            put("current_revision", error.currentRevision)
        }
    } catch (error: ActorNotAllowed) {
        buildJsonObject {
            put("status", "actor_not_allowed")
            put("operation", error.operation.name)
        }
    } catch (_: IllegalArgumentException) {
        buildJsonObject { put("status", "already_decided") }
    }

private fun proposalJson(
    proposal: me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity,
): JsonObject {
    val operation =
        runCatching {
            JsonInstant.decodeFromString<PendingGalaxyOperation>(proposal.payloadJson)
        }.getOrNull()
    val basis =
        runCatching { JsonInstant.parseToJsonElement(proposal.basisJson) }.getOrNull()
            ?: JsonPrimitive(proposal.basisJson)
    return buildJsonObject {
        put("proposal_id", proposal.id)
        put("kind", proposal.kind)
        put("score", proposal.score)
        put("runs_observed", proposal.runsObserved)
        put("first_seen_at", proposal.firstSeenAt)
        put("last_seen_at", proposal.lastSeenAt)
        proposal.expiresAt?.let { put("expires_at", it) }
        put("status", proposal.status)
        put("basis", basis)
        put("target_ids", targetIdsJson(operation?.sourceIds.orEmpty(), operation?.targetId))
        operation?.oldAtomId?.let { put("old_atom_id", it) }
        operation?.newAtomId?.let { put("new_atom_id", it) }
    }
}

private fun targetIdsJson(sourceIds: List<String>, targetId: String?) =
    JsonArray((sourceIds + listOfNotNull(targetId)).distinct().sorted().map(::JsonPrimitive))

private fun JsonObject.string(key: String): String =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        ?: error("$key is required")

private fun stringSchema(description: String) =
    buildJsonObject {
        put("type", "string")
        put("description", description)
    }

private fun enumSchema(vararg values: String) =
    buildJsonObject {
        put("type", "string")
        put("enum", buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
    }
