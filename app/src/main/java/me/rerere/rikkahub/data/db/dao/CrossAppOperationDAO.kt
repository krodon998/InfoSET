package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.CrossAppConfirmationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationAttemptEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationEntity
import me.rerere.rikkahub.data.db.entity.CrossAppOperationResultEntity
import me.rerere.rikkahub.data.db.entity.HomeMaintenanceIncidentEntity

@Dao
interface CrossAppOperationDAO {
    @Insert
    suspend fun insertOperation(operation: CrossAppOperationEntity)

    @Insert
    suspend fun insertConfirmations(confirmations: List<CrossAppConfirmationEntity>)

    @Transaction
    suspend fun createOperation(
        operation: CrossAppOperationEntity,
        confirmations: List<CrossAppConfirmationEntity>,
    ) {
        insertOperation(operation)
        if (confirmations.isNotEmpty()) insertConfirmations(confirmations)
    }

    @Query("SELECT * FROM cross_app_operation WHERE id = :id LIMIT 1")
    suspend fun getOperation(id: String): CrossAppOperationEntity?

    @Query("SELECT * FROM cross_app_operation ORDER BY created_at DESC, id DESC")
    fun observeOperations(): Flow<List<CrossAppOperationEntity>>

    @Query(
        "SELECT * FROM cross_app_operation WHERE actor_id = :actorId " +
            "ORDER BY created_at DESC, id DESC"
    )
    suspend fun getActorOperations(actorId: String): List<CrossAppOperationEntity>

    @Query(
        "UPDATE cross_app_operation SET status = :status, attempt_count = :attemptCount, " +
            "failure_reason = :failureReason, updated_at = :updatedAt, completed_at = :completedAt " +
            "WHERE id = :operationId"
    )
    suspend fun updateOperationState(
        operationId: String,
        status: String,
        attemptCount: Int,
        failureReason: String?,
        updatedAt: Long,
        completedAt: Long?,
    ): Int

    @Query(
        "UPDATE cross_app_operation SET status = 'PENDING', max_attempts = max_attempts + 1, " +
            "failure_reason = NULL, updated_at = :updatedAt, completed_at = NULL " +
            "WHERE id = :operationId AND status = 'FAILED' AND attempt_count = max_attempts"
    )
    suspend fun prepareRecoveryRetry(operationId: String, updatedAt: Long): Int

    @Query(
        "UPDATE cross_app_operation SET status = 'RUNNING', updated_at = :updatedAt " +
            "WHERE id = :operationId AND status = 'PENDING' AND attempt_count = :expectedAttemptCount"
    )
    suspend fun claimPendingOperation(
        operationId: String,
        expectedAttemptCount: Int,
        updatedAt: Long,
    ): Int

    @Upsert
    suspend fun upsertAttempt(attempt: CrossAppOperationAttemptEntity)

    @Query(
        "SELECT * FROM cross_app_operation_attempt WHERE operation_id = :operationId " +
            "ORDER BY attempt_number"
    )
    suspend fun getAttempts(operationId: String): List<CrossAppOperationAttemptEntity>

    @Query(
        "SELECT * FROM cross_app_confirmation WHERE operation_id = :operationId ORDER BY step_key"
    )
    suspend fun getConfirmations(operationId: String): List<CrossAppConfirmationEntity>

    @Query("""
        SELECT COUNT(DISTINCT c.operation_id) FROM cross_app_confirmation c
        JOIN cross_app_operation o ON o.id = c.operation_id
        WHERE c.status = 'PENDING' AND o.status = 'WAITING_CONFIRMATION'
    """)
    fun observeWaitingForHumanCount(): Flow<Int>

    @Query("SELECT * FROM cross_app_confirmation ORDER BY requested_at DESC, operation_id, step_key")
    fun observeConfirmations(): Flow<List<CrossAppConfirmationEntity>>

    @Query(
        "UPDATE cross_app_confirmation SET status = :status, decided_at = :decidedAt, " +
            "decided_by_actor_id = :decidedByActorId WHERE operation_id = :operationId " +
            "AND step_key = :stepKey AND status = 'PENDING'"
    )
    suspend fun decideConfirmation(
        operationId: String,
        stepKey: String,
        status: String,
        decidedAt: Long,
        decidedByActorId: String,
    ): Int

    @Upsert
    suspend fun upsertResult(result: CrossAppOperationResultEntity)

    @Query("SELECT * FROM cross_app_operation_result WHERE operation_id = :operationId LIMIT 1")
    suspend fun getResult(operationId: String): CrossAppOperationResultEntity?

    @Query(
        "UPDATE cross_app_operation_result SET consumed_at = :consumedAt WHERE operation_id = :operationId " +
            "AND origin_app_id = :originAppId AND consumed_at IS NULL"
    )
    suspend fun claimResult(operationId: String, originAppId: String, consumedAt: Long): Int

    @Transaction
    suspend fun consumeResult(
        operationId: String,
        originAppId: String,
        consumedAt: Long,
    ): CrossAppOperationResultEntity? {
        if (claimResult(operationId, originAppId, consumedAt) != 1) return null
        return getResult(operationId)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIncident(incident: HomeMaintenanceIncidentEntity): Long

    @Query("SELECT * FROM home_maintenance_incident ORDER BY created_at DESC, id DESC")
    fun observeIncidents(): Flow<List<HomeMaintenanceIncidentEntity>>

    @Query(
        "SELECT * FROM home_maintenance_incident WHERE actor_id = :actorId " +
            "ORDER BY created_at DESC, id DESC"
    )
    suspend fun getActorIncidents(actorId: String): List<HomeMaintenanceIncidentEntity>

    @Query(
        "SELECT * FROM home_maintenance_incident WHERE status = 'OPEN' " +
            "ORDER BY created_at, id"
    )
    suspend fun getOpenIncidents(): List<HomeMaintenanceIncidentEntity>

    @Query("SELECT * FROM home_maintenance_incident WHERE operation_id = :operationId LIMIT 1")
    suspend fun getIncident(operationId: String): HomeMaintenanceIncidentEntity?

    @Query("SELECT * FROM home_maintenance_incident WHERE id = :incidentId LIMIT 1")
    suspend fun getIncidentById(incidentId: String): HomeMaintenanceIncidentEntity?

    @Query(
        "UPDATE home_maintenance_incident SET diagnostic_status = :diagnosticStatus, " +
            "diagnostic_reason = :diagnosticReason, diagnosed_at = :diagnosedAt, updated_at = :diagnosedAt " +
            "WHERE id = :incidentId AND status = 'OPEN'"
    )
    suspend fun recordIncidentDiagnostic(
        incidentId: String,
        diagnosticStatus: String,
        diagnosticReason: String,
        diagnosedAt: Long,
    ): Int

    @Query(
        "UPDATE home_maintenance_incident SET recovery_attempt_count = 1, " +
            "recovery_attempted_at = :attemptedAt, updated_at = :attemptedAt " +
            "WHERE id = :incidentId AND status = 'OPEN' AND diagnostic_status = 'STILL_PRESENT' " +
            "AND recovery_attempt_count = 0"
    )
    suspend fun claimIncidentRecovery(incidentId: String, attemptedAt: Long): Int

    @Query(
        "UPDATE home_maintenance_incident SET status = 'NEEDS_VERIFICATION', updated_at = :updatedAt, " +
            "resolved_at = NULL WHERE id = :incidentId AND status = 'OPEN'"
    )
    suspend fun markIncidentNeedsVerification(incidentId: String, updatedAt: Long): Int

    @Query(
        "UPDATE home_maintenance_incident SET status = :status, updated_at = :updatedAt, " +
            "resolved_at = :resolvedAt WHERE id = :incidentId AND status = 'NEEDS_VERIFICATION'"
    )
    suspend fun verifyIncident(
        incidentId: String,
        status: String,
        updatedAt: Long,
        resolvedAt: Long,
    ): Int

    @Query(
        "UPDATE home_maintenance_incident SET status = :status, updated_at = :updatedAt, " +
            "resolved_at = :resolvedAt WHERE id = :incidentId AND status = 'OPEN'"
    )
    suspend fun finishIncident(
        incidentId: String,
        status: String,
        updatedAt: Long,
        resolvedAt: Long?,
    ): Int
}
