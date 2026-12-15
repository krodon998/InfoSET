package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository

internal fun operationAuditTool(
    actor: String,
    home: DaddyHomeRepository,
) = Tool(
    name = "infoset_operation_audit",
    description = """
        Inspect InfoSET's high-level operation audit. Audit rows never contain credentials or private Vault bodies.
        Default scope=mine keeps rows whose source or target directly references this assistant.
        Use scope=all only when diagnosing system-wide maintenance. Optional filters are exact/substring matches.
    """.trimIndent().replace("\n", " "),
    parameters = {
        InputSchema.Obj(
            properties = buildJsonObject {
                put("scope", buildJsonObject {
                    put("type", "string")
                    put("enum", JsonArray(listOf("mine", "all").map(::JsonPrimitive)))
                })
                for (key in listOf("action", "capability", "result", "source", "target", "executionSource")) {
                    put(key, buildJsonObject { put("type", "string") })
                }
                put("limit", buildJsonObject {
                    put("type", "integer")
                    put("minimum", 1)
                    put("maximum", 100)
                })
            },
        )
    },
    execute = { raw ->
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        val args = raw.jsonObject
        val limit = args["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 100) ?: 50
        val scope = args["scope"]?.jsonPrimitive?.contentOrNull ?: "mine"
        val action = args["action"]?.jsonPrimitive?.contentOrNull
        val capability = args["capability"]?.jsonPrimitive?.contentOrNull
        val result = args["result"]?.jsonPrimitive?.contentOrNull
        val source = args["source"]?.jsonPrimitive?.contentOrNull
        val target = args["target"]?.jsonPrimitive?.contentOrNull
        val executionSource = args["executionSource"]?.jsonPrimitive?.contentOrNull

        fun String?.matchesFilter(filter: String?): Boolean =
            filter == null || this?.contains(filter, ignoreCase = true) == true

        val rows = home.observeRecentAudit().first().asSequence()
            .filter { event ->
                scope == "all" ||
                    event.sourceRef == actor ||
                    event.targetRef == actor ||
                    event.sourceRef?.contains(actor) == true ||
                    event.targetRef?.contains(actor) == true
            }
            .filter { it.action.matchesFilter(action) }
            .filter { it.capability.matchesFilter(capability) }
            .filter { it.result.matchesFilter(result) }
            .filter { it.sourceRef.matchesFilter(source) }
            .filter { it.targetRef.matchesFilter(target) }
            .filter { it.executionSource.matchesFilter(executionSource) }
            .take(limit)
            .toList()

        listOf(UIMessagePart.Text(buildJsonObject {
            put("scope", scope)
            put("count", rows.size)
            put("events", buildJsonArray {
                rows.forEach { event ->
                    add(buildJsonObject {
                        put("id", event.id)
                        put("action", event.action)
                        put("capability", event.capability)
                        put("executionSource", event.executionSource)
                        put("sourceRef", event.sourceRef)
                        put("targetRef", event.targetRef)
                        put("result", event.result)
                        put("detail", event.detail)
                        put("occurredAt", event.occurredAt)
                    })
                }
            })
        }.toString()))
    },
)
