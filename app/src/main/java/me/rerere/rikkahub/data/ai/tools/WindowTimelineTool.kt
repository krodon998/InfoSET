package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.repository.*

internal fun windowTimelineTool(owner: Uuid, store: SettingsStore, repo: ConversationRepository, home: DaddyHomeRepository) = Tool(
    name = "window_timeline_visibility",
    description = "从叙说时间线隐藏或恢复指定窗口的全部消息，保留窗口原文。Find this assistant's windows by title or message text, or page through all windows. Use search (optional query, after, hiddenOnly), then hide or restore explicit windowIds. Hidden messages disappear from the Narration timeline; every window remains readable in All Windows. Repeat searches with relevant terms when identifying work chats.",
    parameters = { InputSchema.Obj(buildJsonObject {
        put("action", buildJsonObject { put("type", "string"); put("enum", JsonArray(listOf("search", "hide", "restore").map(::JsonPrimitive))) })
        for (key in listOf("query", "after")) put(key, buildJsonObject { put("type", "string") })
        put("hiddenOnly", buildJsonObject { put("type", "boolean") })
        put("windowIds", buildJsonObject { put("type", "array"); put("items", buildJsonObject { put("type", "string") }) })
    }, listOf("action")) },
    execute = { raw ->
        val args = raw.jsonObject
        home.requireCapability(DaddyCapability.TOOL_EXECUTE)
        home.requireCapability(DaddyCapability.ARCHIVE_READ)
        val action = args.getValue("action").jsonPrimitive.content
        val result = buildJsonObject {
            when (action) {
                "search" -> {
                    val query = args["query"]?.jsonPrimitive?.content.orEmpty().trim()
                    val after = args["after"]?.jsonPrimitive?.content.orEmpty()
                    val hidden = store.awaitLoaded().timelineHiddenWindows[owner.toString()].orEmpty()
                    val hits = if (query.isEmpty()) emptySet() else repo.matchingTimelineWindows(query, owner)
                    val page = repo.getConversationsOfAssistant(owner).first().filter {
                        val id = it.id.toString()
                        id > after && (args["hiddenOnly"]?.jsonPrimitive?.boolean != true || id in hidden) &&
                            (it.title.contains(query, ignoreCase = true) || id in hits)
                    }.sortedBy { it.id.toString() }.take(51)
                    put("windows", buildJsonArray { page.take(50).forEach { window -> add(buildJsonObject {
                        val id = window.id.toString()
                        put("id", id); put("title", window.title); put("timelineHidden", id in hidden)
                        put("titleMatch", query.isNotEmpty() && window.title.contains(query, ignoreCase = true)); put("messageMatch", id in hits)
                    }) } })
                    if (page.size > 50) put("next", page[49].id.toString())
                }
                "hide", "restore" -> {
                    home.requireCapability(DaddyCapability.SETTINGS_WRITE)
                    val ids = args.getValue("windowIds").jsonArray.map { Uuid.parse(it.jsonPrimitive.content) }.toSet()
                    val changed = WindowTimelineVisibility(store, repo).change(owner, ids, action == "hide")
                    home.recordAudit("window_timeline_$action", DaddyCapability.SETTINGS_WRITE, sourceRef = owner.toString(),
                        targetRef = owner.toString(), result = "SUCCEEDED", detail = "selected=${ids.size} changed=$changed", executionSource = "CHAT_TOOL")
                    put("changed", changed)
                    put("timelineHidden", action == "hide")
                    put("windowIds", buildJsonArray { ids.forEach { add(it.toString()) } })
                }
                else -> error("Unknown window action")
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
