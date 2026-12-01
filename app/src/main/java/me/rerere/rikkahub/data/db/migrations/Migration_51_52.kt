package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_51_52 = object : Migration(51, 52) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS habitat_room_layout (
            id TEXT NOT NULL PRIMARY KEY,
            owner_actor_id TEXT NOT NULL,
            room_key TEXT NOT NULL,
            label TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        )""".trimIndent())
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_habitat_room_layout_owner_actor_id_room_key ON habitat_room_layout(owner_actor_id, room_key)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS habitat_room_object (
            id TEXT NOT NULL PRIMARY KEY,
            owner_actor_id TEXT NOT NULL,
            kind TEXT NOT NULL,
            label TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_habitat_room_object_owner_actor_id_updated_at ON habitat_room_object(owner_actor_id, updated_at)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS habitat_room_placement (
            id TEXT NOT NULL PRIMARY KEY,
            layout_id TEXT NOT NULL,
            object_id TEXT NOT NULL,
            slot_index INTEGER NOT NULL,
            layer INTEGER NOT NULL,
            visible INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            FOREIGN KEY(layout_id) REFERENCES habitat_room_layout(id) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(object_id) REFERENCES habitat_room_object(id) ON UPDATE NO ACTION ON DELETE CASCADE
        )""".trimIndent())
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_habitat_room_placement_layout_id_slot_index ON habitat_room_placement(layout_id, slot_index)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_habitat_room_placement_object_id ON habitat_room_placement(object_id)")
        db.execSQL("""CREATE TABLE IF NOT EXISTS habitat_room_object_link (
            id TEXT NOT NULL PRIMARY KEY,
            object_id TEXT NOT NULL,
            link_kind TEXT NOT NULL,
            source_app_id TEXT NOT NULL,
            source_object_type TEXT NOT NULL,
            source_object_id TEXT NOT NULL,
            created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            FOREIGN KEY(object_id) REFERENCES habitat_room_object(id) ON UPDATE NO ACTION ON DELETE CASCADE
        )""".trimIndent())
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_habitat_room_object_link_object_id_link_kind ON habitat_room_object_link(object_id, link_kind)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_habitat_room_object_link_source_app_id_source_object_type_source_object_id ON habitat_room_object_link(source_app_id, source_object_type, source_object_id)")
    }
}
