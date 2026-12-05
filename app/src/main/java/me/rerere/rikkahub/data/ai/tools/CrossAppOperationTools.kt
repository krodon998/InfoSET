package me.rerere.rikkahub.data.ai.tools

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
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.CrossAppOperationRequest
import me.rerere.rikkahub.data.repository.MoveObjectReferenceOperationHandler

object CrossAppOperationToolNames {
    const val MANAGE = "infoset_cross_app_operation"
}

fun buildCrossAppOperationTools(
    assistant: Assistant,
    repository: CrossAppOperationRepository,
    home: DaddyHomeRepository? = null,
): List<Tool> = listOf(
    Tool(
        name = CrossAppOperationToolNames.MANAGE,
        description = """
            Run or inspect durable cross-app operations owned by you. move_reference atomically moves one
            stable object-reference edge to another InfoSET app slot under one operation_id. Safe reversible
            failures roll back and retry once; final failures create one Aire maintenance incident and one
            result for the origin app. Restored incident status includes the new-environment diagnostic and
            its at-most-once safe recovery attempt. This tool cannot approve high-risk confirmations.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", enumSchema("move_reference", "status", "list", "incidents"))
                    put("operation_id", stringSchema("Existing operation id for status."))
                    put("origin_app_id", stringSchema("App where the user initiated the operation."))
                    put("origin_object_type", stringSchema("Optional origin object type."))
                    put("origin_object_id", stringSchema("Optional origin object id."))
                    put("edge_id", stringSchema("Reference edge to move."))
                    put("target_owner_app_id", stringSchema("Destination owner app id."))
                    put("target_owner_object_type", stringSchema("Destination owner object type."))
                    put("target_owner_object_id", stringSchema("Destination owner object id."))
                    put("target_slot_key", stringSchema("Destination stable slot key."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = args.jsonObject
            val action = obj.requiredString("action")
            val actorId = assistant.id.toString()
            val output = when (action) {
                "move_reference" -> {
                    val snapshot = repository.submit(
                        request = CrossAppOperationRequest(
                            actorId = actorId,
                            originAppId = obj.requiredString("origin_app_id"),
                            originObjectType = obj.optionalString("origin_object_type"),
                            originObjectId = obj.optionalString("origin_object_id"),
                            actionKey = MoveObjectReferenceOperationHandler.ACTION_KEY,
                            payloadJson = buildJsonObject {
                                put("edge_id", obj.requiredString("edge_id"))
                                put("target_owner_app_id", obj.requiredString("target_owner_app_id"))
                                put("target_owner_object_type", obj.requiredString("target_owner_object_type"))
                                put("target_owner_object_id", obj.requiredString("target_owner_object_id"))
                                put("target_slot_key", obj.requiredString("target_slot_key"))
                            }.toString(),
                        ),
                        requestingActorId = actorId,
                    )
                    val presentedResult = snapshot.result?.let {
                        repository.consumeOriginResult(
                            operationId = snapshot.operation.id,
                            originAppId = snapshot.operation.originAppId,
                            requestingActorId = actorId,
                        )
                    }
                    snapshot.toJson(presentedResult?.message)
                }
                "status" -> {
                    val snapshot = repository.snapshot(
                        operationId = obj.requiredString("operation_id"),
                        requestingActorId = actorId,
                    )
                    val presentedResult = snapshot.result?.let {
                        repository.consumeOriginResult(
                            operationId = snapshot.operation.id,
                            originAppId = snapshot.operation.originAppId,
                            requestingActorId = actorId,
                        )
                    }
                    snapshot.toJson(presentedResult?.message)
                }
                "list" -> buildJsonObject {
                    put("status", "listed")
                    put("operations", buildJsonArray {
                        repository.listActorOperations(actorId).forEach { operation ->
                            add(buildJsonObject {
                                put("operation_id", operation.id)
                                put("action_key", operation.actionKey)
                                put("status", operation.status.lowercase())
                                put("attempt_count", operation.attemptCount)
                            })
                        }
                    })
                }
                "incidents" -> buildJsonObject {
                    put("status", "listed")
                    put("incidents", buildJsonArray {
                        repository.listActorIncidents(actorId).forEach { incident ->
                            add(buildJsonObject {
                                put("incident_id", incident.id)
                                put("operation_id", incident.operationId)
                                put("status", incident.status.lowercase())
                                put("reason_code", incident.reasonCode)
                                incident.diagnosticStatus?.let { put("diagnostic_status", it.lowercase()) }
                                incident.diagnosticReason?.let { put("diagnostic_reason", it) }
                                incident.diagnosedAt?.let { put("diagnosed_at", it) }
                                put("recovery_attempt_count", incident.recoveryAttemptCount)
                                incident.recoveryAttemptedAt?.let { put("recovery_attempted_at", it) }
                                incident.resolvedAt?.let { put("resolved_at", it) }
                            })
                        }
                    })
                }
                else -> error("Unsupported cross-app operation action")
            }
            if (action == "move_reference") {
                home?.recordAudit(
                    action = "CROSS_APP_MOVE_REFERENCE",
                    capability = DaddyCapability.TOOL_EXECUTE,
                    sourceRef = actorId,
                    targetRef = output["operation_id"]?.jsonPrimitive?.contentOrNull,
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
            }
            listOf(UIMessagePart.Text(output.toString()))
        },
    )
)

private fun me.rerere.rikkahub.data.repository.CrossAppOperationSnapshot.toJson(
    presentedResultMessage: String?,
) = buildJsonObject {
    put("operation_id", operation.id)
    put("status", operation.status.lowercase())
    put("attempt_count", operation.attemptCount)
    put("max_attempts", operation.maxAttempts)
    put("risk_level", operation.riskLevel.lowercase())
    result?.let {
        put("outcome", it.outcome.lowercase())
        presentedResultMessage?.let { message -> put("message", message) }
    }
    incident?.let { put("maintenance_incident_id", it.id) }
    put("pending_confirmations", confirmations.count { it.status == "PENDING" })
}

private fun JsonObject.requiredString(key: String): String =
    optionalString(key) ?: error("$key is required")

private fun JsonObject.optionalString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun enumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}
