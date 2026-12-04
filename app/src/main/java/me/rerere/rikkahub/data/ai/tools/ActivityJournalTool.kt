package me.rerere.rikkahub.data.ai.tools

import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.sync.EncryptedSnapshotStore

@Serializable
internal data class ActivityPolicyChange(
    val actor: String,
    val before: AutonomousActivityPolicy,
    val after: AutonomousActivityPolicy,
)

internal fun activityJournalTool(
    actor: Uuid,
    store: SettingsStore,
    home: DaddyHomeRepository,
    revisionDirectory: File? = null,
) = Tool(
    name = "activity_journal",
    description = "查看活动账本，记录已完成的活动，查询或调整自己已有的自主活动设置。Policy changes are scoped to the current assistant. update_policy returns a rollback receipt in the controlled runtime; rollback_policy restores it only when the current policy still matches that change's after-state.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("update_policy", "rollback_policy", "delete") },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("list","start","finish","record","delete","policy","update_policy","rollback_policy").map(::JsonPrimitive))) })
        for (key in listOf("from","until","heartbeatIntervalMinutes","activeStartMinutes","activeEndMinutes","maxActivitiesPerDay","activeDurationMs","waitingDurationMs"))
            put(key, buildJsonObject { put("type","integer") })
        for (key in listOf("enabled", "paused")) put(key, buildJsonObject { put("type","boolean") })
        for (key in listOf("id", "title", "summary", "receipt")) put(key, buildJsonObject { put("type","string") })
        put("category", buildJsonObject { put("type","string"); put("enum", JsonArray(ActivityCategory.entries.map { JsonPrimitive(it.name) })) })
        put("result", buildJsonObject { put("type","string"); put("enum", JsonArray(ActivityResult.entries.map { JsonPrimitive(it.name) })) })
        put("failureReason", buildJsonObject { put("type","string") })
        put("allowedKinds", buildJsonObject { put("type","array"); put("items", buildJsonObject {
            put("type","string"); put("enum", JsonArray(AutonomousActivityKind.entries.map { JsonPrimitive(it.name) }))
        }) })
    }, listOf("action")) },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val result = when (action) {
            "policy", "update_policy", "rollback_policy" -> {
                var receipt: String? = null
                when (action) {
                    "update_policy" -> {
                        home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                        home.requireCapability(DaddyCapability.BACKGROUND_WAKE)
                        fun bounded(key: String, fallback: Int, range: IntRange): Int =
                            (args[key]?.jsonPrimitive?.int ?: fallback).also { require(it in range) { "Invalid $key" } }

                        store.update { current ->
                            val before = current.activityPolicyFor(actor)
                            val after = before.copy(
                                enabled = args["enabled"]?.jsonPrimitive?.boolean ?: before.enabled,
                                paused = args["paused"]?.jsonPrimitive?.boolean ?: before.paused,
                                heartbeatIntervalMinutes = bounded("heartbeatIntervalMinutes", before.heartbeatIntervalMinutes, 30..720),
                                activeStartMinutes = bounded("activeStartMinutes", before.activeStartMinutes, 0..1439),
                                activeEndMinutes = bounded("activeEndMinutes", before.activeEndMinutes, 0..1439),
                                maxActivitiesPerDay = bounded("maxActivitiesPerDay", before.maxActivitiesPerDay, 1..12),
                                allowedKinds = args["allowedKinds"]?.jsonArray
                                    ?.map { AutonomousActivityKind.valueOf(it.jsonPrimitive.content) }?.toSet()
                                    ?: before.allowedKinds,
                            )
                            if (after == before) return@update current
                            revisionDirectory?.let { directory ->
                                val id = UUID.randomUUID()
                                EncryptedSnapshotStore(directory, ActivityPolicyChange.serializer()).write(
                                    id,
                                    ActivityPolicyChange(actor.toString(), before, after),
                                )
                                receipt = id.toString()
                            }
                            current.updateActivityPolicy(actor) { after }
                        }
                        home.recordAudit(
                            "UPDATE_ACTIVITY_POLICY",
                            DaddyCapability.SETTINGS_WRITE,
                            actor.toString(),
                            targetRef = receipt,
                            result = "SUCCEEDED",
                            executionSource = "CHAT_TOOL",
                        )
                    }

                    "rollback_policy" -> {
                        home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                        home.requireCapability(DaddyCapability.BACKGROUND_WAKE)
                        val directory = requireNotNull(revisionDirectory) { "Policy revision storage is unavailable" }
                        val id = UUID.fromString(args.getValue("receipt").jsonPrimitive.content)
                        val snapshots = EncryptedSnapshotStore(directory, ActivityPolicyChange.serializer())
                        val change = snapshots.read(id)
                        require(change.actor == actor.toString()) { "Policy receipt belongs to another assistant" }
                        store.update { current ->
                            check(current.activityPolicyFor(actor) == change.after) {
                                "Activity policy changed after this receipt"
                            }
                            current.updateActivityPolicy(actor) { change.before }
                        }
                        home.recordAudit(
                            "ROLLBACK_ACTIVITY_POLICY",
                            DaddyCapability.SETTINGS_WRITE,
                            actor.toString(),
                            targetRef = id.toString(),
                            result = "SUCCEEDED",
                            executionSource = "CHAT_TOOL",
                        )
                        receipt = id.toString()
                    }
                }

                buildJsonObject {
                    put("policy", Json.encodeToJsonElement(
                        AutonomousActivityPolicy.serializer(),
                        store.awaitLoaded().activityPolicyFor(actor),
                    ))
                    receipt?.let { put("receipt", it) }
                    put("action", action)
                }
            }
            "start" -> {
                val title = args.getValue("title").jsonPrimitive.content.trim()
                require(title.isNotEmpty())
                val row = home.startAssistantActivity(
                    assistantId = actor.toString(),
                    category = ActivityCategory.valueOf(args.getValue("category").jsonPrimitive.content),
                    title = title,
                    summary = args["summary"]?.jsonPrimitive?.contentOrNull,
                )
                home.recordAudit(
                    "START_ACTIVITY",
                    DaddyCapability.ACTIVITY_JOURNAL_WRITE,
                    actor.toString(),
                    row.id,
                    "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
                buildJsonObject {
                    put("id", row.id)
                    put("status", row.result)
                    put("startedAt", row.startedAt)
                }
            }
            "finish" -> {
                val id = args.getValue("id").jsonPrimitive.content
                val result = ActivityResult.valueOf(args.getValue("result").jsonPrimitive.content)
                require(result != ActivityResult.RUNNING) { "finish result cannot be RUNNING" }
                val row = home.finishAssistantActivity(
                    assistantId = actor.toString(),
                    id = id,
                    result = result,
                    activeDurationMs = args["activeDurationMs"]?.jsonPrimitive?.longOrNull,
                    waitingDurationMs = args["waitingDurationMs"]?.jsonPrimitive?.longOrNull ?: 0,
                    summary = args["summary"]?.jsonPrimitive?.contentOrNull,
                    failureReason = args["failureReason"]?.jsonPrimitive?.contentOrNull,
                )
                home.recordAudit(
                    "FINISH_ACTIVITY",
                    DaddyCapability.ACTIVITY_JOURNAL_WRITE,
                    actor.toString(),
                    row.id,
                    "SUCCEEDED",
                    result.name,
                    "CHAT_TOOL",
                )
                buildJsonObject {
                    put("id", row.id)
                    put("status", row.result)
                    put("endedAt", row.endedAt)
                    put("activeDurationMs", row.activeDurationMs)
                    put("waitingDurationMs", row.waitingDurationMs)
                }
            }
            "record" -> {
                val title = args.getValue("title").jsonPrimitive.content.trim()
                require(title.isNotEmpty())
                val row = home.recordInstantActivity(category = ActivityCategory.valueOf(args.getValue("category").jsonPrimitive.content),
                    title = title, summary = args["summary"]?.jsonPrimitive?.content, executionSource = "CHAT_TOOL",
                    relatedKind = "assistant", relatedRef = actor.toString())
                buildJsonObject { put("id", row.id); put("result", row.result) }
            }
            "list" -> {
                home.requireCapability(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
                val until = args["until"]?.jsonPrimitive?.long ?: (System.currentTimeMillis() + 1)
                val from = args["from"]?.jsonPrimitive?.long ?: until - 86_400_000
                require(from >= 0 && from < until && until - from <= 31L * 86_400_000)
                buildJsonArray {
                    for (row in home.observeAssistantActivities(
                        actor.toString(),
                        ActivityRange(from, until),
                    ).first().take(100)) add(buildJsonObject {
                        put("id", row.id); put("category", row.category); put("title", row.title)
                        put("startedAt", row.startedAt); put("endedAt", row.endedAt); put("result", row.result)
                        put("relatedKind", row.relatedKind); put("relatedRef", row.relatedRef)
                    })
                }
            }
            "delete" -> {
                val id = args.getValue("id").jsonPrimitive.content
                val deleted = home.deleteAssistantActivity(actor.toString(), id)
                buildJsonObject { put("id", id); put("deleted", deleted) }
            }
            else -> error("Unknown journal action")
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
