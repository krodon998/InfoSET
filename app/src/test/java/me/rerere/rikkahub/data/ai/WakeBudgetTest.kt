package me.rerere.rikkahub.data.ai

import kotlin.uuid.Uuid
import kotlinx.serialization.json.*
import me.rerere.ai.core.InputSchema
import me.rerere.rikkahub.data.ai.tools.WakeProgress
import me.rerere.rikkahub.data.ai.tools.WAKE_STEP_LIMIT
import me.rerere.rikkahub.data.ai.tools.WAKE_TOOL_LIMIT
import me.rerere.rikkahub.data.repository.ActivityResult
import me.rerere.rikkahub.data.ai.tools.wakeSchema
import me.rerere.rikkahub.data.ai.tools.wakeActionTitle
import me.rerere.rikkahub.data.ai.tools.wakeAllows
import me.rerere.rikkahub.data.ai.tools.wakeOutcome
import org.junit.Assert.*
import org.junit.Test

class WakeBudgetTest {
    @Test fun wakeProgressPreservesMixedOutcomesAndCountsRestSeparately() {
        val pending = requireNotNull(WakeProgress().reserveCall())
        val first = pending.received(failed = false)
        val awaiting = requireNotNull(first.reserveCall())
        val afterApprovalGate = awaiting.approvalRequired()
        assertEquals(first, afterApprovalGate)
        val resumed = requireNotNull(afterApprovalGate.copy().reserveCall())
        assertEquals(ActivityResult.FAILED, resumed.result(spoke = true, stepLimit = false))
        val mixed = resumed.received(failed = true)
        assertEquals(ActivityResult.FAILED, mixed.result(spoke = true, stepLimit = false))
        assertEquals(1, mixed.completed)
        assertEquals(1, mixed.failures)
        assertEquals(ActivityResult.RESTED, WakeProgress().result(false, false))
        assertEquals(ActivityResult.SUCCEEDED, first.result(false, false))
        assertEquals(ActivityResult.FAILED, first.result(true, true))
    }

    @Test fun wakeBudgetCannotRestartAtAnApprovalOrARebuiltRegistry() {
        var progress = WakeProgress()
        repeat(WAKE_STEP_LIMIT) { progress = requireNotNull(progress.reserveStep()) }
        assertNull(progress.copy().reserveStep())
        repeat(WAKE_TOOL_LIMIT) { progress = requireNotNull(progress.reserveCall()) }
        assertNull(progress.copy().reserveCall())
        assertNotNull(progress.approvalRequired().reserveCall())
    }

    @Test fun memoryPublishingNeedsAnOrganizingWakeAndAnExactOperationReceipt() {
        val tool = "memory_review"
        for (op in listOf("status", "ledger", "decide")) {
            assertTrue(wakeAllows(setOf("ORGANIZE"), tool, op))
            assertFalse(wakeAllows(setOf("MAINTAIN", "PLAY", "CREATE"), tool, op))
            assertTrue(wakeOutcome(tool, op, "{}").failed)
        }
        assertFalse(wakeAllows(setOf("ORGANIZE"), tool, "sync"))
        val decision = """{"action":"decide","status":"completed","selected":0}"""
        assertFalse(wakeOutcome(tool, "decide", decision).failed)
        assertTrue(wakeOutcome(tool, "ledger", decision).failed)
        assertTrue(wakeOutcome(tool, "decide", decision.replace(":0", ":-1")).failed)
        assertTrue(wakeOutcome(tool, "decide", decision.replace("completed", "failed")).failed)
        assertFalse(wakeOutcome(tool, "ledger", """{"action":"ledger","status":"completed","ledgers":1}""").failed)
    }

    @Test fun galaxyTransferRequiresAnOrganizingWakeAndAnExactReceipt() {
        val tool = "memory_galaxy_transfer"
        val allowed = setOf("ORGANIZE")
        for ((verb, result) in mapOf("merge" to "merged", "split" to "split", "rollback" to "rolled_back")) {
            assertTrue(wakeAllows(allowed, tool, verb))
            assertFalse(wakeAllows(setOf("CREATE", "PLAY", "MAINTAIN"), tool, verb))
            assertTrue(wakeOutcome(tool, verb, """{"status":"$result"}""").failed)
            assertTrue(wakeOutcome(tool, verb, "missing").failed)
            assertFalse(wakeOutcome(tool, verb, """{"status":"$result","receipt":"change"}""").failed)
        }
        assertFalse(wakeAllows(allowed, tool, "recluster"))
        assertFalse(wakeAllows(allowed, tool, "plan"))
        assertTrue(wakeOutcome(tool, "merge", """{"status":"split","receipt":"change"}""").failed)
    }

    @Test fun categorySchemaExcludesUnapprovedWritesAndKeepsRequiredFields() {
        val schema = InputSchema.Obj(buildJsonObject {
            put("action", buildJsonObject {
                put("enum", JsonArray(listOf("list_items", "new_book", "rename_group").map(::JsonPrimitive)))
            })
        }, listOf("action"))
        val play = wakeSchema(setOf("PLAY"), "infoset_reading", schema) as InputSchema.Obj
        assertEquals(schema.required, play.required)
        assertEquals(JsonArray(listOf(JsonPrimitive("list_items"))), play.properties["action"]!!.jsonObject["enum"])
        assertEquals(3, schema.properties["action"]!!.jsonObject["enum"]!!.jsonArray.size)
        assertTrue(wakeAllows(setOf("ORGANIZE"), "infoset_reading", "rename_group"))
        assertTrue(wakeAllows(setOf("ORGANIZE"), "memory_atom_split"))
        assertTrue(wakeAllows(setOf("PLAY"), "mcp__2048__move"))
        assertFalse(wakeAllows(setOf("MAINTAIN"), "github_repository_bindings", "bind"))
        assertFalse(wakeAllows(setOf("PLAY"), "activity_journal", "update_policy"))
    }

    @Test fun knownGameAliasesStayInPlayAndCalendarUsesOnlyRealActions() {
        for (name in listOf("Galatea", "Cedar", "FogTide", "TidalIsland", "Leto")) {
            val tool = "mcp__${name}__list"
            assertTrue(wakeAllows(setOf("PLAY"), tool))
            assertFalse(wakeAllows(setOf("MAINTAIN"), tool))
        }
        assertFalse(wakeAllows(setOf("PLAY"), "mcp__CedarArchive__save"))
        val schema = InputSchema.Obj(buildJsonObject {
            put("action", buildJsonObject { put("type", "string") })
        }, listOf("action"))
        val calendar = wakeSchema(setOf("MAINTAIN"), "infoset_agenda", schema) as InputSchema.Obj
        val verbs = calendar.properties.getValue("action").jsonObject.getValue("enum").jsonArray
            .map { it.jsonPrimitive.content }.toSet()
        assertEquals(setOf("list", "create", "edit", "complete", "reopen", "color",
            "set_notice", "clear_notice", "delete"), verbs)
        for (verb in verbs) assertTrue(wakeAllows(setOf("MAINTAIN"), "infoset_agenda", verb))
        assertFalse(wakeAllows(setOf("MAINTAIN"), "infoset_agenda", "export"))
        assertFalse(wakeAllows(setOf("PLAY"), "infoset_agenda", "list"))
    }

    @Test fun externalAndLocalFailuresNeverBecomeSuccessReceipts() {
        for (response in listOf("", """{"isError":true}""", """{"status":"CONFLICT"}""",
            """{"success":false}""", """{"status":"partial"}""", """{"ok":false}""")) {
            assertTrue(wakeOutcome("mcp__garden__play", "play", response).failed)
        }
        assertTrue(wakeOutcome("infoset_now_manage", "delete", """{"rollback_matches":false}""").failed)
    }

    @Test fun discoveryNeverAuthorizesAnUnrelatedWrite() {
        val play = setOf("PLAY")
        assertTrue(wakeAllows(play, "infoset_reading", discovery = true))
        assertTrue(wakeAllows(play, "infoset_reading", "read_section"))
        assertFalse(wakeAllows(play, "infoset_reading", "new_book"))
        assertFalse(wakeAllows(play, "infoset_reading", "import_known_aire_memory"))
        assertTrue(wakeAllows(setOf("CREATE"), "infoset_reading", "write_chapter"))
        assertTrue(wakeAllows(setOf("ORGANIZE"), "memory_dream_sweep"))
        assertFalse(wakeAllows(setOf("CREATE"), "memory_dream_sweep"))
        assertTrue(wakeAllows(setOf("MAINTAIN"), "infoset_tasks", "create"))
        assertFalse(wakeAllows(setOf("MAINTAIN"), "infoset_diary"))
        assertFalse(wakeAllows(setOf("MAINTAIN"), "workspace_shell"))
        assertFalse(wakeAllows(emptySet(), "infoset_vault_append"))
        assertFalse(wakeAllows(play, "mcp__files__save"))
        assertFalse(wakeAllows(play, "mcp__display__set"))
        assertFalse(wakeAllows(play, "mcp__replay__send"))
        assertTrue(wakeAllows(play, "mcp__garden__read"))
    }

    @Test fun allAwakeKindsCanAcknowledgeTheInboxWithoutChangingItsPolicy() {
        for (kind in listOf("CREATE", "PLAY", "ORGANIZE", "MAINTAIN")) {
            for (action in listOf("list", "read", "ack", "acted")) {
                assertTrue(wakeAllows(setOf(kind), "infoset_event_inbox", action))
            }
            assertFalse(wakeAllows(setOf(kind), "infoset_event_inbox", "mute"))
        }
        assertFalse(wakeAllows(emptySet(), "infoset_event_inbox", "list"))
        assertTrue(wakeAllows(setOf("PLAY"), "infoset_reading", "read_original"))
        assertTrue(wakeAllows(setOf("PLAY"), "infoset_reading", "set_progress"))
        assertTrue(wakeAllows(setOf("CREATE"), "mailbox_query"))
        assertTrue(wakeAllows(setOf("MAINTAIN"), "infoset_vault_intent", "list"))
        assertTrue(wakeAllows(setOf("ORGANIZE"), "memory_atom_write", "update"))
        assertFalse(wakeAllows(setOf("ORGANIZE"), "memory_atom_write", "purge"))
        assertFalse(wakeAllows(setOf("ORGANIZE"), "memory_galaxy_manage", "unlock"))
    }

    @Test fun wakeRecordsActualOutcomesAndNeverCopiesPrivateReceiptFields() {
        val intent = "infoset_vault_intent"
        assertTrue(wakeOutcome(intent, "list", "私密操作暂不可用").failed)
        assertTrue(wakeOutcome("infoset_diary", "read", "日记操作未完成，请检查当前作者、授权、日期和最新版本。").failed)
        assertTrue(wakeOutcome(intent, "update", """{"ref":"opaque","code":"STALE_VERSION"}""").failed)
        val partial = wakeOutcome(intent, "batch", """{"items":[{"ref":"opaque"},{"code":"CONFLICT"}]}""")
        assertTrue(partial.failed)
        assertEquals("部分未完成", partial.summary)
        assertTrue(wakeOutcome(intent, "batch", """{"items":[{"code":"NOT_FOUND"}]}""").failed)
        assertFalse(wakeOutcome(intent, "batch", """{"items":[{"ref":"opaque","version":2}]}""").failed)
        assertFalse(wakeOutcome("infoset_diary", "read", """{"status":"error"}""").failed)
        assertTrue(wakeOutcome("infoset_vault_append", null, """{"status":"cancel_requested"}""").failed)
        assertTrue(wakeOutcome("memory_galaxy_assign", "add", """{"status":"locked_by_user"}""").failed)
        assertTrue(wakeOutcome("mailbox_open_letter", null, """{"status":"sealed"}""").failed)
        assertEquals("涉及 3 条记忆", wakeOutcome("memory_dream_sweep", null, """{"affected":3}""").summary)
    }

    @Test fun stableKeysAreScopedAndPercentagesNeverInventData() {
        val actor = Uuid.random()
        val key = memoryCacheSession(actor, "a", "b", "c", "m")
        assertEquals(key, memoryCacheSession(actor, "a", "b", "c", "m"))
        assertNotEquals(key, memoryCacheSession(Uuid.random(), "a", "b", "c", "m"))
        assertNotEquals(key, memoryCacheSession(actor, "a", "bc", "", "m"))
        assertNotEquals(key, memoryCacheSession(actor, "a", "b", "c", "m2"))
        assertEquals("—", cachePercentage(0, 0))
        assertEquals("—", cachePercentage(4, 5))
        assertEquals("25%", cachePercentage(100, 25))
    }

    @Test fun organizingExposesOnlyTheSourceBasedSegmentAndBatchOperations() {
        val kind = setOf("ORGANIZE")
        val spec = InputSchema.Obj(buildJsonObject {
            put("action", buildJsonObject { put("type", "string") })
        }, listOf("action"))
        for ((name, actions) in mapOf(
            "memory_segment" to setOf("search", "read", "revision", "receipt", "undo"),
            "memory_atom_commit" to setOf("commit", "undo"),
        )) {
            val scoped = wakeSchema(kind, name, spec) as InputSchema.Obj
            assertEquals(actions, scoped.properties.getValue("action").jsonObject.getValue("enum").jsonArray
                .map { it.jsonPrimitive.content }.toSet())
            for (action in actions) assertTrue(wakeAllows(kind, name, action))
            for (action in listOf("policy", "delete", "write", "import")) assertFalse(wakeAllows(kind, name, action))
        }
        for (name in listOf("memory_recall", "memory_atom_commit", "memory_segment", "memory_regenerate_segment")) {
            assertTrue(wakeAllows(kind, name, discovery = true))
            assertFalse(wakeAllows(setOf("PLAY", "CREATE", "MAINTAIN"), name, discovery = true))
        }
    }

    @Test fun writesNeedTheToolsOwnReturnFieldsAndNeverLogBodies() {
        val samples = listOf(
            Triple("mailbox_open_letter", null, """{"id":"id","status":"opened","body":"PRIVATE"}"""),
            Triple("mailbox_write_letter", null, """{"id":"id","status":"scheduled"}"""),
            Triple("infoset_add_prize", null, """{"source_object_id":"PRIVATE","pool":"note"}"""),
            Triple("memory_atom_commit", "commit", """{"receipt":"PRIVATE"}"""),
            Triple("memory_regenerate_segment", null, """{"operationId":"op","version":"v2","hasFile":true,"body":"PRIVATE"}"""),
            Triple("infoset_reading", "write_chapter", """{"item_id":"i","series_id":"s","document_version":2}"""),
        )
        for ((name, action, body) in samples) {
            assertTrue(name, wakeOutcome(name, action, "{}").failed)
            assertTrue(name, wakeOutcome(name, action, "ok").failed)
            val outcome = wakeOutcome(name, action, body)
            assertFalse(name, outcome.failed)
            assertFalse(name, "PRIVATE" in outcome.summary)
        }
        assertTrue(wakeOutcome("memory_segment", "receipt", """{"found":false}""").failed)
    }

    @Test fun journalNamesOnlyTheActivityAndVerifiesActualChanges() {
        assertEquals("玩游戏", wakeActionTitle("mcp__garden__PRIVATE", "PRIVATE"))
        assertEquals("外部服务", wakeActionTitle("mcp__files__PRIVATE", "PRIVATE"))
        assertEquals("处理待办", wakeActionTitle("infoset_tasks", "create"))
        assertEquals("查看待办", wakeActionTitle("infoset_tasks", "list"))
        assertEquals("阅读章节", wakeActionTitle("infoset_reading", "read_original"))
        assertEquals("创作章节", wakeActionTitle("infoset_reading", "new_book"))
        assertTrue(wakeOutcome("infoset_tasks", "edit", """{"status":"active"}""").failed)
        assertFalse(wakeOutcome("infoset_tasks", "edit", """{"taskId":"t","status":"active"}""").failed)
        val files = "github_project_files"
        assertTrue(wakeOutcome(files, "apply", """{"commit":"c","revision":"d"}""").failed)
        assertEquals("文件没有变化", wakeOutcome(files, "apply", """{"commit":"c","revision":"c"}""").summary)
        assertEquals("已收到提交回执", wakeOutcome(files, "apply", """{"commit":"d","revision":"d","receipt":"r"}""").summary)
    }

    @Test fun inboxRoutingRequiresAnActualReceipt() {
        val tool = "infoset_event_inbox"
        assertTrue(wakeOutcome(tool, "acted", """{"status":"DELIVERED"}""").failed)
        assertTrue(wakeOutcome(tool, "acted", "cancelled").failed)
        assertTrue(wakeOutcome(tool, "read", """{"unavailable_reason":"deleted"}""").failed)
        assertFalse(wakeOutcome(tool, "ack", """{"status":"ACKNOWLEDGED"}""").failed)
        assertFalse(wakeOutcome(tool, "acted", """{"status":"ACTED"}""").failed)
    }
}
