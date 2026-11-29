package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.DynamicPostDAO
import me.rerere.rikkahub.data.db.dao.RecoveryScheduleDAO
import me.rerere.rikkahub.data.db.entity.ReminderDeliveryEventEntity
import me.rerere.rikkahub.data.db.entity.ReminderDeliveryOutcomes
import me.rerere.rikkahub.data.db.entity.ReminderScheduleEntity
import me.rerere.rikkahub.data.db.entity.ReminderScheduleStatuses
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointEntity
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointStatuses
import me.rerere.rikkahub.data.db.entity.SchedulerSourceKinds
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.uuid.Uuid

enum class RecoveryReconcileReason {
    RESTORE,
    APP_START,
    TIMER,
}

data class RecoveryReconcileResult(
    val pending: Int,
    val missed: Int,
    val delivered: Int,
    val published: Int,
    val nextAt: Long?,
)

fun interface RecoveryAlarmScheduler {
    fun replace(nextAt: Long?)
}

fun interface ReminderNotifier {
    fun notify(reminder: ReminderScheduleEntity, occurrenceAt: Long): Boolean
}

class RecoverySchedulerRepository(
    private val database: AppDatabase,
    private val dao: RecoveryScheduleDAO,
    private val dynamicPostDao: DynamicPostDAO,
    private val alarmScheduler: RecoveryAlarmScheduler = RecoveryAlarmScheduler { },
    private val notifier: ReminderNotifier = ReminderNotifier { _, _ -> true },
) {
    fun observeReminders(actorId: String): Flow<List<ReminderScheduleEntity>> {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        return dao.observeReminders(actorId)
    }

    fun observeCheckpoints(actorId: String): Flow<List<SchedulerCheckpointEntity>> {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        return dao.observeCheckpoints(actorId)
    }

    fun observeDeliveryEvents(actorId: String): Flow<List<ReminderDeliveryEventEntity>> {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        return dao.observeDeliveryEvents(actorId)
    }

    fun observeAllReminders(): Flow<List<ReminderScheduleEntity>> = dao.observeAllReminders()

    fun observeAllCheckpoints(): Flow<List<SchedulerCheckpointEntity>> = dao.observeAllCheckpoints()

    fun observeAllDeliveryEvents(): Flow<List<ReminderDeliveryEventEntity>> = dao.observeAllDeliveryEvents()

    suspend fun createReminder(
        actorId: String,
        title: String,
        dueAt: Long,
        recurrenceIntervalMillis: Long? = null,
        originalTimeZoneId: String = ZoneId.systemDefault().id,
        now: Long = Clock.System.now().toEpochMilliseconds(),
        id: String = Uuid.random().toString(),
    ): ReminderScheduleEntity {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        require(title.isNotBlank()) { "title must not be blank" }
        require(dueAt > now) { "dueAt must be in the future" }
        require(recurrenceIntervalMillis == null || recurrenceIntervalMillis > 0) {
            "recurrence interval must be positive"
        }
        require(originalTimeZoneId.isNotBlank()) { "originalTimeZoneId must not be blank" }
        val reminder = ReminderScheduleEntity(
            id = id,
            ownerActorId = actorId,
            title = title.trim(),
            dueAt = dueAt,
            recurrenceIntervalMillis = recurrenceIntervalMillis,
            originalTimeZoneId = originalTimeZoneId,
            createdAt = now,
            updatedAt = now,
        )
        dao.insertReminder(reminder)
        reconcile(RecoveryReconcileReason.APP_START, now)
        return reminder
    }

    suspend fun cancelReminder(
        reminderId: String,
        actorId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ) {
        check(dao.cancelReminder(reminderId, actorId, now) == 1) {
            "Only your active reminder can be cancelled"
        }
        reconcile(RecoveryReconcileReason.APP_START, now)
    }

    suspend fun listCheckpoints(actorId: String, limit: Int = 100): List<SchedulerCheckpointEntity> {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        return dao.listCheckpoints(limit).filter { it.ownerActorId == actorId }
    }

    suspend fun reconcile(
        reason: RecoveryReconcileReason,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): RecoveryReconcileResult {
        var pending = 0
        var missed = 0
        var delivered = 0
        var published = 0
        val nextAt = database.withTransaction {
            dao.clearDerivedPending()

            dynamicPostDao.getAllScheduled().forEach { post ->
                val scheduledAt = requireNotNull(post.scheduledAt)
                val occurrenceId = occurrenceId(scheduledAt)
                val existing = dao.getCheckpoint(
                    SchedulerSourceKinds.DYNAMIC_POST,
                    post.id,
                    occurrenceId,
                )
                when {
                    existing?.status == SchedulerCheckpointStatuses.PUBLISHED -> {
                        val actualAt = requireNotNull(existing.processedAt)
                        dynamicPostDao.publishDue(post.id, actualAt, actualAt)
                    }
                    scheduledAt <= now -> {
                        if (dynamicPostDao.publishDue(post.id, now, now) == 1) {
                            dao.upsertCheckpoint(
                                checkpoint(
                                    sourceKind = SchedulerSourceKinds.DYNAMIC_POST,
                                    sourceObjectId = post.id,
                                    occurrenceAt = scheduledAt,
                                    actorId = post.authorId,
                                    status = SchedulerCheckpointStatuses.PUBLISHED,
                                    now = now,
                                    processedAt = now,
                                )
                            )
                            published++
                        }
                    }
                    else -> {
                        dao.upsertCheckpoint(
                            checkpoint(
                                sourceKind = SchedulerSourceKinds.DYNAMIC_POST,
                                sourceObjectId = post.id,
                                occurrenceAt = scheduledAt,
                                actorId = post.authorId,
                                status = SchedulerCheckpointStatuses.PENDING,
                                now = now,
                            )
                        )
                        pending++
                    }
                }
            }

            dao.getActiveReminders().forEach { reminder ->
                val interval = reminder.recurrenceIntervalMillis
                if (interval == null) {
                    val outcome = reconcileOneShot(reminder, reason, now)
                    pending += outcome.pending
                    missed += outcome.missed
                    delivered += outcome.delivered
                } else {
                    val outcome = reconcileRecurring(reminder, interval, reason, now)
                    pending += outcome.pending
                    delivered += outcome.delivered
                }
            }
            dao.getNextPending()?.scheduledAt
        }
        alarmScheduler.replace(nextAt)
        return RecoveryReconcileResult(pending, missed, delivered, published, nextAt)
    }

    private suspend fun reconcileOneShot(
        reminder: ReminderScheduleEntity,
        reason: RecoveryReconcileReason,
        now: Long,
    ): ReminderOutcome {
        val occurrenceId = occurrenceId(reminder.dueAt)
        val existing = dao.getCheckpoint(SchedulerSourceKinds.REMINDER, reminder.id, occurrenceId)
        when (existing?.status) {
            SchedulerCheckpointStatuses.MISSED -> {
                dao.finishReminder(reminder.id, ReminderScheduleStatuses.MISSED, existing.processedAt ?: now)
                return ReminderOutcome()
            }
            SchedulerCheckpointStatuses.DELIVERED -> {
                dao.finishReminder(reminder.id, ReminderScheduleStatuses.COMPLETED, existing.processedAt ?: now)
                return ReminderOutcome()
            }
        }
        if (reminder.dueAt > now) {
            dao.upsertCheckpoint(pendingCheckpoint(reminder, reminder.dueAt, now))
            return ReminderOutcome(pending = 1)
        }
        if (reason == RecoveryReconcileReason.RESTORE) {
            recordReminderFinal(reminder, reminder.dueAt, SchedulerCheckpointStatuses.MISSED, now)
            dao.finishReminder(reminder.id, ReminderScheduleStatuses.MISSED, now)
            return ReminderOutcome(missed = 1)
        }
        return if (notifier.notify(reminder, reminder.dueAt)) {
            recordReminderFinal(reminder, reminder.dueAt, SchedulerCheckpointStatuses.DELIVERED, now)
            dao.finishReminder(reminder.id, ReminderScheduleStatuses.COMPLETED, now)
            ReminderOutcome(delivered = 1)
        } else {
            dao.upsertCheckpoint(
                checkpoint(
                    sourceKind = SchedulerSourceKinds.REMINDER,
                    sourceObjectId = reminder.id,
                    occurrenceAt = reminder.dueAt,
                    actorId = reminder.ownerActorId,
                    status = SchedulerCheckpointStatuses.WAITING_PERMISSION,
                    now = now,
                )
            )
            ReminderOutcome()
        }
    }

    private suspend fun reconcileRecurring(
        reminder: ReminderScheduleEntity,
        interval: Long,
        reason: RecoveryReconcileReason,
        now: Long,
    ): ReminderOutcome {
        var delivered = 0
        if (reminder.dueAt <= now && reason != RecoveryReconcileReason.RESTORE) {
            val currentAt = latestOccurrenceAtOrBefore(reminder.dueAt, interval, now)
            val existing = dao.getCheckpoint(
                SchedulerSourceKinds.REMINDER,
                reminder.id,
                occurrenceId(currentAt),
            )
            if (existing == null || existing.status !in SchedulerCheckpointStatuses.FINAL) {
                if (notifier.notify(reminder, currentAt)) {
                    recordReminderFinal(reminder, currentAt, SchedulerCheckpointStatuses.DELIVERED, now)
                    delivered = 1
                } else {
                    dao.upsertCheckpoint(
                        checkpoint(
                            sourceKind = SchedulerSourceKinds.REMINDER,
                            sourceObjectId = reminder.id,
                            occurrenceAt = currentAt,
                            actorId = reminder.ownerActorId,
                            status = SchedulerCheckpointStatuses.WAITING_PERMISSION,
                            now = now,
                        )
                    )
                }
            }
        }
        val nextAt = nextOccurrenceAfter(reminder.dueAt, interval, now)
        dao.upsertCheckpoint(pendingCheckpoint(reminder, nextAt, now))
        return ReminderOutcome(pending = 1, delivered = delivered)
    }

    private suspend fun recordReminderFinal(
        reminder: ReminderScheduleEntity,
        occurrenceAt: Long,
        status: String,
        now: Long,
    ) {
        dao.upsertCheckpoint(
            checkpoint(
                sourceKind = SchedulerSourceKinds.REMINDER,
                sourceObjectId = reminder.id,
                occurrenceAt = occurrenceAt,
                actorId = reminder.ownerActorId,
                status = status,
                now = now,
                processedAt = now,
            )
        )
        dao.insertDeliveryEvent(
            ReminderDeliveryEventEntity(
                reminderId = reminder.id,
                occurrenceId = occurrenceId(occurrenceAt),
                ownerActorId = reminder.ownerActorId,
                scheduledAt = occurrenceAt,
                outcome = when (status) {
                    SchedulerCheckpointStatuses.MISSED -> ReminderDeliveryOutcomes.MISSED
                    else -> ReminderDeliveryOutcomes.DELIVERED
                },
                createdAt = now,
            )
        )
    }

    private fun pendingCheckpoint(
        reminder: ReminderScheduleEntity,
        occurrenceAt: Long,
        now: Long,
    ) = checkpoint(
        sourceKind = SchedulerSourceKinds.REMINDER,
        sourceObjectId = reminder.id,
        occurrenceAt = occurrenceAt,
        actorId = reminder.ownerActorId,
        status = SchedulerCheckpointStatuses.PENDING,
        now = now,
    )

    private fun checkpoint(
        sourceKind: String,
        sourceObjectId: String,
        occurrenceAt: Long,
        actorId: String,
        status: String,
        now: Long,
        processedAt: Long? = null,
    ) = SchedulerCheckpointEntity(
        sourceKind = sourceKind,
        sourceObjectId = sourceObjectId,
        occurrenceId = occurrenceId(occurrenceAt),
        ownerActorId = actorId,
        scheduledAt = occurrenceAt,
        status = status,
        processedAt = processedAt,
        updatedAt = now,
    )

    private fun nextOccurrenceAfter(firstAt: Long, interval: Long, now: Long): Long {
        if (firstAt > now) return firstAt
        val elapsed = now - firstAt
        val steps = elapsed / interval + 1
        require(steps <= (Long.MAX_VALUE - firstAt) / interval) { "recurrence overflows epoch" }
        return firstAt + steps * interval
    }

    private fun latestOccurrenceAtOrBefore(firstAt: Long, interval: Long, now: Long): Long =
        firstAt + ((now - firstAt) / interval) * interval

    private fun occurrenceId(at: Long): String = at.toString()

    private data class ReminderOutcome(
        val pending: Int = 0,
        val missed: Int = 0,
        val delivered: Int = 0,
    )
}
