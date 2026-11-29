package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.DynamicPostEntity
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.db.entity.ReminderDeliveryOutcomes
import me.rerere.rikkahub.data.db.entity.ReminderScheduleEntity
import me.rerere.rikkahub.data.db.entity.ReminderScheduleStatuses
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointEntity
import me.rerere.rikkahub.data.db.entity.SchedulerCheckpointStatuses
import me.rerere.rikkahub.data.db.entity.SchedulerSourceKinds
import me.rerere.rikkahub.data.repository.RecoveryAlarmScheduler
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.data.repository.ReminderNotifier
import me.rerere.rikkahub.data.repository.RuntimePermissionGate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class RecoveryScheduleDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: RecoveryScheduleDAO
    private val notified = mutableListOf<Pair<String, Long>>()
    private var alarmAt: Long? = null
    private lateinit var repository: RecoverySchedulerRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = database.recoveryScheduleDao()
        repository = RecoverySchedulerRepository(
            database = database,
            dao = dao,
            dynamicPostDao = database.dynamicPostDao(),
            alarmScheduler = RecoveryAlarmScheduler { alarmAt = it },
            notifier = ReminderNotifier { reminder, at ->
                notified += reminder.id to at
                true
            },
        )
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun restoreMarksOneShotMissedSkipsRecurringHistoryAndPublishesPostOnce() = runBlocking {
        dao.insertReminder(reminder(id = "once", dueAt = 100))
        dao.insertReminder(reminder(id = "repeat", dueAt = 100, interval = 100))
        database.dynamicPostDao().insertPost(
            DynamicPostEntity(
                id = "overdue-post",
                authorId = "assistant:aire",
                authorLabel = "Aire",
                body = "恢复后发",
                status = DynamicPostStatuses.SCHEDULED,
                scheduledAt = 200,
                originalTimeZoneId = "Asia/Shanghai",
                sourceKind = "TEST",
                createdAt = 50,
                updatedAt = 50,
            )
        )
        database.dynamicPostDao().insertPost(
            DynamicPostEntity(
                id = "already-published",
                authorId = "assistant:aire",
                authorLabel = "Aire",
                body = "先发",
                status = DynamicPostStatuses.PUBLISHED,
                publishedAt = 400,
                sourceKind = "TEST",
                createdAt = 40,
                updatedAt = 400,
            )
        )

        val first = repository.reconcile(RecoveryReconcileReason.RESTORE, now = 450)
        val second = repository.reconcile(RecoveryReconcileReason.RESTORE, now = 450)

        assertEquals(1, first.missed)
        assertEquals(1, first.published)
        assertEquals(0, second.missed)
        assertEquals(0, second.published)
        assertTrue(notified.isEmpty())
        assertEquals(ReminderScheduleStatuses.MISSED, dao.getReminder("once")?.status)
        assertEquals(ReminderScheduleStatuses.ACTIVE, dao.getReminder("repeat")?.status)
        assertEquals(
            ReminderDeliveryOutcomes.MISSED,
            dao.observeAllDeliveryEvents().first().single().outcome,
        )
        val repeatPending = dao.observeAllCheckpoints().first().single {
            it.sourceObjectId == "repeat" && it.status == SchedulerCheckpointStatuses.PENDING
        }
        assertEquals(500L, repeatPending.scheduledAt)
        assertEquals(500L, alarmAt)

        val published = requireNotNull(database.dynamicPostDao().getPost("overdue-post"))
        assertEquals(200L, published.scheduledAt)
        assertEquals(450L, published.publishedAt)
        assertEquals(
            listOf("overdue-post", "already-published"),
            database.dynamicPostDao().observeTimeline().first().map { it.id },
        )
    }

    @Test
    fun finalOccurrenceCheckpointPreventsReplayAfterOlderCanonicalDataReturns() = runBlocking {
        database.dynamicPostDao().insertPost(
            DynamicPostEntity(
                id = "restored-post",
                authorId = "assistant:aire",
                authorLabel = "Aire",
                body = "只发一次",
                status = DynamicPostStatuses.SCHEDULED,
                scheduledAt = 200,
                originalTimeZoneId = "Asia/Shanghai",
                sourceKind = "TEST",
                createdAt = 100,
                updatedAt = 100,
            )
        )
        dao.upsertCheckpoint(
            SchedulerCheckpointEntity(
                sourceKind = SchedulerSourceKinds.DYNAMIC_POST,
                sourceObjectId = "restored-post",
                occurrenceId = "200",
                ownerActorId = "assistant:aire",
                scheduledAt = 200,
                status = SchedulerCheckpointStatuses.PUBLISHED,
                processedAt = 600,
                updatedAt = 600,
            )
        )

        val result = repository.reconcile(RecoveryReconcileReason.RESTORE, now = 900)

        assertEquals(0, result.published)
        val post = requireNotNull(database.dynamicPostDao().getPost("restored-post"))
        assertEquals(DynamicPostStatuses.PUBLISHED, post.status)
        assertEquals(600L, post.publishedAt)
    }

    @Test
    fun permissionGrantExecutesWaitingOccurrenceExactlyOnceAcrossAppStarts() = runBlocking {
        var permissionGranted = false
        repository = RecoverySchedulerRepository(
            database = database,
            dao = dao,
            dynamicPostDao = database.dynamicPostDao(),
            alarmScheduler = RecoveryAlarmScheduler { alarmAt = it },
            notifier = ReminderNotifier { reminder, at ->
                notified += reminder.id to at
                true
            },
            permissionGate = RuntimePermissionGate {
                if (permissionGranted) null else "android.permission.POST_NOTIFICATIONS"
            },
        )
        dao.insertReminder(reminder(id = "permission", dueAt = 100))

        val waiting = repository.reconcile(RecoveryReconcileReason.APP_START, now = 200)
        assertEquals(1, waiting.waitingPermission)
        assertTrue(notified.isEmpty())
        val waitingCheckpoint = dao.getCheckpoint(SchedulerSourceKinds.REMINDER, "permission", "100")
        assertEquals(SchedulerCheckpointStatuses.WAITING_PERMISSION, waitingCheckpoint?.status)
        assertEquals("android.permission.POST_NOTIFICATIONS", waitingCheckpoint?.requiredPermission)

        permissionGranted = true
        val granted = repository.reconcile(RecoveryReconcileReason.APP_START, now = 300)
        val repeated = repository.reconcile(RecoveryReconcileReason.APP_START, now = 400)

        assertEquals(1, granted.delivered)
        assertEquals(0, repeated.delivered)
        assertEquals(listOf("permission" to 100L), notified)
        assertEquals(ReminderScheduleStatuses.COMPLETED, dao.getReminder("permission")?.status)
        assertEquals(1, dao.observeAllDeliveryEvents().first().size)
    }

    @Test
    fun dependencyOrderAndOriginalTimeZoneSurviveReconcileAndEdit() = runBlocking {
        repository.createReminder(
            actorId = "user:self",
            title = "dependent",
            dueAt = 100,
            originalTimeZoneId = "Asia/Shanghai",
            now = 0,
            id = "dependent",
        )
        repository.createReminder(
            actorId = "user:self",
            title = "prerequisite",
            dueAt = 200,
            originalTimeZoneId = "America/New_York",
            now = 0,
            id = "prerequisite",
        )
        repository.addDependency(
            actorId = "user:self",
            dependentKind = SchedulerSourceKinds.REMINDER,
            dependentId = "dependent",
            prerequisiteKind = SchedulerSourceKinds.REMINDER,
            prerequisiteId = "prerequisite",
            now = 1,
        )

        val first = repository.reconcile(RecoveryReconcileReason.TIMER, now = 250)
        val second = repository.reconcile(RecoveryReconcileReason.TIMER, now = 251)

        assertEquals(1, first.waitingDependency)
        assertEquals(1, first.delivered)
        assertEquals(1, second.delivered)
        assertEquals(listOf("prerequisite", "dependent"), notified.map { it.first })

        dao.insertReminder(reminder(id = "timezone", dueAt = 1_000_000).copy(
            originalTimeZoneId = "America/New_York",
        ))
        val edited = repository.updateReminderInOriginalTimeZone(
            reminderId = "timezone",
            actorId = "user:self",
            localDateTime = LocalDateTime.parse("2030-01-15T09:30:00"),
            now = 500,
        )
        val expected = LocalDateTime.parse("2030-01-15T09:30:00")
            .atZone(ZoneId.of("America/New_York"))
            .toInstant()
            .toEpochMilli()
        assertEquals(expected, edited.dueAt)
        assertEquals("America/New_York", edited.originalTimeZoneId)
    }

    private fun reminder(id: String, dueAt: Long, interval: Long? = null) = ReminderScheduleEntity(
        id = id,
        ownerActorId = "user:self",
        title = id,
        dueAt = dueAt,
        recurrenceIntervalMillis = interval,
        originalTimeZoneId = "Asia/Shanghai",
        createdAt = 1,
        updatedAt = 1,
    )
}
