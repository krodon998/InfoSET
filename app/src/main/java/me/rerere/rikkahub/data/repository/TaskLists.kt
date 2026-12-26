package me.rerere.rikkahub.data.repository

import java.time.Instant
import java.time.ZoneId
import me.rerere.rikkahub.data.db.entity.TaskEntity

enum class TaskList(val label: String) {
    TODAY("今天"), PLANNED("计划"), ALL("全部"), COMPLETED("已完成");

    fun includes(task: TaskEntity, now: Instant): Boolean {
        if (this == ALL) return true
        if (this == COMPLETED) return task.completedAt != null
        if (task.completedAt != null) return false
        if (this == PLANNED) return task.scheduledFor != null || task.dueAt != null
        return task.onCalendar(now.atZone(task.taskZone()).toLocalDate())
    }
}

fun TaskEntity.isOverdue(now: Instant) =
    completedAt == null && dueAt != null && dueAt < now.toEpochMilli()

internal fun TaskEntity.taskZone(): ZoneId = creationZone?.let(ZoneId::of) ?: ZoneId.systemDefault()

// One compact range per task. Never allocate one row for every day of a long project.
internal fun TaskEntity.calendarRange(): ClosedRange<java.time.LocalDate>? {
    if (deletedAt != null || archivedAt != null) return null
    val plan = scheduledFor?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    val due = dueAt?.let { Instant.ofEpochMilli(it).atZone(taskZone()).toLocalDate() }
    if (due == null) return plan?.let { it..it }
    val start = plan ?: Instant.ofEpochMilli(createdAt).atZone(taskZone()).toLocalDate()
    val end = completedAt?.let { Instant.ofEpochMilli(it).atZone(taskZone()).toLocalDate() } ?: due
    return minOf(start, due, end)..minOf(due, end)
}

// A deliberately scheduled day after the deadline is an extra appointment. Do not
// stretch an overdue task across all intervening days or change its deadline.
internal fun TaskEntity.calendarSpans(): List<ClosedRange<java.time.LocalDate>> {
    val range = calendarRange() ?: return emptyList()
    val plan = scheduledFor?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    if (dueAt == null || plan == null || plan <= range.endInclusive) return listOf(range)
    if (completedAt != null && Instant.ofEpochMilli(completedAt).atZone(taskZone()).toLocalDate() < plan) {
        return listOf(range)
    }
    return listOf(range, plan..plan)
}

internal fun TaskEntity.onCalendar(day: java.time.LocalDate) = calendarSpans().any { day in it }
