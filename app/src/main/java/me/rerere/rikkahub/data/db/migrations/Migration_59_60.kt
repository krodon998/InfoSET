package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Do not copy historical state values into the inbox or guess an assistant during migration. */
val Migration_59_60 = object : Migration(59, 60) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS aire_event_inbox (
                event_id TEXT NOT NULL PRIMARY KEY, source_app TEXT NOT NULL, type TEXT NOT NULL,
                actor_ref TEXT NOT NULL, recipient_ref TEXT NOT NULL, object_ref TEXT NOT NULL,
                occurred_at INTEGER NOT NULL, status TEXT NOT NULL, batch_id TEXT, delivered_at INTEGER,
                acknowledged_at INTEGER, receipt_id TEXT, change_count INTEGER NOT NULL
            )""".trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS index_aire_event_inbox_recipient_ref_source_app_status_occurred_at " +
                "ON aire_event_inbox (recipient_ref, source_app, status, occurred_at)"
        )
    }
}
