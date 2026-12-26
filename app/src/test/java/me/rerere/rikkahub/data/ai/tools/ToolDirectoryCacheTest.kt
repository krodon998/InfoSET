package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.core.*
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ToolDirectoryCacheTest {
    private val model = Model(modelId = "test")
    private val name = "fixture_read"
    private val schema = InputSchema.Obj(buildJsonObject {
        put("id", buildJsonObject { put("type", "string") })
    }, listOf("id"))

    private fun request(action: String, version: JsonElement? = null) = buildJsonObject {
        put("action", action)
        if (action == "search") put("query", name) else put("tool_name", name)
        if (version != null) put("schema_version", version)
        if (action == "execute") put("arguments", buildJsonObject { put("id", "1") })
    }

    private suspend fun Tool.call(action: String, version: JsonElement? = null): JsonObject {
        val part = execute(request(action, version)).single() as UIMessagePart.Text
        return Json.parseToJsonElement(part.text).jsonObject
    }

    @Test
    fun searchInlinesOneContractAndReusesItWithoutCachingApprovalOrExecution() = runBlocking {
        var builds = 0
        var calls = 0
        var locked = false
        val tool = Tool(
            name, "Fixture", parameters = { builds++; schema }, needsApproval = { locked },
            execute = { listOf(UIMessagePart.Text("""{"count":${++calls}}""")) },
        )
        val cache = DirectorySchemas()
        val first = toolDirectoryTool(listOf(tool), model, cache)
        val top = first.call("search")["matches"]!!.jsonArray.first().jsonObject
        assertTrue(top["parameters"] is JsonObject)
        val version = top.getValue("schema_version")
        val repeat = first.call("search", version)["matches"]!!.jsonArray.first().jsonObject
        assertEquals(JsonPrimitive(true), repeat["not_modified"])
        assertFalse("parameters" in repeat)
        assertEquals(0, calls)
        assertFalse(first.needsApproval(request("execute", version)))
        assertEquals(JsonPrimitive(1), first.call("execute", version)["count"])
        assertEquals(JsonPrimitive(2), first.call("execute", version)["count"])
        assertEquals(1, builds)
        val second = toolDirectoryTool(listOf(tool.copy(execute = {
            listOf(UIMessagePart.Text("""{"count":85}"""))
        })), model, cache)
        val reused = second.call("describe", version)
        assertEquals(JsonPrimitive(true), reused["not_modified"])
        assertFalse("parameters" in reused)
        assertEquals(JsonPrimitive(85), second.call("execute", version)["count"])
        locked = true
        assertTrue(second.needsApproval(request("execute", version)))
        assertEquals(top, second.call("describe"))
        assertEquals(2, builds)
    }

    @Test
    fun exactPrivateSearchOnlyAcknowledgesAnAlreadyDescribedContract() = runBlocking {
        var calls = 0
        val tool = Tool(VAULT_INTENT, "private-contract", parameters = { schema }, execute = { calls++; emptyList() })
        val dir = toolDirectoryTool(listOf(tool), model)
        suspend fun query(action: String, version: JsonElement? = null) = Json.parseToJsonElement(
            (dir.execute(buildJsonObject {
                put("action", action)
                put(if (action == "search") "query" else "tool_name", VAULT_INTENT)
                if (version != null) put("schema_version", version)
            }).single() as UIMessagePart.Text).text).jsonObject
        assertFalse("parameters" in query("search").toString())
        val version = query("describe").getValue("schema_version")
        val repeat = query("search", version)
        assertFalse("private-contract" in repeat.toString())
        assertTrue(repeat["matches"]!!.jsonArray.single().jsonObject["not_modified"] == JsonPrimitive(true))
        assertEquals(JsonPrimitive("describe"), query("search", JsonPrimitive("stale"))["next_step"])
        assertEquals(0, calls)
    }

    @Test
    fun firstPersonPlansAndGalaxyMaintenanceResolveWithoutDumpingTheCatalog() {
        val names = listOf("infoset_tasks", VAULT_INTENT, "memory_galaxy_manage", "memory_galaxy_transfer", "memory_atom_write")
        val items = names.map { ToolDirectoryEntry(it, toolDirectoryCategory(it), "fixture") }
        fun first(query: String) = rankToolDirectory(items, query).first().first.name
        assertEquals(VAULT_INTENT, first("看看你自己的待办"))
        assertEquals(VAULT_INTENT, first("短期交接"))
        assertEquals("infoset_tasks", first("正式待办"))
        assertEquals("memory_galaxy_transfer", first("拆分星系"))
        assertEquals("memory_atom_write", first("删除原子"))
        val directory = toolDirectoryTool(listOf(Tool(VAULT_INTENT, "fixture") { emptyList() }), model)
        assertFalse("handoff_review" in directory.requestWorkflowPrompt(listOf(UIMessage.user("下午好"))))
        assertTrue("handoff_review" in directory.requestWorkflowPrompt(listOf(UIMessage.user("你的待办"))))
        assertFalse("handoff_review" in directory.requestWorkflowPrompt(listOf(UIMessage.user("你的待办"), UIMessage.user("你好"))))
        assertFalse("handoff_review" in directory.requestWorkflowPrompt(listOf(UIMessage.user("你的待办").copy(isSynthetic = true))))
        assertFalse("handoff_review" in directory.requestWorkflowPrompt(listOf(UIMessage.user("正式待办"))))

    }

    @Test
    fun changedContractBlocksStaleDispatchWithoutApprovalOrRetry() = runBlocking {
        var checks = 0
        var calls = 0
        val tool = Tool(
            name, "fixture", parameters = { schema }, needsApproval = { checks++; true },
            execute = { calls++; emptyList() },
        )
        val cache = DirectorySchemas()
        val original = toolDirectoryTool(listOf(tool), model, cache)
        val version = original.call("describe").getValue("schema_version")
        for (changed in listOf(
            tool.copy(parameters = { schema.copy(required = emptyList()) }),
            tool.copy(runtimeKey = "replacement"),
            tool.copy(description = "updated"),
            tool.copy(systemPrompt = { _, _ -> "new rules" }),
        )) {
            val next = toolDirectoryTool(listOf(changed), model, cache)
            val stale = request("execute", version)
            assertFalse(next.needsApproval(stale))
            assertFalse(next.executionPolicyFor(stale).autoRetryAllowed)
            assertEquals(JsonPrimitive("SCHEMA_CHANGED"), next.call("execute", version)["code"])
            val refreshed = next.call("describe", version)
            assertNotEquals(version, refreshed["schema_version"])
            assertTrue("parameters" in refreshed)
        }
        assertEquals(0, calls)
        assertEquals(0, checks)
    }

    @Test
    fun registryScopeRemovalAndSessionEndInvalidateTheCache() = runBlocking {
        val tool = Tool(name, "fixture", parameters = { schema }, execute = { emptyList() })
        fun cache(
            chat: String = "test-chat", actor: String = "actor", project: String? = null,
            library: String = "m", workspace: String? = null, modelId: String = "model",
            names: Set<String> = setOf(name),
        ) = DirectorySchemas.session(chat, actor, project, library, workspace, modelId, names)
        val first = cache()
        val version = toolDirectoryTool(listOf(tool), model, first).call("describe").getValue("schema_version")
        for (other in listOf(
            cache(chat = "other"), cache(actor = "other"), cache(project = "other"),
            cache(library = "other"), cache(workspace = "other"), cache(modelId = "other"),
        )) {
            val response = toolDirectoryTool(listOf(tool), model, other).call("describe", version)
            assertTrue("parameters" in response)
        }
        val removed = toolDirectoryTool(emptyList(), model, cache(names = emptySet()))
        assertFalse(removed.needsApproval(request("execute", version)))
        assertEquals(JsonPrimitive("SCHEMA_UNAVAILABLE"), removed.call("execute", version)["code"])
        val replacement = toolDirectoryTool(listOf(tool), model, cache()).call("describe", version)
        assertTrue("parameters" in replacement)
        DirectorySchemas.endSession("test-chat")
        assertNotSame(first, cache())
        DirectorySchemas.endSession("test-chat")
        DirectorySchemas.endSession("other")
    }

    @Test
    fun simultaneousRequestsBuildOnceAndKeepPrivateOrOversizedSchemasOffSearch() = runBlocking {
        val builds = AtomicInteger()
        val normal = Tool(name, "fixture", parameters = { builds.incrementAndGet(); schema }, execute = { emptyList() })
        val directory = toolDirectoryTool(listOf(normal), model)
        val descriptors = List(24) { async(Dispatchers.Default) { directory.call("describe") } }.awaitAll()
        assertEquals(1, descriptors.distinct().size)
        assertEquals(1, builds.get())
        for (hidden in listOf(normal.copy(name = VAULT_APPEND), normal.copy(description = "x".repeat(4096)))) {
            val search = toolDirectoryTool(listOf(hidden), model).execute(buildJsonObject {
                put("action", "search")
                put("query", hidden.name)
            }).single() as UIMessagePart.Text
            assertFalse(search.text.contains("parameters"))
            assertTrue(search.text.length < 512)
        }
    }

    @Test
    fun exactSearchDoesNotRepeatKnownLargeContractsOrSimilarHits() = runBlocking {
        val large = Tool(name, "x".repeat(4096), parameters = { schema }, execute = { emptyList() })
        val directory = toolDirectoryTool(listOf(large, large.copy(name = "fixture_read_all")), model)
        val first = directory.call("search").getValue("matches").jsonArray.single().jsonObject
        assertFalse("parameters" in first)
        val version = directory.call("describe").getValue("schema_version")
        val repeat = directory.call("search", version).getValue("matches").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive(true), repeat["not_modified"])
        assertFalse("parameters" in repeat)
    }

    @Test
    fun liveGrantRevocationIsForwardedToTheAgent() = runBlocking {
        val tool = Tool(name, "fixture", execute = { throw ToolApprovalRequiredException() })
        val directory = toolDirectoryTool(listOf(tool), model)
        directory.call("describe")
        val failure = runCatching { directory.call("execute") }.exceptionOrNull()
        assertTrue(failure is ToolApprovalRequiredException)
    }

    @Test
    fun monthlyRouteIsOnlyAHintForTheLatestUserRequestAndAnAvailableTool() = runBlocking {
        var calls = 0
        val tool = Tool("historical_import_github", "GitHub 生活信", execute = { calls++; emptyList() })
        val user = UIMessage.user("从 GitHub 导入生活信")
        val directory = toolDirectoryTool(listOf(tool), model)
        val hint = directory.requestWorkflowPrompt(listOf(user))
        assertTrue(hint.contains("monthly_life_letters") && hint.contains("scanHash"))
        assertFalse(toolDirectoryTool(emptyList(), model).requestWorkflowPrompt(listOf(user)).contains(tool.name))
        assertFalse(directory.requestWorkflowPrompt(listOf(user, UIMessage.user("你好"))).contains(tool.name))
        assertFalse(directory.requestWorkflowPrompt(listOf(UIMessage.system("GitHub 生活信"))).contains(tool.name))
        assertFalse(directory.requestWorkflowPrompt(listOf(UIMessage.user("写一封生活信"))).contains(tool.name))
        assertFalse(directory.requestWorkflowPrompt(listOf(user.copy(isSynthetic = true))).contains(tool.name))
        assertFalse(toolDirectoryTool(listOf(tool), model, wakePrompt = "background fixture").requestWorkflowPrompt(listOf(user)).contains(tool.name))
        assertFalse(directory.requestWorkflowPrompt(listOf(user, UIMessage.user("内部通知").copy(isSynthetic = true))).contains(tool.name))
        assertFalse(directory.requestWorkflowPrompt(listOf(UIMessage.user("重复导入 GitHub 生活信"))).contains(tool.name))

        val ranked = rankToolDirectory(listOf(
            ToolDirectoryEntry("discover_history_sources", "import_migration", user.toText()),
            ToolDirectoryEntry(tool.name, "github", tool.description),
        ), user.toText())
        assertEquals(tool.name, ranked.first().first.name)
        assertEquals(0, calls)
    }
}
