package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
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
            val request = execute("inbox").getValue("items").jsonArray.single().jsonObject
            assertEquals(id.toString(), request.field("segmentId"))
            assertEquals(JsonPrimitive(false), request["yin_readable"])
            val version = request.field("version").toLong()
            val grant = execute("allow_hour", version)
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
}
