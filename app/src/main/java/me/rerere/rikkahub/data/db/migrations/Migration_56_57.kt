package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_56_57 = object : Migration(56, 57) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE habitat_room_object ADD COLUMN description TEXT")
        db.execSQL("ALTER TABLE habitat_room_object ADD COLUMN acquired_at INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE habitat_room_object ADD COLUMN aire_note TEXT")
        db.execSQL("ALTER TABLE habitat_room_object ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE habitat_room_object ADD COLUMN display_state TEXT NOT NULL DEFAULT 'DISPLAYED'")
        db.execSQL("UPDATE habitat_room_object SET acquired_at = created_at WHERE acquired_at = 0")
        db.execSQL("ALTER TABLE habitat_room_placement ADD COLUMN container_key TEXT NOT NULL DEFAULT 'DISPLAY_RACK'")
        db.execSQL("DROP INDEX IF EXISTS index_habitat_room_placement_layout_id_slot_index")
        db.execSQL(
            "UPDATE habitat_room_placement SET container_key = 'STRUCTURE', slot_index = 0 " +
                "WHERE object_id = 'habitat:structural:vault'"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS index_habitat_room_placement_layout_id_container_key_slot_index " +
                "ON habitat_room_placement(layout_id, container_key, slot_index)"
        )
    }
}
