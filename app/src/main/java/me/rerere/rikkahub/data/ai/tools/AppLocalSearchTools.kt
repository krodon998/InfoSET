package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.search.AppLocalSearchRuntime

fun buildAppLocalSearchTools(
    assistant: Assistant,
    runtime: AppLocalSearchRuntime,
): List<Tool> = listOf(
    Tool(
        name = "infoset_app_local_search",
        description = """
            Search exactly one InfoSET App at a time. Chat searches only the current actor's chat
            content. Settings and the App drawer return navigation entries only, never business
            content from another App. Use capabilities to list allowed App scopes and state to read
            this actor's persisted search navigation state. These scopes describe searchable apps only.
            For requests about available actions, use the callable tools supplied with this request.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", enumSchema("capabilities", "search", "state"))
                    put("app_id", stringSchema("Exactly one App id returned by capabilities."))
                    put("query", stringSchema("App-local query, at most 256 characters."))
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("minimum", 1)
                        put("maximum", AppLocalSearchRuntime.MAX_RESULTS)
                    })
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            val input = args.jsonObject
            val actorId = assistant.id.toString()
            val output = when (input.requiredString("action")) {
                "capabilities" -> buildJsonObject {
                    put("status", "listed")
                    put("scope_kind", "searchable_apps")
                    put("scopes", buildJsonArray {
                        runtime.capabilities().forEach { capability ->
                            add(buildJsonObject {
                                put("app_id", capability.appId)
                                put("result_kind", capability.kind.name.lowercase())
                            })
                        }
                    })
                }
                "search" -> {
                    val appId = input.requiredString("app_id")
                    val hits = runtime.search(
                        actorId = actorId,
                        appId = appId,
                        query = input.requiredString("query"),
                        limit = input["limit"]?.let { (it as? JsonPrimitive)?.intOrNull }
                            ?: DEFAULT_LIMIT,
                    )
                    buildJsonObject {
                        put("status", "searched")
                        put("app_id", appId)
                        put("results", buildJsonArray {
                            hits.forEach { hit ->
                                add(buildJsonObject {
                                    put("result_kind", hit.kind.name.lowercase())
                                    put("stable_id", hit.stableId)
                                    put("title", hit.title)
                                    hit.snippet?.let { put("snippet", it) }
                                    put("navigation_target", hit.navigationTarget)
                                })
                            }
                        })
                    }
                }
                "state" -> buildJsonObject {
                    put("status", "listed")
                    put("states", buildJsonArray {
                        runtime.states(actorId).forEach { state ->
                            add(buildJsonObject {
                                put("app_id", state.appId)
                                put("query", state.query)
                                put("mode", state.mode)
                                state.anchorKey?.let { put("anchor_key", it) }
                                put("updated_at", state.updatedAt)
                            })
                        }
                    })
                }
                else -> error("Unsupported App-local search action")
            }
            listOf(UIMessagePart.Text(output.toString()))
        },
    )
)

private const val DEFAULT_LIMIT = 20

private fun JsonObject.requiredString(key: String): String =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        ?: error("$key is required")

private fun stringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun enumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}
