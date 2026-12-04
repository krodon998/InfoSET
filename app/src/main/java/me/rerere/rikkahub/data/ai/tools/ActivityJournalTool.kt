package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.*
import me.rerere.rikkahub.data.repository.*

internal fun activityJournalTool(actor: Uuid, store: SettingsStore, home: DaddyHomeRepository) = Tool(
    name = "activity_journal",
    description = "查看活动账本，记录已完成的活动，查询或调整自己已有的自主活动设置。List returns dates, titles and outcomes in the requested epoch-ms range. Record a real completed activity. Policy is scoped to the current assistant.",
    needsApproval = { it.jsonObject["action"]?.jsonPrimitive?.content in setOf("update_policy", "delete") },
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("list","record","delete","policy","update_policy").map(::JsonPrimitive))) })
        for (key in listOf("from","until","heartbeatIntervalMinutes","activeStartMinutes","activeEndMinutes","maxActivitiesPerDay"))
            put(key, buildJsonObject { put("type","integer") })
        for (key in listOf("enabled", "paused")) put(key, buildJsonObject { put("type","boolean") })
        for (key in listOf("id", "title", "summary")) put(key, buildJsonObject { put("type","string") })
        put("category", buildJsonObject { put("type","string"); put("enum", JsonArray(ActivityCategory.entries.map { JsonPrimitive(it.name) })) })
        put("allowedKinds", buildJsonObject { put("type","array"); put("items", buildJsonObject {
            put("type","string"); put("enum", JsonArray(AutonomousActivityKind.entries.map { JsonPrimitive(it.name) }))
        }) })
    }, listOf("action")) },
    execute = { raw ->
        val args = raw.jsonObject
        val action = args.getValue("action").jsonPrimitive.content
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val result = when (action) {
            "policy", "update_policy" -> {
                if (action == "update_policy") {
                    home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                    home.requireCapability(DaddyCapability.BACKGROUND_WAKE)
                    fun bounded(key: String, fallback: Int, range: IntRange): Int =
                        (args[key]?.jsonPrimitive?.int ?: fallback).also { require(it in range) { "Invalid $key" } }
                    store.update { current -> current.updateActivityPolicy(actor) { policy ->
                        policy.copy(
                            enabled = args["enabled"]?.jsonPrimitive?.boolean ?: policy.enabled,
                            paused = args["paused"]?.jsonPrimitive?.boolean ?: policy.paused,
                            heartbeatIntervalMinutes = bounded("heartbeatIntervalMinutes", policy.heartbeatIntervalMinutes, 30..720),
                            activeStartMinutes = bounded("activeStartMinutes", policy.activeStartMinutes, 0..1439),
                            activeEndMinutes = bounded("activeEndMinutes", policy.activeEndMinutes, 0..1439),
                            maxActivitiesPerDay = bounded("maxActivitiesPerDay", policy.maxActivitiesPerDay, 1..12),
                            allowedKinds = args["allowedKinds"]?.jsonArray?.map { AutonomousActivityKind.valueOf(it.jsonPrimitive.content) }?.toSet() ?: policy.allowedKinds,
                        )
                    } }
                    home.recordAudit("UPDATE_ACTIVITY_POLICY", DaddyCapability.SETTINGS_WRITE, actor.toString(), result = "SUCCEEDED", executionSource = "CHAT_TOOL")
                }
                Json.encodeToJsonElement(AutonomousActivityPolicy.serializer(), store.awaitLoaded().activityPolicyFor(actor))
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
                    for (row in home.observeActivities(ActivityRange(from, until)).first().take(100)) add(buildJsonObject {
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
