package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.ExecutionApproval
import me.rerere.ai.core.Tool
import me.rerere.ai.core.ToolApprovalRequiredException
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import org.junit.Assert.*
import org.junit.Test

class ScopedGrantTest {
    @Test fun memoryLedgerGrantCannotPublishADifferentGalaxyOrTheGlobalDecision() {
        fun target(args: String) = grantTarget("memory_review", Json.parseToJsonElement(args))
        val a = target("""{"action":"ledger","galaxy_id":"a"}""")
        assertNotNull(a)
        assertNotEquals(a, target("""{"action":"ledger","galaxy_id":"b"}"""))
        assertNotEquals(a, target("""{"action":"decide"}"""))
        assertNull(target("""{"action":"ledger"}"""))
        assertNull(target("""{"action":"decide","galaxy_id":"a"}"""))
    }

    @Test fun batchIntentReversalRequiresTheSameApprovalAsASingleReversal() {
        for (operation in listOf("undo", "restore", "archive", "update")) {
            val args = buildJsonObject { put("action", "batch"); put("operation", operation) }
            val expected = operation == "undo" || operation == "restore"
            assertEquals(expected, danger("infoset_vault_intent", args))
            assertEquals(expected, danger("infoset_tool_directory", buildJsonObject {
                put("action", "execute")
                put("tool_name", "infoset_vault_intent")
                put("arguments", args)
            }))
        }
    }

    @Test
    fun onlyAnExactDiaryRevokeCanRelockWithoutASecondPrompt() {
        val request = buildJsonObject {
            put("action", "revoke")
            put("segmentId", java.util.UUID.randomUUID().toString())
            put("version", 3)
        }
        val name = "infoset_diary"
        assertFalse(danger(name, request))
        assertNull(grantTarget(name, request))
        assertFalse(danger("infoset_tool_directory", buildJsonObject {
            put("action", "execute")
            put("tool_name", name)
            put("arguments", request)
        }))
        for (bad in listOf(
            JsonObject(request - "version"),
            JsonObject(request - "segmentId"),
            JsonObject(request + ("version" to JsonPrimitive(0))),
            JsonObject(request + ("version" to JsonPrimitive("3"))),
            JsonObject(request + ("segmentId" to JsonPrimitive("bad-id"))),
            JsonObject(request + ("owner" to JsonPrimitive("yin"))),
            JsonObject(request + ("action" to JsonPrimitive("delete"))),
        )) assertTrue(danger(name, bad))
        assertTrue(danger("infoset_settings", request))
    }

    @Test
    fun searchPermitsOnlyItsOwnQueryAndPages() {
        fun grant(query: String, page: String) =
            grantTarget("github_project_files", buildJsonObject {
                put("action", "search")
                put("bindingId", "test")
                put("query", query)
                put("after", page)
            })
        val approved = requireNotNull(grant("one", "a"))
        assertEquals(approved, grant("one", "b"))
        assertNotEquals(approved, grant("two", "a"))
    }

    @Test
    fun emptyArgumentDirectoryReadMatchesItsDirectApproval() {
        val direct = grantTarget("recent_chats", Json.parseToJsonElement("{}"))
        fun wrapped(extra: String) =
            grantTarget(
                "infoset_tool_directory",
                Json.parseToJsonElement("""{"action":"execute","tool_name":"recent_chats"$extra}"""),
            )
        assertNotNull(direct)
        assertEquals(direct, wrapped(""))
        assertEquals(direct, wrapped(""","arguments":{}"""))
        assertNull(wrapped(""","arguments":null"""))
        assertNull(wrapped(""","arguments":[]"""))
        assertNull(wrapped(""","arguments":{"action":"delete"}"""))
    }

    @Test
    fun directoryAndDirectMatchOnlyAtSamePathAndAction() {
        val target = "infoset_source_migration"
        fun source(path: String, action: String = "import_document") =
            """{"action":"$action","binding_id":"b","path":"$path"}"""
        val direct = grantTarget(target, Json.parseToJsonElement(source("a.md")))
        val wrapped =
            Json.parseToJsonElement(
                """{"action":"execute","tool_name":"$target","arguments":${source("a.md")}}"""
            )
        assertNotNull(direct)
        assertEquals(direct, grantTarget("infoset_tool_directory", wrapped))
        assertNotEquals(direct, grantTarget(target, Json.parseToJsonElement(source("b.md"))))
        assertNotEquals(
            direct,
            grantTarget(target, Json.parseToJsonElement(source("a.md", "register_object"))),
        )
        assertNull(grantTarget(target, Json.parseToJsonElement(source("a.md", "rollback_import"))))
        assertNull(grantTarget(target, Json.parseToJsonElement(source("../a.md"))))
    }

    private val historical = "historical_import_github"
    private val pin = buildJsonObject {
        put("action", "import")
        put("bindingId", "bound")
        put("repository", "example/project")
        put("branch", "main")
        put("revision", "a".repeat(40))
        put("path", "moved/manifest.json")
        put("blob", "b".repeat(40))
        put("scanHash", "c".repeat(64))
    }

    private fun JsonObject.with(name: String, value: String) =
        JsonObject(this + (name to JsonPrimitive(value)))

    private fun wrapped(tool: String, raw: JsonObject) = buildJsonObject {
        put("action", "execute")
        put("tool_name", tool)
        put("arguments", raw)
    }

    @Test
    fun monthlyImportRequiresEveryCoordinateAndRejectsUnpinnedOrGenericImports() {
        val exact = requireNotNull(grantTarget(historical, pin))
        assertEquals(exact, grantTarget("infoset_tool_directory", wrapped(historical, pin)))
        assertEquals(exact, grantTarget(historical, JsonObject(pin.toList().reversed().toMap())))
        assertEquals(exact, grantTarget(historical, pin.with("source", "monthly_life_letters")))
        for (field in pin.keys - "action") {
            assertNull(grantTarget(historical, JsonObject(pin - field)))
            assertNull(grantTarget(historical, pin.with(field, "")))
            assertNull(grantTarget(historical, JsonObject(pin + (field to JsonNull))))
        }
        for ((key, value) in
            mapOf(
                "bindingId" to "second",
                "repository" to "owner/repo",
                "branch" to "dev",
                "revision" to "d".repeat(40),
                "path" to "moved/again/manifest.json",
                "blob" to "d".repeat(40),
                "scanHash" to "c".repeat(63) + "f",
            )) {
            assertNotEquals(exact, requireNotNull(grantTarget(historical, pin.with(key, value))))
        }
        for ((key, value) in
            mapOf(
                "path" to "../manifest.json",
                "branch" to "release\nmain",
                "scanHash" to "not-a-hash",
                "source" to "dynamic_posts",
                "action" to "rollback",
            )) assertNull(grantTarget(historical, pin.with(key, value)))
        val alleged = JsonObject(pin - "scanHash").with("source", "monthly_life_letters")
        assertNull(grantTarget("infoset_tool_directory", wrapped(historical, alleged)))
    }

    @Test
    fun noReusableAuthorizationForNestedDestructiveActions() {
        for (action in
            listOf("rollback", "delete", "send_later", "publish", "undo", "purge", "restore")) {
            val raw = wrapped("memory_atom_write", pin.with("action", action))
            assertTrue(danger("infoset_tool_directory", raw))
            assertNull(grantTarget("infoset_tool_directory", raw))
        }
        val unsafe = Json.parseToJsonElement("""{"action":"commit","rows":[{"action":"purge"}]}""")
        assertNull(grantTarget("memory_atom_commit", unsafe))
        val remove = Json.parseToJsonElement("""{"action":"edit","remove":[{"kind":"source"}]}""")
        assertNull(grantTarget("memory_atom_provenance", remove))
    }

    @Test
    fun aFileGrantCannotAuthorizeDifferentContentsOrAnotherPathOrBranch() {
        val file =
            Json.parseToJsonElement(
                    """{"action":"read","bindingId":"b","path":"main/file","branch":"dev"}"""
                )
                .jsonObject
        val grant = requireNotNull(grantTarget("github_project_files", file))
        for ((key, value) in mapOf("bindingId" to "b2", "path" to "other", "branch" to "main")) {
            assertNotEquals(grant, grantTarget("github_project_files", file.with(key, value)))
        }
        val doc =
            Json.parseToJsonElement(
                    """{"action":"import_document","binding_id":"b","path":"main/file","revision":"r","expected_blob":"b","expected_sha256":"s"}"""
                )
                .jsonObject
        val source = requireNotNull(grantTarget("infoset_source_migration", doc))
        for (key in listOf("expected_blob", "expected_sha256", "revision")) {
            assertNotEquals(
                source,
                grantTarget("infoset_source_migration", doc.with(key, "updated")),
            )
            assertNotEquals(source, grantTarget("infoset_source_migration", JsonObject(doc - key)))
        }
    }

    private val primary =
        GrantKey("actor", "proj", "library", requireNotNull(grantTarget(historical, pin)))
    private var stored = GrantBook()
    private var writes = 0
    private var executions = 0
    private var cannotWrite = false

    private fun reopen() =
        GrantLedger(
            load = { stored },
            save = {
                check(!cannotWrite)
                stored =
                    Json.decodeFromString(
                        GrantBook.serializer(),
                        Json.encodeToString(GrantBook.serializer(), it),
                    )
                writes++
            },
        )

    private fun GrantLedger.tool(key: GrantKey = primary, chat: String = "chat"): Tool =
        protect(
            key.actor,
            key.project,
            key.library,
            chat,
            Tool(
                historical,
                "fixture",
                needsApproval = { args ->
                    args.jsonObject["action"]?.jsonPrimitive?.content in setOf("import", "rollback")
                },
            ) {
                executions++
                listOf(UIMessagePart.Text("fixture"))
            },
        )

    @Test
    fun exactGrantPersistsAndProbesDoNotWriteAudit() = runBlocking {
        val first = reopen()
        val before = first.tool()
        assertTrue(before.needsApproval(pin))
        for (action in listOf("discover", "scan", "verify")) {
            assertFalse(before.needsApproval(pin.with("action", action)))
        }
        first.recordAll(listOf(primary to "批准"))
        val ledger = reopen()
        val saved = ledger.tool()
        repeat(30) { assertFalse(saved.needsApproval(pin)) }
        assertEquals(1, writes)
        for (key in
            listOf(
                primary.copy(actor = "another"),
                primary.copy(project = null),
                primary.copy(project = "other"),
                primary.copy(library = "alternate"),
            )) {
            assertTrue(ledger.tool(key).needsApproval(pin))
        }
        assertTrue(saved.needsApproval(pin.with("action", "rollback")))
        assertTrue(saved.needsApproval(pin.with("revision", "f".repeat(40))))
        assertTrue(saved.needsApproval(JsonObject(pin - "scanHash")))
        withContext(ExecutionApproval(false)) { saved.execute(pin) }
        assertEquals(1, executions)
        assertEquals(2, writes)
        assertEquals(1, ledger.read().audit.count { " · 使用 · " in it })
    }

    @Test
    fun revokeAfterPlanningClosesTheSameToolAndExplicitOnceDoesNotRegrant() = runBlocking {
        val ledger = reopen()
        val saved = ledger.tool()
        ledger.recordAll(listOf(primary.copy(session = "chat") to "批准", primary to "批准"))
        assertFalse(saved.needsApproval(pin))
        ledger.recordAll(listOf(primary to "撤销"))
        assertTrue(
            runCatching { withContext(ExecutionApproval(false)) { saved.execute(pin) } }
                .exceptionOrNull() is ToolApprovalRequiredException
        )
        assertEquals(0, executions)
        assertTrue(saved.needsApproval(pin))
        withContext(ExecutionApproval(true)) { saved.execute(pin) }
        assertEquals(1, executions)
        assertTrue(saved.needsApproval(pin))
        assertTrue(reopen().tool().needsApproval(pin))
    }

    @Test
    fun sessionGrantsAreNeverPersistedAndEndWithTheCorrectSession() {
        val ledger = reopen()
        ledger.recordAll(listOf(primary.copy(session = "chat") to "批准"))
        assertTrue(stored.keys.isEmpty())
        assertTrue(reopen().tool().needsApproval(pin))
        assertTrue(ledger.tool(chat = "other").needsApproval(pin))
        ledger.endSession("other")
        assertFalse(ledger.tool().needsApproval(pin))
        ledger.endSession("chat")
        assertTrue(ledger.tool().needsApproval(pin))
    }

    @Test
    fun aFailedAuditCannotDispatchOrSilentlyEraseTheGrantBook() = runBlocking {
        val ledger = reopen()
        ledger.recordAll(listOf(primary to "批准"))
        val saved = ledger.tool()
        cannotWrite = true
        assertTrue(
            runCatching { saved.execute(pin) }.exceptionOrNull() is ToolApprovalRequiredException
        )
        assertEquals(0, executions)
        assertEquals(1, writes)
        assertTrue(stored.keys.contains(primary))
        val locked = GrantLedger(load = { error("locked") }, save = { error("must not write") })
        assertTrue(locked.tool().needsApproval(pin))
        withContext(ExecutionApproval(true)) { locked.tool().execute(pin) }
        assertEquals(1, executions)
    }

    @Test
    fun aWarmDirectoryCannotAuthorizeAfterRevocationOrCrossProjects() = runBlocking {
        val ledger = reopen()
        val schemas = DirectorySchemas()
        val model = Model(modelId = "fixture")
        fun directory(key: GrantKey) = toolDirectoryTool(listOf(ledger.tool(key)), model, schemas)
        val warm = directory(primary)
        val call = wrapped(historical, pin)
        val describe = buildJsonObject {
            put("action", "describe")
            put("tool_name", historical)
        }
        val descriptor = (warm.execute(describe).single() as UIMessagePart.Text).text
        val version =
            Json.parseToJsonElement(descriptor)
                .jsonObject
                .getValue("schema_version")
                .jsonPrimitive
                .content
        val versioned = call.with("schema_version", version)
        assertTrue(warm.needsApproval(versioned))
        ledger.recordAll(listOf(primary to "批准"))
        assertFalse(warm.needsApproval(versioned))
        assertTrue(directory(primary.copy(project = "another")).needsApproval(versioned))
        ledger.recordAll(listOf(primary to "撤销"))
        val blocked = runCatching {
            withContext(ExecutionApproval(false)) { warm.execute(versioned) }
        }
        assertTrue(blocked.exceptionOrNull() is ToolApprovalRequiredException)
        assertEquals(0, executions)
        withContext(ExecutionApproval(true)) { warm.execute(versioned) }
        assertEquals(1, executions)
        assertTrue(warm.needsApproval(versioned))
        assertEquals(2, writes)
    }
}
