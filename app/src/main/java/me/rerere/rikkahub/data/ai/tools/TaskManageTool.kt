package me.rerere.rikkahub.data.ai.tools

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.repository.*

/** Reuses the same owner-scoped TaskRepository/Room transitions as TaskPage. */
internal fun taskManageTool(actor: String, repository: TaskRepository, home: DaddyHomeRepository) = Tool(
    name = "infoset_tasks",
    description = "待办、子任务、计划与到期时间。List, read, create, edit, complete, reopen, archive or delete tasks using the shared task service. Own tasks are the default. scope=user needs the separately granted TASK_USER_MANAGE capability. Use a stable taskId for idempotent creation. Delete is irreversible and requires individual confirmation. For reminders use infoset_recovery_schedule; it is a separate object, not a duplicate Task.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content == "delete" },
    parameters = { InputSchema.Obj(buildJsonObject {
        fun choices(vararg values: String) = buildJsonObject {
            put("type", "string"); put("enum", JsonArray(values.map(::JsonPrimitive)))
        }
        put("action", choices("list", "read", "create", "edit", "complete", "reopen", "archive", "delete"))
        put("scope", choices("self", "user"))
        put("list", choices("TODAY", "PLANNED", "ALL", "COMPLETED"))
        for (key in listOf("taskId", "parentId", "title", "scheduledFor", "dueLocal", "zone", "query", "after"))
            put(key, buildJsonObject { put("type", "string") })
        put("limit", buildJsonObject { put("type", "integer") })
    }, listOf("action")) },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.contentOrNull
        val action = requireNotNull(arg("action"))
        val owner = when (arg("scope") ?: "self") {
            "self" -> actor
            "user" -> {
                home.requireCapability(DaddyCapability.TASK_USER_MANAGE)
                INFOSET_USER_ACTOR_ID
            }
            else -> error("Unknown task scope")
        }
        fun project(row: TaskEntity) = buildJsonObject {
            put("taskId", row.id)
            put("ownerId", row.ownerId)
            if (row.deletedAt != null) put("status", "deleted")
            else if (row.archivedAt != null) put("status", "archived")
            else {
                put("status", if (row.completedAt != null) "completed" else "active")
                put("title", row.title)
                row.parentTaskId?.let { put("parentId", it) }
                row.scheduledFor?.let { put("scheduledFor", it) }
                row.dueAt?.let { put("dueAt", it) }
                row.creationZone?.let { put("zone", it) }
                row.completedAt?.let { put("completedAt", it) }
            }
        }
        val result = if (action == "list") {
            val list = TaskList.valueOf(arg("list") ?: "ALL")
            val limit = args["limit"]?.jsonPrimitive?.int ?: 50
            require(limit in 1..100)
            val now = Instant.now()
            val rows = repository.observeOwned(owner).first().filter {
                it.archivedAt == null && it.deletedAt == null && list.includes(it, now) &&
                    it.id > arg("after").orEmpty() && it.title.contains(arg("query").orEmpty(), true)
            }.sortedBy { it.id }.take(limit + 1)
            buildJsonObject {
                put("tasks", JsonArray(rows.take(limit).map(::project)))
                if (rows.size > limit) put("next", rows[limit - 1].id)
            }
        } else {
            val id = requireNotNull(arg("taskId")).also { require(it.isNotBlank()) }
            if (action == "create") repository.create(owner, id, requireNotNull(arg("title")), arg("parentId"))
            else if (action == "edit") {
                val old = requireNotNull(repository.readOwned(owner, id)) { "Task unavailable" }
                val zone = old.creationZone?.let(ZoneId::of) ?: arg("zone")?.let(ZoneId::of) ?: ZoneId.systemDefault()
                val scheduled = if ("scheduledFor" in args) arg("scheduledFor")?.takeIf(String::isNotBlank)?.let(LocalDate::parse)
                    else old.scheduledFor?.let(LocalDate::parse)
                val due = if ("dueLocal" in args) arg("dueLocal")?.takeIf(String::isNotBlank)?.let(LocalDateTime::parse)
                    else old.dueAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
                repository.edit(owner, id, arg("title") ?: old.title, scheduled, due, zone)
            } else when (action) {
                "read" -> Unit
                "complete" -> repository.complete(owner, id)
                "reopen" -> repository.reopen(owner, id)
                "archive" -> repository.retire(owner, id, false)
                "delete" -> repository.retire(owner, id, true)
                else -> error("Unknown task action")
            }
            val persisted = requireNotNull(repository.readOwned(owner, id)) { "Task unavailable" }
            if (action != "read") home.recordAudit("TASK_" + action.uppercase(),
                DaddyCapability.TOOL_EXECUTE, sourceRef = actor, targetRef = id,
                result = "SUCCEEDED", executionSource = "CHAT_TOOL")
            project(persisted)
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
