package me.rerere.rikkahub.data.db.migrations

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import io.requery.android.database.sqlite.RequerySQLiteOpenHelperFactory
import java.util.UUID
import me.rerere.rikkahub.data.db.APP_DATABASE_VERSION
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.AppDatabaseFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class Migration_53_54_Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun sourceMigrationTablesAreAddedWithoutTouchingExistingReferences() {
        val name = "source-migration-v54-" + UUID.randomUUID()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            helper.createDatabase(name, 53).use { db ->
                db.execSQL(
                    """INSERT INTO object_reference_edge(
                        id,owner_actor_id,owner_app_id,owner_object_type,owner_object_id,slot_key,
                        source_app_id,source_object_type,source_object_id,created_by_actor_id,created_at
                    ) VALUES ('edge','user:self','infoset.test','fixture','owner','source',
                        'infoset.chat','message','message-1','user:self',1)"""
                )
            }
            helper.runMigrationsAndValidate(name, 54, true, Migration_53_54).use { db ->
                for (table in listOf(
                    "source_object_registry",
                    "source_document_version",
                    "source_import_receipt",
                )) {
                    db.query(
                        "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                        arrayOf(table),
                    ).use { cursor ->
                        assertTrue("Missing table " + table, cursor.moveToFirst())
                    }
                }
                db.query("SELECT COUNT(*) FROM object_reference_edge WHERE id='edge'").use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(1, cursor.getInt(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun v53OpensThroughFullFactoryChainToCurrentVersion() {
        val name = "source-migration-v54-chain-" + UUID.randomUUID()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            helper.createDatabase(name, 53).close()
            val room = AppDatabaseFactory.create(context, name)
            try {
                assertEquals(APP_DATABASE_VERSION, room.openHelper.writableDatabase.version)
            } finally {
                room.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
