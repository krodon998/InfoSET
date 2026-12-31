package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.DynamicPostDAO
import me.rerere.rikkahub.data.db.dao.MailboxLetterDAO
import me.rerere.rikkahub.data.db.dao.UpcomingLetterProjection
import me.rerere.rikkahub.data.db.dao.RecoveryScheduleDAO
import me.rerere.rikkahub.data.db.entity.ReminderDeliveryEventEntity
import me.rerere.rikkahub.data.db.entity.ReminderDeliveryOutcomes
import me.rerere.rikkahub.data.db.entity.ReminderScheduleEntity
import me.rerere.rikkahub.data.db.entity.ReminderScheduleStatuses
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointEntity
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointStatuses
import me.rerere.rikkahub.data.db.entity.SchedulerDependencyEntity
import me.rerere.rikkahub.data.db.entity.SchedulerSourceKinds
import java.time.LocalDateTime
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
    val waitingPermission: Int,
    val waitingDependency: Int,
    val missed: Int,
    val delivered: Int,
    val published: Int,
    val nextAt: Long?,
)

fun interface RecoveryAlarmScheduler {
    fun replace(nextAt: Long?)
    fun replaceRinging(nextAt: Long?) = replace(nextAt)
}

fun interface ReminderNotifier {
    fun notify(reminder: ReminderScheduleEntity, occurrenceAt: Long): Boolean
}

fun interface MailboxLetterNotifier {
    /** Emits one generic signal for all mailbox letters delivered in one reconciliation. */
    fun notify(): Boolean
}

fun interface RuntimePermissionGate {
    /** Returns the missing runtime permission key, or null when execution is allowed. */
    fun missingPermission(reminder: ReminderScheduleEntity): String?

    fun missingMailboxNotificationPermission(): String? = null
}

class RecoverySchedulerRepository(
    private val database: AppDatabase,
    private val dao: RecoveryScheduleDAO,
    private val dynamicPostDao: DynamicPostDAO,
    private val mailboxLetterDao: MailboxLetterDAO? = null,
    private val alarmScheduler: RecoveryAlarmScheduler = RecoveryAlarmScheduler { },
    private val notifier: ReminderNotifier = ReminderNotifier { _, _ -> true },
    private val mailboxNotifier: MailboxLetterNotifier = MailboxLetterNotifier { true },
    private val dynamicPostNotifier: DynamicPostNotifier = DynamicPostNotifier { _, _ -> true },
    private val permissionGate: RuntimePermissionGate = RuntimePermissionGate { null },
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
        ZoneId.of(originalTimeZoneId)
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

    suspend fun updateReminderInOriginalTimeZone(
        reminderId: String,
        actorId: String,
        localDateTime: LocalDateTime,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): ReminderScheduleEntity {
        val current = dao.getReminder(reminderId)
            ?: error("Reminder does not exist")
        check(current.ownerActorId == actorId && current.status == ReminderScheduleStatuses.ACTIVE) {
            "Only your active reminder can be edited"
        }
        val dueAt = localDateTime.atZone(ZoneId.of(current.originalTimeZoneId))
            .toInstant()
            .toEpochMilli()
        require(dueAt > now) { "Edited due time must be in the future" }
        check(dao.updateReminderDueAt(reminderId, actorId, dueAt, now) == 1) {
            "Reminder changed before the edit could be saved"
        }
        reconcile(RecoveryReconcileReason.APP_START, now)
        return requireNotNull(dao.getReminder(reminderId))
    }

    suspend fun addDependency(
        actorId: String,
        dependentKind: String,
        dependentId: String,
        prerequisiteKind: String,
        prerequisiteId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ) {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        require(dependentKind to dependentId != prerequisiteKind to prerequisiteId) {
            "A source cannot depend on itself"
        }
        check(ownsSource(actorId, dependentKind, dependentId)) { "Dependent source is not owned by actor" }
        check(ownsSource(actorId, prerequisiteKind, prerequisiteId)) { "Prerequisite source is not owned by actor" }
        val proposed = SchedulerDependencyEntity(
            dependentSourceKind = dependentKind,
            dependentSourceObjectId = dependentId,
            prerequisiteSourceKind = prerequisiteKind,
            prerequisiteSourceObjectId = prerequisiteId,
            ownerActorId = actorId,
            createdAt = now,
        )
        check(!createsCycle(proposed)) { "Dependency would create a cycle" }
        dao.insertDependency(proposed)
        reconcile(RecoveryReconcileReason.APP_START, now)
    }

    suspend fun removeDependency(
        actorId: String,
        dependentKind: String,
        dependentId: String,
        prerequisiteKind: String,
        prerequisiteId: String,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ) {
        check(
            dao.deleteDependency(
                dependentKind,
                dependentId,
                prerequisiteKind,
                prerequisiteId,
                actorId,
            ) == 1
        ) { "Dependency does not exist or is not owned by actor" }
        reconcile(RecoveryReconcileReason.APP_START, now)
    }

    suspend fun listCheckpoints(actorId: String, limit: Int = 100): List<SchedulerCheckpointEntity> {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        return dao.listCheckpoints(limit).filter { it.ownerActorId == actorId }
    }

    suspend fun reconcile(
        reason: RecoveryReconcileReason,
        now: Long = Clock.System.now().toEpochMilliseconds(),
    ): RecoveryReconcileResult = me.rerere.rikkahub.data.sync.MigrationActivityGate.withActivity {
        var pending = 0
        var waitingPermission = 0
        var waitingDependency = 0
        var missed = 0
        var delivered = 0
        var published = 0
        val postNotifications = mutableListOf<String>()
        val (nextAt, ringing) = database.withTransaction {
            val muted = mutableMapOf<String, Set<java.time.LocalDate>>()
            database.rebuildLifeReminders(now, muted)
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
                    isBlocked(SchedulerSourceKinds.DYNAMIC_POST, post.id) -> {
                        dao.upsertCheckpoint(
                            checkpoint(
                                sourceKind = SchedulerSourceKinds.DYNAMIC_POST,
                                sourceObjectId = post.id,
                                occurrenceAt = scheduledAt,
                                actorId = post.authorId,
                                status = SchedulerCheckpointStatuses.WAITING_DEPENDENCY,
                                now = now,
                            )
                        )
                        waitingDependency++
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
                            if (reason != RecoveryReconcileReason.RESTORE && post.authorId != INFOSET_USER_ACTOR_ID) {
                                postNotifications += post.authorLabel
                            }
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
                    waitingPermission += outcome.waitingPermission
                    waitingDependency += outcome.waitingDependency
                    missed += outcome.missed
                    delivered += outcome.delivered
                } else {
                    val outcome = reconcileRecurring(reminder, interval, reason, now, muted[reminder.id].orEmpty())
                    pending += outcome.pending
                    waitingPermission += outcome.waitingPermission
                    waitingDependency += outcome.waitingDependency
                    delivered += outcome.delivered
                }
            }

            mailboxLetterDao?.getUnopenedReceived()?.let { letters ->
                val outcome = reconcileMailboxLetters(letters, reason, now)
                pending += outcome.pending
                waitingPermission += outcome.waitingPermission
                missed += outcome.missed
                delivered += outcome.delivered
            }

            val first = dao.getNextPending()
            var next = first?.scheduledAt
            for (waiting in dao.getWaitingDependencies()) {
                if (!isBlocked(waiting.sourceKind, waiting.sourceObjectId)) {
                    val retryAt = now + 1_000L
                    next = next?.let { minOf(it, retryAt) } ?: retryAt
                    break
                }
            }
            next to (first != null && first.scheduledAt == next && first.sourceObjectId.startsWith("life:bell:"))
        }
        postNotifications.forEach {
            dynamicPostNotifier.notify(DynamicPostNotificationKind.NEW_POST, it)
        }
        if (ringing) alarmScheduler.replaceRinging(nextAt) else alarmScheduler.replace(nextAt)
        return RecoveryReconcileResult(
            pending,
            waitingPermission,
            waitingDependency,
            missed,
            delivered,
            published,
            nextAt,
        )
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
        if (isBlocked(SchedulerSourceKinds.REMINDER, reminder.id)) {
            dao.upsertCheckpoint(waitingDependencyCheckpoint(reminder, reminder.dueAt, now))
            return ReminderOutcome(waitingDependency = 1)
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
        val missingPermission = permissionGate.missingPermission(reminder)
        if (missingPermission != null) {
            dao.upsertCheckpoint(
                checkpoint(
                    sourceKind = SchedulerSourceKinds.REMINDER,
                    sourceObjectId = reminder.id,
                    occurrenceAt = reminder.dueAt,
                    actorId = reminder.ownerActorId,
                    status = SchedulerCheckpointStatuses.WAITING_PERMISSION,
                    now = now,
                    requiredPermission = missingPermission,
                )
            )
            return ReminderOutcome(waitingPermission = 1)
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
            ReminderOutcome(waitingPermission = 1)
        }
    }

    private suspend fun reconcileRecurring(
        reminder: ReminderScheduleEntity,
        interval: Long,
        reason: RecoveryReconcileReason,
        now: Long,
        muted: Set<java.time.LocalDate>,
    ): ReminderOutcome {
        fun mutedAt(at: Long) = muted.isNotEmpty() &&
            java.time.Instant.ofEpochMilli(at).atZone(ZoneId.of(reminder.originalTimeZoneId)).toLocalDate() in muted
        var delivered = 0
        val localDays = if (reminder.id.startsWith("life:")) (interval / 86400000L).toInt() else 0
        fun latest(): Long {
            if (localDays == 0) return latestOccurrenceAtOrBefore(reminder.dueAt, interval, now)
            val next = nextDue(reminder.dueAt, reminder.originalTimeZoneId, localDays, now)
            return java.time.Instant.ofEpochMilli(next).atZone(java.time.ZoneId.of(reminder.originalTimeZoneId))
                .minusDays(localDays.toLong()).toInstant().toEpochMilli()
        }
        if (isBlocked(SchedulerSourceKinds.REMINDER, reminder.id)) {
            val occurrenceAt = if (reminder.dueAt > now) {
                reminder.dueAt
            } else {
                latest()
            }
            dao.upsertCheckpoint(waitingDependencyCheckpoint(reminder, occurrenceAt, now))
            return ReminderOutcome(waitingDependency = 1)
        }
        var waitingPermission = 0
        if (reminder.dueAt <= now && reason != RecoveryReconcileReason.RESTORE) {
            val currentAt = latest()
            val existing = dao.getCheckpoint(
                SchedulerSourceKinds.REMINDER,
                reminder.id,
                occurrenceId(currentAt),
            )
            if (!mutedAt(currentAt) && (existing == null || existing.status !in SchedulerCheckpointStatuses.FINAL)) {
                val missingPermission = permissionGate.missingPermission(reminder)
                if (missingPermission != null) {
                    dao.upsertCheckpoint(
                        checkpoint(
                            sourceKind = SchedulerSourceKinds.REMINDER,
                            sourceObjectId = reminder.id,
                            occurrenceAt = currentAt,
                            actorId = reminder.ownerActorId,
                            status = SchedulerCheckpointStatuses.WAITING_PERMISSION,
                            now = now,
                            requiredPermission = missingPermission,
                        )
                    )
                    waitingPermission = 1
                } else if (notifier.notify(reminder, currentAt)) {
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
                    waitingPermission = 1
                }
            }
        }
        var nextAt = if (localDays > 0 && reminder.dueAt <= now)
            nextDue(reminder.dueAt, reminder.originalTimeZoneId, localDays, now)
        else nextOccurrenceAfter(reminder.dueAt, interval, now)
        while (localDays > 0 && mutedAt(nextAt)) {
            nextAt = nextDue(reminder.dueAt, reminder.originalTimeZoneId, localDays, nextAt)
        }
        dao.upsertCheckpoint(pendingCheckpoint(reminder, nextAt, now))
        return ReminderOutcome(
            pending = 1,
            waitingPermission = waitingPermission,
            delivered = delivered,
        )
    }

    private suspend fun reconcileMailboxLetters(
        letters: List<UpcomingLetterProjection>,
        reason: RecoveryReconcileReason,
        now: Long,
    ): MailboxOutcome {
        if (letters.isEmpty()) return MailboxOutcome()

        var pending = 0
        var missed = 0
        val due = mutableListOf<UpcomingLetterProjection>()

        letters.forEach { letter ->
            val existing = dao.getCheckpoint(
                SchedulerSourceKinds.MAILBOX_LETTER,
                letter.id,
                occurrenceId(letter.unlockAt),
            )
            if (existing?.status in SchedulerCheckpointStatuses.FINAL) return@forEach

            if (letter.unlockAt > now) {
                dao.upsertCheckpoint(
                    checkpoint(
                        sourceKind = SchedulerSourceKinds.MAILBOX_LETTER,
                        sourceObjectId = letter.id,
                        occurrenceAt = letter.unlockAt,
                        actorId = INFOSET_USER_ACTOR_ID,
                        status = SchedulerCheckpointStatuses.PENDING,
                        now = now,
                    )
                )
                pending++
            } else if (reason == RecoveryReconcileReason.RESTORE) {
                dao.upsertCheckpoint(
                    checkpoint(
                        sourceKind = SchedulerSourceKinds.MAILBOX_LETTER,
                        sourceObjectId = letter.id,
                        occurrenceAt = letter.unlockAt,
                        actorId = INFOSET_USER_ACTOR_ID,
                        status = SchedulerCheckpointStatuses.MISSED,
                        now = now,
                        processedAt = now,
                    )
                )
                missed++
            } else {
                due += letter
            }
        }

        if (due.isEmpty()) return MailboxOutcome(pending = pending, missed = missed)

        val missingPermission = permissionGate.missingMailboxNotificationPermission()
        if (missingPermission != null) {
            due.forEach { letter ->
                dao.upsertCheckpoint(
                    checkpoint(
                        sourceKind = SchedulerSourceKinds.MAILBOX_LETTER,
                        sourceObjectId = letter.id,
                        occurrenceAt = letter.unlockAt,
                        actorId = INFOSET_USER_ACTOR_ID,
                        status = SchedulerCheckpointStatuses.WAITING_PERMISSION,
                        now = now,
                        requiredPermission = missingPermission,
                    )
                )
            }
            return MailboxOutcome(
                pending = pending,
                waitingPermission = due.size,
                missed = missed,
            )
        }

        if (mailboxNotifier.notify()) {
            due.forEach { letter ->
                dao.upsertCheckpoint(
                    checkpoint(
                        sourceKind = SchedulerSourceKinds.MAILBOX_LETTER,
                        sourceObjectId = letter.id,
                        occurrenceAt = letter.unlockAt,
                        actorId = INFOSET_USER_ACTOR_ID,
                        status = SchedulerCheckpointStatuses.DELIVERED,
                        now = now,
                        processedAt = now,
                    )
                )
            }
            return MailboxOutcome(
                pending = pending,
                missed = missed,
                delivered = due.size,
            )
        }

        due.forEach { letter ->
            dao.upsertCheckpoint(
                checkpoint(
                    sourceKind = SchedulerSourceKinds.MAILBOX_LETTER,
                    sourceObjectId = letter.id,
                    occurrenceAt = letter.unlockAt,
                    actorId = INFOSET_USER_ACTOR_ID,
                    status = SchedulerCheckpointStatuses.WAITING_PERMISSION,
                    now = now,
                )
            )
        }
        return MailboxOutcome(
            pending = pending,
            waitingPermission = due.size,
            missed = missed,
        )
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

    private fun waitingDependencyCheckpoint(
        reminder: ReminderScheduleEntity,
        occurrenceAt: Long,
        now: Long,
    ) = checkpoint(
        sourceKind = SchedulerSourceKinds.REMINDER,
        sourceObjectId = reminder.id,
        occurrenceAt = occurrenceAt,
        actorId = reminder.ownerActorId,
        status = SchedulerCheckpointStatuses.WAITING_DEPENDENCY,
        now = now,
    )

    private fun checkpoint(
        sourceKind: String,
        sourceObjectId: String,
        occurrenceAt: Long,
        actorId: String,
        status: String,
        now: Long,
        requiredPermission: String? = null,
        processedAt: Long? = null,
    ) = SchedulerCheckpointEntity(
        sourceKind = sourceKind,
        sourceObjectId = sourceObjectId,
        occurrenceId = occurrenceId(occurrenceAt),
        ownerActorId = actorId,
        scheduledAt = occurrenceAt,
        status = status,
        requiredPermission = requiredPermission,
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

    private suspend fun isBlocked(sourceKind: String, sourceObjectId: String): Boolean =
        dao.getDependencies(sourceKind, sourceObjectId).any { dependency ->
            dao.countFinalCheckpoints(
                dependency.prerequisiteSourceKind,
                dependency.prerequisiteSourceObjectId,
            ) == 0
        }

    private suspend fun ownsSource(actorId: String, sourceKind: String, sourceObjectId: String): Boolean =
        when (sourceKind) {
            SchedulerSourceKinds.REMINDER -> dao.getReminder(sourceObjectId)?.ownerActorId == actorId
            SchedulerSourceKinds.DYNAMIC_POST -> dynamicPostDao.getPost(sourceObjectId)?.authorId == actorId
            else -> false
        }

    private suspend fun createsCycle(proposed: SchedulerDependencyEntity): Boolean {
        val edges = dao.getAllDependencies() + proposed
        val target = proposed.dependentSourceKind to proposed.dependentSourceObjectId
        val queue = ArrayDeque<Pair<String, String>>()
        val visited = mutableSetOf<Pair<String, String>>()
        queue += proposed.prerequisiteSourceKind to proposed.prerequisiteSourceObjectId
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (current == target) return true
            if (!visited.add(current)) continue
            edges.filter {
                it.dependentSourceKind == current.first && it.dependentSourceObjectId == current.second
            }.forEach {
                queue += it.prerequisiteSourceKind to it.prerequisiteSourceObjectId
            }
        }
        return false
    }

    private data class MailboxOutcome(
        val pending: Int = 0,
        val waitingPermission: Int = 0,
        val missed: Int = 0,
        val delivered: Int = 0,
    )

    private data class ReminderOutcome(
        val pending: Int = 0,
        val waitingPermission: Int = 0,
        val waitingDependency: Int = 0,
        val missed: Int = 0,
        val delivered: Int = 0,
    )
}
