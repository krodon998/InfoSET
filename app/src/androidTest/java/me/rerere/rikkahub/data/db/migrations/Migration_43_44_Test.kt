package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.data.repository.NavigationSourceState
import me.rerere.rikkahub.data.repository.NavigationTarget
import me.rerere.rikkahub.utils.JsonInstant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration_43_44_Test {
    private val testDb = "migration-43-44-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun autoMigrationAddsDurableNavigationOrigins() = runBlocking {
        helper.createDatabase(testDb, 43).close()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = AppDatabaseFactory.create(context, testDb)
        try {
            room.openHelper.writableDatabase.query("PRAGMA user_version").use { cursor ->
                cursor.moveToFirst()
                assertEquals(APP_DATABASE_VERSION, cursor.getInt(0))
            }
            room.openHelper.writableDatabase.query(
                "SELECT name FROM sqlite_master WHERE type='table' AND name='navigation_origin'"
            ).use { cursor -> assertTrue(cursor.moveToFirst()) }
            val repository = NavigationOriginRepository(room.navigationOriginDao(), JsonInstant)
            val origin = repository.create(
                actorId = "user:self",
                source = NavigationTarget("infoset.settings", "object_references"),
                sourceState = NavigationSourceState(scrollIndex = 5, anchor = "edge-5"),
                destination = NavigationTarget("infoset.mailbox", "mailbox_letter", "letter", "letter-1"),
                requestingActorId = "user:self",
            )
            assertEquals("edge-5", repository.get(origin.entity.id, "user:self")?.sourceState?.anchor)
        } finally {
            room.close()
        }
    }
}
