package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Add nullable evidence only: original token and estimate totals stay intact. */
val Migration_61_62 = object : Migration(61, 62) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE usage_record ADD COLUMN service_tier TEXT")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN cache_read_reported INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN cache_write_reported INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN cache_write_30m_tokens INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN cache_write_12h_tokens INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN estimated_cost_known INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN prefix_relation TEXT")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN prefix_same_segment INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN prefix_common_chars INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN prefix_previous_chars INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN prefix_current_chars INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN prefix_change_kind TEXT")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN prefix_same_tools INTEGER")
        db.execSQL("ALTER TABLE usage_record ADD COLUMN prefix_limited INTEGER")
    }
}
