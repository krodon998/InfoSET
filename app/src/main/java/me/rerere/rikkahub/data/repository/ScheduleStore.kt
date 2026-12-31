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
    date: LocalDateTime, zone: ZoneId, allDay: Boolean, repeatDays: Int, minutes: Int?, changeReminder: Boolean = false,
    viaAssistant: Boolean = false): String = withTransaction {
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
        allDay,repeatDays,minutes,minutes?.let { prior?.reminderId ?: UUID.randomUUID().toString() },
        completedOn = prior?.takeIf { it.startAt == time.toInstant().toEpochMilli() && it.repeatDays == repeatDays }?.completedOn,
        swatch = prior?.swatch, noticeAt = prior?.noticeAt.takeUnless { changeReminder || minutes != null },
        noticeDays = prior?.noticeDays.takeUnless { changeReminder || minutes != null },
        alarmTone = prior?.alarmTone.takeUnless { changeReminder || minutes != null }))
    // The enclosing transaction still owns this fresh row. Avoid reporting the assistant's own write as a user action.
    if (prior == null && viaAssistant && owner == INFOSET_USER_ACTOR_ID) dao.discardSelfScheduledNotice(key)
    key
}

// Rebuild the local alarm projections in the scheduler transaction, including after selective restore.
internal suspend fun AppDatabase.rebuildLifeReminders(
    now: Long, muted: MutableMap<String, Set<LocalDate>> = mutableMapOf()
) {
    val scheduler = recoveryScheduleDao()
    val desired = mutableMapOf<String,ReminderScheduleEntity>()
    fun add(kind:String,owner:String,id:String,title:String,at:Long,minutes:Int,zone:String,days:Int,alarm:Boolean = false): String {
        val due = at - minutes*60000L
        val key = (if (alarm) "life:bell:" else "life:") + UUID.nameUUIDFromBytes("$kind/$owner/$id/$due/$days/$zone".toByteArray())
        desired[key] = ReminderScheduleEntity(key,owner,title,due,(days*86400000L).takeIf { days>0 },
            zone,createdAt=now,updatedAt=now)
        return key
    }
    for (e in lifeDao().alerts()) {
        val notice = e.notice() ?: continue
        val skip = e.silencedOn()
        if (notice.days == 0 && Instant.ofEpochMilli(notice.at).atZone(e.localStart().zone).toLocalDate() in skip) continue
        val key = add("event", e.owner, e.id, e.title, notice.at, 0, e.originalTimeZoneId, notice.days, notice.alarm)
        if (skip.isNotEmpty()) muted[key] = skip
    }
    for (t in lifeDao().taskAlerts()) {
        val notice = t.notice() ?: continue
        add("task", t.ownerId, t.id, t.title, notice.at, 0, t.creationZone ?: "UTC", notice.days, notice.alarm)
    }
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
