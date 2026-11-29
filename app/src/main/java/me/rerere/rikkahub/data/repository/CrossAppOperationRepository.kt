package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.CrossAppOperationDAO
import me.rerere.rikkahub.data.db.entity.CrossAppConfirmationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationAttemptEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationResultEntity
import me.rerere.rikkahub.data.db.entity.HomeMaintenanceIncidentEntity
import me.rerere.rikkahub.utils.JsonInstant
import java.util.UUID

enum class OperationRiskLevel(
    val needsExplicitConfirmation: Boolean,
    val allowsAutomaticRetry: Boolean,
) {
    REVERSIBLE_LOW(needsExplicitConfirmation = false, allowsAutomaticRetry = true),
    REVERSIBLE_HIGH(needsExplicitConfirmation = true, allowsAutomaticRetry = false),
    IRREVERSIBLE(needsExplicitConfirmation = true, allowsAutomaticRetry = false),
}

object CrossAppOperationStatuses {
    const val WAITING_CONFIRMATION = "WAITING_CONFIRMATION"
    const val PENDING = "PENDING"
    const val RUNNING = "RUNNING"
    const val SUCCEEDED = "SUCCEEDED"
    const val FAILED = "FAILED"
    const val DENIED = "DENIED"
}

object CrossAppAttemptStatuses {
    const val RUNNING = "RUNNING"
    const val SUCCEEDED = "SUCCEEDED"
    const val FAILED = "FAILED"
}

object CrossAppConfirmationStatuses {
    const val PENDING = "PENDING"
    const val APPROVED = "APPROVED"
    const val DENIED = "DENIED"
}

object MaintenanceIncidentStatuses {
    const val OPEN = "OPEN"
}

data class CrossAppOperationRequest(
    val actorId: String,
    val originAppId: String,
    val originObjectType: String? = null,
    val originObjectId: String? = null,
    val actionKey: String,
    val payloadJson: String,
)

class CrossAppOperationStep(
    val key: String,
    val targetAppId: String,
    val riskLevel: OperationRiskLevel,
    val execute: suspend () -> Unit,
    val compensateAfterFailure: (suspend () -> Unit)? = null,
)

data class CrossAppOperationPlan(
    val title: String,
    val successMessage: String,
    val steps: List<CrossAppOperationStep>,
)

object CrossAppOperationPolicy {
    const val SAFE_MAX_ATTEMPTS = 2

    fun maxAttempts(steps: List<CrossAppOperationStep>): Int {
        require(steps.isNotEmpty())
        return if (steps.all { it.riskLevel.allowsAutomaticRetry }) SAFE_MAX_ATTEMPTS else 1
    }

    fun confirmationKeys(steps: List<CrossAppOperationStep>): Set<String> = steps
        .filter { it.riskLevel.needsExplicitConfirmation }
        .mapTo(linkedSetOf()) { it.key }
}

interface CrossAppOperationHandler {
    val actionKey: String

    suspend fun plan(request: CrossAppOperationRequest): CrossAppOperationPlan
}

class CrossAppOperationHandlerRegistry(handlers: List<CrossAppOperationHandler>) {
    private val handlers = handlers.associateBy(CrossAppOperationHandler::actionKey)

    fun require(actionKey: String): CrossAppOperationHandler =
        requireNotNull(handlers[actionKey]) { "Unsupported cross-app action: $actionKey" }
}

data class CrossAppOperationSnapshot(
    val operation: CrossAppOperationEntity,
    val confirmations: List<CrossAppConfirmationEntity>,
    val result: CrossAppOperationResultEntity?,
    val incident: HomeMaintenanceIncidentEntity?,
)

class CrossAppOperationRepository(
    private val database: AppDatabase,
    private val dao: CrossAppOperationDAO,
    private val handlers: CrossAppOperationHandlerRegistry,
) {
    fun observeOperations(): Flow<List<CrossAppOperationEntity>> = dao.observeOperations()

    fun observeIncidents(): Flow<List<HomeMaintenanceIncidentEntity>> = dao.observeIncidents()

    fun observeConfirmations(): Flow<List<CrossAppConfirmationEntity>> = dao.observeConfirmations()

    suspend fun listActorOperations(actorId: String): List<CrossAppOperationEntity> =
        dao.getActorOperations(actorId.required("actorId"))

    suspend fun listActorIncidents(actorId: String): List<HomeMaintenanceIncidentEntity> =
        dao.getActorIncidents(actorId.required("actorId"))

    suspend fun snapshot(operationId: String, requestingActorId: String): CrossAppOperationSnapshot {
        val operation = requireNotNull(dao.getOperation(operationId)) { "Operation not found" }
        requireActorAccess(operation.actorId, requestingActorId)
        return CrossAppOperationSnapshot(
            operation = operation,
            confirmations = dao.getConfirmations(operationId),
            result = dao.getResult(operationId),
            incident = dao.getIncident(operationId),
        )
    }

    suspend fun submit(
        request: CrossAppOperationRequest,
        requestingActorId: String,
        now: Long = System.currentTimeMillis(),
    ): CrossAppOperationSnapshot {
        requireActorAccess(request.actorId, requestingActorId)
        val normalized = request.normalized()
        val plan = handlers.require(normalized.actionKey).plan(normalized).validated()
        val operationId = UUID.randomUUID().toString()
        val confirmationSteps = plan.steps.filter { it.riskLevel.needsExplicitConfirmation }
        val maxAttempts = CrossAppOperationPolicy.maxAttempts(plan.steps)
        val operation = CrossAppOperationEntity(
            id = operationId,
            actorId = normalized.actorId,
            originAppId = normalized.originAppId,
            originObjectType = normalized.originObjectType,
            originObjectId = normalized.originObjectId,
            actionKey = normalized.actionKey,
            payloadJson = normalized.payloadJson,
            title = plan.title,
            status = if (confirmationSteps.isEmpty()) {
                CrossAppOperationStatuses.PENDING
            } else {
                CrossAppOperationStatuses.WAITING_CONFIRMATION
            },
            riskLevel = plan.steps.maxOf { it.riskLevel }.name,
            maxAttempts = maxAttempts,
            createdAt = now,
            updatedAt = now,
        )
        dao.createOperation(
            operation,
            confirmationSteps.map { step ->
                CrossAppConfirmationEntity(
                    operationId = operationId,
                    stepKey = step.key,
                    targetAppId = step.targetAppId,
                    riskLevel = step.riskLevel.name,
                    status = CrossAppConfirmationStatuses.PENDING,
                    requestedAt = now,
                )
            },
        )
        return if (confirmationSteps.isEmpty()) {
            execute(operationId, requestingActorId)
        } else {
            snapshot(operationId, requestingActorId)
        }
    }

    suspend fun decideConfirmation(
        operationId: String,
        stepKey: String,
        approved: Boolean,
        requestingActorId: String,
        now: Long = System.currentTimeMillis(),
    ): CrossAppOperationSnapshot {
        check(requestingActorId == INFOSET_USER_ACTOR_ID) {
            "Only the human user can decide a high-risk confirmation"
        }
        val operation = requireNotNull(dao.getOperation(operationId)) { "Operation not found" }
        check(operation.status == CrossAppOperationStatuses.WAITING_CONFIRMATION) {
            "Operation is not waiting for confirmation"
        }
        check(
            dao.decideConfirmation(
                operationId = operationId,
                stepKey = stepKey.required("stepKey"),
                status = if (approved) {
                    CrossAppConfirmationStatuses.APPROVED
                } else {
                    CrossAppConfirmationStatuses.DENIED
                },
                decidedAt = now,
                decidedByActorId = requestingActorId,
            ) == 1
        ) { "Confirmation not found or already decided" }

        val decisions = dao.getConfirmations(operationId)
        if (decisions.any { it.status == CrossAppConfirmationStatuses.DENIED }) {
            finishDenied(operation, now)
            return snapshot(operationId, requestingActorId)
        }
        if (decisions.all { it.status == CrossAppConfirmationStatuses.APPROVED }) {
            dao.updateOperationState(
                operationId = operationId,
                status = CrossAppOperationStatuses.PENDING,
                attemptCount = operation.attemptCount,
                failureReason = null,
                updatedAt = now,
                completedAt = null,
            )
            return execute(operationId, requestingActorId)
        }
        return snapshot(operationId, requestingActorId)
    }

    suspend fun execute(
        operationId: String,
        requestingActorId: String,
    ): CrossAppOperationSnapshot {
        var operation = requireNotNull(dao.getOperation(operationId)) { "Operation not found" }
        requireActorAccess(operation.actorId, requestingActorId)
        check(operation.status == CrossAppOperationStatuses.PENDING) {
            "Operation is not ready to execute"
        }
        val confirmations = dao.getConfirmations(operationId)
        check(confirmations.none { it.status == CrossAppConfirmationStatuses.PENDING }) {
            "Operation still needs confirmation"
        }
        check(confirmations.none { it.status == CrossAppConfirmationStatuses.DENIED }) {
            "Operation was denied"
        }

        val request = operation.toRequest()
        val plan = handlers.require(operation.actionKey).plan(request).validated()
        val requiredConfirmationKeys = CrossAppOperationPolicy.confirmationKeys(plan.steps)
        check(confirmations.map { it.stepKey }.toSet() == requiredConfirmationKeys) {
            "Operation plan changed after confirmation"
        }

        while (operation.attemptCount < operation.maxAttempts) {
            val attemptNumber = operation.attemptCount + 1
            val startedAt = System.currentTimeMillis()
            check(
                dao.claimPendingOperation(operationId, operation.attemptCount, startedAt) == 1
            ) { "Operation is already running or no longer pending" }
            dao.upsertAttempt(
                CrossAppOperationAttemptEntity(
                    operationId = operationId,
                    attemptNumber = attemptNumber,
                    status = CrossAppAttemptStatuses.RUNNING,
                    startedAt = startedAt,
                )
            )

            val enteredSteps = mutableListOf<CrossAppOperationStep>()
            val failure = try {
                database.withTransaction {
                    plan.steps.forEach { step ->
                        enteredSteps += step
                        step.execute()
                    }
                }
                null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                error
            }
            val finishedAt = System.currentTimeMillis()
            if (failure == null) {
                database.withTransaction {
                    dao.upsertAttempt(
                        CrossAppOperationAttemptEntity(
                            operationId,
                            attemptNumber,
                            CrossAppAttemptStatuses.SUCCEEDED,
                            startedAt = startedAt,
                            finishedAt = finishedAt,
                        )
                    )
                    dao.updateOperationState(
                        operationId,
                        CrossAppOperationStatuses.SUCCEEDED,
                        attemptNumber,
                        null,
                        finishedAt,
                        finishedAt,
                    )
                    dao.upsertResult(operation.result("SUCCEEDED", plan.successMessage, finishedAt))
                }
                return snapshot(operationId, requestingActorId)
            }

            var failureReason = failure.safeReason()
            enteredSteps.asReversed().forEach { step ->
                step.compensateAfterFailure?.let { compensate ->
                    runCatching { compensate() }.onFailure { compensationError ->
                        failureReason += "; compensation:${step.key}:${compensationError.safeReason()}"
                    }
                }
            }
            dao.upsertAttempt(
                CrossAppOperationAttemptEntity(
                    operationId,
                    attemptNumber,
                    CrossAppAttemptStatuses.FAILED,
                    failureReason,
                    startedAt,
                    finishedAt,
                )
            )
            operation = operation.copy(attemptCount = attemptNumber, updatedAt = finishedAt)
            if (attemptNumber < operation.maxAttempts) {
                dao.updateOperationState(
                    operationId,
                    CrossAppOperationStatuses.PENDING,
                    attemptNumber,
                    failureReason,
                    finishedAt,
                    null,
                )
                continue
            }
            finishFailed(operation, failureReason, finishedAt)
            return snapshot(operationId, requestingActorId)
        }
        error("Operation exhausted its attempts")
    }

    suspend fun consumeOriginResult(
        operationId: String,
        originAppId: String,
        requestingActorId: String,
        now: Long = System.currentTimeMillis(),
    ): CrossAppOperationResultEntity? {
        val operation = requireNotNull(dao.getOperation(operationId)) { "Operation not found" }
        requireActorAccess(operation.actorId, requestingActorId)
        check(operation.originAppId == originAppId) { "Result can only be consumed by its origin app" }
        return dao.consumeResult(operationId, originAppId, now)
    }

    private suspend fun finishDenied(operation: CrossAppOperationEntity, now: Long) {
        database.withTransaction {
            dao.updateOperationState(
                operation.id,
                CrossAppOperationStatuses.DENIED,
                operation.attemptCount,
                "DENIED_BY_USER",
                now,
                now,
            )
            dao.upsertResult(operation.result("DENIED", "操作已取消", now))
        }
    }

    private suspend fun finishFailed(
        operation: CrossAppOperationEntity,
        failureReason: String,
        now: Long,
    ) {
        database.withTransaction {
            dao.updateOperationState(
                operation.id,
                CrossAppOperationStatuses.FAILED,
                operation.attemptCount,
                failureReason,
                now,
                now,
            )
            dao.upsertResult(operation.result("FAILED", "操作失败，已进入 Aire 维修队列", now))
            dao.insertIncident(
                HomeMaintenanceIncidentEntity(
                    id = UUID.randomUUID().toString(),
                    operationId = operation.id,
                    actorId = operation.actorId,
                    originAppId = operation.originAppId,
                    reasonCode = failureReason.take(500),
                    status = MaintenanceIncidentStatuses.OPEN,
                    createdAt = now,
                    updatedAt = now,
                )
            )
        }
    }

    private fun CrossAppOperationEntity.result(
        outcome: String,
        message: String,
        now: Long,
    ) = CrossAppOperationResultEntity(
        operationId = id,
        originAppId = originAppId,
        originObjectType = originObjectType,
        originObjectId = originObjectId,
        outcome = outcome,
        message = message,
        createdAt = now,
    )

    private fun CrossAppOperationEntity.toRequest() = CrossAppOperationRequest(
        actorId = actorId,
        originAppId = originAppId,
        originObjectType = originObjectType,
        originObjectId = originObjectId,
        actionKey = actionKey,
        payloadJson = payloadJson,
    )

    private fun requireActorAccess(ownerActorId: String, requestingActorId: String) {
        check(
            requestingActorId == INFOSET_USER_ACTOR_ID ||
                requestingActorId.required("requestingActorId") == ownerActorId
        ) { "Actor cannot access another actor's operation" }
    }
}

class MoveObjectReferenceOperationHandler(
    private val references: ObjectReferenceRepository,
) : CrossAppOperationHandler {
    override val actionKey: String = ACTION_KEY

    override suspend fun plan(request: CrossAppOperationRequest): CrossAppOperationPlan {
        val payload = JsonInstant.parseToJsonElement(request.payloadJson).jsonObject
        val edgeId = payload.requiredString("edge_id")
        val oldEdge = requireNotNull(references.getEdge(edgeId, request.actorId)) {
            "Reference edge not found"
        }
        return CrossAppOperationPlan(
            title = "移动跨 App 引用",
            successMessage = "引用已移动",
            steps = listOf(
                CrossAppOperationStep(
                    key = "remove_source_slot",
                    targetAppId = oldEdge.ownerAppId,
                    riskLevel = OperationRiskLevel.REVERSIBLE_LOW,
                    execute = {
                        check(references.unlink(oldEdge.id, request.actorId)) {
                            "Reference edge disappeared before move"
                        }
                    },
                ),
                CrossAppOperationStep(
                    key = "create_target_slot",
                    targetAppId = payload.requiredString("target_owner_app_id"),
                    riskLevel = OperationRiskLevel.REVERSIBLE_LOW,
                    execute = {
                        references.link(
                            ownerActorId = oldEdge.ownerActorId,
                            ownerAppId = payload.requiredString("target_owner_app_id"),
                            ownerObjectType = payload.requiredString("target_owner_object_type"),
                            ownerObjectId = payload.requiredString("target_owner_object_id"),
                            slotKey = payload.requiredString("target_slot_key"),
                            source = oldEdge.sourceRef(),
                            requestingActorId = request.actorId,
                        )
                    },
                ),
            ),
        )
    }

    companion object {
        const val ACTION_KEY = "move_object_reference"
    }
}

private fun CrossAppOperationRequest.normalized() = copy(
    actorId = actorId.required("actorId"),
    originAppId = originAppId.required("originAppId"),
    originObjectType = originObjectType?.trim()?.takeIf(String::isNotEmpty),
    originObjectId = originObjectId?.trim()?.takeIf(String::isNotEmpty),
    actionKey = actionKey.required("actionKey"),
    payloadJson = payloadJson.required("payloadJson").also {
        check(JsonInstant.parseToJsonElement(it) is JsonObject) { "payloadJson must be an object" }
    },
)

private fun CrossAppOperationPlan.validated(): CrossAppOperationPlan = apply {
    require(title.isNotBlank()) { "Operation title must not be blank" }
    require(successMessage.isNotBlank()) { "Success message must not be blank" }
    require(steps.isNotEmpty()) { "Operation must have at least one step" }
    require(steps.map { it.key }.toSet().size == steps.size) { "Operation step keys must be unique" }
    steps.forEach {
        it.key.required("step.key")
        it.targetAppId.required("step.targetAppId")
    }
}

private fun JsonObject.requiredString(key: String): String =
    (get(key) as? JsonPrimitive)?.contentOrNull?.required(key) ?: error("$key is required")

private fun String.required(name: String): String = trim().also {
    require(it.isNotEmpty()) { "$name must not be blank" }
}

private fun Throwable.safeReason(): String =
    (message ?: this::class.simpleName ?: "unknown failure").take(500)
