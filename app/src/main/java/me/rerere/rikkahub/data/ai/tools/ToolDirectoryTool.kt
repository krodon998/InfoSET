package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.ToolApprovalRequiredException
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
    name == "infoset_tasks" || name == "infoset_agenda" -> "tasks"
    name == "infoset_diary" -> "diary"
    name.startsWith("infoset_now_") || name == "infoset_shared_state" || name == "infoset_event_inbox" || name == "activity_journal" ->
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
        name == "infoset_source_migration" || name == "infoset_life_import" ->
        "import_migration"
    name.startsWith("mcp__") -> "mcp"
    else -> "other"
}

private const val GITHUB_HISTORY = "historical_import_github"

private fun duplicateLetterRequest(text: String): Boolean {
    val lower = text.lowercase()
    return listOf("信件", "信箱", "封信", "生活信", "letter").any { it in lower } &&
        listOf("重复", "重件", "多了一封", "撤回新件", "恢复新件", "duplicate").any { it in lower }
}

private fun isLifeLetterMigration(text: String): Boolean {
    if (duplicateLetterRequest(text)) return false
    if (text.contains("monthly_life_letters", ignoreCase = true)) return true
    if (!text.contains("生活信") && !text.contains("monthly life letters", ignoreCase = true)) return false
    return text.contains("GitHub", ignoreCase = true) || text.contains("manifest", ignoreCase = true) ||
        text.contains("导入") || text.contains("迁") || text.contains("import", ignoreCase = true)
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
    val duplicateLetter = duplicateLetterRequest(full)
    val lifeLetters = full == "生活信" || isLifeLetterMigration(full)
    return entries.asSequence()
        .filter { cleanCategory == null || it.category.lowercase() == cleanCategory }
        .map { entry ->
            val name = entry.name.lowercase()
            val description = entry.description.lowercase()
            val categoryText = entry.category.lowercase()
            var score = when {
                name == full -> 1000
                duplicateLetter && name == "infoset_life_import" -> 500
                lifeLetters && name == GITHUB_HISTORY -> 500
                else -> 0
            }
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
    schemas: DirectorySchemas = DirectorySchemas(),
): Tool {
    val grouped = hiddenTools.groupBy { it.name }
    val ambiguousNames = grouped.filterValues { it.size > 1 }.keys.sorted()
    val byName = grouped.filterValues { it.size == 1 }.mapValues { (_, tools) -> tools.single() }
    require("infoset_tool_directory" !in grouped)

    val entries = byName.values.sortedBy { it.name }.map {
        ToolDirectoryEntry(
            name = it.name,
            category = toolDirectoryCategory(it.name),
            description = it.description,
        )
    }
    // One registry per turn. Reuse a stable schema throughout validation, approval and dispatch.
    // These lazy values live only as long as the registry, never inside the session cache.
    val parameters = byName.mapValues { (_, tool) -> lazy { tool.parameters() } }
    val documents = byName.mapValues { (name, tool) ->
        lazy {
            val notes = try {
                tool.systemPrompt(model, emptyList()).trim().take(4000)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                ""
            }
            schemas.resolve(tool, parameters.getValue(name).value, notes)
        }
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
        val schema = parameters[name]
        if (schema == null) {
            // A once-valid contract can disappear on reconnect or when a provider is disabled.
            // Never ask for approval for an invocation that cannot be dispatched.
            return if ("schema_version" in obj) {
                """{"status":"error","code":"SCHEMA_UNAVAILABLE","next_step":"search"}"""
            } else null
        }
        if ("schema_version" in obj) {
            val document = documents.getValue(name).value
            if (obj["schema_version"] != JsonPrimitive(document.version)) {
                return buildJsonObject {
                    put("status", "error")
                    put("code", "SCHEMA_CHANGED")
                    put("tool_name", name)
                    put("next_step", "describe")
                }.toString()
            }
        }
        val args = if ("arguments" in obj) obj["arguments"] as? JsonObject else JsonObject(emptyMap())
        return argumentError(name, schema.value, args)
    }

    return Tool(
        name = "infoset_tool_directory",
        description = """
            InfoSET tools. Search by goal. Use inline parameters or describe the chosen name once.
            Execute with arguments and schema_version. Pass known schema_version on repeat search. On SCHEMA_CHANGED
            describe again. Catalog lists categories. Discovery never grants permission.
        """.trimIndent().replace("\n", " "),
        systemPrompt = { _, messages ->
            val latest = messages.lastOrNull { it.role == MessageRole.USER && !it.isSynthetic && !it.isContextCheckpoint }
            val monthly = GITHUB_HISTORY in byName && latest?.parts?.any { part ->
                part is UIMessagePart.Text && isLifeLetterMigration(part.text)
            } == true
            if (monthly) {
                """
                For authorized GitHub life letter migration use infoset_tool_directory action=execute,
                tool_name=historical_import_github, arguments={"action":"discover","source":"monthly_life_letters"}.
                Add repository or bindingId if known. Follow nextAction. For scan pass bindingId, repository,
                branch, revision, path, blob unchanged. Only for a requested import, pass these plus scanHash.
                verified=12 and operationId are the receipt. Never open sealed letters or send drafts.
                """.trimIndent().replace("\n", " ")
            } else {
                "Use infoset_tool_directory before declaring a capability unavailable. Reuse available schemas and verify from receipts."
            }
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
                            "Capability goal for search, unless searching by category."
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
                        put("description", "Exact known name for describe/execute.")
                    })
                    put("schema_version", buildJsonObject {
                        put("type", "string")
                        put("description", "Known version. Search/describe omit unchanged schema. Execute rejects stale versions.")
                    })
                    put("arguments", buildJsonObject {
                        put("type", "object")
                        put(
                            "description",
                            "Arguments from the chosen contract. Execute only."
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
                    val limit = obj["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 20) ?: 4
                    val ranked = rankToolDirectory(entries, query.take(256), category, maxOf(2, limit))
                    val matches = if (ranked.firstOrNull()?.first?.name == query.trim()) ranked.take(1) else ranked
                    val known = obj["schema_version"]
                    val top = matches.firstOrNull()?.first
                    // Resolve only the first hit. Large or private contracts still require explicit describe.
                    val tied = matches.size > 1 && matches[0].second == matches[1].second
                    val inline = if (top != null && !tied && query.isNotBlank() && !isPrivateVaultTool(top.name)) {
                        try {
                            documents.getValue(top.name).value.takeIf {
                                it.text.length <= 2048 || (it.advertised && known == JsonPrimitive(it.version))
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null // A bad MCP schema must not block discovery of the other hits.
                        }
                    } else null
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("matches", buildJsonArray {
                            matches.take(limit).forEachIndexed { index, (entry, _) ->
                                if (index == 0 && inline != null) {
                                    if (inline.advertised && known == JsonPrimitive(inline.version)) {
                                        add(buildJsonObject {
                                            put("tool_name", entry.name)
                                            put("schema_version", inline.version)
                                            put("not_modified", true)
                                        })
                                    } else add(inline.json)
                                    inline.advertised = true
                                } else {
                                    add(buildJsonObject {
                                        put("tool_name", entry.name)
                                        put("category", entry.category)
                                        if (query.isNotBlank()) put("summary", entry.description.take(96))
                                    })
                                }
                            }
                        })
                        put("next_step", if (inline == null) "describe" else "execute if parameters given, else describe")
                    }.toString()))
                }

                "describe" -> {
                    val name = obj.getValue("tool_name").jsonPrimitive.content
                    require(name !in ambiguousNames) { "Ambiguous hidden tool name: $name" }
                    val doc = documents[name]?.value ?: error("Unknown hidden tool: $name")
                    val result = if (doc.advertised && obj["schema_version"] == JsonPrimitive(doc.version)) {
                        buildJsonObject {
                            put("tool_name", name)
                            put("schema_version", doc.version)
                            put("not_modified", true)
                        }.toString()
                    } else {
                        doc.advertised = true
                        doc.text
                    }
                    listOf(UIMessagePart.Text(result))
                }

                "execute" -> {
                    invalid(raw)?.let { return@Tool listOf(UIMessagePart.Text(it)) }
                    val (target, arguments) = selected(raw)
                    try {
                        target.execute(arguments)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (required: ToolApprovalRequiredException) {
                        throw required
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
