package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import java.time.LocalDateTime
import java.time.ZoneId

object RecoverySchedulerToolNames {
    const val SCHEDULE = "infoset_recovery_schedule"
}

fun buildRecoverySchedulerTools(
    assistant: Assistant,
    repository: RecoverySchedulerRepository,
    home: DaddyHomeRepository? = null,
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
                    put(
                        "action",
                        recoveryEnumSchema(
                            "list",
                            "status",
                            "create_one_shot",
                            "create_recurring",
                            "edit_local_time",
                            "add_dependency",
                            "remove_dependency",
                            "cancel",
                        ),
                    )
                    put("reminder_id", recoveryStringSchema("Existing reminder id."))
                    put("title", recoveryStringSchema("Reminder title."))
                    put("due_at_epoch_ms", recoveryIntegerSchema("First future occurrence in epoch milliseconds."))
                    put("recurrence_interval_ms", recoveryIntegerSchema("Positive fixed recurrence interval in milliseconds."))
                    put("time_zone_id", recoveryStringSchema("IANA time zone id captured at creation."))
                    put(
                        "local_date_time",
                        recoveryStringSchema("ISO local date-time interpreted in the reminder's original time zone."),
                    )
                    put("dependent_kind", recoveryStringSchema("REMINDER or DYNAMIC_POST."))
                    put("dependent_id", recoveryStringSchema("Dependent source object id."))
                    put("prerequisite_kind", recoveryStringSchema("REMINDER or DYNAMIC_POST."))
                    put("prerequisite_id", recoveryStringSchema("Prerequisite source object id."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = args.jsonObject
            val action = obj.recoveryString("action")
            if (action !in setOf("list", "status")) {
                home?.requireCapability(DaddyCapability.BACKGROUND_WAKE)
            }
            val actorId = assistant.id.toString()
            val result = when (action) {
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
                                put("time_zone_id", reminder.originalTimeZoneId)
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
                            row.requiredPermission?.let { put("required_permission", it) }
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
                "edit_local_time" -> {
                    val reminder = repository.updateReminderInOriginalTimeZone(
                        reminderId = obj.recoveryString("reminder_id"),
                        actorId = actorId,
                        localDateTime = LocalDateTime.parse(obj.recoveryString("local_date_time")),
                    )
                    buildJsonObject {
                        put("status", "updated")
                        put("reminder_id", reminder.id)
                        put("due_at", reminder.dueAt)
                        put("time_zone_id", reminder.originalTimeZoneId)
                    }
                }
                "add_dependency", "remove_dependency" -> {
                    val add = obj.recoveryString("action") == "add_dependency"
                    val dependentKind = obj.recoveryString("dependent_kind")
                    val dependentId = obj.recoveryString("dependent_id")
                    val prerequisiteKind = obj.recoveryString("prerequisite_kind")
                    val prerequisiteId = obj.recoveryString("prerequisite_id")
                    if (add) {
                        repository.addDependency(
                            actorId,
                            dependentKind,
                            dependentId,
                            prerequisiteKind,
                            prerequisiteId,
                        )
                    } else {
                        repository.removeDependency(
                            actorId,
                            dependentKind,
                            dependentId,
                            prerequisiteKind,
                            prerequisiteId,
                        )
                    }
                    buildJsonObject {
                        put("status", if (add) "dependency_added" else "dependency_removed")
                        put("dependent_id", dependentId)
                        put("prerequisite_id", prerequisiteId)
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
            if (action !in setOf("list", "status")) {
                home?.recordAudit(
                    action = "RECOVERY_SCHEDULE_" + action.uppercase(),
                    capability = DaddyCapability.BACKGROUND_WAKE,
                    sourceRef = actorId,
                    targetRef = result["reminder_id"]?.jsonPrimitive?.contentOrNull,
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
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
