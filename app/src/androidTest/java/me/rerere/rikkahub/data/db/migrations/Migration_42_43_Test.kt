package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.db.entity.CrossAppOperationEntity
import me.rerere.rikkahub.data.repository.CrossAppOperationStatuses
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration_42_43_Test {
    private val testDb = "migration-42-43-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun autoMigrationAddsOperationCoordinationTables() = runBlocking {
        helper.createDatabase(testDb, 42).close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = AppDatabaseFactory.create(context, testDb)
        try {
            room.openHelper.writableDatabase.query("PRAGMA user_version").use { cursor ->
                cursor.moveToFirst()
                assertEquals(APP_DATABASE_VERSION, cursor.getInt(0))
            }
            val tables = listOf(
                "cross_app_operation",
                "cross_app_operation_attempt",
                "cross_app_confirmation",
                "cross_app_operation_result",
                "home_maintenance_incident",
            )
            tables.forEach { table ->
                room.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                    arrayOf(table),
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(table, cursor.getString(0))
                }
            }
            val operation = CrossAppOperationEntity(
                id = "operation-1",
                actorId = "assistant:aire",
                originAppId = "infoset.shopping",
                actionKey = "test",
                payloadJson = "{}",
                title = "test",
                status = CrossAppOperationStatuses.PENDING,
                riskLevel = "REVERSIBLE_LOW",
                maxAttempts = 2,
                createdAt = 1,
                updatedAt = 1,
            )
            room.crossAppOperationDao().createOperation(operation, emptyList())
            assertEquals(operation.id, room.crossAppOperationDao().getOperation(operation.id)?.id)
        } finally {
            room.close()
        }
    }
}
