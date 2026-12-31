package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_54_55 = object : Migration(54, 55) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_item (
            reading_item_id TEXT NOT NULL, source_object_id TEXT NOT NULL, source_ref TEXT NOT NULL,
            document_version INTEGER NOT NULL, title TEXT NOT NULL, author TEXT, source_kind TEXT NOT NULL,
            source_path TEXT NOT NULL, series_id TEXT, series_order INTEGER, favorite INTEGER NOT NULL,
            created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, last_opened_at INTEGER,
            PRIMARY KEY(reading_item_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_series (
            series_id TEXT NOT NULL, title TEXT NOT NULL, owner_actor_id TEXT NOT NULL, status TEXT NOT NULL,
            created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(series_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_series_member (
            series_id TEXT NOT NULL, reading_item_id TEXT NOT NULL, order_index INTEGER NOT NULL,
            PRIMARY KEY(series_id, reading_item_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_group (
            group_id TEXT NOT NULL, owner_actor_id TEXT NOT NULL, name TEXT NOT NULL, sort_index INTEGER NOT NULL,
            created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(group_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_group_membership (
            group_id TEXT NOT NULL, reading_item_id TEXT NOT NULL, sort_index INTEGER NOT NULL,
            PRIMARY KEY(group_id, reading_item_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_progress (
            actor_id TEXT NOT NULL, reading_item_id TEXT NOT NULL, document_version INTEGER NOT NULL,
            section_id TEXT NOT NULL, anchor_offset INTEGER NOT NULL, progress REAL NOT NULL,
            updated_at INTEGER NOT NULL, PRIMARY KEY(actor_id, reading_item_id, document_version)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_annotation (
            annotation_id TEXT NOT NULL, actor_id TEXT NOT NULL, reading_item_id TEXT NOT NULL,
            document_version INTEGER NOT NULL, section_id TEXT NOT NULL, start_offset INTEGER NOT NULL,
            end_offset INTEGER NOT NULL, quote TEXT NOT NULL, note TEXT, created_at INTEGER NOT NULL,
            updated_at INTEGER NOT NULL, PRIMARY KEY(annotation_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_comment (
            comment_id TEXT NOT NULL, annotation_id TEXT NOT NULL, actor_id TEXT NOT NULL, body TEXT NOT NULL,
            created_at INTEGER NOT NULL, PRIMARY KEY(comment_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS reading_preference (
            id TEXT NOT NULL, font_scale REAL NOT NULL, line_spacing REAL NOT NULL, paragraph_spacing REAL NOT NULL,
            theme TEXT NOT NULL, brightness REAL NOT NULL, page_mode TEXT NOT NULL, progress_visible INTEGER NOT NULL,
            auto_page_enabled INTEGER NOT NULL, auto_page_interval_ms INTEGER NOT NULL, updated_at INTEGER NOT NULL,
            PRIMARY KEY(id)
        )""".trimIndent())
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_reading_item_source_object_id ON reading_item(source_object_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_item_series_id_series_order ON reading_item(series_id, series_order)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_item_last_opened_at ON reading_item(last_opened_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_series_owner_actor_id_updated_at ON reading_series(owner_actor_id, updated_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_series_member_reading_item_id ON reading_series_member(reading_item_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_group_owner_actor_id_sort_index ON reading_group(owner_actor_id, sort_index)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_group_membership_reading_item_id ON reading_group_membership(reading_item_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_progress_reading_item_id_updated_at ON reading_progress(reading_item_id, updated_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_annotation_reading_item_id_document_version_section_id ON reading_annotation(reading_item_id, document_version, section_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_annotation_actor_id_updated_at ON reading_annotation(actor_id, updated_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_reading_comment_annotation_id_created_at ON reading_comment(annotation_id, created_at)")
    }
}
