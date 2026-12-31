package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import java.time.*
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.CalendarEvent
import me.rerere.rikkahub.data.db.entity.TaskEntity

internal data class AgendaNotice(val at: Long, val days: Int, val alarm: Boolean) {
    init { require(days in 0..365) }
}

internal fun localNotice(date: LocalDateTime, zone: ZoneId, days: Int, alarm: Boolean): AgendaNotice {
    require(zone.rules.getValidOffsets(date).isNotEmpty())
    return AgendaNotice(date.atZone(zone).toInstant().toEpochMilli(), days, alarm)
}

internal fun TaskEntity.notice(): AgendaNotice? {
    noticeAt?.let { return AgendaNotice(it, noticeDays ?: 0, alarmTone == true) }
    return AgendaNotice((dueAt ?: return null) - (remindMinutes ?: return null) * 60_000L, 0, false)
}

internal fun CalendarEvent.notice(): AgendaNotice? {
    val at = noticeAt ?: (startAt - (remindMinutes ?: return null) * 60_000L)
    return AgendaNotice(at, if (noticeAt == null) repeatDays else noticeDays ?: 0, alarmTone == true)
}

internal fun CalendarEvent.finishedDays() = completedOn?.split(',')?.toSet().orEmpty()

// An occurrence has its own completion mark. Keep the original series anchor and reminders.
internal fun CalendarEvent.completeOccurrence(day: LocalDate, done: Boolean): CalendarEvent {
    require(appears(localStart().toLocalDate(), day, repeatDays))
    val marks = finishedDays()
    val updated = if (done) marks + day.toString() else marks - day.toString()
    return copy(completedOn = updated.sorted().joinToString(",").ifEmpty { null })
}

internal fun CalendarEvent.silencedOn(): Set<LocalDate> {
    val start = localStart()
    val minutes = if (noticeAt == null) remindMinutes ?: 0 else 0
    return finishedDays().mapTo(mutableSetOf()) {
        LocalDate.parse(it).atTime(start.toLocalTime()).atZone(start.zone).minusMinutes(minutes.toLong()).toLocalDate()
    }
}

internal suspend fun AppDatabase.updateAgenda(
    task: Boolean, owner: String, id: String, color: Int? = null,
    changeNotice: Boolean = false, notice: AgendaNotice? = null,
    occurrence: LocalDate? = null, done: Boolean? = null,
    zone: ZoneId = ZoneId.systemDefault()
) = withTransaction {
    require(color == null || color in 0..4)
    require(listOf(color != null, changeNotice, done != null).count { it } == 1)
    if (task) {
        require(done == null)
        val dao = taskDao()
        val old = requireNotNull(dao.owned(owner, id))
        val value = if (changeNotice) old.copy(
            remindMinutes = null, reminderId = null, noticeAt = notice?.at, noticeDays = notice?.days,
            alarmTone = notice?.alarm, creationZone = old.creationZone ?: zone.id
        ) else old.copy(swatch = color)
        dao.reviseTask(value, old)
    } else {
        val dao = lifeDao()
        val old = requireNotNull(dao.event(id))
        check(old.owner == owner)
        dao.save(when {
            done != null -> old.completeOccurrence(occurrence ?: old.localStart().toLocalDate(), done)
            changeNotice -> old.copy(remindMinutes = null, reminderId = null, noticeAt = notice?.at,
                noticeDays = notice?.days, alarmTone = notice?.alarm)
            else -> old.copy(swatch = color)
        })
    }
}
