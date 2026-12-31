package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Keep old minute offsets and creation zones intact. A direct reminder is opt-in. */
val Migration_58_59 = object : Migration(58, 59) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE calendar_event ADD COLUMN completedOn TEXT")
        db.execSQL("ALTER TABLE calendar_event ADD COLUMN swatch INTEGER")
        db.execSQL("ALTER TABLE calendar_event ADD COLUMN noticeAt INTEGER")
        db.execSQL("ALTER TABLE calendar_event ADD COLUMN noticeDays INTEGER")
        db.execSQL("ALTER TABLE calendar_event ADD COLUMN alarmTone INTEGER")
        db.execSQL("ALTER TABLE todo_task ADD COLUMN swatch INTEGER")
        db.execSQL("ALTER TABLE todo_task ADD COLUMN noticeAt INTEGER")
        db.execSQL("ALTER TABLE todo_task ADD COLUMN noticeDays INTEGER")
        db.execSQL("ALTER TABLE todo_task ADD COLUMN alarmTone INTEGER")
    }
}
