package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import java.time.ZoneId

object RecoverySchedulerToolNames {
    const val SCHEDULE = "infoset_recovery_schedule"
}

fun buildRecoverySchedulerTools(
    assistant: Assistant,
    repository: RecoverySchedulerRepository,
): List<Tool> = listOf(
    Tool(
        name = RecoverySchedulerToolNames.SCHEDULE,
        description = """
            Manage the requesting actor's durable InfoSET reminders and inspect recovery scheduler state.
            Past one-shot reminders restored from backup become missed without notification; recurring reminders
            skip historical occurrences; overdue scheduled Now posts publish once at the actual recovery time.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", recoveryEnumSchema("list", "status", "create_one_shot", "create_recurring", "cancel"))
                    put("reminder_id", recoveryStringSchema("Existing reminder id."))
                    put("title", recoveryStringSchema("Reminder title."))
                    put("due_at_epoch_ms", recoveryIntegerSchema("First future occurrence in epoch milliseconds."))
                    put("recurrence_interval_ms", recoveryIntegerSchema("Positive fixed recurrence interval in milliseconds."))
                    put("time_zone_id", recoveryStringSchema("IANA time zone id captured at creation."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            val obj = args.jsonObject
            val actorId = assistant.id.toString()
            val result = when (obj.recoveryString("action")) {
                "list" -> buildJsonObject {
                    put("status", "listed")
                    put("actor_id", actorId)
                    put("reminders", buildJsonArray {
                        repository.observeReminders(actorId).first().forEach { reminder ->
                            add(buildJsonObject {
                                put("reminder_id", reminder.id)
                                put("title", reminder.title)
                                put("due_at", reminder.dueAt)
                                put("status", reminder.status)
                                reminder.recurrenceIntervalMillis?.let { put("recurrence_interval_ms", it) }
                            })
                        }
                    })
                }
                "status" -> buildJsonObject {
                    put("status", "listed")
                    put("actor_id", actorId)
                    put("checkpoints", JsonArray(repository.listCheckpoints(actorId).map { row ->
                        buildJsonObject {
                            put("source_kind", row.sourceKind)
                            put("source_object_id", row.sourceObjectId)
                            put("occurrence_id", row.occurrenceId)
                            put("scheduled_at", row.scheduledAt)
                            put("state", row.status)
                            row.processedAt?.let { put("processed_at", it) }
                        }
                    }))
                }
                "create_one_shot", "create_recurring" -> {
                    val recurring = obj.recoveryString("action") == "create_recurring"
                    val reminder = repository.createReminder(
                        actorId = actorId,
                        title = obj.recoveryString("title"),
                        dueAt = obj.recoveryLong("due_at_epoch_ms"),
                        recurrenceIntervalMillis = if (recurring) {
                            obj.recoveryLong("recurrence_interval_ms")
                        } else {
                            null
                        },
                        originalTimeZoneId = obj.recoveryOptionalString("time_zone_id")
                            ?: ZoneId.systemDefault().id,
                    )
                    buildJsonObject {
                        put("status", "scheduled")
                        put("reminder_id", reminder.id)
                        put("due_at", reminder.dueAt)
                        reminder.recurrenceIntervalMillis?.let { put("recurrence_interval_ms", it) }
                    }
                }
                "cancel" -> {
                    val id = obj.recoveryString("reminder_id")
                    repository.cancelReminder(id, actorId)
                    buildJsonObject {
                        put("status", "cancelled")
                        put("reminder_id", id)
                    }
                }
                else -> error("Unsupported recovery schedule action")
            }
            listOf(UIMessagePart.Text(result.toString()))
        },
    )
)

private fun JsonObject.recoveryString(key: String): String =
    recoveryOptionalString(key) ?: error("$key is required")

private fun JsonObject.recoveryOptionalString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

private fun JsonObject.recoveryLong(key: String): Long =
    (get(key) as? JsonPrimitive)?.longOrNull ?: error("$key is required")

private fun recoveryStringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun recoveryIntegerSchema(description: String) = buildJsonObject {
    put("type", "integer")
    put("description", description)
}

private fun recoveryEnumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}
