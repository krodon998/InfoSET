package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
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
            val planned = formal("""{"action":"create","scope":"self","taskId":"plan","title":"公开计划","details":"公开说明","scheduledFor":"2026-12-25","dueLocal":"2026-12-25T18:30","zone":"Asia/Shanghai","repeatDays":0,"remindMinutes":30}""")
            assertEquals("公开说明", planned.field("details"))
            assertEquals("30", planned.field("remindMinutes"))
            assertEquals("UNLINKED", parse(intent("status")).field("state"))
            assertEquals("私密操作暂不可用", intent("link", 1))
            home.grant(DaddyCapability.PRIVATE_VAULT_ORGANIZE)
            assertEquals("私密操作暂不可用", intent("link", 1, handoff))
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
            assertEquals(public, filtered.getValue("tasks").jsonArray.single())
            assertEquals("DONE", parse(intent("complete", 2)).field("state"))
            assertNotNull(tasks.readOwned(owner, "plan")?.completedAt)
            tasks.reopen(owner, "b")
            assertEquals("IN_PROGRESS", parse(intent("status")).field("state"))
            assertEquals("UNLINKED", parse(intent("unlink", 2)).field("state"))
            assertEquals("私密操作暂不可用", intent("complete", 2))
            assertNull(tasks.readOwned(owner, "plan")?.completedAt)
            assertEquals("公开说明", tasks.readOwned(owner, "plan")?.details)
            assertEquals(marker, local.inspect(ref))
            assertEquals("short-lived", local.inspect(handoff))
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
