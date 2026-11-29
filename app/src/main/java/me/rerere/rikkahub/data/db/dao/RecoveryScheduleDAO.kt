package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.ReminderDeliveryEventEntity
import me.rerere.rikkahub.data.db.entity.ReminderScheduleEntity
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointEntity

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

    @Query("DELETE FROM scheduler_checkpoint WHERE status IN ('PENDING','WAITING_PERMISSION')")
    suspend fun clearDerivedPending(): Int

    @Query(
        "SELECT * FROM scheduler_checkpoint WHERE status IN ('PENDING','WAITING_PERMISSION') " +
            "ORDER BY scheduled_at, source_kind, source_object_id LIMIT 1"
    )
    suspend fun getNextPending(): SchedulerCheckpointEntity?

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
