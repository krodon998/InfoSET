package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

@Entity(
    tableName = "cross_app_operation",
    primaryKeys = ["id"],
    indices = [
        Index(value = ["actor_id", "created_at"]),
        Index(value = ["status", "updated_at"]),
        Index(value = ["origin_app_id", "origin_object_type", "origin_object_id"]),
    ],
)
data class CrossAppOperationEntity(
    val id: String,
    @ColumnInfo("actor_id") val actorId: String,
    @ColumnInfo("origin_app_id") val originAppId: String,
    @ColumnInfo("origin_object_type") val originObjectType: String? = null,
    @ColumnInfo("origin_object_id") val originObjectId: String? = null,
    @ColumnInfo("action_key") val actionKey: String,
    @ColumnInfo("payload_json") val payloadJson: String,
    val title: String,
    val status: String,
    @ColumnInfo("risk_level") val riskLevel: String,
    @ColumnInfo("max_attempts") val maxAttempts: Int,
    @ColumnInfo("attempt_count") val attemptCount: Int = 0,
    @ColumnInfo("failure_reason") val failureReason: String? = null,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
    @ColumnInfo("completed_at") val completedAt: Long? = null,
)

@Entity(
    tableName = "cross_app_operation_attempt",
    primaryKeys = ["operation_id", "attempt_number"],
    foreignKeys = [
        ForeignKey(
            entity = CrossAppOperationEntity::class,
            parentColumns = ["id"],
            childColumns = ["operation_id"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index(value = ["operation_id"]), Index(value = ["status", "started_at"])],
)
data class CrossAppOperationAttemptEntity(
    @ColumnInfo("operation_id") val operationId: String,
    @ColumnInfo("attempt_number") val attemptNumber: Int,
    val status: String,
    @ColumnInfo(name = "trigger", defaultValue = "'INITIAL'") val trigger: String = "INITIAL",
    @ColumnInfo("failure_reason") val failureReason: String? = null,
    @ColumnInfo("rollback_status") val rollbackStatus: String? = null,
    @ColumnInfo("rollback_detail") val rollbackDetail: String? = null,
    @ColumnInfo("started_at") val startedAt: Long,
    @ColumnInfo("finished_at") val finishedAt: Long? = null,
)

@Entity(
    tableName = "cross_app_confirmation",
    primaryKeys = ["operation_id", "step_key"],
    foreignKeys = [
        ForeignKey(
            entity = CrossAppOperationEntity::class,
            parentColumns = ["id"],
            childColumns = ["operation_id"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index(value = ["operation_id"]), Index(value = ["status", "requested_at"])],
)
data class CrossAppConfirmationEntity(
    @ColumnInfo("operation_id") val operationId: String,
    @ColumnInfo("step_key") val stepKey: String,
    @ColumnInfo("target_app_id") val targetAppId: String,
    @ColumnInfo("risk_level") val riskLevel: String,
    val status: String,
    @ColumnInfo("requested_at") val requestedAt: Long,
    @ColumnInfo("decided_at") val decidedAt: Long? = null,
    @ColumnInfo("decided_by_actor_id") val decidedByActorId: String? = null,
)

@Entity(
    tableName = "cross_app_operation_result",
    primaryKeys = ["operation_id"],
    foreignKeys = [
        ForeignKey(
            entity = CrossAppOperationEntity::class,
            parentColumns = ["id"],
            childColumns = ["operation_id"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index(value = ["origin_app_id", "consumed_at"])],
)
data class CrossAppOperationResultEntity(
    @ColumnInfo("operation_id") val operationId: String,
    @ColumnInfo("origin_app_id") val originAppId: String,
    @ColumnInfo("origin_object_type") val originObjectType: String? = null,
    @ColumnInfo("origin_object_id") val originObjectId: String? = null,
    val outcome: String,
    val message: String,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("consumed_at") val consumedAt: Long? = null,
)

@Entity(
    tableName = "home_maintenance_incident",
    primaryKeys = ["id"],
    foreignKeys = [
        ForeignKey(
            entity = CrossAppOperationEntity::class,
            parentColumns = ["id"],
            childColumns = ["operation_id"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [
        Index(value = ["operation_id"], unique = true),
        Index(value = ["status", "created_at"]),
        Index(value = ["actor_id", "created_at"]),
    ],
)
data class HomeMaintenanceIncidentEntity(
    val id: String,
    @ColumnInfo("operation_id") val operationId: String,
    @ColumnInfo("actor_id") val actorId: String,
    @ColumnInfo("origin_app_id") val originAppId: String,
    @ColumnInfo("reason_code") val reasonCode: String,
    val status: String,
    @ColumnInfo("diagnostic_status") val diagnosticStatus: String? = null,
    @ColumnInfo("diagnostic_reason") val diagnosticReason: String? = null,
    @ColumnInfo("diagnosed_at") val diagnosedAt: Long? = null,
    @ColumnInfo(name = "recovery_attempt_count", defaultValue = "0") val recoveryAttemptCount: Int = 0,
    @ColumnInfo("recovery_attempted_at") val recoveryAttemptedAt: Long? = null,
    @ColumnInfo("resolved_at") val resolvedAt: Long? = null,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)
