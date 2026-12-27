package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.rerere.ai.core.ExecutionApproval
import me.rerere.ai.core.ToolApprovalRequiredException
import kotlinx.serialization.json.*
import me.rerere.ai.core.VAULT_INTENT
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.*
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.vault.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class IntentTaskRoomTest {
    @Test fun linkAndSyncViaDirectoryNeverCopyPrivateRecordsToTasks() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val actor = Uuid.random()
        val conversation = Uuid.random()
        val owner = actor.toString()
        val home = DaddyHomeRepository(db.daddyHomeDao())
        val tasks = TaskRepository(db.taskDao())
        val local = DeviceJournal.open(app, VaultBrainBinding(actor, conversation, "local", "device"))
        val marker = "synthetic-hidden-intent"
        val ref = local.append(UUID.randomUUID(), "INT", marker)
        val handoff = local.append(UUID.randomUUID(), "HOF", "short-lived")
        try {
            home.grant(DaddyCapability.TOOL_EXECUTE)
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            home.grant(DaddyCapability.PRIVATE_VAULT_READ)
            val ledger = GrantLedger(load = { GrantBook() }, save = { error("Unexpected durable grant") })
            val tools = listOf(
                taskManageTool(owner, tasks, home),
                vaultIntentTool(app, actor, conversation, tasks, home),
            ).map { ledger.protect(owner, null, "test", conversation.toString(), it) }
            val directory = toolDirectoryTool(tools, Model(modelId = "fixture"))
            suspend fun call(input: JsonObject): String {
                assertFalse(directory.needsApproval(input))
                val text = (directory.execute(input).single() as UIMessagePart.Text).text
                assertFalse(marker in text || "short-lived" in text)
                return text
            }
            fun parse(text: String) = Json.parseToJsonElement(text).jsonObject
            val search = parse(call(buildJsonObject { put("action", "search"); put("query", VAULT_INTENT) }))
            assertEquals(VAULT_INTENT, search.getValue("matches").jsonArray.first().jsonObject.field("tool_name"))
            val versions = tools.associate { tool ->
                tool.name to parse(call(buildJsonObject {
                    put("action", "describe")
                    put("tool_name", tool.name)
                })).field("schema_version")
            }
            suspend fun execute(tool: String, input: JsonObject) = call(buildJsonObject {
                put("action", "execute")
                put("tool_name", tool)
                put("schema_version", versions.getValue(tool))
                put("arguments", input)
            })
            suspend fun formal(input: String): JsonObject {
                val response = execute("infoset_tasks", parse(input))
                assertFalse(ref.toString() in response || handoff.toString() in response)
                return parse(response)
            }
            suspend fun intent(action: String, version: Long? = null, id: UUID = ref) = execute(
                VAULT_INTENT, buildJsonObject {
                    put("action", action)
                    put("ref", id.toString())
                    if (version != null) put("version", version)
                    if (action == "link") put("taskId", "plan")
                },
            )
            val simple = formal("""{"action":"create","title":"最简待办"}""")
            assertEquals("最简待办", tasks.readOwned(owner, simple.field("taskId"))?.title)
            val publicDetails = "公开说明" + "x".repeat(200) + "public-only-tail"
            val planned = formal("""{"action":"create","scope":"self","taskId":"plan","title":"公开计划","details":"$publicDetails","scheduledFor":"2026-12-25","dueLocal":"2026-12-25T18:30","zone":"Asia/Shanghai","repeatDays":0,"remindMinutes":30}""")
            assertEquals(publicDetails, planned.field("details"))
            assertEquals("30", planned.field("remindMinutes"))
            assertEquals("UNLINKED", parse(intent("status")).field("state"))
            assertEquals("私密操作暂不可用", intent("link", 1))
            home.grant(DaddyCapability.PRIVATE_VAULT_ORGANIZE)
            assertEquals("私密操作暂不可用", intent("link", 1, handoff))
            val handoffPage = parse(execute(VAULT_INTENT, parse("""{"action":"handoff_list","archived":false}""")))
            assertEquals("1", handoffPage.field("total"))
            assertEquals(handoff.toString(), handoffPage.getValue("items").jsonArray.single().jsonObject.field("ref"))
            val archived = parse(intent("handoff_archive", 1, handoff))
            assertEquals("true", archived.field("archived"))
            assertEquals(archived, parse(intent("handoff_archive", 1, handoff)))
            suspend fun restoreHandoff(version: Long): JsonObject {
                val input = buildJsonObject {
                    put("action", "execute")
                    put("tool_name", VAULT_INTENT)
                    put("schema_version", versions.getValue(VAULT_INTENT))
                    putJsonObject("arguments") {
                        put("action", "handoff_restore")
                        put("ref", handoff.toString())
                        put("version", version)
                    }
                }
                assertTrue(directory.needsApproval(input))
                val result = withContext(ExecutionApproval(true)) { directory.execute(input) }
                val text = (result.single() as UIMessagePart.Text).text
                assertFalse(marker in text || "short-lived" in text)
                return parse(text)
            }
            assertEquals("STALE_VERSION", restoreHandoff(1).field("code"))
            assertEquals("false", restoreHandoff(2).field("archived"))
            assertEquals("short-lived", local.inspect(handoff))
            val linked = parse(intent("link", 1))
            assertEquals("PENDING", linked.field("state"))
            assertEquals(2, tasks.snapshotAll(owner).size)
            for (child in listOf("a", "b")) {
                formal("""{"action":"create","taskId":"$child","parentId":"plan","title":"步骤 $child"}""")
            }
            formal("""{"action":"complete","taskId":"a"}""")
            val status = parse(intent("status"))
            val public = formal("""{"action":"read","taskId":"plan"}""")
            assertEquals("IN_PROGRESS", status.field("state"))
            assertEquals(status["state"], public["executionState"])
            assertEquals("1", public.field("completedSteps"))
            assertEquals("2", public.field("totalSteps"))
            val filtered = formal("""{"action":"list","query":"公开计划","limit":1}""")
            val listed = filtered.getValue("tasks").jsonArray.single().jsonObject
            // The list is a bounded projection; read alone carries the complete details.
            // Compare all other fields, while keeping the original privacy and progress checks.
            assertEquals(publicDetails, public.field("details"))
            assertFalse("preview" in public)
            assertFalse("details" in listed)
            assertEquals(publicDetails.take(160) + "…", listed.field("preview"))
            assertFalse("public-only-tail" in listed.toString())
            assertEquals(JsonObject(public - "details"), JsonObject(listed - "preview"))
            assertEquals("DONE", parse(intent("complete", 2)).field("state"))
            assertNotNull(tasks.readOwned(owner, "plan")?.completedAt)
            tasks.reopen(owner, "b")
            assertEquals("IN_PROGRESS", parse(intent("status")).field("state"))
            assertEquals("UNLINKED", parse(intent("unlink", 2)).field("state"))
            assertEquals("STALE_VERSION", parse(intent("complete", 2)).field("code"))
            assertNull(tasks.readOwned(owner, "plan")?.completedAt)
            assertEquals(publicDetails, tasks.readOwned(owner, "plan")?.details)
            assertEquals(marker, local.inspect(ref))
            assertEquals("short-lived", local.inspect(handoff))
            val initialIds = tasks.snapshotAll(owner).map { it.id }.toSet()
            assertEquals(setOf(simple.field("taskId"), "plan", "a", "b"), initialIds)
            val retry = """{"action":"create","requestId":"case8","title":"同步书架"}"""
            val retryId = formal(retry).field("taskId")
            assertEquals(retryId, formal(retry).field("taskId"))
            assertEquals("REQUEST_CONFLICT", formal(retry.replace("同步书架", "改标题")).field("code"))
            val invalid = formal("""{"action":"create","title":"计划","remindMinutes":15}""")
            assertEquals("INVALID_ARGUMENT", invalid.field("code"))
            assertEquals("remindMinutes", invalid.field("field"))
            assertEquals(initialIds + retryId, tasks.snapshotAll(owner).map { it.id }.toSet())
            val page = parse(execute(VAULT_INTENT, parse("""{"action":"list","archived":false}""")))
            assertEquals("1", page.field("total"))
            val current = page.getValue("items").jsonArray.single().jsonObject
            assertEquals(ref.toString(), current.field("ref"))
            val update = buildJsonObject {
                put("ref", ref.toString())
                put("action", "update")
                put("version", current.getValue("version"))
                put("trigger", "NEXT_WAKE")
                put("priority", "HIGH")
                put("object_ref", "infoset.now/post/synthetic")
            }
            val edited = parse(execute(VAULT_INTENT, update))
            val conversion = buildJsonObject {
                put("action", "promote")
                put("ref", ref.toString())
                put("version", edited.getValue("version"))
                put("publicTitle", "继续整理")
            }
            val transferred = parse(execute(VAULT_INTENT, conversion))
            assertEquals(transferred, parse(execute(VAULT_INTENT, conversion)))
            val newId = transferred.field("taskId")
            assertEquals(initialIds + retryId + newId, tasks.snapshotAll(owner).map { it.id }.toSet())
            val visible = formal("""{"action":"read","taskId":"$newId"}""")
            assertEquals("继续整理", visible.field("title"))
            assertEquals("infoset.todo/task/$newId", visible.field("object_ref"))
            assertFalse(visible.toString().contains("synthetic"))
            val undo = buildJsonObject {
                put("action", "execute")
                put("tool_name", VAULT_INTENT)
                put("schema_version", versions.getValue(VAULT_INTENT))
                putJsonObject("arguments") {
                    put("action", "undo")
                    put("ref", ref.toString())
                    put("version", transferred.getValue("version"))
                }
            }
            assertTrue(directory.needsApproval(undo))
            assertTrue(runCatching { directory.execute(undo) }.exceptionOrNull() is ToolApprovalRequiredException)
            assertNull(tasks.readOwned(owner, newId)?.archivedAt)
            val approved = withContext(ExecutionApproval(true)) { directory.execute(undo) }
            assertEquals("UNLINKED", parse((approved.single() as UIMessagePart.Text).text).field("state"))
            assertNotNull(tasks.readOwned(owner, newId)?.archivedAt)
            assertEquals(marker, local.inspect(ref))
            home.revoke(DaddyCapability.PRIVATE_VAULT_READ)
            assertEquals("私密操作暂不可用", intent("status"))
        } finally {
            try {
                local.remove(ref)
                local.remove(handoff)
            } finally {
                db.close()
            }
        }
    }
}
