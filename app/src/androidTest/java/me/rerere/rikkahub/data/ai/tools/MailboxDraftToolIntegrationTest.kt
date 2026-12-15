package me.rerere.rikkahub.data.ai.tools

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MailboxSourceDescriptor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.DaddyCapability
import me.rerere.rikkahub.data.repository.DaddyHomeRepository
import me.rerere.rikkahub.data.repository.HistoricalImportService
import me.rerere.rikkahub.data.repository.INFOSET_USER_ACTOR_ID
import me.rerere.rikkahub.data.repository.MailboxDraftService
import me.rerere.rikkahub.data.repository.MailboxRepository
import me.rerere.rikkahub.data.repository.RecoverySchedulerRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MailboxDraftToolIntegrationTest {
    private lateinit var database: AppDatabase
    private lateinit var directory: me.rerere.ai.core.Tool
    private lateinit var assistant: Assistant
    private lateinit var home: DaddyHomeRepository
    private lateinit var historyDirectory: File

    @Before
    fun setUp() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        historyDirectory = File(context.cacheDir, "draft-tool-history-" + System.nanoTime()).apply { mkdirs() }
        home = DaddyHomeRepository(database.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE, executionSource = "TEST")
        assistant = Assistant(name = "Aire")
        val scheduler = RecoverySchedulerRepository(
            database = database,
            dao = database.recoveryScheduleDao(),
            dynamicPostDao = database.dynamicPostDao(),
            mailboxLetterDao = database.mailboxLetterDao(),
        )
        val service = MailboxDraftService(
            MailboxRepository(database.mailboxLetterDao()),
            HistoricalImportService(database, historyDirectory),
            home,
            scheduler,
        )
        val resolver = MailboxDraftSourceResolver { source ->
            val text = source.getValue("text").jsonPrimitive.content
            ResolvedMailboxDraftSource(
                descriptor = MailboxSourceDescriptor(
                    sourceType = source.getValue("sourceType").jsonPrimitive.content,
                    sourceRef = source["sourceRef"]?.jsonPrimitive?.content,
                    sourcePath = source["sourcePath"]?.jsonPrimitive?.content,
                    externalId = source["externalId"]?.jsonPrimitive?.content,
                    contentHash = source["contentHash"]?.jsonPrimitive?.content,
                    sourceVersion = source["sourceVersion"]?.jsonPrimitive?.content,
                ),
                text = text,
            )
        }
        val tool = mailboxDraftTool(assistant, service, resolver, home)
        directory = toolDirectoryTool(
            listOf(tool),
            Model(modelId = "fixture", abilities = listOf(ModelAbility.TOOL)),
        )
    }

    @After
    fun tearDown() = runBlocking {
        home.revoke(DaddyCapability.TOOL_EXECUTE, executionSource = "TEST")
        database.close()
        historyDirectory.deleteRecursively()
    }

    private suspend fun execute(arguments: JsonObject): JsonObject {
        val result = directory.execute(buildJsonObject {
            put("action", "execute")
            put("tool_name", "mailbox_draft")
            put("arguments", arguments)
        }).single() as UIMessagePart.Text
        return Json.parseToJsonElement(result.text).jsonObject
    }

    @Test
    fun directoryCanDiscoverAndRunWholeDraftLifecycle() = runBlocking {
        val search = directory.execute(buildJsonObject {
            put("action", "search")
            put("query", "待寄出草稿 历史导入")
        }).single() as UIMessagePart.Text
        assertEquals(
            "mailbox_draft",
            Json.parseToJsonElement(search.text).jsonObject
                .getValue("matches").jsonArray.first().jsonObject
                .getValue("tool_name").jsonPrimitive.content,
        )
        val described = directory.execute(buildJsonObject {
            put("action", "describe")
            put("tool_name", "mailbox_draft")
        }).single() as UIMessagePart.Text
        assertTrue(Json.parseToJsonElement(described.text).jsonObject["parameters"] is JsonObject)

        val created = execute(buildJsonObject {
            put("action", "create")
            put("recipientId", INFOSET_USER_ACTOR_ID)
            put("title", "先留着")
            put("body", "合成未寄正文")
        })
        val draftId = created.getValue("letterId").jsonPrimitive.content
        assertEquals("DRAFT", created.getValue("lifecycle").jsonPrimitive.content)
        assertFalse(created.toString().contains("合成未寄正文"))

        val listed = execute(buildJsonObject { put("action", "list") })
        assertEquals(draftId, listed.getValue("drafts").jsonArray.single().jsonObject
            .getValue("letterId").jsonPrimitive.content)

        val read = execute(buildJsonObject {
            put("action", "read")
            put("letterId", draftId)
        })
        assertEquals("合成未寄正文", read.getValue("body").jsonPrimitive.content)

        execute(buildJsonObject {
            put("action", "update")
            put("letterId", draftId)
            put("title", "改过标题")
            put("body", "改过两句话")
        })
        assertEquals("改过两句话", execute(buildJsonObject {
            put("action", "read")
            put("letterId", draftId)
        }).getValue("body").jsonPrimitive.content)

        val sourceText = """
            # 历史待寄出

            > 写于：2026-11-24
            > 作者：Aire

            合成历史正文。
        """.trimIndent()
        val sourceHash = me.rerere.rikkahub.data.repository.mailboxContentHash(sourceText)
        val source = buildJsonObject {
            put("sourceType", "inline")
            put("sourceRef", "fixture")
            put("sourcePath", "old/place/history.md")
            put("externalId", "history-letter")
            put("contentHash", sourceHash)
            put("sourceVersion", "v1")
            put("text", sourceText)
        }
        val inspection = execute(buildJsonObject {
            put("action", "inspect_source")
            put("source", source)
        })
        assertEquals("历史待寄出", inspection.getValue("title").jsonPrimitive.content)
        assertFalse(inspection.toString().contains("合成历史正文"))

        val imported = execute(buildJsonObject {
            put("action", "import")
            put("source", source)
        })
        assertEquals(1, imported.getValue("inserted").jsonPrimitive.content.toInt())
        val operationId = imported.getValue("operationId").jsonPrimitive.content
        val importedId = imported.getValue("stable_ids").jsonArray.single().jsonPrimitive.content

        val repeated = execute(buildJsonObject {
            put("action", "import")
            put("source", source)
        })
        assertEquals(0, repeated.getValue("inserted").jsonPrimitive.content.toInt())
        assertEquals(1, repeated.getValue("skipped_duplicate").jsonPrimitive.content.toInt())

        val receipt = execute(buildJsonObject {
            put("action", "receipt")
            put("operationId", operationId)
        })
        assertEquals(1, receipt.getValue("inserted").jsonPrimitive.content.toInt())
        assertEquals(importedId, receipt.getValue("stable_ids").jsonArray.single().jsonPrimitive.content)

        val sent = execute(buildJsonObject {
            put("action", "send_now")
            put("letterId", draftId)
        })
        assertEquals(draftId, sent.getValue("letterId").jsonPrimitive.content)
        assertEquals("SENT", sent.getValue("lifecycle").jsonPrimitive.content)
        assertTrue(database.mailboxLetterDao().getReferenceAvailability(draftId) != null)

        val rollback = execute(buildJsonObject {
            put("action", "rollback")
            put("operationId", operationId)
        })
        assertEquals(1, rollback.getValue("removed").jsonPrimitive.content.toInt())
        assertTrue(database.mailboxLetterDao().getLetter(importedId) == null)
    }

    @Test
    fun bulkImportCreatesOneReceiptForMultipleHistoricalDrafts() = runBlocking {
        fun source(externalId: String, title: String): JsonObject {
            val text = """
                # $title

                > 写于：2026-11-24
                > 作者：Aire

                合成正文 $externalId
            """.trimIndent()
            return buildJsonObject {
                put("sourceType", "inline")
                put("externalId", externalId)
                put("contentHash", me.rerere.rikkahub.data.repository.mailboxContentHash(text))
                put("text", text)
            }
        }
        val bulk = execute(buildJsonObject {
            put("action", "bulk_import")
            put("sources", buildJsonArray {
                add(source("old-a", "旧信 A"))
                add(source("old-b", "旧信 B"))
            })
        })
        assertEquals(2, bulk.getValue("discovered").jsonPrimitive.content.toInt())
        assertEquals(2, bulk.getValue("accepted").jsonPrimitive.content.toInt())
        assertEquals(2, bulk.getValue("inserted").jsonPrimitive.content.toInt())
        assertEquals(2, bulk.getValue("stable_ids").jsonArray.size)

        val receipt = execute(buildJsonObject {
            put("action", "receipt")
            put("operationId", bulk.getValue("operationId"))
        })
        assertEquals(2, receipt.getValue("inserted").jsonPrimitive.content.toInt())
    }

    @Test
    fun archiveRestoreAndSendLaterStayActorScoped() = runBlocking {
        val created = execute(buildJsonObject {
            put("action", "create")
            put("recipientId", INFOSET_USER_ACTOR_ID)
            put("title", "另一封")
            put("body", "暂时留着")
        })
        val id = created.getValue("letterId").jsonPrimitive.content
        execute(buildJsonObject {
            put("action", "delete")
            put("letterId", id)
        })
        assertTrue(execute(buildJsonObject { put("action", "list") })
            .getValue("drafts").jsonArray.isEmpty())
        execute(buildJsonObject {
            put("action", "restore")
            put("letterId", id)
        })
        val later = System.currentTimeMillis() + 120_000
        val sent = execute(buildJsonObject {
            put("action", "send_later")
            put("letterId", id)
            put("unlockAt", later.toString())
        })
        assertEquals(later, sent.getValue("unlockAt").jsonPrimitive.content.toLong())
        assertEquals("SENT", sent.getValue("lifecycle").jsonPrimitive.content)
    }
}
