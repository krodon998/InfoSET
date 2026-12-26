package me.rerere.rikkahub.data.ai.tools

import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.repository.TaskRepository

internal class TaskCreateFailure(
    val field: String, val reason: String, val code: String = "INVALID_ARGUMENT", val taskId: String? = null,
) : IllegalArgumentException(reason) {
    fun response() = buildJsonObject {
        put("status", "error")
        put("code", code)
        put("field", field)
        put("reason", reason)
        taskId?.let { put("taskId", it) }
        put("next_step", if (taskId != null) "read" else "describe")
    }
}

/** The owner has already been resolved from the active assistant and scope grant. */
internal suspend fun createTaskFromTool(owner: String, args: JsonObject, tasks: TaskRepository): TaskEntity {
    fun field(key: String) = (args[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
    fun invalid(key: String, reason: String): Nothing = throw TaskCreateFailure(key, reason)
    fun number(key: String, fallback: Int): Int = field(key)?.let {
        it.toIntOrNull() ?: invalid(key, "请填写整数。")
    } ?: fallback
    fun <T> parse(key: String, example: String, read: (String) -> T) = field(key)?.let {
        try { read(it) } catch (_: DateTimeException) { invalid(key, example) }
    }
    val request = field("requestId")
    val explicit = field("taskId")
    if ("requestId" in args && (request == null || request.length > 128 || explicit != null)) {
        invalid("requestId", "requestId 需为 1 至 128 个字符，和自定 taskId 二选一。")
    }
    val id = explicit ?: request?.let {
        UUID.nameUUIDFromBytes("infoset_tasks/create/$owner/$it".toByteArray()).toString()
    } ?: UUID.randomUUID().toString()
    val title = field("title") ?: invalid("title", "新建待办需要非空标题。")
    val parent = field("parentId")
    if (parent == id) invalid("parentId", "待办不能作为自己的子项。")
    val zone = parse("zone", "请使用时区名，如 Asia/Shanghai。", ZoneId::of) ?: ZoneId.systemDefault()
    val scheduled = parse("scheduledFor", "计划日格式为 YYYY-MM-DD。", LocalDate::parse)
    val due = parse("dueLocal", "本地截止时间格式为 YYYY-MM-DDTHH:mm。") { LocalDateTime.parse(it.replace(' ', 'T')) }
    val dueMillis = due?.let {
        if (zone.rules.getValidOffsets(it).isEmpty()) invalid("dueLocal", "该时区跳过了这个本地时间。")
        try { it.atZone(zone).toInstant().toEpochMilli() }
        catch (_: ArithmeticException) { invalid("dueLocal", "截止时间超出范围。") }
    }
    val created = field("createdAt")?.let {
        it.toLongOrNull()?.takeIf { time -> time >= 0L } ?: invalid("createdAt", "创建时间需要非负毫秒时间戳。")
    }
    val details = field("details").orEmpty()
    val days = number("repeatDays", 0)
    val minutes = number("remindMinutes", -1).takeUnless { it == -1 }
    if (days !in 0..365 || days > 0 && (due == null || parent != null)) {
        invalid("repeatDays", "重复天数为 1 至 365，需填写 dueLocal 且限顶层待办。0 表示关闭。")
    }
    if (minutes != null && (minutes !in 0..10080 || due == null)) {
        invalid("remindMinutes", "提醒需填写 dueLocal，提前 0 至 10080 分钟，关闭用 -1。")
    }
    fun conflict(): Nothing = throw TaskCreateFailure(
        if (request == null) "taskId" else "requestId", "编号已被使用，先核对原待办。", "REQUEST_CONFLICT", id,
    )
    fun verify(row: TaskEntity): TaskEntity {
        if (row.archivedAt != null || row.deletedAt != null || row.title != title || row.parentTaskId != parent ||
            row.details.orEmpty() != details || row.dueAt != dueMillis || row.scheduledFor != scheduled?.toString() ||
            (row.repeatDays ?: 0) != days || row.remindMinutes != minutes ||
            (created != null && row.createdAt != created) || ("zone" in args && row.creationZone != zone.id)) conflict()
        return row
    }
    tasks.readOwned(owner, id)?.let { return verify(it) }
    if (parent != null && tasks.readOwned(owner, parent)?.let { it.archivedAt == null && it.deletedAt == null } != true) {
        invalid("parentId", "请指定本人仍可用的父任务。")
    }
    try {
        tasks.create(owner, id, title, parent, created ?: System.currentTimeMillis(), scheduled, due, zone, details, days, minutes)
    } catch (_: IllegalArgumentException) {
        conflict()
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: IllegalStateException) {
        // A concurrent insert can race the initial lookup. Only confirm an exact read-back.
        return verify(tasks.readOwned(owner, id) ?: conflict())
    }
    return verify(tasks.readOwned(owner, id) ?: throw TaskCreateFailure(
        "taskId", "写入后未能按编号读回，请先查列表。", "WRITE_UNCONFIRMED", id,
    ))
}
