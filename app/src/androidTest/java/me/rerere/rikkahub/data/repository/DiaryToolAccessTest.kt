package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.rerere.ai.core.ExecutionApproval
import me.rerere.ai.core.ToolApprovalRequiredException
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.GrantBook
import me.rerere.rikkahub.data.ai.tools.GrantLedger
import me.rerere.rikkahub.data.ai.tools.diaryTool
import me.rerere.rikkahub.data.ai.tools.toolDirectoryTool
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.vault.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DiaryToolAccessTest {
    @Test fun directoryReceiptsMatchTheRequestersReopenedPage() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val actor = Uuid.random()
        val home = DaddyHomeRepository(db.daddyHomeDao())
        fun book() = DiaryStore(app, actor, db.lifeDao())
        val aire = DiaryOwner.AIRE
        val yin = DiaryOwner.YIN
        val marker = "synthetic-private-diary-body"
        try {
            home.grant(DaddyCapability.TOOL_EXECUTE)
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            home.grant(DaddyCapability.PRIVATE_VAULT_READ)
            val id = book().write(aire, DiaryVisibility.PRIVATE, marker, listOf("synthetic-tag"), emptyList())
            val neighbor = book().write(aire, DiaryVisibility.PRIVATE, "different-entry", emptyList(), emptyList())
            val ledger = GrantLedger(load = { GrantBook() }, save = { error("Unexpected persistent grant") })
            val tool = ledger.protect(
                actor.toString(), null, "test", "session", diaryTool(actor, book(), home, null),
            )
            val directory = toolDirectoryTool(listOf(tool), Model(modelId = "fixture"))
            suspend fun call(input: JsonObject): JsonObject {
                assertFalse(directory.needsApproval(input))
                val output = (directory.execute(input).single() as UIMessagePart.Text).text
                assertFalse(marker in output || "synthetic-tag" in output || "different-entry" in output)
                return Json.parseToJsonElement(output).jsonObject
            }
            val search = call(buildJsonObject { put("action", "search"); put("query", "infoset_diary") })
            assertEquals(tool.name, search.getValue("matches").jsonArray.first().jsonObject.field("tool_name"))
            val spec = call(buildJsonObject { put("action", "describe"); put("tool_name", tool.name) })
            val actions = spec.getValue("parameters").jsonObject.getValue("properties").jsonObject
                .getValue("action").jsonObject.getValue("enum").jsonArray
            assertTrue(JsonPrimitive("access") in actions)
            suspend fun execute(action: String, version: Long? = null) = call(buildJsonObject {
                put("action", "execute")
                put("tool_name", tool.name)
                put("schema_version", spec.field("schema_version"))
                put("arguments", buildJsonObject {
                    put("action", action)
                    if (action != "inbox") put("segmentId", id.toString())
                    if (version != null) put("version", version)
                })
            })

            val start = book().page(id, yin)
            assertNull(start.content)
            book().change(id, start.version, yin, DiaryAction.REQUEST)
            assertTrue(DiaryStore.hasNotice(app, actor))
            val events = db.sharedStateDao()
            val event = events.waitingEvents(actor.toString()).single()
            assertEquals("infoset.diary/segment/$id", event.objectRef)
            assertEquals("PENDING", event.status)
            assertFalse(marker in event.toString())
            assertFalse("synthetic-tag" in event.toString())
            val request = execute("inbox").getValue("items").jsonArray.single().jsonObject
            assertEquals(id.toString(), request.field("segmentId"))
            assertEquals(JsonPrimitive(false), request["yin_readable"])
            val version = request.field("version").toLong()
            val grant = execute("allow_hour", version)
            assertEquals("ACTED", events.notice(event.eventId)?.status)
            assertTrue(events.waitingEvents(actor.toString()).isEmpty())
            assertEquals(grant, execute("access"))
            assertEquals("hour", grant.field("access_state"))
            assertEquals(JsonPrimitive(true), grant["yin_readable"])
            val opened = book().page(id, yin)
            assertEquals(marker, opened.content?.body)
            assertEquals(opened.events.last().at + DIARY_HOUR, grant.field("until").toLong())
            assertNull(book().page(neighbor, yin).content)
            assertFalse(DiaryStore.hasNotice(app, actor))
            assertEquals("0", execute("inbox").field("total"))
            assertEquals("STALE_VERSION", execute("revoke", version).field("code"))
            assertEquals(grant, execute("access"))

            home.revoke(DaddyCapability.PRIVATE_VAULT_READ)
            val revoked = execute("revoke", grant.field("version").toLong())
            assertEquals(revoked, execute("access"))
            assertEquals("revoked", revoked.field("access_state"))
            assertEquals(JsonPrimitive(false), revoked["yin_readable"])
            assertEquals(JsonPrimitive(true), revoked["aire_readable"])
            assertNull(book().page(id, yin).content)
            assertFalse(book().pages(yin).any { it.matches("synthetic-tag") })
            assertEquals(marker, book().page(id, aire).content?.body)
            val askAgain = book().change(neighbor, book().page(neighbor, yin).version, yin, DiaryAction.REQUEST)
            val pending = events.waitingEvents(actor.toString()).single()
            book().change(neighbor, askAgain.version, yin, DiaryAction.WITHDRAW)
            assertEquals("RETRACTED", events.notice(pending.eventId)?.status)
            assertTrue(events.waitingEvents(actor.toString()).isEmpty())
            assertNull(db.lifeDao().segment(id.toString()))
            assertTrue(DiaryStore(app, Uuid.random(), db.lifeDao()).pages(yin).isEmpty())
        } finally {
            try {
                // Only fixtures in this random test actor's isolated book.
                for (page in book().pages(aire)) book().delete(page.id, page.version, aire)
            } finally {
                db.close()
            }
        }
    }

    @Test fun directoryRecyclesOnlyReviewedSharedPagesAndRepairsStaleRoomCopies() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java).build()
        val actor = Uuid.random()
        val dao = db.lifeDao()
        val home = DaddyHomeRepository(db.daddyHomeDao())
        val me = DiaryOwner.AIRE
        val yin = DiaryOwner.YIN
        fun book() = DiaryStore(app, actor, dao)
        try {
            home.grant(DaddyCapability.TOOL_EXECUTE)
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            val id = book().write(me, DiaryVisibility.SHARED, "fixture-text", listOf("fixture-tag"),
                listOf(DiaryFile("fixture-file", "YWJj")))
            val initial = checkNotNull(dao.segment(id.toString()))
            val ledger = GrantLedger(load = { GrantBook() }, save = { error("Unexpected standing grant") })
            val tool = ledger.protect(actor.toString(), null, "test", "session", diaryTool(actor, book(), home, null))
            val directory = toolDirectoryTool(listOf(tool), Model(modelId = "fixture"))
            suspend fun call(request: JsonObject): JsonObject {
                val result = (directory.execute(request).single() as UIMessagePart.Text).text
                assertFalse("fixture-" in result || "YWJj" in result)
                return Json.parseToJsonElement(result).jsonObject
            }
            val search = call(buildJsonObject { put("action", "search"); put("query", "infoset_diary") })
            assertEquals(tool.name, search.getValue("matches").jsonArray.first().jsonObject.field("tool_name"))
            val spec = call(buildJsonObject { put("action", "describe"); put("tool_name", tool.name) })
            val actions = spec.getValue("parameters").jsonObject.getValue("properties").jsonObject
                .getValue("action").jsonObject.getValue("enum").jsonArray
            assertTrue(listOf("delete", "trash", "restore").all { JsonPrimitive(it) in actions })
            suspend fun execute(action: String, version: Long? = null, token: String? = null): JsonObject {
                val input = buildJsonObject {
                    put("action", "execute")
                    put("tool_name", tool.name)
                    put("schema_version", spec.field("schema_version"))
                    put("arguments", buildJsonObject {
                        put("action", action)
                        put("segmentId", id.toString())
                        version?.let { put("version", it) }
                        token?.let { put("receipt", it) }
                    })
                }
                if (action == "trash" || action == "restore" && token == null) {
                    assertFalse(directory.needsApproval(input))
                    return call(input)
                }
                assertTrue(directory.needsApproval(input))
                assertTrue(runCatching { directory.execute(input) }.exceptionOrNull() is ToolApprovalRequiredException)
                return withContext(ExecutionApproval(true)) { call(input) }
            }
            assertTrue(runCatching { book().trashShared(id, 1, yin) }.isFailure)
            assertEquals(initial, dao.segment(id.toString()))
            val deleted = execute("delete", 1)
            assertEquals("trashed", deleted.field("status"))
            assertEquals("2", deleted.field("version"))
            assertEquals(deleted, execute("delete", 1))
            assertNull(dao.segment(id.toString()))
            assertTrue(book().trash(yin).isEmpty())
            assertTrue(runCatching { book().access(id) }.exceptionOrNull() is DiaryPageRecycled)
            dao.backupSharedSegment(initial)
            assertTrue(book().pages(yin).isEmpty())
            assertNull(dao.segment(initial.id))
            assertEquals(deleted, execute("trash").getValue("items").jsonArray.single())
            val token = deleted.field("receipt")
            assertEquals("INVALID_ARGUMENT", execute("restore", 2).field("code"))
            assertEquals("RECEIPT_MISMATCH", execute("restore", 2, java.util.UUID.randomUUID().toString()).field("code"))
            assertEquals("STALE_VERSION", execute("restore", 1, token).field("code"))
            assertNull(dao.segment(initial.id))
            val restored = execute("restore", 2, token)
            assertEquals("restored", restored.field("status"))
            assertEquals("3", restored.field("version"))
            assertEquals(restored, execute("restore", 2, token))
            assertEquals(initial, dao.segment(initial.id))
            assertEquals("0", execute("trash").field("total"))
            assertEquals(1, dao.removeSharedSegment(initial.id, initial.author, initial.edited))
            assertEquals(id, book().pages(yin).single().id)
            assertEquals(initial, dao.segment(initial.id))
            assertEquals("YWJj", book().page(id, yin).content?.files?.single()?.encoded)
            val human = book().write(yin, DiaryVisibility.SHARED, "fixture-yin", emptyList(), emptyList())
            val humanRow = checkNotNull(dao.segment(human.toString()))
            val conflict = humanRow.copy(body = "fixture-conflict")
            dao.backupSharedSegment(conflict)
            assertTrue(runCatching { book().delete(human, 1, yin) }.isFailure)
            assertEquals("fixture-yin", book().page(human, yin).content?.body)
            assertEquals(conflict, dao.segment(humanRow.id))
            dao.backupSharedSegment(humanRow)
            val receipt = checkNotNull(book().delete(human, 1, yin))
            assertNull(dao.segment(humanRow.id))
            assertEquals("fixture-yin", book().trash(yin).single().preview)
            assertTrue(book().trash(me).isEmpty())
            book().restoreShared(human, receipt.version, yin, receipt.receipt)
            assertEquals(humanRow, dao.segment(humanRow.id))
            val secret = book().write(me, DiaryVisibility.PRIVATE, "fixture-private", emptyList(), emptyList())
            assertTrue(runCatching { book().trashShared(secret, 1, me) }.isFailure)
            assertNull(book().delete(secret, 1, me))
            assertTrue(book().trash(me).isEmpty())
        } finally {
            db.close()
            // Only the synthetic actor created in this test.
            app.noBackupFilesDir.resolve("private-journal-v1").resolve(actor.toString()).deleteRecursively()
        }
    }
}
