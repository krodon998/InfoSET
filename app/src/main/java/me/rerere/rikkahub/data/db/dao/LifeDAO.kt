package me.rerere.rikkahub.data.db.dao

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.*

@Dao
interface LifeDAO {
    @Query("SELECT * FROM calendar_event WHERE (completedOn IS NULL OR repeatDays > 0) AND (noticeAt IS NOT NULL OR remindMinutes IS NOT NULL)")
    suspend fun alerts(): List<CalendarEvent>

    @Query("SELECT * FROM todo_task WHERE (noticeAt IS NOT NULL OR (remindMinutes IS NOT NULL AND dueAt IS NOT NULL)) AND archivedAt IS NULL AND deletedAt IS NULL AND completedAt IS NULL")
    suspend fun taskAlerts(): List<TaskEntity>

    @Query("SELECT * FROM reminder_schedule WHERE id LIKE 'life:%'")
    suspend fun lifeReminders(): List<ReminderScheduleEntity>

    @Query("UPDATE reminder_schedule SET title=:title, updated_at=:now, status=CASE WHEN status='CANCELLED' THEN 'ACTIVE' ELSE status END WHERE id=:id")
    suspend fun refreshAlert(id:String, title:String, now:Long)

    @Query("SELECT * FROM diary_segment WHERE author IN (:authors) ORDER BY day DESC, created, id")
    fun journal(authors: List<String>): Flow<List<DiarySegment>>

    @Insert
    suspend fun append(row: DiarySegment)

    @Upsert
    suspend fun backupSharedSegment(row: DiarySegment)

    @Query("SELECT * FROM diary_segment WHERE id=:id")
    suspend fun segment(id: String): DiarySegment?

    @Query("DELETE FROM diary_segment WHERE id=:id AND author=:author AND edited=:edited")
    suspend fun removeSharedSegment(id: String, author: String, edited: Long): Int

    @Query("UPDATE diary_segment SET body=:body, edited=:now WHERE author=:author AND day=:day AND id=:id")
    suspend fun revise(id: String, author: String, day: String, body: String, now: Long): Int

    @Query("SELECT * FROM calendar_event WHERE owner IN (:owners) ORDER BY startAt, id")
    fun events(owners: List<String>): Flow<List<CalendarEvent>>

    @Query("SELECT * FROM calendar_event WHERE id=:id")
    suspend fun event(id: String): CalendarEvent?

    @Upsert
    suspend fun save(event: CalendarEvent)

    @Query("DELETE FROM calendar_event WHERE id=:id AND owner=:owner")
    suspend fun remove(id: String, owner: String): Int
}
