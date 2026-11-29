package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.ReminderDeliveryEventEntity
import me.rerere.rikkahub.data.db.entity.ReminderScheduleEntity
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointEntity
import me.rerere.rikkahub.data.db.entity.SchedulerDependencyEntity

@Dao
interface RecoveryScheduleDAO {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertReminder(reminder: ReminderScheduleEntity)

    @Query("SELECT * FROM reminder_schedule WHERE id = :id LIMIT 1")
    suspend fun getReminder(id: String): ReminderScheduleEntity?

    @Query(
        "SELECT * FROM reminder_schedule WHERE owner_actor_id = :actorId " +
            "ORDER BY updated_at DESC, id LIMIT :limit"
    )
    fun observeReminders(actorId: String, limit: Int = 100): Flow<List<ReminderScheduleEntity>>

    @Query("SELECT * FROM reminder_schedule ORDER BY updated_at DESC, id LIMIT :limit")
    fun observeAllReminders(limit: Int = 100): Flow<List<ReminderScheduleEntity>>

    @Query("SELECT * FROM reminder_schedule WHERE status = 'ACTIVE' ORDER BY due_at, id")
    suspend fun getActiveReminders(): List<ReminderScheduleEntity>

    @Query(
        "UPDATE reminder_schedule SET status = :status, updated_at = :updatedAt " +
            "WHERE id = :id AND status = 'ACTIVE'"
    )
    suspend fun finishReminder(id: String, status: String, updatedAt: Long): Int

    @Query(
        "UPDATE reminder_schedule SET status = 'CANCELLED', updated_at = :updatedAt " +
            "WHERE id = :id AND owner_actor_id = :actorId AND status = 'ACTIVE'"
    )
    suspend fun cancelReminder(id: String, actorId: String, updatedAt: Long): Int

    @Query(
        "UPDATE reminder_schedule SET due_at = :dueAt, updated_at = :updatedAt " +
            "WHERE id = :id AND owner_actor_id = :actorId AND status = 'ACTIVE'"
    )
    suspend fun updateReminderDueAt(id: String, actorId: String, dueAt: Long, updatedAt: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCheckpoint(checkpoint: SchedulerCheckpointEntity)

    @Query(
        "SELECT * FROM scheduler_checkpoint WHERE source_kind = :sourceKind " +
            "AND source_object_id = :sourceObjectId AND occurrence_id = :occurrenceId LIMIT 1"
    )
    suspend fun getCheckpoint(
        sourceKind: String,
        sourceObjectId: String,
        occurrenceId: String,
    ): SchedulerCheckpointEntity?

    @Query(
        "DELETE FROM scheduler_checkpoint " +
            "WHERE status IN ('PENDING','WAITING_PERMISSION','WAITING_DEPENDENCY')"
    )
    suspend fun clearDerivedPending(): Int

    @Query(
        "SELECT * FROM scheduler_checkpoint WHERE status = 'PENDING' " +
            "ORDER BY scheduled_at, source_kind, source_object_id LIMIT 1"
    )
    suspend fun getNextPending(): SchedulerCheckpointEntity?

    @Query("SELECT * FROM scheduler_checkpoint WHERE status = 'WAITING_DEPENDENCY'")
    suspend fun getWaitingDependencies(): List<SchedulerCheckpointEntity>

    @Query(
        "SELECT COUNT(*) FROM scheduler_checkpoint WHERE source_kind = :sourceKind " +
            "AND source_object_id = :sourceObjectId AND status IN ('DELIVERED','MISSED','PUBLISHED')"
    )
    suspend fun countFinalCheckpoints(sourceKind: String, sourceObjectId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertDependency(dependency: SchedulerDependencyEntity)

    @Query(
        "SELECT * FROM scheduler_dependency WHERE dependent_source_kind = :sourceKind " +
            "AND dependent_source_object_id = :sourceObjectId ORDER BY created_at"
    )
    suspend fun getDependencies(sourceKind: String, sourceObjectId: String): List<SchedulerDependencyEntity>

    @Query("SELECT * FROM scheduler_dependency ORDER BY created_at")
    suspend fun getAllDependencies(): List<SchedulerDependencyEntity>

    @Query(
        "DELETE FROM scheduler_dependency WHERE dependent_source_kind = :dependentKind " +
            "AND dependent_source_object_id = :dependentId AND prerequisite_source_kind = :prerequisiteKind " +
            "AND prerequisite_source_object_id = :prerequisiteId AND owner_actor_id = :actorId"
    )
    suspend fun deleteDependency(
        dependentKind: String,
        dependentId: String,
        prerequisiteKind: String,
        prerequisiteId: String,
        actorId: String,
    ): Int

    @Query(
        "SELECT * FROM scheduler_checkpoint WHERE owner_actor_id = :actorId " +
            "ORDER BY updated_at DESC, source_kind, source_object_id LIMIT :limit"
    )
    fun observeCheckpoints(actorId: String, limit: Int = 100): Flow<List<SchedulerCheckpointEntity>>

    @Query(
        "SELECT * FROM scheduler_checkpoint " +
            "ORDER BY updated_at DESC, source_kind, source_object_id LIMIT :limit"
    )
    fun observeAllCheckpoints(limit: Int = 100): Flow<List<SchedulerCheckpointEntity>>

    @Query(
        "SELECT * FROM scheduler_checkpoint ORDER BY updated_at DESC, source_kind, source_object_id LIMIT :limit"
    )
    suspend fun listCheckpoints(limit: Int = 100): List<SchedulerCheckpointEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDeliveryEvent(event: ReminderDeliveryEventEntity): Long

    @Query(
        "SELECT * FROM reminder_delivery_event WHERE owner_actor_id = :actorId " +
            "ORDER BY created_at DESC, reminder_id LIMIT :limit"
    )
    fun observeDeliveryEvents(actorId: String, limit: Int = 100): Flow<List<ReminderDeliveryEventEntity>>

    @Query(
        "SELECT * FROM reminder_delivery_event ORDER BY created_at DESC, reminder_id LIMIT :limit"
    )
    fun observeAllDeliveryEvents(limit: Int = 100): Flow<List<ReminderDeliveryEventEntity>>
}
