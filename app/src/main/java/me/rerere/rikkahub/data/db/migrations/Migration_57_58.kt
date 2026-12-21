package me.rerere.rikkahub.data.db.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration_57_58 = object : Migration(57,58) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS diary_segment (id TEXT NOT NULL PRIMARY KEY, author TEXT NOT NULL, day TEXT NOT NULL, created INTEGER NOT NULL, edited INTEGER NOT NULL, body TEXT NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS calendar_event (id TEXT NOT NULL PRIMARY KEY, owner TEXT NOT NULL, title TEXT NOT NULL, details TEXT NOT NULL, startAt INTEGER NOT NULL, originalTimeZoneId TEXT NOT NULL, allDay INTEGER NOT NULL, repeatDays INTEGER NOT NULL, remindMinutes INTEGER, reminderId TEXT)")
        db.execSQL("ALTER TABLE todo_task ADD COLUMN details TEXT")
        db.execSQL("ALTER TABLE todo_task ADD COLUMN repeatDays INTEGER")
        db.execSQL("ALTER TABLE todo_task ADD COLUMN remindMinutes INTEGER")
        db.execSQL("ALTER TABLE todo_task ADD COLUMN reminderId TEXT")
    }
}
