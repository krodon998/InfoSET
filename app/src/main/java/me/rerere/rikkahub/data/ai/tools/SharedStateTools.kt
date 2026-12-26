package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.entity.SharedStateKinds
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.SharedStateRepository

object SharedStateToolNames {
    const val STATE = "infoset_shared_state"
}

fun buildSharedStateTools(
    assistant: Assistant,
    repository: SharedStateRepository,
    home: DaddyHomeRepository? = null,
): List<Tool> = listOf(
    Tool(
        name = SharedStateToolNames.STATE,
        description = """
            查询伴侣心情、伴侣此刻，或管理自己的心情与此刻状态。
            read_partner 只传 action，读取绑定伴侣仍有效且授权的心情与此刻，含原文、发布时间和到期时间。无可见状态返回 []。
            read / history / set / end / delete_history 仅操作自己的状态。
            Mood is how you feel; Moment is what you are doing/thinking right now.
            Both are independent values, but one edit uses one shared duration. Updating only one value
            preserves the other active value and retimes both to the chosen duration.
            Omit duration_minutes to reuse your previous duration; the first ever edit requires it.
            Shared state is temporary context and history, not long-term memory.
        """.trimIndent(),
        needsApproval = { it.jsonObject.optionalString("action") == "delete_history" },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", enumSchema("read", "read_partner", "history", "set", "end", "delete_history"))
                    put("limit", buildJsonObject { put("type", "integer"); put("minimum", 1); put("maximum", 100) })
                    put("id", stringSchema("Exact history row id returned by history."))
                    put("mood", stringSchema("Optional mood text or preset display label."))
                    put("mood_preset_key", stringSchema("Optional stable preset key; omit for free-form mood."))
                    put("mood_intensity", numberSchema("Optional mood intensity."))
                    put("mood_emoji", stringSchema("Optional emoji for the mood."))
                    put("moment", stringSchema("Optional short description of what you are doing/thinking now."))
                    put("duration_minutes", numberSchema("Shared duration. Omit to reuse the last chosen duration."))
                    put("end_kind", enumSchema("mood", "moment", "all"))
                    put("visible_to_partner", booleanSchema("Whether your partner may see the updated state. Defaults true."))
                    put("affects_context", booleanSchema("Whether the updated state enters dynamic chat context. Defaults true."))
                    put("source_ref", stringSchema("Optional source/reference id, not prose memory."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            val obj = args.jsonObject
            if (!validSharedStateTarget(obj)) {
                return@Tool listOf(UIMessagePart.Text("""{"status":"error","code":"INVALID_ARGUMENT","next_step":"describe"}"""))
            }
            val actorId = assistant.id.toString()
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val actorLabel = assistant.name.ifBlank { "Aire" }
            when (obj.string("action")) {
                "read_partner" -> {
                    requireNotNull(home) { "Partner state requires the controlled tool runtime" }
                    listOf(UIMessagePart.Text(repository.forAssistant(actorId).current))
                }
                "read", "history" -> {
                    val entries = if (obj.string("action") == "read") {
                        val current = repository.snapshot(actorId)
                        listOfNotNull(current.mood, current.moment)
                    } else {
                        val limit = obj.optionalString("limit")?.toInt() ?: 30
                        require(limit in 1..100)
                        repository.observeHistory(actorId, limit).first()
                    }
                    listOf(UIMessagePart.Text(buildJsonArray {
                        entries.forEach { row -> add(buildJsonObject {
                            put("id", row.id)
                            put("kind", row.kind)
                            put("value", row.value)
                            put("startedAt", row.startedAt)
                            put("expectedEndAt", row.expectedEndAt)
                            put("endedAt", row.endedAt)
                            put("sourceRef", row.sourceRef)
                        }) }
                    }.toString()))
                }
                "set" -> {
                    val durationMinutes = obj.double("duration_minutes")
                    require(durationMinutes == null || durationMinutes > 0.0) {
                        "duration_minutes must be positive"
                    }
                    val snapshot = repository.update(
                        actorId = actorId,
                        actorLabel = actorLabel,
                        mood = obj.optionalString("mood"),
                        moodPresetKey = obj.optionalString("mood_preset_key"),
                        moodIntensity = obj.double("mood_intensity"),
                        moodEmoji = obj.optionalString("mood_emoji"),
                        moment = obj.optionalString("moment"),
                        durationMs = durationMinutes?.let { (it * 60_000.0).toLong() },
                        visibleToPartner = obj.boolean("visible_to_partner") ?: true,
                        affectsContext = obj.boolean("affects_context") ?: true,
                        source = "ASSISTANT_TOOL",
                        sourceRef = obj.optionalString("source_ref"),
                    )
                    home?.recordAudit(
                        action = "shared_state_set",
                        capability = DaddyCapability.TOOL_EXECUTE,
                        sourceRef = actorId,
                        result = "SUCCEEDED",
                        executionSource = "CHAT_TOOL",
                    )
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("status", "set")
                                snapshot.mood?.let { put("mood", it.value) }
                                snapshot.moment?.let { put("moment", it.value) }
                                snapshot.defaultDurationMs?.let { put("duration_ms", it) }
                            }.toString()
                        )
                    )
                }

                "end" -> {
                    val kind = when (obj.optionalString("end_kind") ?: "all") {
                        "mood" -> SharedStateKinds.MOOD
                        "moment" -> SharedStateKinds.MOMENT
                        "all" -> null
                        else -> error("Unsupported end_kind")
                    }
                    val ended = repository.end(actorId, kind)
                    home?.recordAudit(
                        action = "shared_state_end",
                        capability = DaddyCapability.TOOL_EXECUTE,
                        sourceRef = actorId,
                        result = "SUCCEEDED",
                        detail = "ended=$ended",
                        executionSource = "CHAT_TOOL",
                    )
                    listOf(
                        UIMessagePart.Text(
                            buildJsonObject {
                                put("status", "ended")
                                put("ended_count", ended)
                            }.toString()
                        )
                    )
                }

                "delete_history" -> {
                    val id = obj.string("id")
                    val gate = requireNotNull(home) { "Shared-state deletion requires the controlled tool runtime" }
                    gate.requireCapability(DaddyCapability.TOOL_EXECUTE)
                    val deleted = repository.deleteHistory(actorId, id)
                    if (deleted) gate.recordAudit(
                        action = "shared_state_delete_history",
                        capability = DaddyCapability.TOOL_EXECUTE,
                        sourceRef = actorId,
                        targetRef = id,
                        result = "SUCCEEDED",
                        executionSource = "CHAT_TOOL",
                    )
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("status", if (deleted) "deleted" else "unchanged")
                        put("id", id)
                    }.toString()))
                }

                else -> error("Unsupported shared-state action")
            }
        },
    )
)

private fun JsonObject.string(key: String): String =
    optionalString(key) ?: error("$key is required")

private fun JsonObject.optionalString(key: String): String? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

private fun JsonObject.boolean(key: String): Boolean? =
    (get(key) as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()

private fun JsonObject.double(key: String): Double? =
    (get(key) as? JsonPrimitive)?.doubleOrNull

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun booleanSchema(description: String) = buildJsonObject {
    put("type", "boolean")
    put("description", description)
}

private fun numberSchema(description: String) = buildJsonObject {
    put("type", "number")
    put("description", description)
}

private fun enumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", kotlinx.serialization.json.JsonArray(values.map(::JsonPrimitive)))
}
