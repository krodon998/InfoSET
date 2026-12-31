package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Existing usage rows keep the configured model and unknown response identity. */
val Migration_62_63 = object : Migration(62, 63) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE usage_record ADD COLUMN actual_model_name TEXT")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN actual_model_evidence_source TEXT")
    }
}
