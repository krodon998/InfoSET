package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.ObjectRef
import me.rerere.rikkahub.data.repository.ObjectReferenceRepository
import me.rerere.rikkahub.data.repository.ObjectSourceResolverRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Migration_41_42_Test {
    private val testDb = "migration-41-42-test"

    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun autoMigrationAddsReferenceTables() = runBlocking {
        helper.createDatabase(testDb, 41).close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val room = AppDatabaseFactory.create(context, testDb)
        try {
            room.openHelper.writableDatabase.query("PRAGMA user_version").use { cursor ->
                cursor.moveToFirst()
                assertEquals(APP_DATABASE_VERSION, cursor.getInt(0))
            }
            for (table in listOf("object_reference_edge", "object_source_state")) {
                room.openHelper.writableDatabase.query(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                    arrayOf(table),
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(table, cursor.getString(0))
                }
            }

            val repository = ObjectReferenceRepository(
                room.objectReferenceDao(),
                ObjectSourceResolverRegistry(emptyList()),
            )
            val edge = repository.link(
                ownerActorId = INFOSET_USER_ACTOR_ID,
                ownerAppId = "infoset.calendar",
                ownerObjectType = "event",
                ownerObjectId = "event-1",
                slotKey = "attachment:0",
                source = ObjectRef("infoset.album", "photo", "photo-1"),
                requestingActorId = INFOSET_USER_ACTOR_ID,
            )
            assertEquals(edge.id, room.objectReferenceDao().getEdge(edge.id)?.id)
        } finally {
            room.close()
        }
    }
}
