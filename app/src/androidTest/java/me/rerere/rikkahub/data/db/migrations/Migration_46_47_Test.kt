package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration_46_47_Test {
    private val testDb = "migration-46-47-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun autoMigrationAddsDurableIncidentRecoveryEvidence() {
        helper.createDatabase(testDb, 46).close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = AppDatabaseFactory.create(context, testDb)
        try {
            room.openHelper.writableDatabase.query("PRAGMA user_version").use { cursor ->
                cursor.moveToFirst()
                assertEquals(APP_DATABASE_VERSION, cursor.getInt(0))
            }
            val attemptColumns = room.openHelper.writableDatabase
                .query("PRAGMA table_info(cross_app_operation_attempt)")
                .columnNames()
            assertTrue(attemptColumns.containsAll(listOf("trigger", "rollback_status", "rollback_detail")))
            val incidentColumns = room.openHelper.writableDatabase
                .query("PRAGMA table_info(home_maintenance_incident)")
                .columnNames()
            assertTrue(
                incidentColumns.containsAll(
                    listOf(
                        "diagnostic_status",
                        "diagnostic_reason",
                        "diagnosed_at",
                        "recovery_attempt_count",
                        "recovery_attempted_at",
                        "resolved_at",
                    )
                )
            )
        } finally {
            room.close()
        }
    }

    private fun android.database.Cursor.columnNames(): Set<String> {
        val nameIndex = getColumnIndexOrThrow("name")
        val names = mutableSetOf<String>()
        while (moveToNext()) names += getString(nameIndex)
        close()
        return names
    }
}
