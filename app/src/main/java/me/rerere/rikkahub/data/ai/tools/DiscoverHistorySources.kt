package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart

/** Each candidate carries the actual next read call. Import uses the fingerprint from that read. */
internal fun discoverHistorySources(registered: List<Tool>) = Tool(
    name = "discover_history_sources",
    description = "找以前的聊天、旧动态、未来信或来源文件；不知道路径时从这里开始。Discover bound repositories, current chat attachments, workspace and WebDAV sources. Compare candidates, follow the supplied scan call, inspect the original author, window and times, then import that same fingerprint. List an individual adapter and path to drill down.",
    needsApproval = { args ->
        val selected = args.jsonObject["source"]?.jsonPrimitive?.content
        (selected == null || selected == "workspace") && registered.any { it.name == "workspace_historical_import" && it.needsApproval(buildJsonObject { put("action","list") }) }
    },
    parameters = { InputSchema.Obj(buildJsonObject {
        for (key in listOf("source", "path", "query", "bindingId", "after", "domain")) put(key, buildJsonObject { put("type", "string") })
    }) },
    execute = { raw ->
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        val sources = linkedMapOf("attachment" to "archive_import_attachment", "github" to "memory_import_github_archive",
            "workspace" to "workspace_historical_import", "webdav" to "webdav_historical_import")
        val requested = arg("source")
        require(requested == null || requested in sources)
        val query = arg("query").orEmpty()
        val domain = arg("domain") ?: "chat"
        require(domain in setOf("chat","posts","mailbox"))
        val result = buildJsonArray {
            for ((source, initialTool) in sources) {
                if (requested != null && requested != source) continue
                val binding = arg("bindingId")
                val githubFiles = source == "github" && binding != null
                val toolName = if (githubFiles && domain != "chat") "historical_import_github" else initialTool
                val adapter = registered.find { it.name == toolName } ?: continue
                val input = buildJsonObject {
                    put("action", when {
                        source != "github" -> "list"
                        binding == null -> "bindings"
                        domain == "chat" -> "files"
                        else -> "discover"
                    })
                    if (githubFiles) {
                        put("bindingId", binding)
                        put("query", query)
                    }
                    if (source in setOf("workspace","webdav")) arg("path")?.let { put("path", it) }
                    arg("after")?.let { put("after", it) }
                }
                try {
                    val response = adapter.execute(input).filterIsInstance<UIMessagePart.Text>().single()
                    val output = Json.parseToJsonElement(response.text)
                    val folder = output as? JsonObject
                    val items = when (output) {
                        is JsonArray -> output
                        is JsonObject -> (output["entries"] ?: output["files"] ?: output["candidates"])?.jsonArray ?: JsonArray(emptyList())
                        else -> error("Invalid discovery response")
                    }
                    add(buildJsonObject {
                        put("source", source)
                        folder?.get("next")?.let { put("next", it) }
                        put("candidates", buildJsonArray {
                            for (item in items) {
                                val row = item.jsonObject
                                val repository = row["repository"]?.jsonPrimitive?.content
                                val path = (row["filename"] ?: row["path"])?.jsonPrimitive?.content.orEmpty()
                                val directory = row["directory"]?.jsonPrimitive?.boolean == true
                                if (repository == null && !directory && !path.contains(query, true)) continue
                                val inspect = buildJsonObject {
                                    when {
                                        repository != null -> {
                                            put("source","github"); put("bindingId", row.getValue("bindingId")); put("domain",domain); put("query",query)
                                        }
                                        directory -> {
                                            put("source",source); put("path",path); put("domain",domain); put("query",query)
                                        }
                                        else -> {
                                            put("action", if (githubFiles && domain == "chat") "scan_file" else "scan")
                                            if (source == "attachment") {
                                                put("attachmentId", row.getValue("attachmentId"))
                                                if (domain == "chat" && path.endsWith(".zip", true)) put("domain", "chatgpt")
                                                if (domain != "chat") put("domain", if (domain == "mailbox" && path.endsWith(".zip", true)) "mailbox" else if (domain == "posts") "posts-json" else "mailbox-json")
                                            } else put("path",path)
                                            if (githubFiles) {
                                                put("bindingId",binding)
                                                folder?.get("revision")?.let { put("revision",it) }
                                            }
                                        }
                                    }
                                }
                                add(buildJsonObject {
                                    put("name", repository ?: path)
                                    put("metadata", row)
                                    put("readTool", if (directory || repository != null) "discover_history_sources" else toolName)
                                    put("readArguments", inspect)
                                })
                            }
                        })
                    })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    add(buildJsonObject { put("source", source); put("status", "unavailable"); put("reason", failure.javaClass.simpleName) })
                }
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
