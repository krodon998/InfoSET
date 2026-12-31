package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import me.rerere.ai.core.ExecutionApproval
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
import me.rerere.ai.ui.isHiddenFromTimeline
import me.rerere.ai.ui.isPermanentlyDeleted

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

/** Local work capabilities, never private-vault, archive mutation or personal authorship. */
internal val secretaryLocalTools = setOf("infoset_tasks", "infoset_reading", "infoset_event_inbox", "infoset_app_local_search", "activity_journal", "infoset_now_manage")
internal fun secretaryMayRead(name: String, arguments: JsonObject): Boolean {
    val action = (arguments["action"] as? JsonPrimitive)?.contentOrNull
    return when (name) {
        "infoset_tasks" -> action in setOf("list", "read") &&
            (arguments["scope"] == null || arguments["scope"] == JsonPrimitive("self"))
        "infoset_reading" -> action in setOf("list_items", "list_groups", "list_sections", "search", "shared_progress")
        "infoset_now_manage" -> action == "list" && arguments["status"] == JsonPrimitive("PUBLISHED") &&
            arguments["include_deleted"] != JsonPrimitive(true) && arguments["include_body"] != JsonPrimitive(true)
        "infoset_event_inbox" -> action in setOf("list", "read")
        "infoset_app_local_search" -> action == "capabilities" || action == "search" &&
            arguments["app_id"] in setOf(JsonPrimitive("infoset.settings"), JsonPrimitive("infoset.app-drawer"))
        "activity_journal" -> action in setOf("list", "policy")
        else -> false
    }
}

/** The caller still owns the real tool registry; a secretary only receives scoped receipts. */
internal data class SecretaryProfile(val id: String, val name: String, val reads: Set<String>, val external: Set<String> = emptySet())
internal class SecretaryDelegation(
    val profiles: List<SecretaryProfile>,
    val canRead: suspend (String, String) -> Boolean,
    val summarize: suspend (String, String, String) -> String?,
    val canExecute: suspend (String, String, JsonObject) -> Boolean = { _, _, _ -> false },
    val canReadScope: suspend (String, String, JsonObject) -> Boolean = { _, _, _ -> true },
) {
    // Registry lifetime only, no copied history, private content or background queue.
    private data class Turn(val ref: String, var rounds: Int = 0, var calls: Int = 0)
    private val turns = mutableMapOf<String, Turn>()
    @Synchronized fun reserve(id: String, ref: String?, calls: Int): Pair<String, Int>? {
        val old = turns[id]
        if (ref != null && old?.ref != ref) return null
        if (old == null && turns.size >= 2) return null
        val turn = old ?: Turn(java.util.UUID.randomUUID().toString()).also { turns[id] = it }
        if (calls !in 1..3 || turn.rounds >= 3 || turn.calls + calls > 6) return null
        turn.rounds++
        turn.calls += calls
        return turn.ref to turn.rounds
    }
}

// MCP actions are not inferred safe from their names/descriptions. Every action
// is explicit, one-shot approved, bound to both Agents, and never auto-retried.
internal fun secretaryMcpCandidate(name: String): Boolean =
    name.startsWith("mcp__") && !isPrivateVaultTool(name) &&
        listOf("vault", "private", "secret", "credential", "password", "diary").none { it in name.lowercase() }

internal fun secretaryMayExecuteApproved(profile: SecretaryProfile, name: String, arguments: JsonObject): Boolean {
    if (name in profile.external && secretaryMcpCandidate(name)) return true
    if (name !in profile.reads) return false
    val action = (arguments["action"] as? JsonPrimitive)?.contentOrNull
    return when (name) {
        // Exact shared document/version; no private annotation aggregation without explicit approval.
        "infoset_reading" -> action in setOf("shared_annotations", "read_section", "read_original") &&
            (arguments["item_id"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true &&
            (arguments["document_version"] as? JsonPrimitive)?.intOrNull != null
        "infoset_tasks" -> action == "read" && arguments["scope"] == JsonPrimitive("user") &&
            (arguments["taskId"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true
        "infoset_now_manage" -> action == "read" &&
            arguments["include_deleted"] != JsonPrimitive(true) &&
            (arguments["post_id"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true
        else -> false
    }
}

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

private val directoryTerms = mapOf(
    "infoset_shared_state" to listOf("状态", "心情", "伴侣"),
    "infoset_now_manage" to listOf("此刻", "动态", "朋友圈"),
    "infoset_now_interact" to listOf("点赞", "评论", "互动"),
    "infoset_now_post" to listOf("发动态", "发此刻"),
    "infoset_event_inbox" to listOf("事件", "收件箱", "通知"),
    "infoset_agenda" to listOf("日历", "日程"),
    "infoset_tasks" to listOf("任务", "待办"),
    "infoset_vault_intent" to listOf("私密待办", "私库待办", "交接", "自己的待办", "你的待办", "你的任务"),
    "infoset_diary" to listOf("日记"),
    "infoset_reading" to listOf("读书", "小说", "书架", "章节", "批注", "共读"),
    "infoset_favorites" to listOf("收藏", "收藏室"),
    "infoset_habitat_room" to listOf("房间", "摆放", "栖所"),
    "infoset_add_prize" to listOf("抽奖", "奖池", "奖品"),
    "mailbox_query" to listOf("信箱", "查信"),
    "mailbox_write_letter" to listOf("写信", "寄信"),
    "github_project_files" to listOf("仓库文件", "项目文件", "项目分支"),
    "mailbox_open_letter" to listOf("拆信", "读信", "信件引用", "source-mailbox", "infoset.mailbox/letter"),
    "mailbox_draft" to listOf("信件草稿", "草稿信"),
    "memory_segment" to listOf("记忆片段", "片段回执"),
    "memory_regenerate_segment" to listOf("重写片段", "重写记忆片段"),
    "memory_atom_commit" to listOf("批量记忆", "补充证据"),
    "memory_recall" to listOf("找原话", "回想"),
    "memory_atom_find" to listOf("查记忆", "找记忆"),
    "memory_dream_sweep" to listOf("整理记忆"),
    "memory_galaxy_manage" to listOf("星系"),
    "memory_galaxy_transfer" to listOf("合并星系", "拆分星系", "星系合并", "星系拆分", "撤回星系"),
    "memory_atom_write" to listOf("删除原子", "删除记忆", "修订原子", "修改记忆", "记忆打标"),
    "memory_atom_provenance" to listOf("原话", "记忆来源", "核对来源"),
    "memory_review" to listOf("星系账本", "更新决策", "记忆决策", "常驻记忆"),
    "memory_ledger" to listOf("长期账本", "记忆账本"),
    "activity_journal" to listOf("心跳", "轻拍", "街机", "活动记录"),
)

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
                name == "infoset_vault_intent" && directoryTerms[name]?.any { it in full } == true -> 380
                name == "memory_galaxy_transfer" && directoryTerms[name]?.any { it in full } == true -> 350
                directoryTerms[name]?.any { it in full } == true -> 180
                name.startsWith("mcp__") && "游戏" in full &&
                    isWakeGame(name.removePrefix("mcp__").substringBefore("__")) -> 180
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
    preferred: String? = null,
    wakePrompt: String? = null,
    secretary: SecretaryDelegation? = null,
): Tool {
    val grouped = hiddenTools.groupBy { it.name }
    val ambiguousNames = grouped.filterValues { it.size > 1 }.keys.sorted()
    val byName = grouped.filterValues { it.size == 1 }.mapValues { (_, tools) -> tools.single() }
    require("infoset_tool_directory" !in grouped)
    val profiles = secretary?.profiles.orEmpty().filter { profile ->
        profile.reads.any { it in byName && it in secretaryLocalTools } ||
            profile.external.any { it in byName && secretaryMcpCandidate(it) }
    }
    val hasSecretaryReads = profiles.isNotEmpty()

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

    val catalog by lazy {
        val grouped = entries.groupBy(ToolDirectoryEntry::category)
        buildJsonObject {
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
            if (hasSecretaryReads) put("secretaries", buildJsonArray {
                profiles.forEach { profile -> add(buildJsonObject {
                    put("id", profile.id)
                    put("name", profile.name)
                    put("read_tools", JsonArray(profile.reads.filter { it in byName && it in secretaryLocalTools }
                        .sorted().map(::JsonPrimitive)))
                    put("approved_external_tools", JsonArray(profile.external.filter { it in byName && secretaryMcpCandidate(it) }.sorted().map(::JsonPrimitive)))
                }) }
            })
            if (ambiguousNames.isNotEmpty()) {
                put("ambiguous_tool_names", JsonArray(ambiguousNames.map(::JsonPrimitive)))
            }
        }.toString()
    }
    // Keep queries in this registry only. Never cache executable results or approval decisions.
    val searches = LinkedHashMap<Triple<String, String?, Int>, List<Pair<ToolDirectoryEntry, Int>>>(16, .75f, true)
    fun search(query: String, category: String?, count: Int): List<Pair<ToolDirectoryEntry, Int>> {
        val key = Triple(query.trim().take(256).lowercase(), category?.trim()?.take(96)?.lowercase(), count)
        return synchronized(searches) {
            searches.getOrPut(key) {
                if (searches.size >= 16) searches.remove(searches.keys.first())
                rankToolDirectory(entries, key.first, key.second, count)
            }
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
        description = "Search InfoSET by query/category or catalog. Describe tool_name once if needed. " +
            "Execute with arguments and schema_version. Reuse version for unchanged schemas. On SCHEMA_CHANGED describe again. " +
            (if (hasSecretaryReads) "delegate_read: explicitly delegate up to 3 authorized local reads; up to 3 rounds/6 calls per task in this turn. Follow up using task_ref. Select secretary_id (optional when exactly one); question optionally asks its configured model for one brief evidence-only synthesis. delegate_execute: one exact approved shared original read or configured external MCP action, singular tool_name/arguments, no automatic retry or private access. Do not personalize routine delegated work as your own experience." else ""),
        systemPrompt = { _, _ ->
            val discoverable = listOf(GITHUB_HISTORY, "infoset_vault_intent").filter { it in byName }
            "Check infoset_tool_directory before reporting unavailability. Verify receipts." +
                discoverable.takeIf { it.isNotEmpty() }?.joinToString(
                    prefix = " Discoverable when relevant and authorized: ", postfix = "."
                ).orEmpty()
        },
        requestWorkflowPrompt = { messages ->
            // Only the latest real user turn may request an interactive workflow.
            // Never look past a synthetic/private notice to resurrect an older request.
            val latestUserRequest = messages.takeIf { wakePrompt.isNullOrBlank() }?.lastOrNull { it.role == MessageRole.USER }
                ?.takeUnless { it.isSynthetic || it.developerInstruction || it.isContextCheckpoint ||
                    it.isNoticeOnly || it.isHiddenFromTimeline || it.isPermanentlyDeleted }?.toText().orEmpty()
            val firstPersonPlan = directoryTerms["infoset_vault_intent"].orEmpty().any { it in latestUserRequest } ||
                "短期交接" in latestUserRequest
            (if (GITHUB_HISTORY in byName && isLifeLetterMigration(latestUserRequest)) " For authorized requested GitHub life letter migration use infoset_tool_directory action=execute, tool_name=historical_import_github, arguments={\"action\":\"discover\",\"source\":\"monthly_life_letters\"}. Add repository or bindingId if known. Follow nextAction. For scan pass bindingId, repository, branch, revision, path, blob unchanged. Only for a requested import pass these plus scanHash. verified=12 and operationId are the receipt. Never open sealed letters or send drafts." else "") +
                (if ("infoset_vault_intent" in byName && (firstPersonPlan || (preferred == "infoset_vault_intent" && !wakePrompt.isNullOrBlank()))) " 只有确有必要且获授权时，自己的待办与交接用 infoset_vault_intent 的 review、handoff_review 私读，work、handoff_work 私下处理，只核对回执。" else "") +
                (wakePrompt?.takeIf { it.isNotBlank() }?.let { " 本轮可选行动包括 $it。" } ?: "") +
                (preferred?.takeIf { it in byName }?.let { " Suggested tool_name: $it." } ?: "")
        },
        parameters = {
            InputSchema.Obj(
                properties = buildJsonObject {
                    put("action", buildJsonObject {
                        put("type", "string")
                        put("enum", JsonArray((listOf("catalog", "search", "describe", "execute") +
                            if (hasSecretaryReads) listOf("delegate_read", "delegate_execute") else emptyList()).map(::JsonPrimitive)))
                    })
                    put("query", buildJsonObject {
                        put("type", "string")
                    })
                    put("category", buildJsonObject {
                        put("type", "string")
                    })
                    put("limit", buildJsonObject {
                        put("type", "integer")
                        put("minimum", 1)
                        put("maximum", 20)
                    })
                    put("tool_name", buildJsonObject {
                        put("type", "string")
                    })
                    put("schema_version", buildJsonObject {
                        put("type", "string")
                    })
                    put("arguments", buildJsonObject {
                        put("type", "object")
                    })
                    if (hasSecretaryReads) {
                        put("secretary_id", buildJsonObject { put("type", "string") })
                        put("task_ref", buildJsonObject { put("type", "string") })
                        put("question", buildJsonObject { put("type", "string"); put("maxLength", 512) })
                    }
                    if (hasSecretaryReads) put("calls", buildJsonObject {
                        put("type", "array"); put("minItems", 1); put("maxItems", 3)
                        put("items", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("tool_name", buildJsonObject { put("type", "string") })
                                put("schema_version", buildJsonObject { put("type", "string") })
                                put("arguments", buildJsonObject { put("type", "object") })
                            })
                            put("required", JsonArray(listOf("tool_name", "arguments").map(::JsonPrimitive)))
                        })
                    })
                },
                required = listOf("action"),
            )
        },
        needsApproval = { raw ->
            runCatching {
                when (raw.jsonObject["action"]?.jsonPrimitive?.contentOrNull) {
                    "catalog", "search", "describe", "delegate_read" -> false
                    "delegate_execute" -> {
                        val obj = raw.jsonObject
                        val id = (obj["secretary_id"] as? JsonPrimitive)?.contentOrNull
                        val profile = if (id == null) profiles.singleOrNull() else profiles.singleOrNull { it.id == id }
                        val args = obj["arguments"] as? JsonObject
                        val name = (obj["tool_name"] as? JsonPrimitive)?.contentOrNull
                        profile != null && args != null && name != null && name in byName &&
                            secretaryMayExecuteApproved(profile, name, args) && invalid(raw) == null
                    }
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
                "delegate_read", "delegate_execute" -> ToolExecutionPolicy("infoset_tool_directory", false)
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
                    listOf(UIMessagePart.Text(catalog))
                }

                "search" -> {
                    val query = obj["query"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val category = obj["category"]?.jsonPrimitive?.contentOrNull
                    require(query.isNotBlank() || !category.isNullOrBlank()) {
                        "search needs query or category"
                    }
                    val limit = obj["limit"]?.jsonPrimitive?.intOrNull?.coerceIn(1, 20) ?: 4
                    val ranked = search(query, category, maxOf(2, limit))
                    val exact = ranked.firstOrNull()?.first?.name?.equals(query.trim(), ignoreCase = true) == true
                    val matches = if (exact) ranked.take(1) else ranked
                    val known = obj["schema_version"]
                    val top = matches.firstOrNull()?.first
                    // An exact private lookup may acknowledge a previously described version, but
                    // never includes its contract, inputs, approval or last result in a search.
                    val knownPrivate = if (exact && top != null && isPrivateVaultTool(top.name) && known != null) {
                        try {
                            val doc = documents.getValue(top.name).value
                            doc.advertised && known == JsonPrimitive(doc.version)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            false
                        }
                    } else false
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
                                if (index == 0 && knownPrivate) {
                                    add(buildJsonObject {
                                        put("tool_name", entry.name)
                                        put("schema_version", checkNotNull(known))
                                        put("not_modified", true)
                                    })
                                } else if (index == 0 && inline != null) {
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
                        put("next_step", if (inline == null && !knownPrivate) "describe" else "execute")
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

                "delegate_read" -> {
                    require(hasSecretaryReads)
                    val delegation = checkNotNull(secretary)
                    val requested = (obj["secretary_id"] as? JsonPrimitive)?.contentOrNull
                    val profile = if (requested == null) profiles.singleOrNull() else profiles.singleOrNull { it.id == requested }
                    if (profile == null) return@Tool listOf(UIMessagePart.Text(buildJsonObject {
                        put("actor", "secretary"); put("status", "secretary_not_selected")
                    }.toString()))
                    val question = (obj["question"] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    require(question == null || question.length <= 512)
                    val calls = obj["calls"] as? JsonArray ?: error("calls must be an array")
                    require(calls.size in 1..3)
                    val continuation = (obj["task_ref"] as? JsonPrimitive)?.contentOrNull
                    val ticket = delegation.reserve(profile.id, continuation, calls.size)
                        ?: return@Tool listOf(UIMessagePart.Text("""{"actor":"secretary","status":"task_limit_or_expired"}"""))
                    val receipts = mutableListOf<JsonObject>()
                    for (call in calls) {
                        val args = call as? JsonObject ?: error("call must be an object")
                        val name = (args["tool_name"] as? JsonPrimitive)?.contentOrNull ?: error("tool_name required")
                        val input = args["arguments"] as? JsonObject ?: error("arguments required")
                        var code = "not_permitted"
                        var preview = ""
                        var truncated = false
                        val target = byName[name]
                        if (target != null && name in profile.reads && secretaryMayRead(name, input) && delegation.canRead(profile.id, name) && delegation.canReadScope(profile.id, name, input)) {
                            try {
                                when {
                                    invalid(args) != null -> code = "schema_invalid"
                                    target.needsApproval(input) -> code = "use_direct_approval"
                                    else -> {
                                        val parts = target.execute(input)
                                        val value = parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                                        // Never return data after permission is withdrawn in flight.
                                        if (!delegation.canRead(profile.id, name) || !delegation.canReadScope(profile.id, name, input)) {
                                            code = "permission_withdrawn"
                                        } else {
                                            preview = value.take(1400)
                                            truncated = value.length > preview.length || parts.any { it !is UIMessagePart.Text }
                                            val failed = runCatching { (Json.parseToJsonElement(value) as? JsonObject)?.get("ok") == JsonPrimitive(false) }
                                                .getOrDefault(false)
                                            code = if (parts.isEmpty()) "empty_result" else if (failed) "tool_error" else "returned"
                                        }
                                    }
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: ToolApprovalRequiredException) {
                                code = "use_direct_approval"
                            } catch (_: Exception) {
                                code = "unavailable"
                            }
                        }
                        receipts += buildJsonObject {
                            put("tool_name", name)
                            put("status", code)
                            put("preview", preview)
                            put("truncated", truncated)
                        }
                    }
                    val visibleReceipts = receipts.mapIndexed { index, item ->
                        val name = item["tool_name"]!!.jsonPrimitive.content
                        val input = calls[index].jsonObject["arguments"]?.jsonObject ?: JsonObject(emptyMap())
                        if (item["preview"] == JsonPrimitive("") || (delegation.canRead(profile.id, name) &&
                                delegation.canReadScope(profile.id, name, input))) item
                        else buildJsonObject { put("tool_name", name); put("status", "permission_withdrawn") }
                    }
                    suspend fun permitted(): Boolean = visibleReceipts.withIndex().all { (index, item) ->
                        item["preview"] == null || item["preview"] == JsonPrimitive("") ||
                            (delegation.canRead(profile.id, item["tool_name"]!!.jsonPrimitive.content) &&
                                delegation.canReadScope(profile.id, item["tool_name"]!!.jsonPrimitive.content,
                                    calls[index].jsonObject["arguments"]?.jsonObject ?: JsonObject(emptyMap())))
                    }
                    val allPermitted = permitted()
                    val summary = if (question != null && allPermitted &&
                        visibleReceipts.any { it["status"] == JsonPrimitive("returned") }) {
                        delegation.summarize(profile.id, question, JsonArray(visibleReceipts).toString())
                    } else null
                    val canReturn = permitted()
                    listOf(UIMessagePart.Text(buildJsonObject {
                        put("actor", "secretary")
                        put("secretary_id", profile.id)
                        put("secretary_name", profile.name)
                        put("task_ref", ticket.first)
                        put("round", ticket.second)
                        put("mode", if (summary != null && canReturn) "local_read_and_model" else "local_read_only")
                        put("results", JsonArray(if (canReturn) visibleReceipts else visibleReceipts.map { item ->
                            buildJsonObject { put("tool_name", item["tool_name"]!!); put("status", "permission_withdrawn") }
                        }))
                        if (question != null) put("summary_status", if (summary != null && canReturn) "returned" else "not_available")
                        if (canReturn && summary != null) put("summary", summary)
                        put("notice", "实际工具回执的有限预览；需要完整原文或授权操作时直接调用对应工具，不代表业务写入成功。")
                    }.toString()))
                }

                "delegate_execute" -> {
                    val delegation = checkNotNull(secretary)
                    val obj = raw.jsonObject
                    val id = (obj["secretary_id"] as? JsonPrimitive)?.contentOrNull
                    val profile = if (id == null) profiles.singleOrNull() else profiles.singleOrNull { it.id == id }
                    val name = (obj["tool_name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val args = obj["arguments"] as? JsonObject ?: JsonObject(emptyMap())
                    fun receipt(status: String, preview: String? = null, ticket: Pair<String, Int>? = null, truncated: Boolean = false) =
                        listOf(UIMessagePart.Text(buildJsonObject {
                            put("actor", "secretary")
                            profile?.let { put("secretary_id", it.id); put("secretary_name", it.name) }
                            put("tool_name", name); put("status", status)
                            ticket?.let { put("task_ref", it.first); put("round", it.second) }
                            if (preview != null) put("preview", preview)
                            put("truncated", truncated)
                            put("notice", "实际委托回执；仅表示该工具返回，不代表委托者亲历。")
                        }.toString()))
                    if (profile == null || name !in byName || !secretaryMayExecuteApproved(profile, name, args) ||
                        invalid(raw) != null || !delegation.canExecute(profile.id, name, args)) {
                        return@Tool receipt("not_permitted")
                    }
                    // Never use one approval to authorize multiple dispatches; unknown external
                    // effects always require the explicit outer approval, even with existing grants.
                    if (currentCoroutineContext()[ExecutionApproval]?.approved != true) throw ToolApprovalRequiredException()
                    val continuation = (obj["task_ref"] as? JsonPrimitive)?.contentOrNull
                    val ticket = delegation.reserve(profile.id, continuation, 1)
                        // A resumed one-shot approval may have rebuilt the tool registry.
                        // It authorizes exactly this one action, not the former read batch.
                        ?: (if (continuation != null) delegation.reserve(profile.id, null, 1) else null)
                        ?: return@Tool receipt("task_limit_or_expired")
                    if (!delegation.canExecute(profile.id, name, args)) return@Tool receipt("permission_withdrawn", ticket = ticket)
                    val target = byName.getValue(name)
                    val parts = try {
                        target.execute(args)
                    } catch (e: CancellationException) { throw e }
                    catch (e: ToolApprovalRequiredException) { throw e }
                    catch (_: Exception) { return@Tool receipt("unavailable_verify_before_retry", ticket = ticket) }
                    if (!delegation.canExecute(profile.id, name, args)) return@Tool receipt("permission_withdrawn_after_dispatch", ticket = ticket)
                    val returned = parts.filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
                    val toolError = runCatching { (Json.parseToJsonElement(returned) as? JsonObject)?.get("ok") == JsonPrimitive(false) }.getOrDefault(false)
                    receipt(if (parts.isEmpty()) "empty_result" else if (toolError) "tool_error" else "returned",
                        returned.take(1400), ticket, returned.length > 1400 || parts.any { it !is UIMessagePart.Text })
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
