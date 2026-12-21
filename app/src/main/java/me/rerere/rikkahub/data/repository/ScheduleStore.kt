package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*
import java.time.*
import java.util.UUID

internal fun CalendarEvent.localStart() = Instant.ofEpochMilli(startAt).atZone(ZoneId.of(originalTimeZoneId))
internal fun TaskEntity.onDay(day: LocalDate): Boolean =
    scheduledFor == day.toString() || dueAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.of(creationZone ?: "UTC")).toLocalDate() == day } == true

internal suspend fun AppDatabase.saveEvent(owner: String, id: String?, title: String, details: String,
    date: LocalDateTime, zone: ZoneId, allDay: Boolean, repeatDays: Int, minutes: Int?): String = withTransaction {
    val dao = lifeDao()
    val prior = id?.let { requireNotNull(dao.event(it)) }
    require(prior == null || prior.owner == owner)
    require(title.isNotBlank() && title.length <= 300 && details.length <= 20000)
    require(repeatDays in 0..365 && (minutes == null || minutes in 0..10080))
    val original = prior?.originalTimeZoneId?.let(ZoneId::of) ?: zone
    val time = if (allDay) date.toLocalDate().atStartOfDay(original) else {
        require(original.rules.getValidOffsets(date).isNotEmpty())
        date.atZone(original)
    }
    val key = id ?: UUID.randomUUID().toString()
    dao.save(CalendarEvent(key,owner,title.trim(),details.trim(),time.toInstant().toEpochMilli(),original.id,
        allDay,repeatDays,minutes,minutes?.let { prior?.reminderId ?: UUID.randomUUID().toString() }))
    key
}

// Rebuild the local alarm projections in the scheduler transaction, including after selective restore.
internal suspend fun AppDatabase.rebuildLifeReminders(now: Long) {
    val scheduler = recoveryScheduleDao()
    val desired = mutableMapOf<String,ReminderScheduleEntity>()
    fun add(kind:String,owner:String,id:String,title:String,at:Long,minutes:Int,zone:String,days:Int) {
        val due = at - minutes*60000L
        val key = "life:" + UUID.nameUUIDFromBytes("$kind/$owner/$id/$due/$days/$zone".toByteArray())
        desired[key] = ReminderScheduleEntity(key,owner,title,due,(days*86400000L).takeIf { days>0 },
            zone,createdAt=now,updatedAt=now)
    }
    for (e in lifeDao().alerts()) add("event",e.owner,e.id,e.title,e.startAt,requireNotNull(e.remindMinutes),e.originalTimeZoneId,e.repeatDays)
    for (t in lifeDao().taskAlerts()) add("task",t.ownerId,t.id,t.title,requireNotNull(t.dueAt),
        requireNotNull(t.remindMinutes),t.creationZone ?: "UTC",0)
    val existing = lifeDao().lifeReminders()
    for (row in existing) {
        val plan=desired.remove(row.id)
        if (plan==null) {
            if(row.status==ReminderScheduleStatuses.ACTIVE) scheduler.cancelReminder(row.id,row.ownerActorId,now)
        } else if (row.status==ReminderScheduleStatuses.CANCELLED || row.title!=plan.title) {
            lifeDao().refreshAlert(row.id,plan.title,now)
        }
    }
    for (row in desired.values) scheduler.insertReminder(row)
}
