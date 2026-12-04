package me.rerere.rikkahub.data.ai.tools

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
import me.rerere.rikkahub.data.repository.ActivityCategory
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.MaintenanceIncidentStatuses

fun buildHabitatMaintenanceTools(
    actorId: String,
    repository: CrossAppOperationRepository,
    home: DaddyHomeRepository,
): List<Tool> = listOf(
    Tool(
        name = "infoset_habitat_maintenance",
        description = "Inspect Aire's Habitat maintenance queue, diagnose/retry safe incidents once, and explicitly verify a repaired or non-reproduced incident before it is resolved.",
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            listOf("list", "diagnose_pending", "verify_resolved").forEach { add(JsonPrimitive(it)) }
                        })
                    })
                    put("incident_id", buildJsonObject { put("type", "string") })
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            home.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = args.jsonObject
            val action = obj["action"]?.jsonPrimitive?.contentOrNull
            val output = when (action) {
                "list" -> {
                    val rows = repository.listActorIncidents(actorId)
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("status", "ok")
                        put("incidents", buildJsonArray {
                            rows.forEach { row ->
                                add(buildJsonObject {
                                    put("incident_id", row.id)
                                    put("operation_id", row.operationId)
                                    put("origin_app_id", row.originAppId)
                                    put("reason_code", row.reasonCode)
                                    put("status", row.status)
                                    row.diagnosticStatus?.let { put("diagnostic_status", it) }
                                    put("recovery_attempt_count", row.recoveryAttemptCount)
                                    put("updated_at", row.updatedAt)
                                })
                            }
                        })
                    }.toString()))
                }
                "diagnose_pending" -> {
                    val result = repository.reconcileRestoredIncidents(actorId = actorId)
                    if (home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) {
                        runCatching {
                            home.recordInstantActivity(
                                category = ActivityCategory.SYSTEM,
                                title = "检查栖所故障",
                                summary = "诊断 " + result.diagnosed + " 项，受控重试 " + result.retried + " 项",
                                executionSource = "INFOSET_TOOL",
                            )
                        }
                    }
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("status", "diagnosed")
                        put("diagnosed", result.diagnosed)
                        put("retried", result.retried)
                        put("needs_manual", result.needsManual)
                    }.toString()))
                }
                "verify_resolved" -> {
                    val id = obj["incident_id"]?.jsonPrimitive?.contentOrNull?.trim()
                        ?.takeIf { it.isNotEmpty() } ?: error("incident_id is required")
                    val resolved = repository.verifyIncidentResolved(id, requestingActorId = actorId)
                    if (home.hasCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)) {
                        runCatching {
                            home.recordInstantActivity(
                                category = ActivityCategory.SYSTEM,
                                title = "复核栖所故障",
                                summary = resolved.status,
                                executionSource = "INFOSET_TOOL",
                                relatedKind = "HOME_MAINTENANCE_INCIDENT",
                                relatedRef = resolved.id,
                            )
                        }
                    }
                    check(
                        resolved.status == MaintenanceIncidentStatuses.RESOLVED_REPAIRED ||
                            resolved.status == MaintenanceIncidentStatuses.RESOLVED_NOT_REPRODUCED
                    )
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("status", "verified")
                        put("incident_id", resolved.id)
                        put("result", resolved.status)
                    }.toString()))
                }
                else -> error("Unsupported maintenance action")
            }
            if (action != "list") {
                home.recordAudit(
                    action = "HABITAT_MAINTENANCE_" + action.orEmpty().uppercase(),
                    capability = DaddyCapability.TOOL_EXECUTE,
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
            }
            output
        },
    )
)
