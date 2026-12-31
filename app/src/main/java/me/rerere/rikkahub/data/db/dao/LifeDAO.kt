package me.rerere.rikkahub.data.db.dao

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.*

@Dao
interface LifeDAO {
    @Query("""DELETE FROM aire_event_inbox WHERE event_id='calendar:' || :id AND source_app='calendar'
              AND object_ref='infoset.calendar/event/' || :id AND status='PENDING' AND batch_id IS NULL""")
    suspend fun discardSelfScheduledNotice(id: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun queueRequest(event: AireInboxEventEntity): Long

    @Query("""SELECT DISTINCT object_ref FROM aire_event_inbox WHERE recipient_ref=:actor
              AND source_app='diary' AND status IN ('PENDING','DELIVERED','ACKNOWLEDGED')""")
    suspend fun openDiaryRequests(actor: String): List<String>

    @Query("""UPDATE aire_event_inbox SET status=:status, receipt_id=:receipt, acknowledged_at=:now
        WHERE recipient_ref=:actor AND source_app='diary' AND object_ref=:ref
        AND status NOT IN ('ACTED','RETRACTED')""")
    suspend fun resolveDiaryEvent(actor: String, ref: String, status: String, receipt: String, now: Long): Int

    @Query("SELECT * FROM calendar_event WHERE removedAt IS NULL AND (completedOn IS NULL OR repeatDays > 0) AND (noticeAt IS NOT NULL OR remindMinutes IS NOT NULL)")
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

    @Query("SELECT * FROM calendar_event WHERE removedAt IS NULL AND owner IN (:owners) ORDER BY startAt, id")
    fun events(owners: List<String>): Flow<List<CalendarEvent>>

    @Query("SELECT * FROM calendar_event WHERE removedAt IS NULL AND id=:id")
    suspend fun event(id: String): CalendarEvent?

    @Upsert
    suspend fun save(event: CalendarEvent)

    @Query("SELECT * FROM calendar_event WHERE removedAt IS NOT NULL AND owner IN (:owners) ORDER BY removedAt DESC")
    fun removedEvents(owners: List<String>): Flow<List<CalendarEvent>>

    @Query("UPDATE calendar_event SET removedAt=:now WHERE owner=:owner AND id=:id AND removedAt IS NULL")
    suspend fun trashEvent(id: String, owner: String, now: Long): Int

    @Query("UPDATE calendar_event SET removedAt=NULL WHERE owner=:owner AND id=:id AND removedAt IS NOT NULL")
    suspend fun restoreEvent(id: String, owner: String): Int

    @Query("DELETE FROM calendar_event WHERE owner=:owner AND id=:id AND removedAt IS NOT NULL")
    suspend fun purgeEvent(id: String, owner: String): Int

    @Query("DELETE FROM calendar_event WHERE id=:id AND owner=:owner AND removedAt IS NULL")
    suspend fun removeActiveEvent(id: String, owner: String): Int

    @Query("DELETE FROM calendar_event WHERE id=:id AND owner=:owner")
    suspend fun remove(id: String, owner: String): Int
}
