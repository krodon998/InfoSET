package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.rikkahub.data.ai.tools.HistoricalPostInput
import me.rerere.rikkahub.data.db.entity.MailboxLetterEntity
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.HistoricalImportService
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.DynamicPostInteractionTypes
import me.rerere.rikkahub.data.db.entity.DynamicPostStatuses
import me.rerere.rikkahub.data.repository.DynamicPostObjectDraft
import me.rerere.rikkahub.data.repository.DynamicPostRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DynamicPostDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: DynamicPostDAO
    private lateinit var repository: DynamicPostRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = database.dynamicPostDao()
        repository = DynamicPostRepository(dao)
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun commentOnlyImportPreservesActorPrecisionAndParentAcrossRetryAndUndo() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = java.io.File(context.noBackupFilesDir, "comment-test-" + java.util.UUID.randomUUID())
        val service = HistoricalImportService(database, dir)
        val assistant = Assistant(name = "合成作者")
        val actor = assistant.id.toString()
        val post = HistoricalPostInput(externalId = "p1", sourceRef = "fixture", author = "合成作者",
            body = "原动态", publishedAt = 1234, originalCreatedAt = 1234).toPost("example", assistant)
        val postOp = service.apply(actor, listOf(post), emptyList())
        val json = """{"collection":"example","comments":[{"externalId":"c1","postExternalId":"p1",
            "authorRef":"user:self","body":"独立回应","createdAt":"2026-12-09 夜","timePrecision":"PART_OF_DAY",
            "sourceRef":"fixture#reply","sourceType":"file","sourceUri":"fixture.md","contentHash":"h"}]}"""
        fun parse(text: String) = me.rerere.rikkahub.data.ai.tools.parseHistoricalJson(text, assistant, "读者")
        assertEquals("AUTHOR_MAPPING_REQUIRED", runCatching { parse(json.replace("user:self", "unknown")) }.exceptionOrNull()?.message)
        val rows = parse(json).comments
        assertEquals(1, service.scanComments(emptyList(), rows))
        assertTrue(dao.getInteractions(post.id).isEmpty())
        val op = service.apply(actor, emptyList(), emptyList(), comments = rows)
        assertEquals(1, op.commentsInserted)
        assertEquals(1, service.apply(actor, emptyList(), emptyList(), comments = rows).commentsExisting)
        val row = dao.getInteractions(post.id).single()
        assertEquals("user:self", row.actorId)
        assertEquals("读者", row.actorLabel)
        assertTrue(row.sourceRef.orEmpty().contains("2026-12-09 夜"))
        assertTrue(row.sourceRef.orEmpty().contains("PART_OF_DAY"))
        assertEquals("独立回应", row.value)
        assertEquals("原动态", dao.getPost(post.id)?.body)
        assertEquals(1, service.rollback(actor, op.operationId))
        assertTrue(dao.getInteractions(post.id).isEmpty())
        assertEquals(1, service.rollback(actor, postOp.operationId))
        dir.deleteRecursively()
        Unit
    }

    @Test
    fun historicalImportKeepsClocksAndRollsBackOnlyUnchangedNewObjects() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = java.io.File(context.noBackupFilesDir, "test-import-" + java.util.UUID.randomUUID())
        val service = HistoricalImportService(database, dir)
        val assistant = Assistant(name = "合成作者")
        val actor = assistant.id.toString()
        val input = HistoricalPostInput(
            externalId = "id-1",
            sourceRef = "old/location",
            author = "合成作者",
            body = "动态原文",
            publishedAt = 12500,
            originalCreatedAt = 12000,
            sourceType = "github",
            sourceUri = "github://fixture/old/location",
            repository = "fixture/repo",
            branch = "main",
            contentHash = "blob-old",
            metadata = mapOf("format" to "json"),
        )
        fun scannedAt(location: String, hash: String = "blob-old", sourceType: String = "github") =
            me.rerere.rikkahub.data.ai.tools.parseHistoricalJson(
                """{"collection":"fixture","posts":[{"externalId":"id-1","sourceRef":"$location","author":"合成作者","body":"动态原文","publishedAt":12500,"originalCreatedAt":12000,"sourceType":"$sourceType","sourceUri":"$sourceType://fixture/$location","repository":"fixture/repo","branch":"main","contentHash":"$hash","metadata":{"format":"json"}}]}""",
                assistant,
            ).posts.single()
        assertEquals(input.toPost("fixture", assistant), scannedAt("old/location"))
        val post = input.toPost("fixture", assistant)
        val letter = MailboxLetterEntity("letter-1", "未拆信", null, null, "合成信件正文", null,
            13000, 12000, null, "monthly_life_letters", """{"contentHash":"fixture","path":"old/mail.md"}""")
        try {
            fun richPost(path: String, ref: String) = me.rerere.rikkahub.data.ai.tools.parseHistoricalJson(
                """{"collection":"fixture","posts":[{"externalId":"rich","sourceRef":"$path","author":"旧作者","body":"","publishedAt":11000,"objects":[{"kind":"TASK","ref":"$ref","label":"旧待办"}]}]}""",
                assistant,
            )
            val rich = richPost("old/path", "task-1")
            val richId = rich.posts.single().id
            val imported = service.apply(actor, rich.posts, emptyList(), rich.objects)
            val relocated = richPost("new/path", "task-1")
            val relocation = service.apply(actor, relocated.posts, emptyList(), relocated.objects)
            assertEquals(1, relocation.duplicates)
            assertEquals(1, relocation.sourceRelocated)
            assertEquals("task-1", dao.getObjects(richId).single().ref)
            val changed = richPost("new/path", "task-2")
            assertTrue(runCatching { service.apply(actor, changed.posts, emptyList(), changed.objects) }.isFailure)
            // A newer provenance relocation protects the older import receipt from deleting changed state.
            assertTrue(runCatching { service.rollback(actor, imported.operationId) }.isFailure)
            assertEquals(0, service.rollback(actor, relocation.operationId))
            assertEquals(1, service.rollback(actor, imported.operationId))
            assertTrue(dao.getObjects(richId).isEmpty())
            val batch = service.apply(actor, listOf(post), listOf(letter))
            assertEquals(listOf(letter.id), service.listImportedLetters(actor, batch.operationId))
            val corrected = service.editLetter(actor, batch.operationId, letter.id, "更正标题", 11000, 14000, null, null)
            assertTrue(database.mailboxLetterDao().openedForExport(listOf(letter.id), actor, 15000).isEmpty())
            assertTrue(runCatching { service.undoLetterEdit("other", corrected) }.isFailure)
            assertEquals(14000L, database.mailboxLetterDao().historicalMetadata(letter.id, letter.source)?.unlockAt)
            service.undoLetterEdit(actor, corrected)
            service.undoLetterEdit(actor, corrected)
            assertEquals(13000L, database.mailboxLetterDao().historicalMetadata(letter.id, letter.source)?.unlockAt)
            val moved = scannedAt("moved/location", hash = "blob-new", sourceType = "workspace")
            val renamed = letter.copy(id = "renamed", sourceRef = """{"contentHash":"fixture","path":"new/mail.md"}""")
            val replay = service.apply(actor, listOf(moved), listOf(renamed))
            assertEquals(2, batch.inserted)
            assertEquals(2, replay.duplicates)
            assertEquals(1, replay.sourceRelocated)
            val relocatedRef = Json.parseToJsonElement(requireNotNull(dao.getPost(post.id)?.sourceRef)).jsonObject
            assertEquals("moved/location", relocatedRef["location"]?.jsonPrimitive?.content)
            assertEquals("workspace", relocatedRef["sourceType"]?.jsonPrimitive?.content)
            assertEquals("blob-new", relocatedRef["contentHash"]?.jsonPrimitive?.content)
            assertEquals(
                listOf("old/location", "moved/location"),
                relocatedRef["locationHistory"]?.jsonArray?.map { it.jsonPrimitive.content },
            )
            assertEquals(2, relocatedRef["sourceHistory"]?.jsonArray?.size)
            assertEquals(0, service.rollback(actor, replay.operationId))
            assertEquals(post, dao.getPost(post.id))
            assertNull(database.mailboxLetterDao().open(letter.id, 12999))
            assertTrue(runCatching { service.rollback("another-assistant", batch.operationId) }.isFailure)
            assertEquals(2, service.rollback(actor, batch.operationId))
            assertEquals(0, service.rollback(actor, batch.operationId))
            assertNull(dao.getPost(post.id))
            assertNull(database.mailboxLetterDao().getReferenceAvailability(letter.id))
            val restored = service.apply(actor, listOf(post), listOf(letter))
            val opened = requireNotNull(database.mailboxLetterDao().open(letter.id, 13001))
            assertEquals(12000L, opened.writtenAt)
            assertEquals(13000L, opened.unlockAt)
            assertTrue(runCatching { service.rollback(actor, restored.operationId) }.isFailure)
            assertEquals(post, dao.getPost(post.id))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun photoReferenceSurvivesDatabaseReopenAndAuthorArchive() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "synthetic-moment-${java.util.UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
        val path = "moment_images/00000000-0000-4000-8000-000000000001.png"
        try {
            val first = open()
            try {
                val repo = DynamicPostRepository(first.dynamicPostDao())
                repo.publishNow(
                    "fixture-owner", "合成作者", objects = listOf(DynamicPostObjectDraft("PHOTO", path)), id = "fixture",
                )
                repo.setReaction("fixture", "viewer", "合成读者", "LIKE", toggleIfCurrent = true)
                repo.setReaction("fixture", "viewer", "合成读者", "HEART", toggleIfCurrent = true)
                repo.setFavorite("fixture", "viewer", "合成读者", true, toggleIfCurrent = true)
                repo.addComment("fixture", "viewer", "合成读者", "合成评论")
            } finally {
                first.close()
            }
            val reopened = open()
            try {
                val repo = DynamicPostRepository(reopened.dynamicPostDao())
                val original = repo.observePublishedRows().first().single().objects.single()
                assertEquals(path, original.ref)
                val discussion = requireNotNull(repo.observePublishedDiscussion("fixture").first())
                val interactions = discussion.interactions.associateBy { it.type }
                assertEquals(3, discussion.interactions.size)
                assertEquals("HEART", interactions[DynamicPostInteractionTypes.REACTION]?.value)
                assertTrue(DynamicPostInteractionTypes.FAVORITE in interactions)
                assertEquals("合成评论", interactions[DynamicPostInteractionTypes.COMMENT]?.value)
                assertTrue(runCatching { repo.deletePost("fixture", "other-actor") }.isFailure)
                repo.archive("fixture", "fixture-owner")
                assertNull(repo.observePublishedDiscussion("fixture").first())
                repo.restoreArchive("fixture", "fixture-owner")
                assertEquals(original, repo.observePublishedDiscussion("fixture").first()?.objects?.single())
                repo.setReaction("fixture", "viewer", "合成读者", "HEART", toggleIfCurrent = true)
                repo.setFavorite("fixture", "viewer", "合成读者", true, toggleIfCurrent = true)
                assertEquals(DynamicPostInteractionTypes.COMMENT, repo.observeInteractions("fixture").first().single().type)
                repo.deletePost("fixture", "fixture-owner")
                assertTrue(repo.observeObjects("fixture").first().isEmpty())
                assertNull(repo.observePublishedDiscussion("fixture").first())
            } finally {
                reopened.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
        Unit
    }

    @Test
    fun scheduledPostPublishesOnceAtActualTime() = runBlocking {
        val draft = repository.createDraft(
            id = "scheduled",
            authorId = "assistant:aire",
            authorLabel = "Aire",
            body = "稍后发",
            now = 100,
        )
        repository.updatePending(
            postId = draft.id,
            actorId = "assistant:aire",
            body = "稍后发",
            objects = emptyList(),
            scheduledAt = 500,
            timeZoneId = "Asia/Shanghai",
            now = 200,
        )
        val rescheduled = repository.updatePending(
            postId = draft.id,
            actorId = "assistant:aire",
            body = "改过正文但保留预约",
            objects = null,
            scheduledAt = 500,
            timeZoneId = "America/Chicago",
            now = 250,
        )
        assertEquals("Asia/Shanghai", rescheduled.originalTimeZoneId)
        assertEquals("改过正文但保留预约", rescheduled.body)
        assertTrue(repository.observeTimeline().first().isEmpty())
        assertFalse(repository.publishScheduledIfDue(draft.id, now = 499))
        assertTrue(repository.publishScheduledIfDue(draft.id, now = 600))
        assertFalse(repository.publishScheduledIfDue(draft.id, now = 601))

        val published = requireNotNull(repository.getPost(draft.id))
        assertEquals(DynamicPostStatuses.PUBLISHED, published.status)
        assertEquals(500L, published.scheduledAt)
        assertEquals(600L, published.publishedAt)
        assertEquals(draft.id, repository.observeTimeline().first().single().id)

        assertEquals(draft.id, repository.observePublishedDiscussion(draft.id).first()?.post?.id)

        val cancelDraft = repository.createDraft(
            id = "cancel-schedule",
            authorId = "assistant:aire",
            authorLabel = "Aire",
            body = "取消预约",
            now = 700,
        )
        repository.updatePending(
            postId = cancelDraft.id,
            actorId = "assistant:aire",
            body = cancelDraft.body,
            scheduledAt = 900,
            timeZoneId = "Asia/Shanghai",
            now = 750,
        )
        assertNull(repository.observePublishedDiscussion(cancelDraft.id).first())
        val cancelled = repository.updatePending(
            postId = cancelDraft.id,
            actorId = "assistant:aire",
            body = cancelDraft.body,
            scheduledAt = null,
            now = 800,
        )
        assertEquals(DynamicPostStatuses.DRAFT, cancelled.status)
        assertEquals("Asia/Shanghai", cancelled.originalTimeZoneId)
        assertNull(cancelled.scheduledAt)
    }

    @Test
    fun publishedBodyEditsButObjectsFreezeAndArchiveDeleteStayDistinct() = runBlocking {
        val post = repository.publishNow(
            id = "post",
            authorId = "user:self",
            authorLabel = "隐",
            body = "原文",
            objects = listOf(DynamicPostObjectDraft("PHOTO", "media:1")),
            now = 100,
        )
        repository.editPublishedBody(post.id, "user:self", "改过的正文", now = 110)
        assertEquals("改过的正文", repository.getPost(post.id)?.body)
        assertEquals("media:1", repository.observeObjects(post.id).first().single().ref)
        assertTrue(runCatching {
            repository.editPublishedBody(post.id, "assistant:aire", "越权", now = 111)
        }.isFailure)

        repository.addComment(post.id, "assistant:aire", "Aire", "评论", now = 120)
        repository.archive(post.id, "user:self", now = 130)
        assertTrue(repository.observeTimeline().first().isEmpty())
        assertNull(repository.observePublishedDiscussion(post.id).first())
        assertTrue(repository.observePublishedRows().first().isEmpty())
        assertEquals(1, repository.observeInteractions(post.id).first().size)
        repository.restoreArchive(post.id, "user:self", now = 140)
        assertEquals(post.id, repository.observeTimeline().first().single().id)

        val deleted = repository.deletePost(post.id, "user:self", now = 150)
        assertEquals(DynamicPostStatuses.DELETED, deleted.status)
        assertNull(deleted.body)
        assertTrue(repository.observeTimeline().first().isEmpty())
        assertTrue(repository.observeObjects(post.id).first().isEmpty())
        assertTrue(repository.observeInteractions(post.id).first().isEmpty())
    }

    @Test
    fun ownedSearchAndBatchLifecycleStayActorScoped() = runBlocking {
        repository.publishNow("a", "Aire", "alpha note", id = "a1", now = 100)
        repository.publishNow("a", "Aire", "beta note", id = "a2", now = 101)
        repository.publishNow("b", "Other", "alpha other", id = "b1", now = 102)
        assertEquals(listOf("a1"), repository.listOwned("a", status = DynamicPostStatuses.PUBLISHED, query = "alpha").map { it.id })
        assertTrue(runCatching { repository.archiveBatch(listOf("a1", "b1"), "a", now = 110) }.isFailure)
        assertEquals(DynamicPostStatuses.PUBLISHED, repository.getPost("a1")?.status)
        repository.archiveBatch(listOf("a1", "a2"), "a", now = 120)
        assertEquals(2, repository.listOwned("a", DynamicPostStatuses.ARCHIVED).size)
        repository.restoreArchiveBatch(listOf("a1", "a2"), "a", now = 130)
        assertEquals(2, repository.listOwned("a", DynamicPostStatuses.PUBLISHED).size)
        val beforeDelete = repository.snapshotOwned(listOf("a1", "a2"), "a")
        repository.addComment("a1", "viewer", "Viewer", "kept on rollback", now = 135, id = "rollback-comment")
        val withComment = repository.snapshotOwned(listOf("a1", "a2"), "a")
        repository.deletePostBatch(listOf("a1", "a2"), "a", now = 140)
        val afterDelete = repository.snapshotOwned(listOf("a1", "a2"), "a")
        assertTrue(repository.listOwned("a").isEmpty())
        assertEquals(2, repository.listOwned("a", DynamicPostStatuses.DELETED, includeDeleted = true).size)
        // A later mutation must invalidate the rollback receipt.
        val changedAfterDelete = requireNotNull(dao.getPost("a2")).copy(updatedAt = 141)
        assertEquals(1, dao.updatePost(changedAfterDelete))
        assertTrue(runCatching { repository.restoreSnapshots("a", afterDelete, withComment) }.isFailure)
        assertEquals(1, dao.updatePost(afterDelete.single { it.post.id == "a2" }.post))
        repository.restoreSnapshots("a", afterDelete, withComment)
        assertEquals("kept on rollback", repository.observeInteractions("a1").first().single().value)
        assertEquals(2, repository.listOwned("a", DynamicPostStatuses.PUBLISHED).size)
    }

    @Test
    fun oneReactionFavoriteAndImmutableThreadUseStableIds() = runBlocking {
        val post = repository.publishNow(
            id = "thread",
            authorId = "assistant:aire",
            authorLabel = "Aire",
            body = "今天",
            now = 100,
        )
        repository.setReaction(post.id, "user:self", "隐", "LIKE", now = 110)
        repository.setReaction(post.id, "user:self", "隐", "HEART", now = 111)
        val reaction = dao.getReaction(post.id, "user:self")
        assertEquals("HEART", reaction?.value)
        assertEquals(
            1,
            repository.observeInteractions(post.id).first()
                .count { it.type == DynamicPostInteractionTypes.REACTION },
        )
        repository.setReaction(post.id, "user:self", "隐", null, now = 112)
        assertNull(dao.getReaction(post.id, "user:self"))

        repository.setFavorite(post.id, "user:self", "隐", true, now = 113)
        assertTrue(dao.hasFavorite(post.id, "user:self"))
        repository.setFavorite(post.id, "user:self", "隐", false, now = 114)
        assertFalse(dao.hasFavorite(post.id, "user:self"))

        val comment = repository.addComment(
            post.id, "user:self", "隐", "第一层", now = 120, id = "comment"
        )
        val reply = repository.reply(
            post.id, comment.id, "assistant:aire", "Aire", "第二层", now = 121, id = "reply"
        )
        assertEquals(2, repository.observePublishedRows().first().single().commentCount)
        repository.deleteComment(comment.id, "user:self", now = 130)

        assertEquals(1, repository.observePublishedRows().first().single().commentCount)
        val rows = repository.observePublishedDiscussion(post.id).first()!!.interactions
        val deletedComment = rows.single { it.id == comment.id }
        val keptReply = rows.single { it.id == reply.id }
        assertNull(deletedComment.value)
        assertEquals(130L, deletedComment.deletedAt)
        assertEquals(comment.id, keptReply.parentInteractionId)
        assertEquals("第二层", keptReply.value)
        assertTrue(runCatching {
            repository.reply(post.id, comment.id, "assistant:aire", "Aire", "不能再接", now = 131)
        }.isFailure)
    }

    @Test
    fun nowToolsRetryRestoreReadAndUndoOnRealRoom() = runBlocking {
        val actor = Assistant(name = "合成作者")
        val folder = java.io.File(
            InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
            "now-test-" + java.util.UUID.randomUUID(),
        )
        try {
            val tools = me.rerere.rikkahub.data.ai.tools.buildNowTools(
                assistant = actor, repository = repository, revisionDirectory = folder,
            ).associateBy { it.name }
            suspend fun call(name: String, input: String): JsonObject {
                val result = tools.getValue("infoset_now_$name").execute(Json.parseToJsonElement(input)).single()
                return Json.parseToJsonElement((result as me.rerere.ai.ui.UIMessagePart.Text).text).jsonObject
            }
            fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content
            val creation = """{"action":"publish","body":"测试 🪐","request_id":"create-1"}"""
            val post = call("post", creation)
            val id = post.value("post_id")
            assertEquals(id, call("post", creation).value("post_id"))
            val overview = call("manage", """{"action":"list"}""")
            assertEquals("directory", overview.value("scope"))
            assertNull(overview["posts"])
            assertEquals("1", overview.getValue("folders").jsonArray.first {
                it.jsonObject.value("status") == "PUBLISHED"
            }.jsonObject.value("count"))
            val previews = call("manage", """{"action":"list","status":"PUBLISHED","include_body":true}""")
            val preview = previews.getValue("posts").jsonArray.single().jsonObject
            assertEquals(id, preview.value("post_id"))
            assertNull(preview["body"])
            assertEquals("测试 🪐", preview.value("preview"))
            assertEquals("测试 🪐", call("manage", """{"action":"read","post_id":"$id"}""").value("body"))
            assertEquals("error", call("post", creation.replace("测试", "冲突")).value("status"))
            val stale = """{"action":"edit_body","body":"覆盖","post_id":"$id","expected_revision":1}"""
            assertEquals("error", call("post", stale).value("status"))
            val comment = repository.addComment(id, "user:self", "读者", "新评论")
            repository.setReaction(id, "user:self", "读者", "LIKE")
            val conflict = call("interact", """{"action":"favorite","enabled":true,"post_id":"$id","expected_discussion_revision":"${post.value("discussion_revision")}"}""")
            assertEquals("discussion_conflict", conflict.value("code"))
            val reply = """{"action":"reply","post_id":"$id","interaction_id":"${comment.id}","body":"回复","request_id":"reply-1"}"""
            val sent = call("interact", reply)
            assertEquals("true", sent.value("in_user_notifications"))
            val byRequest = call("manage", """{"action":"verify_receipt","request_id":"reply-1"}""")
            assertEquals("verified", byRequest.value("status"))
            assertEquals("true", byRequest.value("in_user_notifications"))
            assertEquals(sent.value("interaction_id"), call("interact", reply).value("interaction_id"))
            val favorite = """{"action":"favorite","post_id":"$id","enabled":true}"""
            val bookmark = call("interact", favorite)
            val replay = call("interact", favorite.dropLast(1) + ""","request_id":"${bookmark.value("request_id")}"}""")
            assertEquals("true", replay.value("replayed"))
            val read = """{"action":"read","post_id":"$id"}"""
            assertEquals("true", call("manage", read).value("favorite"))
            val deleted = call("post", """{"action":"delete","post_id":"$id","request_id":"delete-1"}""")
            assertEquals("deleted", deleted.value("status"))
            assertTrue(dao.getInteractions(id).isEmpty())
            val archived = call("manage", """{"action":"read","post_id":"$id","include_deleted":true}""")
            assertEquals("DELETED", archived.value("status"))
            assertEquals("测试 🪐", archived.getValue("snapshot").jsonObject.value("body"))
            val exact = call("manage", """{"action":"thread","post_id":"$id","include_deleted":true,"interaction_id":"${comment.id}"}""")
            assertEquals("1", exact.value("total"))
            assertEquals("新评论", exact.getValue("items").jsonArray.single().jsonObject.value("value"))
            val verify = """{"action":"verify_receipt","receipt":"${deleted.value("receipt")}"}"""
            assertEquals("verified", call("manage", verify).value("status"))
            assertEquals("published", call("post", """{"action":"restore","post_id":"$id"}""").value("status"))
            val restored = call("manage", read)
            assertEquals("测试 🪐", restored.value("body"))
            assertEquals("true", restored.value("favorite"))
            assertEquals("1", restored.value("comments"))
            assertEquals("1", restored.value("replies"))
            assertEquals("1", restored.value("reactions"))
            val oldUndo = """{"action":"rollback","receipt":"${bookmark.value("receipt")}"}"""
            assertEquals("error", call("manage", oldUndo).value("status"))
            val alert = """{"action":"notifications","notification_id":"${comment.id}"}"""
            assertEquals("true", call("manage", alert).getValue("items").jsonArray.single().jsonObject.value("unread"))
            call("manage", alert.replace("notifications", "mark_read"))
            assertEquals("false", call("manage", alert).getValue("items").jsonArray.single().jsonObject.value("unread"))
            val change = call("interact", favorite.replace("true", "false"))
            val undo = """{"action":"rollback","receipt":"${change.value("receipt")}"}"""
            assertEquals("restored", call("manage", undo).value("status"))
            assertEquals("true", call("manage", undo).value("rollback_matches"))
            assertEquals("true", call("manage", read).value("favorite"))
            call("post", """{"action":"delete","post_id":"$id"}""")
            val batch = """{"action":"bulk_restore","post_ids":["$id"]}"""
            assertEquals("1", call("manage", batch).value("changed"))
            assertEquals("1", call("manage", read).value("replies"))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun nowPagingHandlesTimestampTiesAndLiteralSearch() = runBlocking {
        repeat(104) { repository.publishNow("a", "A", "100% 中文", now = 50L, id = "id:$it") }
        repository.publishNow("b", "B", "100% 中文", now = 50L, id = "other")
        repository.publishNow("a", "A", "100 中文", now = 50L, id = "different")
        val first = repository.ownedPage("a", null, "%", false, null, "", 100)
        assertEquals(104, first.first)
        assertEquals(101, first.second.size)
        val cursor = first.second[99]
        val tail = repository.ownedPage("a", null, "%", false, cursor.updatedAt, cursor.id, 100)
        assertEquals(4, tail.second.size)
        assertEquals(104, (first.second.take(100) + tail.second).map { it.id }.distinct().size)
    }
}
