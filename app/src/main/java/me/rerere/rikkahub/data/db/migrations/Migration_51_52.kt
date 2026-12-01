package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_51_52 = object : Migration(51, 52) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS habitat_room_object (
                id TEXT NOT NULL,
                owner_actor_id TEXT NOT NULL,
                kind TEXT NOT NULL,
                label TEXT NOT NULL,
                source_app_id TEXT,
                source_object_type TEXT,
                source_object_id TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(id)
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_habitat_room_object_owner_actor_id_updated_at " +
                "ON habitat_room_object(owner_actor_id, updated_at)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_habitat_room_object_source_app_id_source_object_type_source_object_id " +
                "ON habitat_room_object(source_app_id, source_object_type, source_object_id)"
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS habitat_room_placement (
                object_id TEXT NOT NULL,
                room_key TEXT NOT NULL,
                slot_index INTEGER NOT NULL,
                visible INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY(object_id),
                FOREIGN KEY(object_id) REFERENCES habitat_room_object(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_habitat_room_placement_room_key_slot_index " +
                "ON habitat_room_placement(room_key, slot_index)"
        )
    }
}
