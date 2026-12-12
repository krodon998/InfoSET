package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.NavigationOriginRepository
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository

object NavigationOriginToolNames {
    const val INSPECT = "infoset_navigation_path"
}

/** Runtime inspection for the same durable path records used by the visible InfoOS navigator. */
fun buildNavigationOriginTools(
    assistant: Assistant,
    repository: NavigationOriginRepository,
    home: DaddyHomeRepository? = null,
): List<Tool> = listOf(
    Tool(
        name = NavigationOriginToolNames.INSPECT,
        description = """
            Inspect or close your own durable cross-app navigation paths. Paths preserve the real source route,
            destination route, tab, filter, scroll position and stable anchor. This tool cannot inspect another
            actor's path and cannot reveal source business content.
        """.trimIndent().replace("\n", " "),
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", navigationEnumSchema("list", "inspect", "complete"))
                    put("origin_id", navigationStringSchema("Navigation origin id for inspect or complete."))
                },
                required = listOf("action"),
            )
        },
        execute = { args ->
            home?.requireCapability(DaddyCapability.TOOL_EXECUTE)
            val obj = args.jsonObject
            val action = obj.navigationString("action")
            val actorId = assistant.id.toString()
            val result = when (action) {
                "list" -> buildJsonObject {
                    put("status", "listed")
                    put("paths", buildJsonArray {
                        repository.listActorOrigins(actorId).forEach { record ->
                            add(buildJsonObject {
                                put("origin_id", record.entity.id)
                                put("parent_origin_id", record.entity.parentOriginId)
                                put("source", "${record.source.appId}/${record.source.route}")
                                put("destination", "${record.destination.appId}/${record.destination.route}")
                                put("path_status", record.entity.status.lowercase())
                            })
                        }
                    })
                }
                "inspect" -> {
                    val path = repository.pathTo(obj.navigationString("origin_id"), actorId)
                    buildJsonObject {
                        put("status", "found")
                        put("path", buildJsonArray {
                            path.forEach { record ->
                                add(buildJsonObject {
                                    put("origin_id", record.entity.id)
                                    put("source", "${record.source.appId}/${record.source.route}")
                                    put("destination", "${record.destination.appId}/${record.destination.route}")
                                    put("selected_tab", record.sourceState.selectedTab)
                                    put("filter", record.sourceState.filter)
                                    put("scroll_index", record.sourceState.scrollIndex)
                                    put("scroll_offset", record.sourceState.scrollOffset)
                                    put("anchor", record.sourceState.anchor)
                                })
                            }
                        })
                    }
                }
                "complete" -> {
                    val id = obj.navigationString("origin_id")
                    val completed = repository.complete(id, actorId)
                    buildJsonObject {
                        put("status", if (completed) "completed" else "not_found")
                        put("origin_id", id)
                    }
                }
                else -> error("Unsupported navigation path action")
            }
            if (action == "complete") {
                home?.recordAudit(
                    action = "NAVIGATION_PATH_COMPLETE",
                    capability = DaddyCapability.TOOL_EXECUTE,
                    sourceRef = actorId,
                    targetRef = result["origin_id"]?.jsonPrimitive?.contentOrNull,
                    result = "SUCCEEDED",
                    executionSource = "CHAT_TOOL",
                )
            }
            listOf(UIMessagePart.Text(result.toString()))
        },
    )
)

private fun JsonObject.navigationString(key: String): String =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
        ?: error("$key is required")

private fun navigationStringSchema(description: String) = buildJsonObject {
    put("type", "string")
    put("description", description)
}

private fun navigationEnumSchema(vararg values: String) = buildJsonObject {
    put("type", "string")
    put("enum", JsonArray(values.map(::JsonPrimitive)))
}
