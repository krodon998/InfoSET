package me.rerere.rikkahub.data.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index

object ReminderScheduleStatuses {
    const val ACTIVE = "ACTIVE"
    const val COMPLETED = "COMPLETED"
    const val MISSED = "MISSED"
    const val CANCELLED = "CANCELLED"
}

object SchedulerSourceKinds {
    const val REMINDER = "REMINDER"
    const val DYNAMIC_POST = "DYNAMIC_POST"
    const val MAILBOX_LETTER = "MAILBOX_LETTER"
}

object SchedulerCheckpointStatuses {
    const val PENDING = "PENDING"
    const val WAITING_PERMISSION = "WAITING_PERMISSION"
    const val WAITING_DEPENDENCY = "WAITING_DEPENDENCY"
    const val DELIVERED = "DELIVERED"
    const val MISSED = "MISSED"
    const val PUBLISHED = "PUBLISHED"

    val FINAL = setOf(DELIVERED, MISSED, PUBLISHED)
}

object ReminderDeliveryOutcomes {
    const val DELIVERED = "DELIVERED"
    const val MISSED = "MISSED"
    const val WAITING_PERMISSION = "WAITING_PERMISSION"
}

/** Business source of truth for a local one-shot or fixed-interval reminder. */
@Entity(
    tableName = "reminder_schedule",
    primaryKeys = ["id"],
    indices = [
        Index(value = ["owner_actor_id", "status", "due_at"]),
        Index(value = ["status", "due_at"]),
    ],
)
data class ReminderScheduleEntity(
    val id: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    val title: String,
    @ColumnInfo("due_at") val dueAt: Long,
    @ColumnInfo("recurrence_interval_millis") val recurrenceIntervalMillis: Long? = null,
    @ColumnInfo("original_time_zone_id") val originalTimeZoneId: String,
    val status: String = ReminderScheduleStatuses.ACTIVE,
    @ColumnInfo("created_at") val createdAt: Long,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

/**
 * Durable derived scheduler state. The composite identity is also the cross-restore idempotency key.
 */
@Entity(
    tableName = "scheduler_checkpoint",
    primaryKeys = ["source_kind", "source_object_id", "occurrence_id"],
    indices = [
        Index(value = ["status", "scheduled_at"]),
        Index(value = ["owner_actor_id", "updated_at"]),
    ],
)
data class SchedulerCheckpointEntity(
    @ColumnInfo("source_kind") val sourceKind: String,
    @ColumnInfo("source_object_id") val sourceObjectId: String,
    @ColumnInfo("occurrence_id") val occurrenceId: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    @ColumnInfo("scheduled_at") val scheduledAt: Long,
    val status: String,
    @ColumnInfo("required_permission") val requiredPermission: String? = null,
    @ColumnInfo("processed_at") val processedAt: Long? = null,
    @ColumnInfo("updated_at") val updatedAt: Long,
)

/** Canonical dependency edge between two durable scheduled business objects. */
@Entity(
    tableName = "scheduler_dependency",
    primaryKeys = [
        "dependent_source_kind",
        "dependent_source_object_id",
        "prerequisite_source_kind",
        "prerequisite_source_object_id",
    ],
    indices = [
        Index(value = ["owner_actor_id", "created_at"]),
        Index(value = ["prerequisite_source_kind", "prerequisite_source_object_id"]),
    ],
)
data class SchedulerDependencyEntity(
    @ColumnInfo("dependent_source_kind") val dependentSourceKind: String,
    @ColumnInfo("dependent_source_object_id") val dependentSourceObjectId: String,
    @ColumnInfo("prerequisite_source_kind") val prerequisiteSourceKind: String,
    @ColumnInfo("prerequisite_source_object_id") val prerequisiteSourceObjectId: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    @ColumnInfo("created_at") val createdAt: Long,
)

/** User-visible delivery fact; reminder text stays on the canonical reminder row. */
@Entity(
    tableName = "reminder_delivery_event",
    primaryKeys = ["reminder_id", "occurrence_id"],
    indices = [
        Index(value = ["owner_actor_id", "created_at"]),
        Index(value = ["outcome", "created_at"]),
    ],
)
data class ReminderDeliveryEventEntity(
    @ColumnInfo("reminder_id") val reminderId: String,
    @ColumnInfo("occurrence_id") val occurrenceId: String,
    @ColumnInfo("owner_actor_id") val ownerActorId: String,
    @ColumnInfo("scheduled_at") val scheduledAt: Long,
    val outcome: String,
    @ColumnInfo("created_at") val createdAt: Long,
)
