package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolDirectoryToolTest {
    @Test fun secretaryOnlyRunsActualAllowedLocalReadsAndRefusesApprovalOrWrite() = runBlocking {
        var calls = 0
        val schema = { InputSchema.Obj(buildJsonObject {
            put("action", buildJsonObject { put("type", "string") })
        }, listOf("action")) }
        val tasks = Tool("infoset_tasks", "tasks", parameters = schema, execute = {
            calls++
            listOf(UIMessagePart.Text("""{"id":"task/123","title":"read a book"}"""))
        })
        val inbox = Tool("infoset_event_inbox", "inbox", parameters = schema, needsApproval = { true },
            execute = { calls++; emptyList() })
        var summaries = 0
        val directory = toolDirectoryTool(listOf(tasks, inbox), model, secretary = SecretaryDelegation(
            profiles = listOf(SecretaryProfile("s", "秘书", setOf(tasks.name, inbox.name))),
            canRead = { _, _ -> true },
            summarize = { _, _, _ -> summaries++; "summary" },
        ))
        val result = directory.execute(buildJsonObject {
            put("action", "delegate_read")
            put("calls", kotlinx.serialization.json.buildJsonArray {
                fun call(name: String, action: String) = buildJsonObject {
                    put("tool_name", name)
                    put("arguments", buildJsonObject { put("action", action) })
                }
                add(call(tasks.name, "list")); add(call(tasks.name, "delete")); add(call(inbox.name, "read"))
            })
        }).single() as UIMessagePart.Text
        assertEquals(1, calls)
        assertTrue("task/123" in result.text)
        assertTrue("not_permitted" in result.text && "use_direct_approval" in result.text)
        assertTrue("\"actor\":\"secretary\"" in result.text)
        assertEquals(0, summaries)
        val summarized = directory.execute(buildJsonObject {
            put("action", "delegate_read")
            put("secretary_id", "s")
            put("question", "What is the title?")
            put("calls", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    put("tool_name", tasks.name)
                    put("arguments", buildJsonObject { put("action", "list") })
                })
            })
        }).single() as UIMessagePart.Text
        assertEquals(2, calls)
        assertEquals(1, summaries)
        assertTrue("local_read_and_model" in summarized.text)
        assertTrue("summary" in summarized.text)
        val noSecretary = toolDirectoryTool(listOf(tasks), model)
        assertFalse(noSecretary.description.contains("delegate_read"))
    }

    @Test fun secretaryRechecksLivePermissionBeforeReturningActualRead() = runBlocking {
        var permitted = true
        val tool = Tool("infoset_tasks", "tasks", parameters = {
            InputSchema.Obj(buildJsonObject { put("action", buildJsonObject { put("type", "string") }) }, listOf("action"))
        }, execute = {
            permitted = false
            listOf(UIMessagePart.Text("private-after-revoke"))
        })
        val directory = toolDirectoryTool(listOf(tool), model, secretary = SecretaryDelegation(
            listOf(SecretaryProfile("s", "work", setOf(tool.name))),
            canRead = { _, _ -> permitted }, summarize = { _, _, _ -> error("must not summarize") }
        ))
        val output = directory.execute(buildJsonObject {
            put("action", "delegate_read")
            put("question", "what?")
            put("calls", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject {
                    put("tool_name", tool.name)
                    put("arguments", buildJsonObject { put("action", "list") })
                })
            })
        }).single() as UIMessagePart.Text
        assertTrue("permission_withdrawn" in output.text)
        assertFalse("private-after-revoke" in output.text)
    }

    @Test fun secretaryDelegatedExternalActionRequiresOneExactApprovalAndRechecksScope() = runBlocking {
        var dispatched = 0
        var allowed = true
        val tool = Tool("mcp__garden__harvest", "harvest", parameters = {
            InputSchema.Obj(buildJsonObject { put("plot", buildJsonObject { put("type", "string") }) }, listOf("plot"))
        }, execute = {
            dispatched++
            allowed = false // Revocation after dispatch must not disclose the returned evidence.
            listOf(UIMessagePart.Text("secret-after-revoke"))
        })
        val profile = SecretaryProfile("s", "work", emptySet(), setOf(tool.name))
        val directory = toolDirectoryTool(listOf(tool), model, secretary = SecretaryDelegation(
            listOf(profile), canRead = { _, _ -> false }, summarize = { _, _, _ -> error("no model") },
            canExecute = { _, _, _ -> allowed },
        ))
        val call = buildJsonObject {
            put("action", "delegate_execute")
            put("secretary_id", "s")
            put("tool_name", tool.name)
            put("arguments", buildJsonObject { put("plot", "one") })
        }
        assertTrue(directory.needsApproval(call))
        assertFalse(directory.executionPolicyFor(call).autoRetryAllowed)
        assertTrue(runCatching { directory.execute(call) }.exceptionOrNull() is me.rerere.ai.core.ToolApprovalRequiredException)
        assertEquals(0, dispatched)
        val result = kotlinx.coroutines.withContext(me.rerere.ai.core.ExecutionApproval(true)) {
            directory.execute(call).single() as UIMessagePart.Text
        }
        assertEquals(1, dispatched)
        assertTrue("permission_withdrawn_after_dispatch" in result.text)
        assertFalse("secret-after-revoke" in result.text)
        val denied = kotlinx.coroutines.withContext(me.rerere.ai.core.ExecutionApproval(true)) {
            directory.execute(call).single() as UIMessagePart.Text
        }
        assertTrue("not_permitted" in denied.text)
        assertEquals(1, dispatched)
    }

    @Test fun secretaryRoundsAreBoundedAndOldTaskReferencesDoNotCrossRegistries() {
        val profile = SecretaryProfile("s", "work", setOf("infoset_reading"))
        val scope = SecretaryDelegation(listOf(profile), { _, _ -> true }, { _, _, _ -> null })
        val ticket = requireNotNull(scope.reserve("s", null, 3))
        assertEquals(1, ticket.second)
        assertEquals(2, scope.reserve("s", ticket.first, 2)?.second)
        assertEquals(3, scope.reserve("s", ticket.first, 1)?.second)
        assertEquals(null, scope.reserve("s", ticket.first, 1))
        val newRegistry = SecretaryDelegation(listOf(profile), { _, _ -> true }, { _, _, _ -> null })
        assertEquals(null, newRegistry.reserve("s", ticket.first, 1))
        val shared = buildJsonObject {
            put("action", "shared_annotations")
            put("item_id", "book")
            put("document_version", 3)
        }
        assertFalse(secretaryMayRead("infoset_reading", shared))
        assertFalse(secretaryMayRead("infoset_app_local_search", buildJsonObject {
            put("action", "search"); put("app_id", "infoset.chat")
        }))
        assertFalse(secretaryMayRead("infoset_tasks", buildJsonObject {
            put("action", "read"); put("scope", "user")
        }))
        assertTrue(secretaryMayExecuteApproved(profile, "infoset_reading", shared))
        assertFalse(secretaryMayExecuteApproved(profile, "infoset_reading", JsonObject(shared - "document_version")))
        assertFalse(secretaryMcpCandidate("mcp__privatevault__read"))
        assertFalse(secretaryMayExecuteApproved(profile, "infoset_reading", buildJsonObject { put("action", "write_chapter") }))
    }

    @Test fun toolContractIsStableAcrossQueriesWithUnchangedRegistry() {
        val history = Tool("historical_import_github", "history", execute = { emptyList() })
        val vault = Tool("infoset_vault_intent", "vault", execute = { emptyList() })
        val directory = toolDirectoryTool(listOf(history, vault), model)
        val greeting = listOf(UIMessage.user("你好"))
        val letters = listOf(UIMessage.user("从 GitHub 导入生活信"))
        val ownTasks = listOf(UIMessage.user("你的待办"))
        val first = directory.systemPrompt(model, greeting)
        assertEquals(first, directory.systemPrompt(model, letters))
        assertEquals(first, directory.systemPrompt(model, ownTasks))
        assertTrue("historical_import_github" in first && "infoset_vault_intent" in first)
        assertFalse("scanHash" in first || "handoff_review" in first)
        assertTrue(directory.requestWorkflowPrompt(greeting).isBlank())
        assertTrue("scanHash" in directory.requestWorkflowPrompt(letters))
        assertTrue("handoff_review" in directory.requestWorkflowPrompt(ownTasks))
        val empty = toolDirectoryTool(emptyList(), model)
        val noTools = empty.systemPrompt(model, emptyList())
        assertFalse("historical_import_github" in noTools || "infoset_vault_intent" in noTools)
        assertTrue(empty.requestWorkflowPrompt(letters).isBlank())
        assertTrue(empty.requestWorkflowPrompt(ownTasks).isBlank())
    }

    @Test fun liveAgendaStaysInsideTheWakeDirectoryAndNeverChangesDispatchApproval() = runBlocking {
        var calls = 0
        val tool = Tool("memory_regenerate_segment", "rewrite", needsApproval = { true },
            execute = { calls++; emptyList() })
        val ordinary = toolDirectoryTool(listOf(tool), model)
        val wake = toolDirectoryTool(listOf(tool), model, preferred = tool.name, wakePrompt = "查旧版本")
        val ordinaryContract = ordinary.systemPrompt(model, emptyList())
        assertEquals(ordinaryContract, wake.systemPrompt(model, emptyList()))
        assertFalse("查旧版本" in ordinaryContract)
        assertFalse("查旧版本" in ordinary.requestWorkflowPrompt(emptyList()))
        assertTrue("查旧版本" in wake.requestWorkflowPrompt(emptyList()))
        val search = wake.execute(buildJsonObject { put("action", "search"); put("query", "重写片段") })
        assertTrue(tool.name in (search.single() as UIMessagePart.Text).text)
        assertTrue(wake.needsApproval(buildJsonObject { put("action", "execute"); put("tool_name", tool.name) }))
        assertEquals(0, calls)
    }

    @Test fun shortChineseGoalsFindEnglishOnlyToolsAndWakeCacheIsIsolated() {
        val goals = mapOf("心情" to "infoset_shared_state", "收藏室" to "infoset_favorites",
            "游戏" to "mcp__garden__play", "小说" to "infoset_reading", "日历" to "infoset_agenda")
        val entries = goals.values.map { ToolDirectoryEntry(it, toolDirectoryCategory(it), "English only") }
        goals.forEach { (goal, expected) -> assertEquals(expected, rankToolDirectory(entries, goal).first().first.name) }
        val names = goals.values.toSet()
        fun cache(wake: Boolean) = DirectorySchemas.session("wake-fixture", "actor", null, "lib", null, "m", names, wake)
        assertTrue(cache(false) !== cache(true))
        assertTrue(cache(true) === cache(true))
        DirectorySchemas.endSession("wake-fixture")
    }

    private val model = Model(modelId = "fixture", abilities = listOf(ModelAbility.TOOL))

    @Test
    fun inlineUiCatalogIsOptInAndRequiresNoHostPermission() = runBlocking {
        val guide = uiGuideTool()
        val directory = toolDirectoryTool(listOf(guide), model)
        suspend fun invoke(input: JsonObject): String {
            assertFalse(directory.needsApproval(input))
            return (directory.execute(input).single() as UIMessagePart.Text).text
        }
        val search = invoke(buildJsonObject { put("action", "search"); put("query", "infoset_ui_guide") })
        assertTrue(guide.name in search)
        assertFalse("repeatCount" in search)
        val description = invoke(buildJsonObject { put("action", "describe"); put("tool_name", guide.name) })
        val spec = kotlinx.serialization.json.Json.parseToJsonElement(description).jsonObject
        val catalog = invoke(buildJsonObject {
            put("action", "execute")
            put("tool_name", guide.name)
            put("schema_version", spec.getValue("schema_version"))
            put("arguments", buildJsonObject {})
        })
        assertTrue("infoset-ui" in catalog && "repeatCount" in catalog && "receive" in catalog)
    }

    @Test
    fun searchDescribeAndExecuteStayBehindOneProviderTool() = runBlocking {
        val window = Tool(
            name = "window_timeline_visibility",
            description = "搜索历史窗口并隐藏或恢复时间线。",
            parameters = {
                InputSchema.Obj(
                    properties = buildJsonObject {
                        put("action", buildJsonObject { put("type", "string") })
                    },
                    required = listOf("action"),
                )
            },
            execute = { input ->
                listOf(UIMessagePart.Text(buildJsonObject {
                    put("executed", input.jsonObject.getValue("action"))
                }.toString()))
            },
        )
        val memory = Tool(
            name = "memory_atom_find",
            description = "搜索原子记忆。",
            execute = { listOf(UIMessagePart.Text("{}")) },
        )
        val directory = toolDirectoryTool(listOf(window, memory), model)

        val search = (directory.execute(buildJsonObject {
            put("action", "search")
            put("query", "隐藏历史窗口")
        }).single() as UIMessagePart.Text).text
        val matches = kotlinx.serialization.json.Json.parseToJsonElement(search).jsonObject
            .getValue("matches").jsonArray
        assertEquals("window_timeline_visibility", matches.first().jsonObject.getValue("tool_name").jsonPrimitive.content)

        val describe = (directory.execute(buildJsonObject {
            put("action", "describe")
            put("tool_name", "window_timeline_visibility")
        }).single() as UIMessagePart.Text).text
        val described = kotlinx.serialization.json.Json.parseToJsonElement(describe).jsonObject
        assertEquals("window_timeline_visibility", described.getValue("tool_name").jsonPrimitive.content)
        assertTrue(described.getValue("parameters") is JsonObject)

        val executed = (directory.execute(buildJsonObject {
            put("action", "execute")
            put("tool_name", "window_timeline_visibility")
            put("arguments", buildJsonObject { put("action", "hide") })
        }).single() as UIMessagePart.Text).text
        assertEquals(
            "hide",
            kotlinx.serialization.json.Json.parseToJsonElement(executed).jsonObject
                .getValue("executed").jsonPrimitive.content,
        )
    }

    @Test
    fun targetApprovalIsForwardedOnlyForExecute() {
        val dangerous = Tool(
            name = "archive_purge",
            description = "永久清理聊天原文。",
            needsApproval = { input ->
                input.jsonObject["confirm"] == JsonPrimitive(true)
            },
            execute = { listOf(UIMessagePart.Text("done")) },
        )
        val directory = toolDirectoryTool(listOf(dangerous), model)

        assertFalse(directory.needsApproval(buildJsonObject {
            put("action", "search")
            put("query", "永久清理聊天")
        }))
        assertFalse(directory.needsApproval(buildJsonObject {
            put("action", "describe")
            put("tool_name", "archive_purge")
        }))
        assertFalse(directory.needsApproval(buildJsonObject {
            put("action", "execute")
            put("tool_name", "archive_purge")
            put("arguments", buildJsonObject { put("confirm", false) })
        }))
        assertTrue(directory.needsApproval(buildJsonObject {
            put("action", "execute")
            put("tool_name", "archive_purge")
            put("arguments", buildJsonObject { put("confirm", true) })
        }))
    }

    @Test
    fun recoveryUsesTheRealTargetAndNeverRetriesUnsafeOrApprovalBoundWrites() = runBlocking {
        var calls = 0
        val read = Tool("mcp__fixture__read", "read",
            safeToRetryAfterUnavailable = true, runtimeKey = "mcp:fixture:read",
            execute = { calls++; throw me.rerere.ai.core.ToolUnavailableException("mcp:fixture:read", "offline") })
        val unsafe = Tool("workspace_write", "write", execute = { calls++; emptyList() })
        val approved = Tool("archive_purge", "purge", needsApproval = { true },
            safeToRetryAfterUnavailable = true, execute = { calls++; emptyList() })
        val directory = toolDirectoryTool(listOf(read, unsafe, approved), model)
        fun execute(name: String) = buildJsonObject {
            put("action", "execute")
            put("tool_name", name)
            put("arguments", JsonObject(emptyMap()))
        }
        assertEquals("mcp:fixture:read", directory.executionPolicyFor(execute(read.name)).runtimeKey)
        assertTrue(directory.executionPolicyFor(execute(read.name)).autoRetryAllowed)
        assertFalse(directory.executionPolicyFor(execute(unsafe.name)).autoRetryAllowed)
        assertFalse(directory.executionPolicyFor(execute(approved.name)).autoRetryAllowed)
        assertFalse(directory.executionPolicyFor(execute("unknown")).autoRetryAllowed)
        assertTrue(directory.needsApproval(execute("unknown")))
        assertEquals(0, calls)
        val failure = runCatching { directory.execute(execute(read.name)) }.exceptionOrNull()
        assertTrue(failure is me.rerere.ai.core.ToolUnavailableException)
        assertEquals(1, calls)
    }

    @Test
    fun mailboxDraftCapabilityIsDiscoverableWithoutExposingItsSchemaInCatalog() = runBlocking {
        val draft = Tool(
            name = "mailbox_draft",
            description = "管理待寄出草稿、历史导入、发送和回滚。",
            execute = { listOf(UIMessagePart.Text("{}")) },
        )
        val directory = toolDirectoryTool(listOf(draft), model)
        val search = (directory.execute(buildJsonObject {
            put("action", "search")
            put("query", "待寄出 草稿 历史导入")
        }).single() as UIMessagePart.Text).text
        val match = kotlinx.serialization.json.Json.parseToJsonElement(search).jsonObject
            .getValue("matches").jsonArray.single().jsonObject
        assertEquals("mailbox_draft", match.getValue("tool_name").jsonPrimitive.content)
        assertEquals("mailbox", match.getValue("category").jsonPrimitive.content)

        val catalog = (directory.execute(buildJsonObject { put("action", "catalog") })
            .single() as UIMessagePart.Text).text
        assertTrue(catalog.contains("\"mailbox\""))
        assertFalse(catalog.contains("\"body\""))
    }

    @Test
    fun categoryCatalogDoesNotExposeSchemas() = runBlocking {
        val tools = listOf(
            Tool("workspace_search_files", "Search workspace files.", execute = { emptyList() }),
            Tool("workspace_move_file", "Move workspace files.", execute = { emptyList() }),
            Tool("github_project_files", "Manage GitHub files.", execute = { emptyList() }),
        )
        val directory = toolDirectoryTool(tools, model)
        val catalog = (directory.execute(buildJsonObject { put("action", "catalog") }).single() as UIMessagePart.Text).text
        val json = kotlinx.serialization.json.Json.parseToJsonElement(catalog).jsonObject
        assertEquals(3, json.getValue("hidden_tool_count").jsonPrimitive.content.toInt())
        assertTrue(json.getValue("categories").jsonArray.any {
            it.jsonObject["category"] == JsonPrimitive("workspace")
        })
        assertFalse(catalog.contains("parameters"))
    }
}
