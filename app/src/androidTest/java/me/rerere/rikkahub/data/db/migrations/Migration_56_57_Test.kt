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

class Migration_56_57_Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        RequerySQLiteOpenHelperFactory(),
    )

    @Test
    fun oldHabitatRowsBecomeDisplayRackItemsWithoutLosingStableLinks() {
        val name = "habitat-v57-" + UUID.randomUUID()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        try {
            helper.createDatabase(name, 53).use { db ->
                db.execSQL("INSERT INTO habitat_room_layout(id,owner_actor_id,room_key,label,created_at,updated_at) VALUES ('layout','daddy','aire-room','Aire 的房间',100,100)")
                db.execSQL("INSERT INTO habitat_room_object(id,owner_actor_id,kind,label,created_at,updated_at) VALUES ('item','daddy','LETTER','纪念信',110,110)")
                db.execSQL("INSERT INTO habitat_room_placement(id,layout_id,object_id,slot_index,layer,visible,updated_at) VALUES ('placement','layout','item',3,0,1,110)")
                db.execSQL("INSERT INTO habitat_room_object_link(id,object_id,link_kind,source_app_id,source_object_type,source_object_id,created_at,updated_at) VALUES ('link','item','PRIMARY','infoset.mailbox','mailbox_letter','letter-1',110,110)")
            }
            helper.runMigrationsAndValidate(name, 57, true, Migration_53_54, Migration_54_55, Migration_55_56, Migration_56_57).use { db ->
                db.query("SELECT acquired_at, favorite, display_state FROM habitat_room_object WHERE id='item'").use {
                    assertTrue(it.moveToFirst()); assertEquals(110L, it.getLong(0)); assertEquals(0, it.getInt(1)); assertEquals("DISPLAYED", it.getString(2))
                }
                db.query("SELECT container_key, slot_index FROM habitat_room_placement WHERE object_id='item'").use {
                    assertTrue(it.moveToFirst()); assertEquals("DISPLAY_RACK", it.getString(0)); assertEquals(3, it.getInt(1))
                }
                db.query("SELECT source_object_id FROM habitat_room_object_link WHERE object_id='item'").use {
                    assertTrue(it.moveToFirst()); assertEquals("letter-1", it.getString(0))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun v53OpensThroughFullFactoryChainToCurrentVersion() {
        val name = "habitat-v57-chain-" + UUID.randomUUID()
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
