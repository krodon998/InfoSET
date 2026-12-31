package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart

/**
 * Discovery returns an adapter call, never an assumed fixed path. Mailbox drafts use the same discovery surface:
 * GitHub paths may move and can be rediscovered by blob; workspace paths are inspected by the actor-scoped draft tool.
 */
internal fun discoverHistorySources(registered: List<Tool>) = Tool(
    name = "discover_history_sources",
    description = "找迁入前的聊天、旧动态、未来信、待寄出草稿或来源文件。已引用的信件直接用 mailbox_open_letter 传完整 object，无需检索迁入来源。导入十二封生活信时用 domain=mailbox，选 manifest.json 交给 historical_import_github 整批处理。Discover bound repositories, current chat attachments, workspace and WebDAV sources. Compare candidates, follow the supplied read call, inspect the original author, window and times, then import that same fingerprint. Paths are provenance, not object identity. GitHub contentQuery searches text even when names change. Pass returned revision and next for subsequent pages. domain=files browses arbitrary authorized GitHub documents. For mailbox_draft, inspection returns metadata/fingerprint without exposing the private body.",
    needsApproval = { args ->
        val selected = args.jsonObject["source"]?.jsonPrimitive?.content
        (selected == null || selected == "workspace") && registered.any {
            it.name == "workspace_historical_import" &&
                it.needsApproval(buildJsonObject { put("action", "list") })
        }
    },
    parameters = { InputSchema.Obj(buildJsonObject {
        for (key in listOf("source", "path", "query", "contentQuery", "bindingId", "after", "domain", "blob", "revision", "branch")) {
            put(key, buildJsonObject { put("type", "string") })
        }
    }) },
    execute = { raw ->
        val args = raw.jsonObject
        fun arg(key: String) = args[key]?.jsonPrimitive?.content
        val sources = linkedMapOf(
            "attachment" to "archive_import_attachment",
            "github" to "memory_import_github_archive",
            "workspace" to "workspace_historical_import",
            "webdav" to "webdav_historical_import",
        )
        val requested = arg("source")
        require(requested == null || requested in sources)
        val query = arg("query").orEmpty()
        val domain = arg("domain") ?: "chat"
        require(domain in setOf("chat", "posts", "mailbox", "mailbox_draft", "files"))
        require(domain != "files" || requested == null || requested == "github")
        if (domain == "mailbox_draft") {
            require(registered.any { it.name == "mailbox_draft" }) { "Mailbox tool is disabled for this assistant" }
        }
        val result = buildJsonArray {
            for ((source, initialTool) in sources) {
                if (requested != null && requested != source) continue
                if (domain == "files" && source != "github") continue
                val binding = arg("bindingId")
                val githubFiles = source == "github" && binding != null
                val draftGitHub = githubFiles && domain == "mailbox_draft"
                val contentSearch = githubFiles && !arg("contentQuery").isNullOrBlank()
                val genericGitHub = githubFiles && domain == "files"
                val toolName = when {
                    draftGitHub || genericGitHub || contentSearch -> "github_project_files"
                    githubFiles && domain != "chat" -> "historical_import_github"
                    else -> initialTool
                }
                val adapter = registered.find { it.name == toolName } ?: continue
                val input = buildJsonObject {
                    put("action", when {
                        source != "github" -> "list"
                        binding == null -> "bindings"
                        contentSearch -> "search"
                        draftGitHub || genericGitHub -> "list"
                        domain == "chat" -> "files"
                        else -> "discover"
                    })
                    if (githubFiles) {
                        put("bindingId", binding)
                        if (contentSearch) {
                            put("query", requireNotNull(arg("contentQuery")))
                            put("pathQuery", query)
                        } else put("query", query)
                        arg("blob")?.let { put("blob", it) }
                        arg("revision")?.let { put("revision", it) }
                        arg("branch")?.let { put("branch", it) }
                    }
                    if (source in setOf("workspace", "webdav")) arg("path")?.let { put("path", it) }
                    arg("after")?.let { put("after", it) }
                }
                try {
                    val response = adapter.execute(input).filterIsInstance<UIMessagePart.Text>().single()
                    val output = Json.parseToJsonElement(response.text)
                    val folder = output as? JsonObject
                    val items = when (output) {
                        is JsonArray -> output
                        is JsonObject -> (output["entries"] ?: output["files"] ?: output["candidates"])
                            ?.jsonArray ?: JsonArray(emptyList())
                        else -> error("Invalid discovery response")
                    }
                    add(buildJsonObject {
                        put("source", source)
                        folder?.get("next")?.let { put("next", it) }
                        folder?.get("revision")?.let { put("revision", it) }
                        folder?.get("branch")?.let { put("branch", it) }
                        folder?.get("scanned")?.let { put("scanned", it) }
                        folder?.get("unreadable")?.let { put("unreadable", it) }
                        put("candidates", buildJsonArray {
                            for (item in items) {
                                val row = item.jsonObject
                                val repository = row["repository"]?.jsonPrimitive?.content
                                val path = (row["filename"] ?: row["path"])?.jsonPrimitive?.content.orEmpty()
                                val directory = row["directory"]?.jsonPrimitive?.boolean == true
                                if (repository == null && !directory && !path.contains(query, true) &&
                                    arg("blob").isNullOrBlank()) continue

                                if (domain == "mailbox_draft" && !directory &&
                                    (source == "github" && githubFiles || source == "workspace")) {
                                    val sourceDescriptor = buildJsonObject {
                                        put("sourceType", source)
                                        if (source == "github") {
                                            put("sourceRef", requireNotNull(binding))
                                            folder?.get("revision")?.let { put("sourceVersion", it) }
                                            put("metadata", buildJsonObject {
                                                row["blob"]?.let { put("blob", it) }
                                                folder?.get("branch")?.let { put("branch", it) }
                                            })
                                        }
                                        put("sourcePath", path)
                                    }
                                    add(buildJsonObject {
                                        put("name", path)
                                        put("metadata", row)
                                        put("readTool", "mailbox_draft")
                                        put("readArguments", buildJsonObject {
                                            put("action", "inspect_source")
                                            put("source", sourceDescriptor)
                                        })
                                    })
                                    continue
                                }

                                if (genericGitHub && !directory) {
                                    add(buildJsonObject {
                                        put("name", path)
                                        put("metadata", row)
                                        put("readTool", "github_project_files")
                                        put("readArguments", buildJsonObject {
                                            put("action", "read"); put("bindingId", requireNotNull(binding)); put("path", path)
                                            folder?.get("revision")?.let { put("revision", it) }
                                            folder?.get("branch")?.let { put("branch", it) }
                                            row["blob"]?.let { put("blob", it) }
                                        })
                                    })
                                    continue
                                }
                                val inspect = buildJsonObject {
                                    when {
                                        repository != null -> {
                                            put("source", "github")
                                            put("bindingId", row.getValue("bindingId"))
                                            put("domain", domain)
                                            put("query", query)
                                            arg("contentQuery")?.let { put("contentQuery", it) }
                                            arg("branch")?.let { put("branch", it) }
                                        }
                                        directory -> {
                                            put("source", source)
                                            put("path", path)
                                            put("domain", domain)
                                            put("query", query)
                                        }
                                        else -> {
                                            put("action", if (githubFiles && domain == "chat") "scan_file" else "scan")
                                            if (source == "attachment") {
                                                put("attachmentId", row.getValue("attachmentId"))
                                                if (domain == "chat" && path.endsWith(".zip", true)) put("domain", "chatgpt")
                                                if (domain != "chat") put(
                                                    "domain",
                                                    when {
                                                        domain == "mailbox_draft" -> "mailbox-draft"
                                                        domain == "mailbox" && path.endsWith(".zip", true) -> "mailbox"
                                                        domain == "posts" -> "posts-json"
                                                        else -> "mailbox-json"
                                                    },
                                                )
                                            } else {
                                                put("path", path)
                                                if (source == "webdav" && domain == "mailbox_draft") {
                                                    put("domain", "mailbox-draft")
                                                }
                                            }
                                            if (githubFiles) {
                                                put("bindingId", binding)
                                                folder?.get("revision")?.let { put("revision", it) }
                                                if (domain == "mailbox") {
                                                    folder?.get("repository")?.let { put("repository", it) }
                                                    folder?.get("branch")?.let { put("branch", it) }
                                                    row["blob"]?.let { put("blob", it) }
                                                }
                                            }
                                        }
                                    }
                                }
                                add(buildJsonObject {
                                    put("name", repository ?: path)
                                    put("metadata", row)
                                    put(
                                        "readTool",
                                        if (directory || repository != null) "discover_history_sources"
                                        else if (contentSearch && domain == "chat") "memory_import_github_archive"
                                        else if (contentSearch) "historical_import_github"
                                        else toolName,
                                    )
                                    put("readArguments", inspect)
                                })
                            }
                        })
                    })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    add(buildJsonObject {
                        put("source", source)
                        put("status", "unavailable")
                        put("reason", failure.javaClass.simpleName)
                        put("tool", toolName)
                        put("action", input.getValue("action"))
                        if (source == "github" && binding == null) {
                            put("next_step", "请检查当前 GitHub 账号连接和仓库读取授权")
                        }
                        if (domain == "mailbox") put("reference_tool", "mailbox_open_letter")
                    })
                }
            }
        }
        listOf(UIMessagePart.Text(result.toString()))
    },
)
