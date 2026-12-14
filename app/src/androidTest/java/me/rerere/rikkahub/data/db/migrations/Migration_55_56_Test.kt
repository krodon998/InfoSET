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

class Migration_55_56_Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun randomLifeTablesAreAddedAndExistingSourcesSurvive() {
        val name = "random-life-v56-" + UUID.randomUUID()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            helper.createDatabase(name, 55).use { db ->
                db.execSQL("""INSERT INTO source_object_registry(
                    object_id,source_binding_id,source_repo,current_path,previous_paths_json,identity_kind,source_kind,target_kind,git_commit,blob_sha,content_sha256,document_version,import_revision,target_ref,last_seen_commit,state,conflict_state,enrichment_state,enrichment_error,updated_at
                ) VALUES ('fragment','binding','owner/repo','fragment.md','[]','SIDECAR','markdown','adult_random','commit','blob','hash',1,1,'infoset.source/document/fragment','commit','IMPORTED',NULL,'NOT_REQUESTED',NULL,1)""")
            }
            helper.runMigrationsAndValidate(name, 56, true, Migration_55_56).use { db ->
                for (table in listOf("life_random_pool", "life_random_pool_member", "life_random_draw")) {
                    db.query(
                        "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                        arrayOf(table),
                    ).use { assertTrue("Missing table " + table, it.moveToFirst()) }
                }
                db.query("SELECT COUNT(*) FROM source_object_registry WHERE object_id='fragment'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(1, it.getInt(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun v55OpensThroughFullFactoryChainToCurrentVersion() {
        val name = "random-life-v56-chain-" + UUID.randomUUID()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            helper.createDatabase(name, 55).close()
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
