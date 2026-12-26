package me.rerere.rikkahub.data.repository

import java.time.*
import java.time.temporal.ChronoUnit
import me.rerere.rikkahub.data.db.entity.CalendarEvent
import me.rerere.rikkahub.data.db.entity.TaskEntity

internal data class DayPlan(val events: List<CalendarEvent>, val tasks: List<TaskEntity>) {
    val size get() = events.size + tasks.size
}

/** Compute dates only once per change to the underlying flows. Never clone database objects. */
internal class CalendarProjection(events: List<CalendarEvent>, tasks: List<TaskEntity>) {
    private val dates = events.associateWith { it.localStart() }
    private val singles = events.filter { it.repeatDays == 0 }.groupBy { dates.getValue(it).toLocalDate() }
    private val repeating = events.filter { it.repeatDays > 0 }
    private val spans = tasks.flatMap { t -> t.calendarSpans().map { it to t } }
    private val plans = spans.flatMap { (span, task) ->
        listOf(span.start, span.endInclusive).distinct().map { it to task }
    }.groupBy({ it.first }, { it.second })
    fun plan(day: LocalDate): DayPlan {
        val entries = singles[day].orEmpty() + repeating.filter {
            appears(dates.getValue(it).toLocalDate(), day, it.repeatDays)
        }
        return DayPlan(
            entries.sortedWith(
                compareByDescending<CalendarEvent> { it.allDay }
                    .thenBy { dates.getValue(it).toLocalTime() }
            ),
            spans.mapNotNull { (range, task) -> task.takeIf { day in range } }.sortedBy { it.dueAt ?: Long.MAX_VALUE }
        )
    }

    // List each recurrence by its next occurrence. Day view expands the series on any chosen date.
    fun upcoming(from: LocalDate): List<Pair<LocalDate, DayPlan>> {
        val upcoming = dates.keys.groupBy { e ->
            val start = dates.getValue(e).toLocalDate()
            if (start >= from || e.repeatDays == 0) {
                start
            } else {
                val interval = e.repeatDays.toLong()
                val gap = ChronoUnit.DAYS.between(start, from)
                start.plusDays((gap + interval - 1) / interval * interval)
            }
        }
        val tasks = spans.filter { it.first.endInclusive >= from }
            .distinctBy { it.second.id }
            .groupBy({ maxOf(it.first.start, from) }, { it.second })
        return (upcoming.keys + tasks.keys).filter { it >= from }.sorted().map { date ->
            date to DayPlan(
                upcoming[date].orEmpty().sortedBy { dates.getValue(it).toLocalTime() },
                tasks[date].orEmpty().sortedBy { it.dueAt ?: Long.MAX_VALUE }
            )
        }
    }

    fun search(term: String): List<Pair<LocalDate, DayPlan>> {
        runCatching { LocalDate.parse(term) }.getOrNull()?.let { return listOf(it to plan(it)) }
        val matches = dates.keys.filter { it.title.contains(term, true) || it.details.contains(term, true) }
            .groupBy { dates.getValue(it).toLocalDate() }
        val tasks = plans.mapValues { (_, items) ->
            items.filter {
                it.title.contains(term, true) || it.details.orEmpty().contains(term, true)
            }
        }.filterValues { it.isNotEmpty() }
        return (matches.keys + tasks.keys).sortedDescending().map {
            it to DayPlan(matches[it].orEmpty(), tasks[it].orEmpty())
        }
    }
}

/** A UI key includes the source table. An event and a task may share the same source ID. */
internal data class AgendaRow(val day: LocalDate?, val event: CalendarEvent? = null, val task: TaskEntity? = null) {
    init { require((event == null) != (task == null)) }
    val id = event?.id ?: checkNotNull(task).id
    val key = (if (event != null) "event/" else "task/") + id
    val owner = event?.owner ?: checkNotNull(task).ownerId
    val swatch = event?.swatch ?: task?.swatch ?: Math.floorMod(key.hashCode(), 5)
    val done = task?.completedAt != null || (event != null && day.toString() in event.finishedDays())
    val title = event?.title ?: checkNotNull(task).title
    val details = event?.details ?: task?.details.orEmpty()
    val zone = (event?.originalTimeZoneId ?: task?.creationZone)?.let(ZoneId::of) ?: ZoneId.systemDefault()
    val due = event?.localStart()?.toLocalTime()?.let { checkNotNull(day).atTime(it) }
        ?: task?.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
    val notice = event?.notice() ?: task?.notice()
    val repeat = event?.repeatDays ?: task?.repeatDays ?: 0
}

internal fun DayPlan.cards(day: LocalDate) =
    events.map { AgendaRow(day, event = it) } + tasks.map { AgendaRow(day, task = it) }

internal fun scheduleCards(
    events: List<CalendarEvent>, tasks: List<TaskEntity>, day: LocalDate,
    query: String, filter: TaskList, now: Instant, byDate: Boolean
): List<AgendaRow> {
    val exact = runCatching { LocalDate.parse(query) }.getOrNull()
    val anchor = exact ?: day
    val records = events.map { e ->
        val start = e.localStart()
        val first = start.toLocalDate()
        val target = when {
            exact != null -> exact
            filter == TaskList.TODAY -> now.atZone(start.zone).toLocalDate()
            filter == TaskList.COMPLETED -> e.finishedDays().maxOrNull()?.let(LocalDate::parse) ?: day
            else -> day
        }
        val interval = e.repeatDays.toLong()
        val distance = ChronoUnit.DAYS.between(first, target).coerceAtLeast(0)
        var occurrence = if (interval > 0) first.plusDays((distance + interval - 1) / interval * interval) else first
        if (interval > 0 && exact == null && filter == TaskList.PLANNED) {
            val marks = e.finishedDays()
            while (occurrence.toString() in marks) occurrence = occurrence.plusDays(interval)
        }
        AgendaRow(occurrence, event = e)
    } +
        tasks.filter { it.archivedAt == null && it.deletedAt == null }.map { t ->
            val zone = t.taskZone()
            val date = t.scheduledFor?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            val due = t.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
            val focus = if (exact == null && filter == TaskList.TODAY) now.atZone(zone).toLocalDate() else anchor
            AgendaRow(if (t.onCalendar(focus)) focus else date ?: due, task = t)
        }
    val matched = records.filter { row ->
        val include = row.task?.let { filter.includes(it, now) } ?: when (filter) {
            TaskList.ALL -> true
            TaskList.COMPLETED -> row.done
            TaskList.PLANNED -> !row.done
            TaskList.TODAY -> !row.done && row.day == now.atZone(row.zone).toLocalDate()
        }
        include && when {
            exact != null -> row.day == exact
            query.isBlank() -> true
            else -> row.title.contains(query, true) || row.details.contains(query, true)
        }
    }
    val ordered = if (byDate) matched.sortedWith(compareBy<AgendaRow>(
        { when { it.day == day -> 0; it.day == null -> 1; it.day < day -> 2; else -> 3 } },
        { it.day }, { it.due }, { it.key }
    )) else matched.sortedByDescending { it.task?.createdAt ?: it.event?.startAt }
    return ordered.sortedBy { it.done }
}
