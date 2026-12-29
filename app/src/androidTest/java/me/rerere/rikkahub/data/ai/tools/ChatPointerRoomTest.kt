package me.rerere.rikkahub.data.ai.tools

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.local.buildMailboxOpenTool
import me.rerere.rikkahub.data.ai.transformers.projectMomentReferences
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.*
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.data.vault.*
import me.rerere.rikkahub.ui.hooks.ChatInputState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatPointerRoomTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun composerToProjectedObjectToToolDirectoryAndRoom() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.mailboxLetterDao()
            val first = "source-mailbox:11111111-1111-4111-8111-111111111111"
            val second = "source-mailbox:22222222-2222-4222-8222-222222222222"
            fun letter(id: String, source: String, ref: String?, opened: Long? = 15L, unlock: Long = 10L) =
                MailboxLetterEntity(id, "title", null, null, "fixture-$id", null, unlock, 1, opened, source, ref)
            dao.insert(letter(first, "import", null))
            dao.insert(letter("historic", "historical_letter", null))
            db.sourceMigrationDao().upsertObject(SourceObjectEntity(
                objectId = second.substringAfter(':'), sourceBindingId = "local", sourceRepo = "fixture",
                currentPath = "a.md", identityKind = "generated", sourceKind = "local", targetKind = "mailbox",
                gitCommit = "1", blobSha = "fixture", contentSha256 = "fixture", documentVersion = 1,
                targetRef = "infoset.mailbox/letter/historic", lastSeenCommit = "1", state = "MOVED", updatedAt = 1,
            ))
            val input = ChatInputState()
            input.attachLetter(first, "never inline")
            input.attachLetter(second, "never inline")
            val sent = UIMessage.user("请读这两封信").copy(annotations = input.outgoingAnnotations())
            var live = listOf(sent)
            val projected = projectMomentReferences(live) { error("not a post") }.single()
            val pointers = projected.parts.take(2).map {
                val text = (it as UIMessagePart.Text).text
                assertTrue("mailbox_open_letter" in text)
                assertFalse("fixture-" in text || "never inline" in text)
                Json.parseToJsonElement(text.substringAfter("object=").substringBefore("]")).jsonPrimitive.content
            }
            val tool = buildMailboxOpenTool(dao, "actor", sharedLetters = { live.sharedLetterIds() },
                hiddenLetters = { setOf("hidden") }, nowMillis = { 20L })
            val directory = toolDirectoryTool(listOf(tool), Model(modelId = "fixture", abilities = listOf(ModelAbility.TOOL)))
            suspend fun call(id: String, status: String, target: String? = null) {
                val output = directory.execute(buildJsonObject {
                    put("action", "execute")
                    put("tool_name", tool.name)
                    put("arguments", buildJsonObject { put("letter_id", id) })
                }).single() as UIMessagePart.Text
                val result = Json.parseToJsonElement(output.text).jsonObject
                assertEquals(status, result.getValue("status").jsonPrimitive.content)
                if (target == null) assertFalse("body" in result || "fixture-" in output.text)
                else {
                    assertEquals(target, result.getValue("id").jsonPrimitive.content)
                    assertEquals("fixture-$target", result.getValue("body").jsonPrimitive.content)
                }
            }
            call(pointers[0], "opened", first)
            call(pointers[1], "opened", "historic")
            call(first.substringAfter(':'), "opened", first)
            call(first, "opened", first)
            assertEquals(15L, dao.getLetter(first)?.openedAt)
            live = emptyList()
            call(pointers[0], "permission_denied")
            call("infoset.now/post/$first", "invalid_reference")
            call("missing", "not_found")
            dao.insert(letter("received", "user_sent", "actor", null))
            dao.insert(letter("future", "user_sent", "actor", null, 30))
            dao.insert(letter("wrong", "user_sent", "other", null))
            dao.insert(letter("draft", "mailbox_draft", null, null))
            val sender = """{"senderId":"actor"}"""
            dao.insert(letter("sent", "assistant_sent", sender))
            dao.insert(letter("waiting", "assistant_sent", sender, null))
            dao.insert(letter("other", "assistant_sent", """{"senderId":"someone"}"""))
            dao.insert(letter("hidden", "assistant_sent", sender))
            call("infoset.mailbox/letter/received", "opened", "received")
            call("received", "opened", "received")
            call("future", "sealed")
            call("wrong", "wrong_recipient")
            call("draft", "permission_denied")
            call("sent", "opened", "sent")
            call("waiting", "unopened")
            call("other", "permission_denied")
            call("hidden", "removed")
            assertNull(dao.getLetter("waiting")?.openedAt)
            assertNull(dao.getLetter("future")?.openedAt)
            assertEquals(20L, dao.getLetter("received")?.openedAt)
            live = listOf(sent)
            db.objectReferenceDao().upsertSourceState(ObjectSourceStateEntity(
                "infoset.mailbox", "letter", first, "DELETED", null, 20L))
            call(pointers[0], "deleted")
        } finally {
            db.close()
        }
    }

    @Test fun relatedPointersRoundTripWithoutChangingOwnerScope() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val actor = Assistant(name = "Test").id.toString()
            val home = DaddyHomeRepository(db.daddyHomeDao())
            home.grant(DaddyCapability.TOOL_EXECUTE)
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            val tasks = TaskRepository(db.taskDao())
            tasks.create(actor, "t1", "task-marker")
            tasks.create("other", "t2", "hidden-task")
            val task = taskManageTool(actor, tasks, home)
            suspend fun readTask(id: String) = (task.execute(buildJsonObject {
                put("action", "read"); put("taskId", id)
            }).single() as UIMessagePart.Text).text
            val full = Json.parseToJsonElement(readTask("t1")).jsonObject.getValue("object_ref").jsonPrimitive.content
            assertEquals("infoset.todo/task/t1", full)
            assertEquals(readTask("t1"), readTask(full))
            assertTrue(runCatching { readTask("infoset.todo/task/t2") }.isFailure)

            val event = CalendarEvent("e1", actor, "fixture", "event-marker", 1000L, "UTC", false, 0, null, null)
            db.lifeDao().save(event)
            db.lifeDao().save(event.copy(id = "e2", owner = "other"))
            db.lifeDao().save(event.copy(id = "e3", removedAt = 2000L))
            val agenda = agendaTool(actor, db,
                RecoverySchedulerRepository(db, db.recoveryScheduleDao(), db.dynamicPostDao()), home)
            suspend fun readEvent(id: String) = (agenda.execute(buildJsonObject {
                put("action", "list"); put("id", id)
            }).single() as UIMessagePart.Text).text
            assertEquals(readEvent("e1"), readEvent("infoset.calendar/event/e1"))
            assertTrue("event-marker" in readEvent("infoset.calendar/event/e1"))
            assertFalse("event-marker" in readEvent("infoset.calendar/event/e2"))
            assertFalse("event-marker" in readEvent("infoset.calendar/event/e3"))
        } finally {
            db.close()
        }
    }

    @Test fun fullPointersUseNativePostBookAndDiaryReaders() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val assistant = Assistant(name = "Test")
        val actor = assistant.id.toString()
        try {
            val home = DaddyHomeRepository(db.daddyHomeDao())
            home.grant(DaddyCapability.TOOL_EXECUTE)
            home.grant(DaddyCapability.ACTIVITY_JOURNAL_WRITE)
            db.dynamicPostDao().insertPost(DynamicPostEntity(
                id = "post1", authorId = INFOSET_USER_ACTOR_ID, authorLabel = "Test",
                body = "post-marker", status = DynamicPostStatuses.PUBLISHED, publishedAt = 100,
                sourceKind = "TEST", createdAt = 100, updatedAt = 100,
            ))
            val now = buildNowTools(assistant, DynamicPostRepository(db.dynamicPostDao()), home)
                .single { it.name == "infoset_now_manage" }
            val post = now.execute(buildJsonObject {
                put("action", "read"); put("post_id", "infoset.now/post/post1")
            }).single() as UIMessagePart.Text
            assertTrue("post-marker" in post.text)

            val reading = ReadingRepository(context, db)
            val book = reading.writeChapter(actor, "share-ref", null, "测试书", "第一章", "book-marker", "Test")
            val reader = readingTool(reading, home, actor)
            suspend fun read(version: Int) = (reader.execute(buildJsonObject {
                put("action", "read_original"); put("item_id", "infoset.reading/item/" + book.readingItemId)
                put("document_version", version)
            }).single() as UIMessagePart.Text).text
            assertTrue("book-marker" in read(1))
            assertFalse("book-marker" in read(77))
            reading.setShelfRemoved(actor, listOf(book.readingItemId), true)
            assertFalse("book-marker" in read(1))

            val diary = DiaryStore(context, assistant.id, db.lifeDao())
            val segment = diary.write(DiaryOwner.AIRE, DiaryVisibility.SHARED, "diary-marker", emptyList(), emptyList())
            var visible = true
            val journal = diaryTool(assistant.id, diary, home, null) { visible }
            suspend fun readPage() = (journal.execute(buildJsonObject {
                put("action", "read"); put("segmentId", "infoset.diary/segment/$segment")
            }).single() as UIMessagePart.Text).text
            assertEquals("diary-marker", readPage())
            visible = false
            assertFalse("diary-marker" in readPage())
        } finally {
            db.close()
            context.noBackupFilesDir.resolve("private-journal-v1").resolve(actor).deleteRecursively()
        }
    }
}
