package me.rerere.rikkahub.data.repository

import kotlinx.serialization.json.*
import me.rerere.ai.core.INTENT_PAGE_SIZE
import me.rerere.rikkahub.data.db.entity.TaskEntity
import me.rerere.rikkahub.data.vault.IntentRecord
import me.rerere.rikkahub.data.vault.IntentTaskTarget
import me.rerere.rikkahub.data.vault.field

internal fun TaskEntity.intentTarget() = IntentTaskTarget(id, createdAt, dueAt.takeIf { (repeatDays ?: 0) > 0 })

/** A single owner snapshot for the entire page, independent of hidden children and list filters. */
internal class IntentProjection(rows: List<TaskEntity>) {
    private val tasks = rows.associateBy { it.id }
    private val progress = taskProgressById(rows)

    fun row(record: IntentRecord, ref: String = record.id.toString()): JsonObject {
        val target = record.target
        val task = tasks[target?.id]
        val steps = progress[target?.id]
        val state = when {
            target == null -> "UNLINKED"
            task == null || task.createdAt != target.createdAt -> "UNAVAILABLE"
            task.deletedAt != null -> "DELETED"
            task.archivedAt != null -> "ARCHIVED"
            task.intentTarget() != target -> "OCCURRENCE_CHANGED"
            else -> steps?.state?.name ?: "UNAVAILABLE"
        }
        val current = when (state) {
            "DONE", "IN_PROGRESS" -> state
            "PENDING" -> if (record.state == "IN_PROGRESS") record.state else state
            else -> record.state
        }
        return buildJsonObject {
            put("ref", ref)
            put("version", record.version)
            put("createdAt", record.created)
            put("state", state)
            put("intentState", current)
            put("priority", record.plan["priority"] ?: JsonPrimitive("NORMAL"))
            put("trigger", record.plan["trigger"] ?: JsonPrimitive("MANUAL"))
            for (key in listOf("triggerAt", "dueAt", "object_ref", "duplicateOf")) {
                record.plan[key]?.let { put(key, it) }
            }
            put("archived", record.archived)
            put("canUndo", record.prior != null || record.reservation != null)
            record.receipt?.let { put("receipt", it) }
            if (record.reservation != null) put("promotionPending", true)
            if (target != null) put("taskId", target.id)
            if (steps != null && state == steps.state.name) {
                put("completedSteps", steps.done)
                put("totalSteps", steps.total)
            }
        }
    }

    private fun readyOnWake(item: JsonObject, now: Long): Boolean {
        if (item["archived"] == JsonPrimitive(true) ||
            item.field("intentState") !in setOf("PENDING", "IN_PROGRESS") ||
            item.field("state") !in setOf("UNLINKED", "PENDING", "IN_PROGRESS") ||
            item["promotionPending"] == JsonPrimitive(true)) return false
        return when (item.field("trigger")) {
            "NEXT_WAKE" -> true
            "AT_TIME" -> item["triggerAt"]?.jsonPrimitive?.long?.let { it <= now } == true
            "ON_DEADLINE" -> item["dueAt"]?.jsonPrimitive?.long?.let { it <= now } == true
            else -> false
        }
    }

    fun page(source: List<IntentRecord>, args: JsonObject): JsonObject {
        val duplicateKeys = if (args["duplicatesOnly"] == JsonPrimitive(true)) {
            source.groupingBy { it.bodyKey }.eachCount().filterValues { it > 1 }.keys
        } else null
        val exact = args.filterKeys { it in setOf("archived", "intentState", "priority", "trigger", "object_ref") }
        val wake = args["wakeAt"]?.jsonPrimitive?.long
        val due = args["dueBefore"]?.jsonPrimitive?.long
        val linked = args["linked"]?.jsonPrimitive?.boolean
        val after = args["after"]?.jsonPrimitive?.content?.lowercase().orEmpty()
        val limit = args["limit"]?.jsonPrimitive?.int ?: INTENT_PAGE_SIZE
        val found = source.asSequence()
            .filter { duplicateKeys == null || it.bodyKey in duplicateKeys }
            .filter { linked == null || linked == (it.target != null) }
            .map { row(it) }
            .filter { item -> wake == null || readyOnWake(item, wake) }
            .filter { item -> exact.all { (key, value) -> item[key] == value } }
            .filter { item -> due == null || item["dueAt"]?.jsonPrimitive?.long?.let { it <= due } == true }
            .sortedBy { it.field("ref") }.toList()
        val page = found.asSequence().filter { it.field("ref") > after }.take(limit + 1).toList()
        return buildJsonObject {
            put("items", JsonArray(page.take(limit)))
            put("total", found.size)
            put("hasMore", page.size > limit)
            if (page.size > limit) put("next", page[limit - 1].getValue("ref"))
        }
    }
}
