package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_55_56 = object : Migration(55, 56) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("""CREATE TABLE IF NOT EXISTS life_random_pool (
            pool_id TEXT NOT NULL, label TEXT NOT NULL, kind TEXT NOT NULL, adult_only INTEGER NOT NULL,
            created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, PRIMARY KEY(pool_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS life_random_pool_member (
            pool_id TEXT NOT NULL, source_object_id TEXT NOT NULL, enabled INTEGER NOT NULL, added_at INTEGER NOT NULL,
            PRIMARY KEY(pool_id, source_object_id)
        )""".trimIndent())
        db.execSQL("""CREATE TABLE IF NOT EXISTS life_random_draw (
            draw_id TEXT NOT NULL, source_object_id TEXT NOT NULL, document_version INTEGER NOT NULL,
            pool_ids_json TEXT NOT NULL, favorite INTEGER NOT NULL, drawn_at INTEGER NOT NULL, PRIMARY KEY(draw_id)
        )""".trimIndent())
        db.execSQL("CREATE INDEX IF NOT EXISTS index_life_random_pool_member_source_object_id ON life_random_pool_member(source_object_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_life_random_draw_drawn_at ON life_random_draw(drawn_at)")
        db.execSQL("CREATE INDEX IF NOT EXISTS index_life_random_draw_source_object_id_drawn_at ON life_random_draw(source_object_id, drawn_at)")
    }
}
