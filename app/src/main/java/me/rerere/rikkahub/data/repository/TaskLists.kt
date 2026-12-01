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
        val zone = task.creationZone?.let(ZoneId::of) ?: return false
        val today = now.atZone(zone).toLocalDate()
        return task.scheduledFor == today.toString() ||
            task.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() } == today
    }
}

fun TaskEntity.isOverdue(now: Instant) =
    completedAt == null && dueAt != null && dueAt < now.toEpochMilli()
