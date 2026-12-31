package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.repository.RecoveryReconcileReason
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration_44_45_Test {
    private val testDb = "migration-44-45-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun autoMigrationAddsRecoverySchedulerTruthAndDerivedTables() = runBlocking {
        helper.createDatabase(testDb, 44).close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = AppDatabaseFactory.create(context, testDb)
        try {
            room.openHelper.writableDatabase.query("PRAGMA user_version").use { cursor ->
                cursor.moveToFirst()
                assertEquals(APP_DATABASE_VERSION, cursor.getInt(0))
            }
            for (table in listOf(
                "reminder_schedule",
                "scheduler_checkpoint",
                "reminder_delivery_event",
            )) {
                room.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                    arrayOf(table),
                ).use { cursor -> assertTrue(cursor.moveToFirst()) }
            }
            val repository = RecoverySchedulerRepository(
                database = room,
                dao = room.recoveryScheduleDao(),
                dynamicPostDao = room.dynamicPostDao(),
            )
            val result = repository.reconcile(RecoveryReconcileReason.RESTORE, now = 1_000)
            assertEquals(0, result.pending)
        } finally {
            room.close()
        }
    }
}
