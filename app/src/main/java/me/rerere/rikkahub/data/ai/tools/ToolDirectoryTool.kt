package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.core.ToolExecutionPolicy
import me.rerere.ai.core.ToolUnavailableException
import me.rerere.ai.core.isPrivateVaultTool
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart

internal data class ToolDirectoryEntry(
    val name: String,
    val category: String,
    val description: String,
)

internal fun toolDirectoryCategory(name: String): String = when {
    name.startsWith("archive_") || name.startsWith("conversation_") || name.startsWith("window_") ->
        "conversation_archive"
    name.startsWith("memory_") -> "memory"
    name.startsWith("workspace_") -> "workspace"
    name.startsWith("github_") || name.contains("_github") -> "github"
    name.startsWith("infoset_vault_") -> "private_vault"
    name.startsWith("mailbox_") -> "mailbox"
    name == "infoset_tasks" -> "tasks"
    name.startsWith("infoset_now_") || name == "infoset_shared_state" || name == "activity_journal" ->
        "life_state"
    name == "infoset_reading" -> "reading"
    name.startsWith("infoset_habitat_") || name == "infoset_favorites" ||
        name == "infoset_object_reference" || name == "infoset_cross_app_operation" ||
        name == "infoset_navigation_path" || name == "infoset_recovery_schedule" ->
        "home_system"
    name == "infoset_settings" || name == "infoset_context_workbench" ||
        name == "model_routing" || name == "task_runtime_profile" ||
        name == "project_context" || name == "configuration_transfer" ->
        "settings_runtime"
    name.startsWith("domain_") || name == "infoset_backup_scope" -> "backup_restore"
    name.startsWith("historical_") || name == "discover_history_sources" ||
        name.endsWith("_historical_import") || name == "archive_import_attachment" ||
        name == "infoset_source_migration" ->
        "import_migration"
    name.startsWith("mcp__") -> "mcp"
    else -> "other"
}

private fun normalizedSearchTokens(query: String): List<String> {
    val base = query.lowercase().trim()
        .split(Regex("[\\s,，;；:：/._\\-]+"))
        .filter { it.length >= 2 }
        .toMutableList()
    val cjk = query.filter { it.code in 0x3400..0x9fff }
    if (cjk.length >= 2) {
        for (index in 0 until cjk.length - 1) base += cjk.substring(index, index + 2)
    }
    return base.distinct()
}

internal fun rankToolDirectory(
    entries: List<ToolDirectoryEntry>,
    query: String,
    category: String? = null,
    limit: Int = 8,
): List<Pair<ToolDirectoryEntry, Int>> {
    require(limit in 1..20)
    val cleanCategory = category?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
    val full = query.trim().lowercase()
    val tokens = normalizedSearchTokens(query)
    return entries.asSequence()
        .filter { cleanCategory == null || it.category.lowercase() == cleanCategory }
        .map { entry ->
            val name = entry.name.lowercase()
            val description = entry.description.lowercase()
            val categoryText = entry.category.lowercase()
            var score = 0
            if (full.isNotEmpty()) {
                if (name.contains(full)) score += 140
                if (description.contains(full)) score += 90
                if (categoryText.contains(full)) score += 40
            }
            for (token in tokens) {
                if (name.contains(token)) score += 40
                if (description.contains(token)) score += 16
                if (categoryText.contains(token)) score += 10
            }
            entry to score
        }
        .filter { (_, score) -> full.isEmpty() || score > 0 }
        .sortedWith(
            compareByDescending<Pair<ToolDirectoryEntry, Int>> { it.second }
                .thenBy { it.first.name }
        )
        .take(limit)
        .toList()
}

internal fun toolDirectoryTool(
    hiddenTools: List<Tool>,
    model: Model,
): Tool {
    val grouped = hiddenTools.groupBy { it.name }
    val ambiguousNames = grouped.filterValues { it.size > 1 }.keys.sorted()
    val byName = grouped.filterValues { it.size == 1 }.mapValues { (_, tools) -> tools.single() }
    require("infoset_tool_directory" !in grouped)

    val entries = byName.values.map {
        ToolDirectoryEntry(
            name = it.name,
            category = toolDirectoryCategory(it.name),
            description = it.description,
        )
    }
    fun selected(raw: JsonElement): Pair<Tool, JsonObject> {
        val obj = raw.jsonObject
        val targetName = obj["tool_name"]?.jsonPrimitive?.contentOrNull
            ?: error("tool_name is required for execute")
        require(targetName !in ambiguousNames) { "Ambiguous hidden tool name: $targetName" }
        val target = byName[targetName] ?: error("Unknown hidden tool: $targetName")
        val arguments = if ("arguments" in obj) {
            obj.getValue("arguments") as? JsonObject ?: error("arguments must be an object")
        } else {
            JsonObject(emptyMap())
        }
        return target to arguments
    }

    fun invalid(raw: JsonElement): String? {
        val obj = raw as? JsonObject ?: return null
        val name = (obj["tool_name"] as? JsonPrimitive)?.content ?: return null
        val target = byName[name] ?: return null
        val args = if ("arguments" in obj) obj["arguments"] as? JsonObject else JsonObject(emptyMap())
        return argumentError(name, target.parameters(), args)
    }

    return Tool(
        name = "infoset_tool_directory",
        description = """
            Discover and use InfoSET capabilities on demand instead of loading every tool schema into context.
            For an InfoSET capability that is not already exposed as a direct tool, call search first using the
            user's goal, optionally narrow by category, then call describe for the chosen candidate, then execute
            it with arguments matching that returned schema. Do not guess hidden tool names or argument fields.
            catalog returns compact capability categories only. Hidden tools keep their original permission,
            approval, audit, snapshot and rollback behavior when executed through this directory.
        """.trimIndent().replace("\n", " "),
        systemPrompt = { _, _ ->
            """
            For an InfoSET action that is not already available as a direct tool, use infoset_tool_directory
            before claiming the capability is unavailable. Search from the user's goal, describe the chosen
            candidate before execution, execute it, then verify from the returned result. Never invent hidden
            tool names, schemas, permissions or success.
            """.trimIndent().replace("\n", " ")
        },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("enum", JsonArray(listOf("catalog", "search", "describe", "execute").map(::JsonPrimitive)))
                    })
                    put("query", buildJsonObject {
                        put("type", "string")
                        put(
                            "description",
                            "Natural-language capability query. Required for search unless category alone is used."
                        )
                    })
                    put("category", buildJsonObject {
                        put("type", "string")
                        put("description", "Optional category returned by catalog/search.")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("minimum", 1)
                        put("maximum", 20)
                    })
                    put("tool_name", buildJsonObject {
                        put("type", "string")
                        put("description", "Exact hidden tool name returned by search. Required for describe/execute.")
                    })
                    put("arguments", buildJsonObject {
                        put("type", "object")
                        put(
                            "description",
                            "Arguments matching the schema returned by describe. Required only for execute."
                        )
                    })
                },
                required = listOf("action"),
            )
        },
        needsApproval = { raw ->
            runCatching {
                when (raw.jsonObject["action"]?.jsonPrimitive?.contentOrNull) {
                    "catalog", "search", "describe" -> false
                    "execute" -> {
                        if (invalid(raw) != null) {
                            false
                        } else {
                            val (target, arguments) = selected(raw)
                            target.needsApproval(arguments)
                        }
                    }
                    else -> true
                }
            }.getOrDefault(true)
        },
        executionPolicy = { raw ->
            when (raw.jsonObject["action"]?.jsonPrimitive?.contentOrNull) {
                "catalog", "search", "describe" -> ToolExecutionPolicy("infoset_tool_directory", true)
                "execute" -> {
                    if (invalid(raw) != null) {
                        ToolExecutionPolicy("infoset_tool_directory", false)
                    } else {
                        val (target, arguments) = selected(raw)
                        target.executionPolicyFor(arguments)
                    }
                }
                else -> ToolExecutionPolicy("infoset_tool_directory", false)
            }
        },
        execute = { raw ->
            val obj = raw.jsonObject
            when (obj.getValue("action").jsonPrimitive.content) {
                "catalog" -> {
                    val grouped = entries.groupBy(ToolDirectoryEntry::category)
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("categories", buildJsonArray {
                            grouped.toSortedMap().forEach { (category, categoryEntries) ->
                                add(buildJsonObject {
                                    put("category", category)
                                    put("count", categoryEntries.size)
                                    put("examples", JsonArray(
                                        categoryEntries.take(3).map { JsonPrimitive(it.name) }
                                    ))
                                })
                            }
                        })
                        put("hidden_tool_count", entries.size)
                        if (ambiguousNames.isNotEmpty()) {
                            put("ambiguous_tool_names", JsonArray(ambiguousNames.map(::JsonPrimitive)))
                        }
                    }.toString()))
                }

                "search" -> {
                    val query = obj["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val category = obj["category"]?.jsonPrimitive?.contentOrNull
                    require(query.isNotBlank() || !category.isNullOrBlank()) {
                        "search needs query or category"
                    }
                    val limit = obj["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 20) ?: 8
                    val matches = rankToolDirectory(entries, query, category, limit)
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("matches", buildJsonArray {
                            matches.forEach { (entry, score) ->
                                add(buildJsonObject {
                                    put("tool_name", entry.name)
                                    put("category", entry.category)
                                    put("score", score)
                                    put("summary", entry.description.take(360))
                                })
                            }
                        })
                        put("next_step", "describe the best matching tool before execute")
                    }.toString()))
                }

                "describe" -> {
                    val name = obj.getValue("tool_name").jsonPrimitive.content
                    require(name !in ambiguousNames) { "Ambiguous hidden tool name: $name" }
                    val target = byName[name] ?: error("Unknown hidden tool: $name")
                    val schema = target.parameters()
                    val usageNotes = runCatching { target.systemPrompt(model, emptyList()).trim() }
                        .getOrDefault("")
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("tool_name", target.name)
                        put("category", toolDirectoryCategory(target.name))
                        put("description", target.description)
                        put(
                            "parameters",
                            schema?.let { Json.encodeToJsonElement(InputSchema.serializer(), it) } ?: JsonNull,
                        )
                        if (usageNotes.isNotBlank()) put("usage_notes", usageNotes.take(4000))
                        put("execute_with", "infoset_tool_directory action=execute")
                    }.toString()))
                }

                "execute" -> {
                    invalid(raw)?.let { return@Tool listOf(UIMessagePart.Text(it)) }
                    val (target, arguments) = selected(raw)
                    try {
                        target.execute(arguments)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (unavailable: ToolUnavailableException) {
                        if (isPrivateVaultTool(target.name)) {
                            listOf(UIMessagePart.Text("私密操作暂不可用"))
                        } else {
                            throw unavailable
                        }
                    } catch (failure: Throwable) {
                        if (isPrivateVaultTool(target.name)) {
                            listOf(UIMessagePart.Text("私密操作暂不可用"))
                        } else {
                            throw failure
                        }
                    }
                }

                else -> error("Unsupported tool-directory action")
            }
        },
    )
}
