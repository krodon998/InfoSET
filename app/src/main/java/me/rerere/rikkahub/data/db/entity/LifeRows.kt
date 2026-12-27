package me.rerere.rikkahub.data.db.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "diary_segment")
data class DiarySegment(
    @PrimaryKey val id: String,
    val author: String,
    val day: String,
    val created: Long,
    val edited: Long,
    val body: String,
)

@Entity(tableName = "calendar_event")
data class CalendarEvent(
    @PrimaryKey val id: String,
    val owner: String,
    val title: String,
    val details: String,
    val startAt: Long,
    val originalTimeZoneId: String,
    val allDay: Boolean,
    val repeatDays: Int,
    val remindMinutes: Int?,
    val reminderId: String?,
    val completedOn: String? = null,
    val swatch: Int? = null,
    val noticeAt: Long? = null,
    val noticeDays: Int? = null,
    val alarmTone: Boolean? = null,
    val removedAt: Long? = null,
)
