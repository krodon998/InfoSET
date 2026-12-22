package me.rerere.rikkahub.data.ai.tools

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.repository.TaskRepository

/** The owner has already been resolved from the active assistant and scope grant. */
internal suspend fun createTaskFromTool(owner: String, args: JsonObject, tasks: TaskRepository): TaskEntity {
    fun field(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    fun number(key: String, fallback: Int): Int = field(key)?.let {
        requireNotNull(it.toIntOrNull()) { "$key 需要整数" }
    } ?: fallback
    val id = field("taskId") ?: UUID.randomUUID().toString()
    val title = requireNotNull(field("title")) { "新建待办需要 title" }
    val parent = field("parentId")
    require(parent != id) { "parentId 不能是待办自身" }
    val zone = field("zone")?.let { ZoneId.of(it) } ?: ZoneId.systemDefault()
    val scheduled = field("scheduledFor")?.let { LocalDate.parse(it) }
    val due = field("dueLocal")?.let { LocalDateTime.parse(it.replace(' ', 'T')) }
    val created = field("createdAt")?.let { requireNotNull(it.toLongOrNull()) { "createdAt 需要毫秒时间戳" } }
        ?: System.currentTimeMillis()
    val days = number("repeatDays", 0)
    val minutes = number("remindMinutes", -1).takeUnless { it == -1 }
    require(days in 0..365 && (days == 0 || (due != null && parent == null))) { "重复待办需要 dueLocal 且不能是子任务" }
    require(minutes == null || (minutes in 0..10080 && due != null)) { "提醒需要 dueLocal，关闭提醒用 -1" }
    tasks.create(owner, id, title, parent, created, scheduled, due, zone, field("details").orEmpty(), days, minutes)
    return checkNotNull(tasks.readOwned(owner, id)) { "未能核实新建的待办" }
}
