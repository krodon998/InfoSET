package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.repository.CrossAppConfirmationStatuses
import me.rerere.rikkahub.data.repository.CrossAppAttemptTriggers
import me.rerere.rikkahub.data.repository.CrossAppIncidentDiagnosis
import me.rerere.rikkahub.data.repository.CrossAppOperationHandler
import me.rerere.rikkahub.data.repository.CrossAppOperationHandlerRegistry
import me.rerere.rikkahub.data.repository.CrossAppOperationPlan
import me.rerere.rikkahub.data.repository.CrossAppOperationRepository
import me.rerere.rikkahub.data.repository.CrossAppOperationRequest
import me.rerere.rikkahub.data.repository.CrossAppOperationStatuses
import me.rerere.rikkahub.data.repository.CrossAppOperationStep
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.MoveObjectReferenceOperationHandler
import me.rerere.rikkahub.data.repository.MaintenanceDiagnosticStatuses
import me.rerere.rikkahub.data.repository.MaintenanceIncidentStatuses
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.data.repository.ObjectSourceResolverRegistry
import me.rerere.rikkahub.data.repository.OperationRiskLevel
import me.rerere.rikkahub.data.repository.sourceRef
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CrossAppOperationDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var references: ObjectReferenceRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        references = ObjectReferenceRepository(
            database.objectReferenceDao(),
            ObjectSourceResolverRegistry(emptyList()),
        )
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun safeFailureRollsBackAndRetriesOnceUnderSameOperationId() = runBlocking {
        var executions = 0
        val repository = operationRepository(
            handler("retry_once") {
                listOf(
                    linkStep("calendar"),
                    CrossAppOperationStep(
                        key = "transient",
                        targetAppId = "infoset.wallet",
                        riskLevel = OperationRiskLevel.REVERSIBLE_LOW,
                        execute = {
                            executions++
                            if (executions == 1) error("temporary")
                        },
                    ),
                )
            }
        )

        val snapshot = repository.submit(request("retry_once"), ACTOR)

        assertEquals(CrossAppOperationStatuses.SUCCEEDED, snapshot.operation.status)
        assertEquals(2, snapshot.operation.attemptCount)
        assertEquals(2, database.crossAppOperationDao().getAttempts(snapshot.operation.id).size)
        assertEquals(1, database.objectReferenceDao().observeAllEdges().first().size)
        assertNull(snapshot.incident)
        assertEquals(
            snapshot.operation.id,
            repository.consumeOriginResult(snapshot.operation.id, ORIGIN_APP, ACTOR)?.operationId,
        )
        assertNull(repository.consumeOriginResult(snapshot.operation.id, ORIGIN_APP, ACTOR))
    }

    @Test
    fun finalFailureRollsBackAllDatabaseStepsAndCreatesOneIncident() = runBlocking {
        val repository = operationRepository(
            handler("always_fail") {
                listOf(
                    linkStep("calendar"),
                    CrossAppOperationStep(
                        key = "fail",
                        targetAppId = "infoset.wallet",
                        riskLevel = OperationRiskLevel.REVERSIBLE_LOW,
                        execute = { error("persistent") },
                    ),
                )
            }
        )

        val snapshot = repository.submit(request("always_fail"), ACTOR)

        assertEquals(CrossAppOperationStatuses.FAILED, snapshot.operation.status)
        assertEquals(2, snapshot.operation.attemptCount)
        assertTrue(database.objectReferenceDao().observeAllEdges().first().isEmpty())
        assertEquals(snapshot.operation.id, snapshot.incident?.operationId)
        assertEquals(1, database.crossAppOperationDao().getActorIncidents(ACTOR).size)
        assertEquals("FAILED", snapshot.result?.outcome)
    }

    @Test
    fun eachHighRiskStepNeedsHumanConfirmationAndNeverAutoRetries() = runBlocking {
        var executions = 0
        val repository = operationRepository(
            handler("high_risk") {
                listOf(
                    CrossAppOperationStep(
                        key = "delete_wallet_entry",
                        targetAppId = "infoset.wallet",
                        riskLevel = OperationRiskLevel.IRREVERSIBLE,
                        execute = { executions++ },
                    ),
                    CrossAppOperationStep(
                        key = "delete_calendar_entry",
                        targetAppId = "infoset.calendar",
                        riskLevel = OperationRiskLevel.IRREVERSIBLE,
                        execute = {
                            executions++
                            error("delete failed")
                        },
                    ),
                )
            }
        )

        val waiting = repository.submit(request("high_risk"), ACTOR)
        assertEquals(CrossAppOperationStatuses.WAITING_CONFIRMATION, waiting.operation.status)
        val keys = listOf(
            "delete_wallet_entry::irreversible-confirm-1",
            "delete_wallet_entry::irreversible-confirm-2",
            "delete_calendar_entry::irreversible-confirm-1",
            "delete_calendar_entry::irreversible-confirm-2",
        )
        assertEquals(keys.toSet(), waiting.confirmations.map { it.stepKey }.toSet())
        assertEquals(1, repository.observeWaitingForHumanCount().first())
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.decideConfirmation(waiting.operation.id, keys.first(), true, ACTOR) }
        }
        for (key in keys.dropLast(1)) {
            val pending = repository.decideConfirmation(waiting.operation.id, key, true, INFOSET_USER_ACTOR_ID)
            assertEquals(CrossAppOperationStatuses.WAITING_CONFIRMATION, pending.operation.status)
            assertEquals(0, executions)
            assertEquals(1, repository.observeWaitingForHumanCount().first())
        }
        val failed = repository.decideConfirmation(waiting.operation.id, keys.last(), true, INFOSET_USER_ACTOR_ID)

        assertEquals(CrossAppOperationStatuses.FAILED, failed.operation.status)
        assertEquals(1, failed.operation.attemptCount)
        assertEquals(2, executions)
        assertEquals(0, repository.observeWaitingForHumanCount().first())
        assertTrue(failed.confirmations.all { it.status == CrossAppConfirmationStatuses.APPROVED })
    }

    @Test
    fun denialEndsOperationWithoutMaintenanceIncident() = runBlocking {
        val repository = operationRepository(
            handler("deny") {
                listOf(
                    CrossAppOperationStep(
                        key = "permanent_delete",
                        targetAppId = "infoset.now",
                        riskLevel = OperationRiskLevel.IRREVERSIBLE,
                        execute = { error("must not run") },
                    )
                )
            }
        )
        val waiting = repository.submit(request("deny"), ACTOR)
        val denied = repository.decideConfirmation(
            waiting.operation.id,
            "permanent_delete::irreversible-confirm-1",
            false,
            INFOSET_USER_ACTOR_ID,
        )

        assertEquals(CrossAppOperationStatuses.DENIED, denied.operation.status)
        assertEquals("DENIED", denied.result?.outcome)
        assertEquals(0, repository.observeWaitingForHumanCount().first())
        assertNull(denied.incident)
    }

    @Test
    fun restoredSafeIncidentIsDiagnosedAndRetriedExactlyOnce() = runBlocking {
        var recoverable = false
        val repository = operationRepository(
            handler(
                actionKey = "restore_safe",
                diagnosis = {
                    CrossAppIncidentDiagnosis(
                        MaintenanceDiagnosticStatuses.STILL_PRESENT,
                        "target still needs repair",
                    )
                },
            ) {
                listOf(
                    CrossAppOperationStep(
                        key = "repair",
                        targetAppId = "infoset.calendar",
                        riskLevel = OperationRiskLevel.REVERSIBLE_LOW,
                        execute = { check(recoverable) { "environment unavailable" } },
                    )
                )
            }
        )
        val failed = repository.submit(request("restore_safe"), ACTOR)
        assertEquals(CrossAppOperationStatuses.FAILED, failed.operation.status)

        recoverable = true
        val first = repository.reconcileRestoredIncidents(now = 3_000)
        val second = repository.reconcileRestoredIncidents(now = 4_000)

        assertEquals(1, first.diagnosed)
        assertEquals(1, first.retried)
        assertEquals(1, first.repaired)
        assertEquals(0, second.diagnosed)
        val incident = requireNotNull(database.crossAppOperationDao().getIncident(failed.operation.id))
        assertEquals(MaintenanceIncidentStatuses.NEEDS_VERIFICATION, incident.status)
        val verified = repository.verifyIncidentResolved(incident.id, now = 5_000)
        assertEquals(MaintenanceIncidentStatuses.RESOLVED_REPAIRED, verified.status)
        assertEquals(MaintenanceDiagnosticStatuses.STILL_PRESENT, incident.diagnosticStatus)
        assertEquals(1, incident.recoveryAttemptCount)
        val attempts = database.crossAppOperationDao().getAttempts(failed.operation.id)
        assertEquals(3, attempts.size)
        assertEquals(CrossAppAttemptTriggers.RESTORE_RECOVERY, attempts.last().trigger)
    }

    @Test
    fun restoredIncidentThatNoLongerReproducesClosesWithoutExecution() = runBlocking {
        var executions = 0
        val repository = operationRepository(
            handler(
                actionKey = "gone_after_restore",
                diagnosis = {
                    CrossAppIncidentDiagnosis(
                        MaintenanceDiagnosticStatuses.NOT_REPRODUCED,
                        "new environment is healthy",
                    )
                },
            ) {
                listOf(
                    CrossAppOperationStep(
                        key = "fail",
                        targetAppId = "infoset.now",
                        riskLevel = OperationRiskLevel.REVERSIBLE_LOW,
                        execute = {
                            executions++
                            error("old environment failure")
                        },
                    )
                )
            }
        )
        val failed = repository.submit(request("gone_after_restore"), ACTOR)
        assertEquals(2, executions)

        val result = repository.reconcileRestoredIncidents(now = 3_000)

        assertEquals(1, result.notReproduced)
        assertEquals(0, result.retried)
        assertEquals(2, executions)
        val incident = requireNotNull(database.crossAppOperationDao().getIncident(failed.operation.id))
        assertEquals(MaintenanceIncidentStatuses.NEEDS_VERIFICATION, incident.status)
        val verified = repository.verifyIncidentResolved(incident.id, now = 5_000)
        assertEquals(MaintenanceIncidentStatuses.RESOLVED_NOT_REPRODUCED, verified.status)
        assertEquals(0, incident.recoveryAttemptCount)
    }

    @Test
    fun restoredHighRiskIncidentRemainsManualAndIsNeverRetried() = runBlocking {
        var executions = 0
        val repository = operationRepository(
            handler(
                actionKey = "unsafe_restore",
                diagnosis = {
                    CrossAppIncidentDiagnosis(
                        MaintenanceDiagnosticStatuses.STILL_PRESENT,
                        "unsafe fault remains",
                    )
                },
            ) {
                listOf(
                    CrossAppOperationStep(
                        key = "irreversible",
                        targetAppId = "infoset.wallet",
                        riskLevel = OperationRiskLevel.IRREVERSIBLE,
                        execute = {
                            executions++
                            error("unsafe failure")
                        },
                    )
                )
            }
        )
        val waiting = repository.submit(request("unsafe_restore"), ACTOR)
        val first = repository.decideConfirmation(waiting.operation.id, "irreversible::irreversible-confirm-1",
            true, INFOSET_USER_ACTOR_ID)
        assertEquals(CrossAppOperationStatuses.WAITING_CONFIRMATION, first.operation.status)
        assertEquals(0, executions)
        val failed = repository.decideConfirmation(
            waiting.operation.id,
            "irreversible::irreversible-confirm-2",
            true,
            INFOSET_USER_ACTOR_ID,
        )

        val result = repository.reconcileRestoredIncidents(now = 3_000)

        assertEquals(1, executions)
        assertEquals(0, result.retried)
        assertEquals(1, result.needsManual)
        val incident = requireNotNull(database.crossAppOperationDao().getIncident(failed.operation.id))
        assertEquals(MaintenanceIncidentStatuses.NEEDS_MANUAL, incident.status)
        assertEquals(0, incident.recoveryAttemptCount)
    }

    @Test
    fun maintenanceReconcileAndVerificationAreActorScoped() = runBlocking {
        val other = "assistant:other"
        val repository = operationRepository(
            handler(
                actionKey = "actor_scoped_failure",
                diagnosis = {
                    CrossAppIncidentDiagnosis(
                        MaintenanceDiagnosticStatuses.NOT_REPRODUCED,
                        "healthy after restore",
                    )
                },
            ) {
                listOf(
                    CrossAppOperationStep(
                        key = "fail",
                        targetAppId = "infoset.now",
                        riskLevel = OperationRiskLevel.REVERSIBLE_LOW,
                        execute = { error("synthetic") },
                    )
                )
            }
        )
        val mine = repository.submit(request("actor_scoped_failure"), ACTOR)
        val theirs = repository.submit(
            CrossAppOperationRequest(
                actorId = other,
                originAppId = ORIGIN_APP,
                originObjectType = "cart",
                originObjectId = "other-cart",
                actionKey = "actor_scoped_failure",
                payloadJson = "{}",
            ),
            other,
        )

        val result = repository.reconcileRestoredIncidents(actorId = ACTOR, now = 3_000)
        assertEquals(1, result.diagnosed)
        val mineIncident = requireNotNull(database.crossAppOperationDao().getIncident(mine.operation.id))
        val theirIncident = requireNotNull(database.crossAppOperationDao().getIncident(theirs.operation.id))
        assertEquals(MaintenanceIncidentStatuses.NEEDS_VERIFICATION, mineIncident.status)
        assertEquals(MaintenanceIncidentStatuses.OPEN, theirIncident.status)
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.verifyIncidentResolved(theirIncident.id, requestingActorId = ACTOR, now = 4_000)
            }
        }
        val verified = repository.verifyIncidentResolved(
            mineIncident.id,
            requestingActorId = ACTOR,
            now = 5_000,
        )
        assertEquals(MaintenanceIncidentStatuses.RESOLVED_NOT_REPRODUCED, verified.status)
    }

    @Test
    fun referenceMoveHandlerMovesOnlyTheEdgeAndResultBelongsToOrigin() = runBlocking {
        val source = ObjectRef("infoset.now", "post", "post-1")
        val old = references.link(
            ownerActorId = ACTOR,
            ownerAppId = "infoset.calendar",
            ownerObjectType = "event",
            ownerObjectId = "event-1",
            slotKey = "attachment:0",
            source = source,
            requestingActorId = ACTOR,
        )
        val repository = operationRepository(MoveObjectReferenceOperationHandler(references))
        val payload = buildJsonObject {
            put("edge_id", old.id)
            put("target_owner_app_id", "infoset.diary")
            put("target_owner_object_type", "entry")
            put("target_owner_object_id", "entry-1")
            put("target_slot_key", "attachment:2")
        }

        val snapshot = repository.submit(
            request(MoveObjectReferenceOperationHandler.ACTION_KEY, payload.toString()),
            ACTOR,
        )

        assertEquals(CrossAppOperationStatuses.SUCCEEDED, snapshot.operation.status)
        val moved = database.objectReferenceDao().observeAllEdges().first().single()
        assertEquals("infoset.diary", moved.ownerAppId)
        assertEquals(source.stableKey, moved.sourceRef().stableKey)
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.consumeOriginResult(snapshot.operation.id, "infoset.other", ACTOR)
            }
        }
        Unit
    }

    private fun operationRepository(vararg handlers: CrossAppOperationHandler) =
        CrossAppOperationRepository(
            database = database,
            dao = database.crossAppOperationDao(),
            handlers = CrossAppOperationHandlerRegistry(handlers.toList()),
        )

    private fun handler(
        actionKey: String,
        diagnosis: suspend () -> CrossAppIncidentDiagnosis = {
            CrossAppIncidentDiagnosis(
                MaintenanceDiagnosticStatuses.BLOCKED,
                "diagnostic unavailable",
            )
        },
        steps: suspend () -> List<CrossAppOperationStep>,
    ) = object : CrossAppOperationHandler {
        override val actionKey = actionKey

        override suspend fun plan(request: CrossAppOperationRequest) = CrossAppOperationPlan(
            title = actionKey,
            successMessage = "done",
            steps = steps(),
        )

        override suspend fun diagnose(request: CrossAppOperationRequest) = diagnosis()
    }

    private fun linkStep(ownerAppId: String) = CrossAppOperationStep(
        key = "link_$ownerAppId",
        targetAppId = "infoset.$ownerAppId",
        riskLevel = OperationRiskLevel.REVERSIBLE_LOW,
        execute = {
            references.link(
                ownerActorId = ACTOR,
                ownerAppId = "infoset.$ownerAppId",
                ownerObjectType = "item",
                ownerObjectId = "item-1",
                slotKey = "attachment:0",
                source = ObjectRef("infoset.now", "post", "post-1"),
                requestingActorId = ACTOR,
            )
        },
    )

    private fun request(actionKey: String, payloadJson: String = "{}") = CrossAppOperationRequest(
        actorId = ACTOR,
        originAppId = ORIGIN_APP,
        originObjectType = "cart",
        originObjectId = "cart-1",
        actionKey = actionKey,
        payloadJson = payloadJson,
    )

    companion object {
        private const val ACTOR = "assistant:aire"
        private const val ORIGIN_APP = "infoset.shopping"
    }
}
