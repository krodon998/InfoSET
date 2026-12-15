package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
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

object CrossAppAttemptTriggers {
    const val INITIAL = "INITIAL"
    const val RESTORE_RECOVERY = "RESTORE_RECOVERY"
}

object CrossAppRollbackStatuses {
    const val ROLLED_BACK = "ROLLED_BACK"
    const val PARTIAL = "PARTIAL"
}

object CrossAppConfirmationStatuses {
    const val PENDING = "PENDING"
    const val APPROVED = "APPROVED"
    const val DENIED = "DENIED"
}

object MaintenanceIncidentStatuses {
    const val OPEN = "OPEN"
    const val NEEDS_VERIFICATION = "NEEDS_VERIFICATION"
    const val RESOLVED_NOT_REPRODUCED = "RESOLVED_NOT_REPRODUCED"
    const val RESOLVED_REPAIRED = "RESOLVED_REPAIRED"
    const val NEEDS_MANUAL = "NEEDS_MANUAL"
}

object MaintenanceDiagnosticStatuses {
    const val STILL_PRESENT = "STILL_PRESENT"
    const val NOT_REPRODUCED = "NOT_REPRODUCED"
    const val BLOCKED = "BLOCKED"
}

data class CrossAppIncidentDiagnosis(
    val status: String,
    val reason: String,
)

data class CrossAppIncidentRecoveryResult(
    val diagnosed: Int,
    val notReproduced: Int,
    val retried: Int,
    val repaired: Int,
    val needsManual: Int,
)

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
    const val IRREVERSIBLE_CONFIRM_FIRST_SUFFIX = "::irreversible-confirm-1"
    const val IRREVERSIBLE_CONFIRM_SECOND_SUFFIX = "::irreversible-confirm-2"

    fun maxAttempts(steps: List<CrossAppOperationStep>): Int {
        require(steps.isNotEmpty())
        return if (steps.all { it.riskLevel.allowsAutomaticRetry }) SAFE_MAX_ATTEMPTS else 1
    }

    fun confirmationKeysForStep(step: CrossAppOperationStep): List<String> = when (step.riskLevel) {
        OperationRiskLevel.REVERSIBLE_LOW -> emptyList()
        OperationRiskLevel.REVERSIBLE_HIGH -> listOf(step.key)
        OperationRiskLevel.IRREVERSIBLE -> listOf(
            step.key + IRREVERSIBLE_CONFIRM_FIRST_SUFFIX,
            step.key + IRREVERSIBLE_CONFIRM_SECOND_SUFFIX,
        )
    }

    fun confirmationKeys(steps: List<CrossAppOperationStep>): Set<String> = steps
        .flatMap(::confirmationKeysForStep)
        .toCollection(linkedSetOf())

    /** Upgrade compatibility for operations created before irreversible actions required two approvals. */
    fun legacyConfirmationKeys(steps: List<CrossAppOperationStep>): Set<String> = steps
        .filter { it.riskLevel.needsExplicitConfirmation }
        .mapTo(linkedSetOf()) { it.key }
}

interface CrossAppOperationHandler {
    val actionKey: String

    suspend fun plan(request: CrossAppOperationRequest): CrossAppOperationPlan

    suspend fun diagnose(request: CrossAppOperationRequest): CrossAppIncidentDiagnosis =
        CrossAppIncidentDiagnosis(
            MaintenanceDiagnosticStatuses.BLOCKED,
            "Handler does not provide a recovery diagnostic",
        )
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

    fun observeWaitingForHumanCount(): Flow<Int> = dao.observeWaitingForHumanCount()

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
        val confirmationRequests = plan.steps.flatMap { step ->
            CrossAppOperationPolicy.confirmationKeysForStep(step).map { confirmationKey ->
                step to confirmationKey
            }
        }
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
            status = if (confirmationRequests.isEmpty()) {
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
            confirmationRequests.map { (step, confirmationKey) ->
                CrossAppConfirmationEntity(
                    operationId = operationId,
                    stepKey = confirmationKey,
                    targetAppId = step.targetAppId,
                    riskLevel = step.riskLevel.name,
                    status = CrossAppConfirmationStatuses.PENDING,
                    requestedAt = now,
                )
            },
        )
        return if (confirmationRequests.isEmpty()) {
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
        trigger: String = CrossAppAttemptTriggers.INITIAL,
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
        val actualConfirmationKeys = confirmations.map { it.stepKey }.toSet()
        val requiredConfirmationKeys = CrossAppOperationPolicy.confirmationKeys(plan.steps)
        val legacyConfirmationKeys = CrossAppOperationPolicy.legacyConfirmationKeys(plan.steps)
        check(actualConfirmationKeys == requiredConfirmationKeys || actualConfirmationKeys == legacyConfirmationKeys) {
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
                    trigger = trigger,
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
                            operationId = operationId,
                            attemptNumber = attemptNumber,
                            status = CrossAppAttemptStatuses.SUCCEEDED,
                            trigger = trigger,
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
            val rollbackFailures = mutableListOf<String>()
            enteredSteps.asReversed().forEach { step ->
                step.compensateAfterFailure?.let { compensate ->
                    runCatching { compensate() }.onFailure { compensationError ->
                        val detail = "compensation:${step.key}:${compensationError.safeReason()}"
                        rollbackFailures += detail
                        failureReason += "; $detail"
                    }
                }
            }
            dao.upsertAttempt(
                CrossAppOperationAttemptEntity(
                    operationId = operationId,
                    attemptNumber = attemptNumber,
                    status = CrossAppAttemptStatuses.FAILED,
                    trigger = trigger,
                    failureReason = failureReason,
                    rollbackStatus = if (rollbackFailures.isEmpty()) {
                        CrossAppRollbackStatuses.ROLLED_BACK
                    } else {
                        CrossAppRollbackStatuses.PARTIAL
                    },
                    rollbackDetail = rollbackFailures.takeIf { it.isNotEmpty() }?.joinToString("; "),
                    startedAt = startedAt,
                    finishedAt = finishedAt,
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

    suspend fun reconcileRestoredIncidents(
        actorId: String? = null,
        now: Long = System.currentTimeMillis(),
    ): CrossAppIncidentRecoveryResult {
        actorId?.let { require(it.isNotBlank()) { "actorId must not be blank" } }
        var diagnosed = 0
        var notReproduced = 0
        var retried = 0
        var repaired = 0
        var needsManual = 0
        dao.getOpenIncidents()
            .asSequence()
            .filter { actorId == null || it.actorId == actorId }
            .forEach { incident ->
            val operation = dao.getOperation(incident.operationId)
            val handler = operation?.let { runCatching { handlers.require(it.actionKey) }.getOrNull() }
            val request = operation?.toRequest()
            val diagnosis = if (handler == null || request == null) {
                CrossAppIncidentDiagnosis(
                    MaintenanceDiagnosticStatuses.BLOCKED,
                    "Operation or handler is unavailable in this environment",
                )
            } else {
                runCatching { handler.diagnose(request) }.getOrElse { error ->
                    CrossAppIncidentDiagnosis(
                        MaintenanceDiagnosticStatuses.BLOCKED,
                        error.safeReason(),
                    )
                }
            }
            check(
                diagnosis.status in setOf(
                    MaintenanceDiagnosticStatuses.STILL_PRESENT,
                    MaintenanceDiagnosticStatuses.NOT_REPRODUCED,
                    MaintenanceDiagnosticStatuses.BLOCKED,
                )
            ) { "Unsupported incident diagnostic status" }
            dao.recordIncidentDiagnostic(
                incident.id,
                diagnosis.status,
                diagnosis.reason.take(500),
                now,
            )
            diagnosed++
            when (diagnosis.status) {
                MaintenanceDiagnosticStatuses.NOT_REPRODUCED -> {
                    check(dao.markIncidentNeedsVerification(incident.id, now) == 1)
                    notReproduced++
                }
                MaintenanceDiagnosticStatuses.BLOCKED -> {
                    dao.finishIncident(
                        incident.id,
                        MaintenanceIncidentStatuses.NEEDS_MANUAL,
                        now,
                        null,
                    )
                    needsManual++
                }
                MaintenanceDiagnosticStatuses.STILL_PRESENT -> {
                    val safePlan = if (handler == null || request == null || operation == null) {
                        null
                    } else {
                        runCatching { handler.plan(request).validated() }.getOrNull()
                    }
                    val canRetry = operation?.let { candidate ->
                        candidate.status == CrossAppOperationStatuses.FAILED &&
                            candidate.riskLevel == OperationRiskLevel.REVERSIBLE_LOW.name &&
                            safePlan?.let { plan ->
                                plan.steps.all { it.riskLevel.allowsAutomaticRetry } &&
                                    CrossAppOperationPolicy.confirmationKeys(plan.steps).isEmpty()
                            } == true &&
                            dao.getConfirmations(candidate.id).none {
                                it.status != CrossAppConfirmationStatuses.APPROVED
                            }
                    } == true
                    if (!canRetry) {
                        dao.finishIncident(
                            incident.id,
                            MaintenanceIncidentStatuses.NEEDS_MANUAL,
                            now,
                            null,
                        )
                        needsManual++
                    } else {
                        val recoveryOperation = requireNotNull(operation)
                        if (dao.claimIncidentRecovery(incident.id, now) != 1 ||
                            dao.prepareRecoveryRetry(recoveryOperation.id, now) != 1
                        ) {
                            dao.finishIncident(
                                incident.id,
                                MaintenanceIncidentStatuses.NEEDS_MANUAL,
                                now,
                                null,
                            )
                            needsManual++
                        } else {
                            retried++
                            val recovered = runCatching {
                                execute(
                                    recoveryOperation.id,
                                    recoveryOperation.actorId,
                                    CrossAppAttemptTriggers.RESTORE_RECOVERY,
                                )
                            }.getOrNull()
                            val finishedAt = System.currentTimeMillis()
                            if (recovered?.operation?.status == CrossAppOperationStatuses.SUCCEEDED) {
                                check(dao.markIncidentNeedsVerification(incident.id, finishedAt) == 1)
                                repaired++
                            } else {
                                dao.finishIncident(
                                    incident.id,
                                    MaintenanceIncidentStatuses.NEEDS_MANUAL,
                                    finishedAt,
                                    null,
                                )
                                needsManual++
                            }
                        }
                    }
                }
            }
        }
        return CrossAppIncidentRecoveryResult(
            diagnosed = diagnosed,
            notReproduced = notReproduced,
            retried = retried,
            repaired = repaired,
            needsManual = needsManual,
        )
    }

    suspend fun verifyIncidentResolved(
        incidentId: String,
        requestingActorId: String? = null,
        now: Long = System.currentTimeMillis(),
    ): HomeMaintenanceIncidentEntity {
        val incident = requireNotNull(dao.getIncidentById(incidentId)) { "Incident not found" }
        requestingActorId?.let {
            requireActorAccess(incident.actorId, it)
        }
        check(incident.status == MaintenanceIncidentStatuses.NEEDS_VERIFICATION) {
            "Incident is not waiting for verification"
        }
        val finalStatus = when (incident.diagnosticStatus) {
            MaintenanceDiagnosticStatuses.NOT_REPRODUCED ->
                MaintenanceIncidentStatuses.RESOLVED_NOT_REPRODUCED
            MaintenanceDiagnosticStatuses.STILL_PRESENT -> {
                val operation = requireNotNull(dao.getOperation(incident.operationId)) { "Operation not found" }
                check(incident.recoveryAttemptCount == 1 && operation.status == CrossAppOperationStatuses.SUCCEEDED) {
                    "Repair has not succeeded"
                }
                MaintenanceIncidentStatuses.RESOLVED_REPAIRED
            }
            else -> error("Incident has no verifiable result")
        }
        check(dao.verifyIncident(incidentId, finalStatus, now, now) == 1) {
            "Incident changed before verification"
        }
        return requireNotNull(dao.getIncidentById(incidentId))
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

    override suspend fun diagnose(request: CrossAppOperationRequest): CrossAppIncidentDiagnosis {
        val payload = JsonInstant.parseToJsonElement(request.payloadJson).jsonObject
        val edgeId = payload.requiredString("edge_id")
        return if (references.getEdge(edgeId, request.actorId) == null) {
            CrossAppIncidentDiagnosis(
                MaintenanceDiagnosticStatuses.NOT_REPRODUCED,
                "Source edge is no longer present",
            )
        } else {
            CrossAppIncidentDiagnosis(
                MaintenanceDiagnosticStatuses.STILL_PRESENT,
                "Source edge still requires the recorded move",
            )
        }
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
