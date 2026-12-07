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
    description = "待办、子任务、计划与到期时间。List, read, create, edit, complete, reopen, archive, restore or delete tasks using the shared task service. Bulk complete/reopen/archive/restore/delete accepts up to 100 stable task ids and runs in one Room transaction. Own tasks are the default. scope=user needs TASK_USER_MANAGE. createdAt preserves imported historical creation time. Delete is irreversible and requires confirmation. For reminders use infoset_recovery_schedule.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("delete", "bulk_delete") },
    parameters = { InputSchema.Obj(buildJsonObject {
        fun choices(vararg values: String) = buildJsonObject {
            put("type", "string"); put("enum", JsonArray(values.map(::JsonPrimitive)))
        }
        put("action", choices("list", "read", "create", "edit", "complete", "reopen", "archive", "restore", "delete",
            "bulk_complete", "bulk_reopen", "bulk_archive", "bulk_restore", "bulk_delete"))
        put("scope", choices("self", "user"))
        put("list", choices("TODAY", "PLANNED", "ALL", "COMPLETED", "ARCHIVED"))
        for (key in listOf("taskId", "parentId", "title", "scheduledFor", "dueLocal", "zone", "query", "after"))
            put(key, buildJsonObject { put("type", "string") })
        put("limit", buildJsonObject { put("type", "integer") })
        put("createdAt", buildJsonObject { put("type", "integer") })
        put("taskIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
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
            val requested = arg("list") ?: "ALL"
            val limit = args["limit"]?.jsonPrimitive?.int ?: 50
            require(limit in 1..100)
            val now = Instant.now()
            val source = if (requested == "ARCHIVED") repository.observeManaged(owner).first() else repository.observeOwned(owner).first()
            val rows = source.filter {
                val statusMatch = if (requested == "ARCHIVED") it.archivedAt != null && it.deletedAt == null
                    else it.archivedAt == null && it.deletedAt == null && TaskList.valueOf(requested).includes(it, now)
                statusMatch && it.id > arg("after").orEmpty() && it.title.contains(arg("query").orEmpty(), true)
            }.sortedBy { it.id }.take(limit + 1)
            buildJsonObject {
                put("tasks", JsonArray(rows.take(limit).map(::project)))
                if (rows.size > limit) put("next", rows[limit - 1].id)
            }
        } else if (action.startsWith("bulk_")) {
            val ids = args["taskIds"]?.jsonArray?.map { it.jsonPrimitive.content }?.distinct().orEmpty()
            require(ids.isNotEmpty() && ids.size <= 100) { "taskIds must contain 1..100 unique ids" }
            when (action) {
                "bulk_complete" -> repository.completeBatch(owner, ids)
                "bulk_reopen" -> repository.reopenBatch(owner, ids)
                "bulk_archive" -> repository.retireBatch(owner, ids, false)
                "bulk_restore" -> repository.restoreBatch(owner, ids)
                "bulk_delete" -> repository.retireBatch(owner, ids, true)
                else -> error("Unknown task bulk action")
            }
            home.recordAudit("TASK_" + action.uppercase(), DaddyCapability.TOOL_EXECUTE,
                sourceRef = actor, targetRef = ids.joinToString(","), result = "SUCCEEDED", executionSource = "CHAT_TOOL")
            buildJsonObject { put("status", action.removePrefix("bulk_")); put("changed", ids.size); put("taskIds", JsonArray(ids.map(::JsonPrimitive))) }
        } else {
            val id = requireNotNull(arg("taskId")).also { require(it.isNotBlank()) }
            if (action == "create") {
                val zone = arg("zone")?.let(ZoneId::of) ?: ZoneId.systemDefault()
                val scheduled = arg("scheduledFor")?.takeIf(String::isNotBlank)?.let(LocalDate::parse)
                val due = arg("dueLocal")?.takeIf(String::isNotBlank)?.let(LocalDateTime::parse)
                val createdAt = args["createdAt"]?.jsonPrimitive?.longOrNull ?: System.currentTimeMillis()
                repository.create(owner, id, requireNotNull(arg("title")), arg("parentId"), createdAt, scheduled, due, zone)
            }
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
                "restore" -> repository.restore(owner, id)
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
