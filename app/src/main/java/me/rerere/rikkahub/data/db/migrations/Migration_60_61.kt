package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_60_61 = object : Migration(60, 61) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE aire_event_inbox ADD COLUMN interaction_ref TEXT")
        db.execSQL("ALTER TABLE aire_event_inbox ADD COLUMN revision INTEGER NOT NULL DEFAULT 1")
        db.execSQL("""CREATE TABLE aire_event_rule (
            recipient TEXT NOT NULL, scope TEXT NOT NULL, mode TEXT NOT NULL, PRIMARY KEY(recipient, scope)
        )""")
    }
}
