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

class Migration_54_55_Test {
    @get:Rule val helper=MigrationTestHelper(InstrumentationRegistry.getInstrumentation(),AppDatabase::class.java,emptyList(),RequerySQLiteOpenHelperFactory())

    @Test fun readingTablesAreAddedAndSourceRegistrySurvives(){
        val name="reading-v55-"+UUID.randomUUID();val context=InstrumentationRegistry.getInstrumentation().targetContext
        try{
            helper.createDatabase(name,54).use{db->db.execSQL("""INSERT INTO source_object_registry(
                object_id,source_binding_id,source_repo,current_path,previous_paths_json,identity_kind,source_kind,target_kind,git_commit,blob_sha,content_sha256,document_version,import_revision,target_ref,last_seen_commit,state,conflict_state,enrichment_state,enrichment_error,updated_at
            ) VALUES ('book-source','binding','owner/repo','book.md','[]','SIDECAR','markdown','document','commit','blob','hash',1,1,'infoset.source/document/book-source','commit','IMPORTED',NULL,'NOT_REQUESTED',NULL,1)""")}
            helper.runMigrationsAndValidate(name,55,true,Migration_54_55).use{db->
                for(table in listOf("reading_item","reading_series","reading_series_member","reading_group","reading_group_membership","reading_progress","reading_annotation","reading_comment","reading_preference"))db.query("SELECT name FROM sqlite_master WHERE type='table' AND name=?",arrayOf(table)).use{assertTrue("Missing table "+table,it.moveToFirst())}
                db.query("SELECT COUNT(*) FROM source_object_registry WHERE object_id='book-source'").use{assertTrue(it.moveToFirst());assertEquals(1,it.getInt(0))}
            }
        }finally{context.deleteDatabase(name)}
    }

    @Test fun v54OpensThroughFullFactoryChainToCurrentVersion(){
        val name="reading-v55-chain-"+UUID.randomUUID();val context=InstrumentationRegistry.getInstrumentation().targetContext
        try{helper.createDatabase(name,54).close();val room=AppDatabaseFactory.create(context,name);try{assertEquals(APP_DATABASE_VERSION,room.openHelper.writableDatabase.version)}finally{room.close()}}finally{context.deleteDatabase(name)}
    }
}
