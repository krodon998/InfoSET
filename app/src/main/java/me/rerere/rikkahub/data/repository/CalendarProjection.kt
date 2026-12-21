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
    private val plans = tasks.flatMap { task ->
        listOfNotNull(
            task.scheduledFor?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
            task.dueAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.of(task.creationZone ?: "UTC")).toLocalDate() }
        )
            .distinct().map { it to task }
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
            plans[day].orEmpty().sortedBy { it.dueAt ?: Long.MAX_VALUE }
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
        return (upcoming.keys + plans.keys).filter { it >= from }.sorted().map { date ->
            date to DayPlan(
                upcoming[date].orEmpty().sortedBy { dates.getValue(it).toLocalTime() },
                plans[date].orEmpty().sortedBy { it.dueAt ?: Long.MAX_VALUE }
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
