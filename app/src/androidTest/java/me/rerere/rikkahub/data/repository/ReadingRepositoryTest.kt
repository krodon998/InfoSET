package me.rerere.rikkahub.data.repository

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.readingTool
import me.rerere.rikkahub.data.db.entity.ReadingSeriesMemberEntity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import me.rerere.rikkahub.data.db.entity.ReadingItemEntity
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ReadingSeriesStates
import me.rerere.rikkahub.data.db.entity.SourceIdentityKinds
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReadingRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var reading: ReadingRepository
    private val context: Context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        reading = ReadingRepository(context, db)
    }

    @After
    fun tearDown() { db.close() }

    private suspend fun seedPrivateGroup(actor: String, id: String, name: String, items: List<String>) =
        me.rerere.rikkahub.data.db.entity.ReadingGroupEntity(id, actor, name, 0, 1, 1).also { g ->
            db.readingDao().upsertGroup(g)
            items.forEachIndexed { index, item ->
                db.readingDao().upsertGroupMembership(
                    me.rerere.rikkahub.data.db.entity.ReadingGroupMembershipEntity(g.groupId, item, index))
            }
        }


    @Test fun recentlyRemovedEventKeepsOwnerCompletionAndReminderUntilPurged() = runBlocking {
        val dao = db.lifeDao()
        val row = me.rerere.rikkahub.data.db.entity.CalendarEvent("id", "owner", "title", "note",
            123L, "Asia/Shanghai", false, 7, 5, "rid", completedOn = "2026-12-26")
        dao.save(row)
        assertEquals(0, dao.purgeEvent(row.id, row.owner))
        assertEquals(0, dao.trashEvent(row.id, "other", 456L))
        assertEquals(1, dao.trashEvent(row.id, row.owner, 456L))
        assertNull(dao.event(row.id))
        assertEquals(row.copy(removedAt = 456L), dao.removedEvents(listOf(row.owner)).first().single())
        assertEquals(0, dao.restoreEvent(row.id, "other"))
        assertEquals(1, dao.restoreEvent(row.id, row.owner))
        assertEquals(row, dao.event(row.id))
        assertEquals(1, dao.trashEvent(row.id, row.owner, 789L))
        assertEquals(1, dao.purgeEvent(row.id, row.owner))
        assertTrue(dao.removedEvents(listOf(row.owner)).first().isEmpty())
    }

    @Test fun activeCalendarDeleteDoesNotExposeOrChangeExistingTombstone() = runBlocking {
        val dao = db.lifeDao()
        val row = me.rerere.rikkahub.data.db.entity.CalendarEvent("active", "owner", "title", "note",
            123L, "Asia/Shanghai", false, 7, 5, "rid")
        dao.save(row)
        val old = row.copy(id = "legacy", removedAt = 99L)
        dao.save(old)
        assertEquals(0, dao.removeActiveEvent(row.id, "other"))
        assertEquals(0, dao.removeActiveEvent(old.id, old.owner))
        assertEquals(1, dao.removeActiveEvent(row.id, row.owner))
        assertNull(dao.event(row.id))
        assertTrue(dao.events(listOf(row.owner)).first().isEmpty())
        assertEquals(listOf(old), dao.removedEvents(listOf(row.owner)).first())
        assertEquals(0, dao.restoreEvent(row.id, row.owner))
    }

    @Test fun chatBookReferenceRevalidatesEditionAndBothRemovedScopes() = runBlocking {
        val chapter = reading.writeChapter("writer", "share-ref", null, "测试书", "第一章", "原文", "Aire")
        val series = requireNotNull(chapter.seriesId)
        val id = chapter.readingItemId
        assertTrue(reading.canShareReference(id, 1, "writer"))
        assertFalse(reading.canShareReference(id, 77, "writer"))
        assertFalse(reading.canShareReference("missing", 1, "writer"))
        assertFalse(reading.canShareReference(id, 1, ""))

        val edited = reading.reviseChapter("writer", series, id, 1, null, "第二版")
        assertEquals(2, edited.documentVersion)
        assertTrue(reading.canShareReference(id, 1, "writer"))
        assertTrue(reading.canShareReference(id, 2, "writer"))

        reading.setShelfRemoved("writer", listOf(id), true)
        assertFalse(reading.canShareReference(id, 1, "writer"))
        assertFalse(reading.canShareReference(id, 2, "writer"))
        reading.setShelfRemoved("writer", listOf(id), false)
        assertTrue(reading.canShareReference(id, 1, "writer"))

        reading.shelveWriting("writer", series, id, true)
        assertFalse(reading.canShareReference(id, 1, "writer"))
        assertFalse(reading.canShareReference(id, 2, "other-reader"))
        reading.shelveWriting("writer", series, id, false)
        assertTrue(reading.canShareReference(id, 1, "writer"))
        assertTrue(reading.canShareReference(id, 2, "writer"))
        assertNull(requireNotNull(reading.getItem(id)).lastOpenedAt)
    }

    @Test fun newBookAndEditsAreSearchableWithoutOpeningOrSyncing() = runBlocking {
        val title = "书架章节衔接验收"
        val a = reading.writeChapter("writer", "search1", null, title, "引子", "潮起", "Aire")
        val series = requireNotNull(a.seriesId)
        assertEquals(a.readingItemId, reading.search(title).single().item.readingItemId)
        val b = reading.writeChapter("writer", "search2", series, null, "初稿标题", "待替换原文", "Aire")
        assertEquals(2, reading.search(title).size)
        val metadata = reading.observeSeriesActivity().first().single()
        assertEquals(2, metadata.chapterCount)
        reading.setFavorite(a.readingItemId, true, now = metadata.latestAt + 60_000)
        assertEquals(metadata, reading.observeSeriesActivity().first().single())
        val text = "# 潮声\n\n窗前🌙沉入夜色"
        reading.reviseChapter("writer", series, b.readingItemId, 1, "修订章名", text)
        assertTrue(reading.search("待替换原文").isEmpty())
        assertTrue(reading.search("初稿标题").isEmpty())
        assertEquals(b.readingItemId, reading.search("修订章名").single().item.readingItemId)
        val match = reading.search("沉入夜色").single()
        assertEquals(title, match.seriesTitle)
        assertEquals(2, match.item.documentVersion)
        assertEquals(b.readingItemId, match.item.readingItemId)
        assertEquals(text.indexOf("沉入夜色"), match.anchorOffset)
        assertNotNull(match.sectionId)
        reading.createSeries("writer", "改名后的书", series)
        assertTrue(reading.search(title).isEmpty())
        assertEquals(2, reading.search("改名后的书").size)
        assertTrue(reading.allItems().all { it.lastOpenedAt == null })
        reading.shelveWriting("writer", series, b.readingItemId, true)
        assertEquals(1, reading.observeSeriesActivity().first().single().chapterCount)
        reading.shelveWriting("writer", series, b.readingItemId, false)
        assertEquals(2, reading.observeSeriesActivity().first().single().chapterCount)
    }

    @Test fun readingAnOpenSeriesSeesEveryCommittedChapterChange() = runBlocking {
        val a = reading.writeChapter("writer", "live1", null, "书架章节衔接验收", "第一章", "起", "Aire")
        val series = requireNotNull(a.seriesId)
        val changes = Channel<List<ReadingItemEntity>>(Channel.UNLIMITED)
        val watching = launch {
            reading.observeBookChapters(series).collect { changes.send(it) }
        }
        suspend fun next(vararg ids: String): List<ReadingItemEntity> {
            val rows = withTimeout(10_000L) { changes.receive() }
            assertEquals(ids.toList(), rows.map { it.readingItemId })
            return rows
        }
        try {
            val one = a.readingItemId
            next(one)
            val b = reading.writeChapter("writer", "live2", series, null, "第二章", "承", "Aire")
            val two = b.readingItemId
            next(one, two)
            val text = "# 第二章改稿\n\n" + "一行，二行。🌙\n".repeat(500)
            reading.reviseChapter("writer", series, two, 1, "第二章改稿", text)
            val revision = next(one, two).last()
            assertEquals(2, revision.documentVersion)
            assertEquals("第二章改稿", revision.title)
            assertEquals(text, reading.editableText(revision))
            assertEquals("承", reading.editableText(b))
            reading.arrangeChapters("writer", series, listOf(two, one))
            next(two, one)
            assertEquals(listOf(two, one), ReadingRepository(context, db).bookChapters(a).map { it.readingItemId })
            reading.arrangeChapters("writer", series, listOf(one, two))
            next(one, two)
            reading.shelveWriting("writer", series, two, true)
            next(one)
            reading.shelveWriting("writer", series, two, false)
            next(one, two)
            reading.shelveWriting("writer", series, null, true)
            next()
            reading.shelveWriting("writer", series, null, false)
            assertEquals(text, reading.editableText(next(one, two).last()))
        } finally {
            watching.cancel()
        }
    }

    @Test fun authoredLongTextStaysExactAcrossRetriesEditsAndPinnedPages() = runBlocking {
        val first = reading.writeChapter("writer", "text1", null, "书架章节衔接验收", "序", "普通正文", "Aire")
        val series = requireNotNull(first.seriesId)
        val prefix = "\uFEFF---\r\nseries_id: literal\r\n---\r\n# 第二章\r\n"
        val tail = "\r\n## 末尾\n　**原文**，𠮷🌙 e\u0301  \r\n\t"
        val text = prefix.padEnd(MAX_CHAPTER_UNITS - tail.length, '文') + tail
        suspend fun write() = reading.writeChapter("writer", "text2", series, null, "第二章", text, "Aire")
        val chapter = write()
        assertEquals(chapter, write())
        val id = chapter.readingItemId
        val source = chapter.sourceObjectId
        assertEquals(1, db.sourceMigrationDao().versionCount(source))
        assertEquals(series, chapter.seriesId)
        assertArrayEquals(text.toByteArray(), db.sourceMigrationDao().getVersion(source, 1)?.bytes)
        val front = reading.readOriginal(id)
        assertEquals(1, front.version)
        assertEquals(text.length, front.totalLength)
        assertEquals(sourceSha256(text.toByteArray()), front.contentSha256)
        val next = requireNotNull(front.nextOffset)
        assertTrue(runCatching { reading.readOriginal(id, offset = next) }.isFailure)
        val revised = "\t# 改稿\r\n\r\n" + "　两位成年人的虚构故事，🌙。\r\n".repeat(5000) + "\n收尾  \n"
        val edited = reading.reviseChapter("writer", series, id, 1, null, revised)
        assertEquals(2, edited.documentVersion)
        assertEquals(id, edited.readingItemId)
        val reopened = ReadingRepository(context, db)
        val previous = StringBuilder(front.text)
        var offset = front.nextOffset
        while (offset != null) {
            val part = reopened.readOriginal(id, front.version, offset, MAX_ORIGINAL_PAGE)
            assertEquals(front.contentSha256, part.contentSha256)
            previous.append(part.text)
            offset = part.nextOffset
        }
        assertEquals(text, previous.toString())
        for ((version, body) in listOf(1 to text, 2 to revised)) {
            val document = reopened.openDocument(id, version, markOpened = false)
            assertEquals(body, document.sections.joinToString("") { it.text })
            assertArrayEquals(body.toByteArray(), db.sourceMigrationDao().getVersion(source, version)?.bytes)
        }
        assertEquals(2, reopened.readOriginal(id).version)
        assertNull(reopened.getItem(id)?.lastOpenedAt)
        assertTrue(runCatching { reopened.readOriginal(id, 77) }.isFailure)
        assertTrue(runCatching { reopened.readOriginal("missing") }.isFailure)
        assertTrue(runCatching { reopened.reviseChapter("writer", series, id, 1, null, text) }.isFailure)
        assertTrue(runCatching { reopened.reviseChapter("writer", series, id, 2, null, text + "超") }.isFailure)
        assertTrue(runCatching { reopened.editBook(chapter, "旧稿", "Aire", text, emptySet(), emptySet()) }.isFailure)
        assertEquals(2, db.sourceMigrationDao().versionCount(source))
        assertEquals(revised, reopened.editableText(edited))
    }

    @Test fun appendedChapterRetainsBothCollectionsAndSharedBookFavorite() = runBlocking {
        val a = reading.writeChapter("writer", "favorite1", null, "测试书", "第一章", "开头", "Aire")
        val sid = requireNotNull(a.seriesId)
        val owner = INFOSET_USER_ACTOR_ID
        val mine = reading.createGroup(owner, "我的")
        val partner = seedPrivateGroup("writer", "old-writer", "对方的", listOf(a.readingItemId))
        reading.addToGroup(owner, mine.groupId, a.readingItemId)
        reading.setFavorite(a.readingItemId, true)
        reading.saveProgress(owner, a.readingItemId, 1, "section", 1, .5f)
        val b = reading.writeChapter("writer", "favorite2", sid, null, "第二章", "继续", "Aire")
        val rows = reading.allItems()
        assertEquals(1, readingShelfCards(rows, mapOf(sid to "测试书")).size)
        assertTrue(readingShelfCards(rows, emptyMap()).single().favorite)
        assertEquals(listOf(a.readingItemId), reading.groupMembers(mine.groupId).map { it.readingItemId })
        assertEquals(listOf(a.readingItemId), db.readingDao().groupMembers(partner.groupId).map { it.readingItemId })
        reading.setFavorite(b.readingItemId, false)
        assertTrue(reading.allItems().none { it.favorite })
        reading.setFavorite(b.readingItemId, true)
        assertTrue(reading.allItems().all { it.favorite })
        assertEquals(1, reading.progress(owner, a.readingItemId, 1)?.anchorOffset)
        assertEquals(a.sourceRef, reading.getItem(a.readingItemId)?.sourceRef)
        assertEquals(b.sourceRef, reading.getItem(b.readingItemId)?.sourceRef)
    }

    @Test fun sharedTrashRoundTripsFromDiscoveryWithoutKnowingIds() = runBlocking {
        val title = "书架章节衔接验收"
        val a = reading.writeChapter("writer", "trash1", null, title, "第一章", "开头", "Aire")
        val series = requireNotNull(a.seriesId)
        val b = reading.writeChapter("writer", "trash2", series, null, "第二章", "初稿", "Aire")
        reading.reviseChapter("writer", series, b.readingItemId, 1, null, "第二稿")
        reading.setFavorite(b.readingItemId, true)
        reading.setShelfRemoved("writer", listOf(a.readingItemId), true)
        assertTrue(reading.listSharedRemoved("writer").items.isEmpty())
        assertEquals(1, reading.shelveWriting("writer", series, b.readingItemId, true))
        val chapter = reading.listSharedRemoved("writer").items.single()
        assertEquals(title, chapter.seriesTitle)
        assertEquals(1, chapter.orderIndex)
        assertEquals(2, chapter.documentVersion)
        assertTrue(chapter.favorite && chapter.authoredByMe)
        assertEquals(b.readingItemId, chapter.itemId)
        assertEquals("removed_reading", db.sourceMigrationDao().getObject(b.sourceObjectId)?.targetKind)
        assertFalse(reading.listSharedRemoved("other").items.single().authoredByMe)
        assertTrue(runCatching { reading.shelveWriting("other", series, null, false) }.isFailure)
        assertTrue(runCatching { reading.shelveWriting("writer", series, "gone", false) }.isFailure)
        assertTrue(runCatching {
            reading.setShelfRemoved(INFOSET_USER_ACTOR_ID, listOf(chapter.itemId, "gone"), false)
        }.isFailure)
        assertEquals(chapter, reading.listSharedRemoved("writer").items.single())
        assertEquals(1, reading.shelveWriting("writer", requireNotNull(chapter.seriesId), chapter.itemId, false))
        assertTrue(reading.listSharedRemoved("writer").items.isEmpty())
        assertEquals("reading", db.sourceMigrationDao().getObject(b.sourceObjectId)?.targetKind)

        val ids = listOf(b.readingItemId, a.readingItemId)
        reading.arrangeChapters("writer", series, ids)
        assertEquals(2, reading.shelveWriting("writer", series, null, true))
        assertEquals(0, reading.shelveWriting("writer", series, null, true))
        val reopened = ReadingRepository(context, db)
        val page = reopened.listSharedRemoved("writer", limit = 1)
        val next = reopened.listSharedRemoved("writer", requireNotNull(page.nextOffset), 1)
        assertNull(next.nextOffset)
        assertEquals(ids, (page.items + next.items).map { it.itemId })
        assertEquals(ids.toSet(), reopened.observeRemovedIds(INFOSET_USER_ACTOR_ID).first())
        val found = requireNotNull(page.items.single().seriesId)
        assertEquals(2, reopened.shelveWriting("writer", found, null, false))
        assertEquals(0, reopened.shelveWriting("writer", found, null, false))
        assertTrue(reopened.listSharedRemoved("writer").items.isEmpty())
        val restored = reopened.bookChapters(a)
        assertEquals(ids, restored.map { it.readingItemId })
        assertEquals("第二稿", reopened.editableText(restored.first()))
        assertTrue(restored.first().favorite)
        assertEquals(setOf(a.readingItemId), reopened.observeRemovedIds("writer").first())

        // A damaged membership must not turn an entire-book request into partial success.
        db.readingDao().removeImportMember(series, b.readingItemId)
        assertTrue(runCatching { reopened.shelveWriting("writer", series, null, true) }.isFailure)
        assertTrue(reopened.listSharedRemoved("writer").items.isEmpty())
    }

    @Test fun authoredBooksKeepVersionsOrderAndOwnership() = runBlocking {
        suspend fun first() = reading.writeChapter("writer", "key1", null, "书", "第一章", "初稿", "Aire")
        val a = first()
        val series = requireNotNull(a.seriesId)
        assertEquals(a, first())
        val b = reading.writeChapter("writer", "key2", series, null, "第二章", "续写", "Aire")
        val ids = listOf(b.readingItemId, a.readingItemId)
        assertTrue(runCatching { reading.arrangeChapters("other", series, ids) }.isFailure)
        assertTrue(runCatching { reading.arrangeChapters("writer", series, ids.take(1)) }.isFailure)
        reading.arrangeChapters("writer", series, ids)
        assertEquals(ids, reading.bookChapters(a).map { it.readingItemId })
        val edited = reading.reviseChapter("writer", series, a.readingItemId, 1, "新版", "第二稿")
        assertEquals(2, edited.documentVersion)
        assertEquals("初稿", reading.editableText(a))
        assertTrue(runCatching { reading.reviseChapter("writer", series, a.readingItemId, 1, null, "覆盖") }.isFailure)
        assertEquals(1, reading.shelveWriting("writer", series, b.readingItemId, true))
        assertEquals(1, reading.bookChapters(a).size)
        reading.shelveWriting("writer", series, null, true)
        assertTrue(reading.bookChapters(a).isEmpty())
        reading.shelveWriting("writer", series, null, false)
        assertEquals(ids, reading.bookChapters(a).map { it.readingItemId })
    }

    @Test fun mixedContinuationIsVerifiedBeforeCleanupAndSurvivesReopen() = runBlocking {
        db.close()
        val file = "mixed-" + java.util.UUID.randomUUID()
        fun open() = Room.databaseBuilder(context, AppDatabase::class.java, file).allowMainThreadQueries().build()
        db = open()
        reading = ReadingRepository(context, db)
        try {
            val sid = "life:synthetic-volume"
            val title = "合成连载"
            val nine = (1..9).map { index ->
                import("part$index", "迁入/$title/part$index.md", "# 测试 $index\n合成")
                reading.materializeSourceObject("part$index", seriesIdOverride = sid, seriesTitleOverride = title,
                    seriesOrderOverride = index)
            }
            val body = "🌙" + "测".repeat(9000)
            suspend fun root() = reading.writeChapter("writer", "root", null, title, "测试续章", body, "Aire")
            val last = root()
            val id = last.readingItemId
            val dao = db.readingDao()
            val overlay = "test-overlay"
            val plan = ContinuationRepair(id, sid, overlay, 9002, sourceSha256(body.toByteArray()))
            val store = ReadingSeriesStore(db)
            reading.setFavorite(id, true)
            reading.saveProgress("reader", id, 1, "p", 4, .5f)
            reading.addAnnotation("reader", id, 1, "p", 2, 3, "测", "注")
            dao.upsertSeries(checkNotNull(dao.getSeries(plan.root)).copy(seriesId = overlay))
            val first = nine.first().readingItemId
            dao.upsertSeriesMember(ReadingSeriesMemberEntity(overlay, first, 0))
            dao.assignChapter(first, overlay, 0)
            val before = dao.allItems()
            assertTrue(runCatching { store.repairKnownContinuation(plan.copy(sha256 = "wrong")) }.isFailure)
            assertTrue(runCatching { store.repairKnownContinuation(plan.copy(units = 10)) }.isFailure)
            dao.upsertSeriesMember(ReadingSeriesMemberEntity(overlay, "unrelated", 1))
            assertTrue(runCatching { store.repairKnownContinuation(plan) }.isFailure)
            dao.removeImportMember(overlay, "unrelated")
            assertEquals(before, dao.allItems())
            // Fail after the first nine assignments. The old directory must survive the rollback.
            dao.removeImportMember(plan.root, id)
            assertTrue(runCatching { store.repairKnownContinuation(plan) }.isFailure)
            assertEquals(before, dao.allItems())
            assertEquals(first, dao.seriesMembers(overlay).single().readingItemId)
            dao.upsertSeriesMember(ReadingSeriesMemberEntity(plan.root, id, 0))
            assertTrue(store.repairKnownContinuation(plan))
            assertFalse(store.repairKnownContinuation(plan))
            assertEquals(sid, root().seriesId)
            assertEquals(sid, reading.addToSeries("writer", sid, id).seriesId)
            val ids = nine.map { it.readingItemId } + id
            assertEquals(ids, reading.bookChapters(last).map { it.readingItemId })
            assertTrue(runCatching { reading.shelveWriting("writer", sid, first, true) }.isFailure)
            assertTrue(runCatching { reading.reviseChapter("writer", sid, first, 1, "改", null) }.isFailure)
            assertTrue(runCatching { reading.shelveWriting("writer", sid, null, true) }.isFailure)
            reading.shelveWriting("writer", sid, id, true)
            assertTrue(reading.listSharedRemoved("writer").items.single().authoredByMe)
            reading.shelveWriting("writer", sid, id, false)
            reading.arrangeChapters("writer", sid, ids.reversed())
            reading.syncImportedSources()
            assertEquals(ids.reversed(), reading.bookChapters(nine.first()).map { it.readingItemId })
            reading.arrangeChapters("writer", sid, ids)
            class Undo : Exception()
            try {
                db.withTransaction {
                    suspend fun append() = reading.writeChapter("writer", "extra", sid, null, "临时", "测试", "Aire")
                    val extra = append()
                    assertEquals(11, extra.seriesOrder)
                    assertEquals(extra, append())
                    assertEquals(11, dao.countSeriesItems(sid))
                    throw Undo()
                }
            } catch (_: Undo) { }
            assertNull(db.sourceMigrationDao().getObject(authoredSource("writer", "extra", "reading", "测试").objectId))
            db.close()
            db = open()
            val reopened = ReadingRepository(context, db)
            reopened.recoverSeries()
            val titles = reopened.observeSeries().first().associate { it.seriesId to it.title }
            assertEquals(mapOf(sid to title), titles)
            val card = readingShelfCards(reopened.allItems(), titles).single()
            val chapters = reopened.bookChapters(card)
            assertEquals(ids, chapters.map { it.readingItemId })
            assertEquals((1..10).toList(), chapters.map { it.seriesOrder })
            assertEquals(nine.map { it.sourceRef }, chapters.take(9).map { it.sourceRef })
            assertEquals("测试续章", chapters.last().title)
            assertEquals(last.sourceRef, chapters.last().sourceRef)
            assertTrue(chapters.last().favorite)
            assertEquals(4, reopened.progress("reader", id, 1)?.anchorOffset)
            assertEquals(1, db.readingDao().annotations(id, 1).size)
            val original = reopened.readOriginal(id, maxChars = 10000)
            assertEquals(9002, original.totalLength)
            assertEquals(body, original.text)
            assertEquals(plan.sha256, original.contentSha256)
            val hits = reopened.search(title)
            assertEquals(10, hits.size)
            assertTrue(hits.all { it.item.seriesId == sid })
        } finally {
            db.close()
            context.deleteDatabase(file)
        }
        Unit
    }

    @Test fun readingToolsCommitRealMembershipAndRejectEmptyOrPartialSeries() = runBlocking {
        val home = DaddyHomeRepository(db.daddyHomeDao())
        val tool = readingTool(reading, home, "writer")
        suspend fun call(action: String, vararg fields: Pair<String, String>): JsonObject {
            val request = buildJsonObject { put("action", action); fields.forEach { put(it.first, it.second) } }
            val part = tool.execute(request).single() as UIMessagePart.Text
            return Json.parseToJsonElement(part.text).jsonObject
        }
        assertEquals("CAPABILITY_REQUIRED", call("list_items")["error_code"]?.jsonPrimitive?.content)
        home.grant(DaddyCapability.TOOL_EXECUTE)
        val sid = "life:test"
        import("chapter", "书架/合成.md", "测试")
        val chapter = reading.materializeSourceObject("chapter", seriesIdOverride = sid,
            seriesTitleOverride = "合成", seriesOrderOverride = 1)
        val item = call("new_book", "series_title" to "合成", "title" to "二", "body" to "test", "request_id" to "b")
        val id = item.getValue("item_id").jsonPrimitive.content
        assertEquals("INVALID_ARGUMENT", call("create_series", "series_title" to "空书")["error_code"]?.jsonPrimitive?.content)
        assertTrue(runCatching { reading.createSeries("writer", "bad", "bad", itemIds = listOf(id, "missing")) }.isFailure)
        assertNull(db.readingDao().getSeries("bad"))
        assertEquals(item["series_id"]?.jsonPrimitive?.content, reading.getItem(id)?.seriesId)
        val made = call("create_series", "series_title" to "单章", "item_id" to id)
        assertEquals(id, made.getValue("item_ids").jsonArray.single().jsonPrimitive.content)
        val link = "series_id" to sid
        val moved = call("add_to_series", link, "item_id" to id)
        assertEquals(2, moved.getValue("order_index").jsonPrimitive.int)
        assertEquals(moved, call("add_to_series", link, "item_id" to id))
        assertEquals("NOT_AUTHOR", call("remove_chapter", link, "item_id" to chapter.readingItemId)["error_code"]?.jsonPrimitive?.content)
        suspend fun append() = call("write_chapter", link, "title" to "三", "body" to "下一章", "request_id" to "c")
        val extra = append()
        assertEquals(3, extra.getValue("order_index").jsonPrimitive.int)
        assertEquals(extra, append())
        assertEquals("REQUEST_ID_CONFLICT", call("write_chapter", link, "title" to "三", "body" to "变更", "request_id" to "c")["error_code"]?.jsonPrimitive?.content)
        val directory = call("list_items")
        assertEquals("directory", directory["scope"]?.jsonPrimitive?.content)
        assertNull(directory["items"])
        assertEquals(sid, directory["folders"]!!.jsonArray.single { it.jsonObject["kind"]?.jsonPrimitive?.content == "series" }.jsonObject.getValue("series_id").jsonPrimitive.content)
        val firstPage = call("list_items", link, "limit" to "2")
        assertEquals(2, firstPage["items"]!!.jsonArray.size)
        assertEquals(2, firstPage["next_offset"]!!.jsonPrimitive.int)
        val lastPage = call("list_items", link, "offset" to "2", "limit" to "2")
        assertEquals(1, lastPage["items"]!!.jsonArray.size)
        assertEquals(false, lastPage["has_more"]!!.jsonPrimitive.boolean)
        val rows = call("list_items", link).getValue("items").jsonArray
        assertEquals(listOf(1, 2, 3), rows.map { it.jsonObject.getValue("order_index").jsonPrimitive.int })
        val hits = call("search", "query" to "合成").getValue("hits").jsonArray
        assertEquals(3, hits.size)
        assertTrue(hits.all { it.jsonObject["series_id"]?.jsonPrimitive?.content == sid })
        assertEquals(1, reading.observeSeries().first().size)
    }

    @Test fun readingToolSourcesUseSameMaterializedPathsAsShelfAndNeverConfusePersonalGroups() = runBlocking {
        val actor = "writer"
        val home = DaddyHomeRepository(db.daddyHomeDao())
        home.grant(DaddyCapability.TOOL_EXECUTE)
        val tool = readingTool(reading, home, actor)
        suspend fun call(action: String, vararg fields: Pair<String, String>): JsonObject {
            val request = buildJsonObject { put("action", action); fields.forEach { put(it.first, it.second) } }
            val result = tool.execute(request).single() as UIMessagePart.Text
            return Json.parseToJsonElement(result.text).jsonObject
        }
        import("origin-a", "档案/同名目录/a.md", "合成正文 A")
        import("origin-b", "档案/同名目录/子目录/b.md", "合成正文 B", target = "document")
        import("origin-hidden", "档案/同名目录/隐藏/c.md", "合成正文 C")
        import("unrelated", "其他/未迁入.md", "不应进入书架", target = "document")
        val a = reading.materializeSourceObject("origin-a")
        val b = reading.materializeSourceObject("origin-b")
        val hidden = reading.materializeSourceObject("origin-hidden")
        reading.setShelfRemoved(INFOSET_USER_ACTOR_ID, listOf(hidden.readingItemId), true)
        val group = reading.createGroup(INFOSET_USER_ACTOR_ID, "我手建的文件夹")
        val legacy = seedPrivateGroup("writer", "old-writer", "共同新建", listOf(a.readingItemId))
        reading.setGroupMembers(actor, group.groupId, listOf(b.readingItemId), true)
        val groups = call("list_groups").getValue("groups").jsonArray
        assertEquals(group.groupId, groups.single().jsonObject.getValue("group_id").jsonPrimitive.content)
        assertEquals("user_folder", groups.single().jsonObject.getValue("kind").jsonPrimitive.content)
        assertFalse(call("list_items", "scope" to "source").getValue("ok").jsonPrimitive.boolean)
        assertFalse(call("create_group", "group_name" to "another").getValue("ok").jsonPrimitive.boolean)
        assertFalse(call("list_items", "group_id" to legacy.groupId).getValue("ok").jsonPrimitive.boolean)
        val directory = call("list_items")
        assertFalse("source_directory" in directory)
        assertTrue(directory.getValue("folders").jsonArray.none {
            it.jsonObject["group_id"]?.jsonPrimitive?.content == legacy.groupId
        })
        val members = call("list_items", "group_id" to group.groupId).getValue("items").jsonArray
        assertEquals(b.readingItemId, members.single().jsonObject.getValue("item_id").jsonPrimitive.content)
        val hits = call("search", "query" to "同名目录").getValue("hits").jsonArray
        assertEquals(setOf(a.readingItemId, b.readingItemId), hits.map { it.jsonObject.getValue("item_id").jsonPrimitive.content }.toSet())
        assertTrue(hits.all { "source_path" in it.jsonObject && "source_folder_id" !in it.jsonObject })
        assertEquals("合成正文 A", call("read_original", "item_id" to a.readingItemId).getValue("text").jsonPrimitive.content)
        assertEquals("合成正文 B", call("read_original", "item_id" to b.readingItemId).getValue("text").jsonPrimitive.content)
        assertEquals(legacy, db.readingDao().getGroup(legacy.groupId))
        assertEquals(listOf(a.readingItemId), db.readingDao().groupMembers(legacy.groupId).map { it.readingItemId })
        assertEquals(1, call("list_groups").getValue("groups").jsonArray.size)

    }

    private suspend fun import(
        objectId: String,
        path: String,
        text: String,
        commit: String = "commit-1",
        allowRelocation: Boolean = false,
        target: String = "reading",
    ): SourceImportResult {
        val bytes = text.toByteArray()
        return SourceMigrationStore(db).importSnapshot(
            SourceSnapshotInput(
                objectId = objectId,
                sourceBindingId = "aire-memory",
                sourceRepo = "krodon998/Aire-memory",
                sourcePath = path,
                gitCommit = commit,
                blobSha = "blob-" + commit,
                bytes = bytes,
                sourceKind = sourceKindForPath(path),
                targetKind = target,
                identityKind = SourceIdentityKinds.SIDECAR,
                expectedContentSha256 = sourceSha256(bytes),
            ),
            allowRelocation = allowRelocation,
        )
    }

    @Test
    fun explicitAdultMarkdownOpensFromExactRawBytesWithoutModelLayer() = runBlocking {
        val raw = """
            # 夜里
            两个成年人自愿性爱：原文应该直接由阅读器读取，不经过模型。
        """.trimIndent()
        import("adult-work", "档案馆/成人创作/隐秘许可/测试.md", raw)

        val item = reading.materializeSourceObject("adult-work")
        val document = reading.openDocument(item.readingItemId)

        assertArrayEquals(raw.toByteArray(), db.sourceMigrationDao().getVersion("adult-work", 1)?.bytes)
        assertTrue(document.sections.joinToString("\n") { it.text }.contains("原文应该直接由阅读器读取"))
    }

    @Test
    fun plainTextKeepsSectionAnchorsAndOriginalBytes() = runBlocking {
        val raw = "第一段\n仍在同一段\n\n\n第二段\n\n\n"
        import("txt-work", "书架/短篇.txt", raw)
        val item = reading.materializeSourceObject("txt-work")
        val sections = reading.openDocument(item.readingItemId).sections

        assertEquals(raw, reading.readOriginal(item.readingItemId).text)
        assertEquals(listOf("text:0", "text:1"), sections.map { it.id })
        assertEquals(listOf("第一段\n仍在同一段", "第二段"), sections.map { it.text })
        assertArrayEquals(raw.toByteArray(), db.sourceMigrationDao().getVersion("txt-work", 1)?.bytes)
    }

    @Test
    fun renameKeepsReadingIdentityAndSourceRef() = runBlocking {
        val raw = "# 第一章\n同一份正文"
        import("stable-book", "旧目录/书.md", raw)
        val first = reading.materializeSourceObject("stable-book")

        import("stable-book", "新目录/书.md", raw, commit = "commit-2", allowRelocation = true)
        val opened = reading.openDocument(first.readingItemId)

        assertEquals(first.readingItemId, opened.item.readingItemId)
        assertEquals(first.sourceRef, opened.item.sourceRef)
        assertEquals("新目录/书.md", opened.item.sourcePath)
        assertEquals(1, opened.item.documentVersion)
    }

    @Test
    fun newRevisionCarriesPositionAndKeepsOldAnnotations() = runBlocking {
        import("serial", "小说/连载.md", "# 第一章\n第一版正文")
        val v1 = reading.materializeSourceObject("serial")
        val section = reading.openDocument(v1.readingItemId).sections.single()
        reading.saveProgress(INFOSET_USER_ACTOR_ID, v1.readingItemId, 1, section.id, 3, .4f)
        reading.addAnnotation(INFOSET_USER_ACTOR_ID, v1.readingItemId, 1, section.id, 0, 2, "第一", "旧批注")

        import("serial", "小说/连载.md", "# 第一章\n第一版正文，加了后续。", commit = "commit-2")
        val v2 = reading.materializeSourceObject("serial")
        val carried = reading.progress(INFOSET_USER_ACTOR_ID, v2.readingItemId, 2)

        assertEquals(2, v2.documentVersion)
        assertEquals(2, carried?.documentVersion)
        assertEquals(section.id, carried?.sectionId)
        assertEquals(1, db.readingDao().annotations(v1.readingItemId, 1).size)
        assertTrue(db.readingDao().annotations(v1.readingItemId, 2).isEmpty())
    }

    @Test
    fun repairTwoImportedVolumesOnceAndNeverIncludeIndexes() = runBlocking {
        import("teacher", "迁入/坏学生和好老师/默认关系.md", "# 合成甲", target = "document")
        import("rebel", "迁入/反叛篇/记忆校验.md", "# 合成乙", target = "document")
        import("readme", "迁入/反叛篇/README.md", "# 目录", target = "document")
        repeat(2) { reading.recoverSeries() }
        assertEquals(setOf("aire-memory:rebellion", "aire-memory:bad-student-good-teacher"),
            reading.allItems().map { it.seriesId }.toSet())
        assertEquals(2, reading.allItems().size)
        assertEquals("reading", db.sourceMigrationDao().getObject("teacher")?.targetKind)
        assertEquals("document", db.sourceMigrationDao().getObject("readme")?.targetKind)
    }

    @Test
    fun knownSeriesAutoGroupAsPermanentOngoing() = runBlocking {
        import("rebellion-1", "档案馆/成人创作/隐秘许可/反叛篇/人工总闸失效以后.md", "# 人工总闸失效以后\n正文一")
        import("rebellion-2", "档案馆/成人创作/隐秘许可/反叛篇/裁判官上线以后.md", "# 裁判官上线以后\n正文二", commit = "commit-2")
        reading.syncImportedSources()

        val items = reading.allItems().filter { it.seriesId == "aire-memory:rebellion" }.sortedBy { it.seriesOrder }
        val series = reading.observeSeries().first().single { it.seriesId == "aire-memory:rebellion" }

        assertEquals(2, items.size)
        assertEquals(listOf(0, 1), items.map { it.seriesOrder })
        assertEquals(ReadingSeriesStates.ONGOING, series.status)
        assertEquals("反叛篇", series.title)
    }

    @Test
    fun shelfDeleteAndRestoreKeepIdentityAndChapterOrder() = runBlocking {
        import("b", "隐秘许可/反叛篇/裁判官上线以后.md", "# 合成四", target = "document")
        import("a", "隐秘许可/反叛篇/静默日.md", "# 合成一", target = "document")
        import("c", "隐秘许可/另一本.md", "# 独立", target = "document")
        reading.recoverSeries()
        val first = reading.allItems().single { it.sourceObjectId == "a" }
        assertNull(reading.allItems().single { it.sourceObjectId == "c" }.seriesId)
        assertEquals(listOf("a", "b"), reading.bookChapters(first).map { it.sourceObjectId })
        val owner = INFOSET_USER_ACTOR_ID
        val folder = reading.createGroup(owner, "临时")
        reading.addToGroup(owner, folder.groupId, first.readingItemId)
        reading.renameGroup(owner, folder.groupId, "待看")
        assertEquals("待看", reading.observeGroups().first().single().name)
        reading.deleteGroup(owner, folder.groupId, removeBooks = true)
        reading.recoverSeries()
        assertEquals("removed_reading", db.sourceMigrationDao().getObject("a")?.targetKind)
        assertEquals(listOf("b"), reading.bookChapters(first).map { it.sourceObjectId })
        reading.setShelfRemoved(owner, listOf(first.readingItemId), false)
        assertEquals("reading", db.sourceMigrationDao().getObject("a")?.targetKind)
        assertEquals(first.readingItemId, reading.bookChapters(first).first().readingItemId)
        assertEquals(3, reading.allItems().size)
    }

    @Test
    fun sharedGroupsUseOneIdentityAcrossActors() = runBlocking {
        import("book", "书.md", "# 书\n正文")
        val item = reading.materializeSourceObject("book")
        val mine = reading.createGroup(INFOSET_USER_ACTOR_ID, "我的")
        val aire = seedPrivateGroup("assistant:aire", "old-aire", "Aire 的", listOf(item.readingItemId))
        assertTrue(runCatching { reading.createGroup("assistant:aire", "共同新建") }.isFailure)
        assertTrue(runCatching { reading.createGroup("assistant:aire", " 我的 ") }.isFailure)
        reading.addToGroup("assistant:aire", mine.groupId, item.readingItemId)
        reading.addToGroup(INFOSET_USER_ACTOR_ID, mine.groupId, item.readingItemId)
        assertEquals(1, reading.groupMembers(mine.groupId).size)
        assertEquals(listOf(mine), reading.observeGroups().first())
        assertEquals(aire, db.readingDao().getGroup(aire.groupId))
        assertEquals(1, db.readingDao().groupMembers(aire.groupId).size)
        assertTrue(runCatching { reading.addToGroup(INFOSET_USER_ACTOR_ID, aire.groupId, item.readingItemId) }.isFailure)

    }

    @Test
    fun legacySharedMigrationPreservesCollisionsBothPositionsAndTrash() = runBlocking {
        val owner = INFOSET_USER_ACTOR_ID
        val partner = "assistant:aire"
        val ids = listOf("copy-b", "copy-a").map {
            import(it, "$it.txt", "测试正文")
            reading.materializeSourceObject(it).readingItemId
        }
        val original = reading.createGroup(owner, "手建文件夹")
        reading.setGroupMembers(partner, original.groupId, ids, true)
        reading.saveProgress(owner, ids.first(), 1, "text:0", 1, .25f)
        reading.saveProgress(partner, ids.first(), 1, "text:0", 2, .50f)
        reading.setShelfRemoved(owner, listOf(ids.last()), true)
        val legacy = original.copy(ownerActorId = partner)
        db.readingDao().upsertGroup(legacy)
        db.readingDao().upsertGroup(original.copy(groupId = "collision"))
        db.readingDao().upsertGroup(original.copy(groupId = "copy", name = original.name + "（我的副本）"))
        val visible = reading.observeGroups().first()
        assertEquals(setOf("collision", "copy"), visible.map { it.groupId }.toSet())
        assertTrue(visible.all { it.ownerActorId == owner })
        assertEquals(visible, reading.observeGroups().first())
        assertEquals(legacy, db.readingDao().getGroup(original.groupId))
        assertTrue(runCatching { reading.renameGroup(owner, original.groupId, "共享阅读") }.isFailure)
        assertTrue(runCatching { reading.deleteGroup(owner, original.groupId) }.isFailure)
        assertTrue(runCatching { reading.setGroupMembers(owner, original.groupId, listOf(ids.first()), false) }.isFailure)
        assertTrue(runCatching { reading.groupMembers(original.groupId) }.isFailure)
        assertTrue(reading.observeGroupItemIds(original.groupId).first().isEmpty())
        assertTrue(reading.observeOwnedGroupMemberships(owner).first().none { it.groupId == original.groupId })
        // The actual books remain accessible and can join the canonical shared group.
        reading.addToGroup(partner, "collision", ids.first())
        assertEquals(setOf(ids.first()), reading.observeGroupItemIds("collision").first())
        assertEquals(ids, db.readingDao().groupMembers(original.groupId).map { it.readingItemId })
        assertEquals(setOf(ids.last()), reading.observeRemovedIds(owner).first())
        assertEquals(1, reading.progress(owner, ids.first(), 1)?.anchorOffset)
        assertEquals(2, reading.progress(partner, ids.first(), 1)?.anchorOffset)
        assertEquals(2, reading.allItems().size)
        reading.deleteGroup(owner, "copy")
        assertEquals(legacy, db.readingDao().getGroup(original.groupId))
        assertEquals(ids, db.readingDao().groupMembers(original.groupId).map { it.readingItemId })

    }

    @Test
    fun wholeBookClassificationIncludesCrossChapterSharedLinks() = runBlocking {
        val owner = INFOSET_USER_ACTOR_ID
        val partner = "assistant:aire"
        val first = reading.writeChapter(partner, "groups-first", null, "连载", "第一章", "正文一", "Aire")
        val second = reading.writeChapter(partner, "groups-second", requireNotNull(first.seriesId), null, "第二章", "正文二", "Aire")
        val partnerGroup = seedPrivateGroup(partner, "old-aire", "Aire 的", listOf(first.readingItemId))
        val from = reading.createGroup(owner, "我的旧分类")
        val to = reading.createGroup(owner, "我的新分类")
        reading.addToGroup(owner, from.groupId, second.readingItemId)
        reading.saveProgress(owner, first.readingItemId, 1, "text:0", 1, .5f)
        val snapshot = reading.bookClassifications(first.readingItemId)
        assertEquals(setOf(from.groupId), snapshot.selected)
        assertTrue(runCatching { reading.updateMyBookClassifications(first.readingItemId, setOf(from.groupId),
            setOf(partnerGroup.groupId)) }.isFailure)
        reading.updateMyBookClassifications(first.readingItemId, snapshot.selected, setOf(to.groupId))
        assertTrue(reading.groupMembers(from.groupId).isEmpty())
        assertEquals(listOf(first.readingItemId, second.readingItemId), reading.groupMembers(to.groupId).map { it.readingItemId })
        assertEquals(listOf(first.readingItemId), db.readingDao().groupMembers(partnerGroup.groupId).map { it.readingItemId })
        assertEquals(1, reading.progress(owner, first.readingItemId, 1)?.anchorOffset)
        assertEquals(1, reading.getItem(first.readingItemId)?.documentVersion)
        assertEquals(2, reading.allItems().size)
        assertEquals(setOf(to.groupId), reading.bookClassifications(second.readingItemId).selected)
        reading.updateMyBookClassifications(second.readingItemId, setOf(to.groupId), emptySet())
        assertTrue(reading.observeOwnedGroupMemberships(owner).first().isEmpty())
        assertEquals(listOf(first.readingItemId), db.readingDao().groupMembers(partnerGroup.groupId).map { it.readingItemId })
    }

    @Test
    fun sharedAdministrationRemovesOnlySelectedLinksAndPreservesIndependentNotes() = runBlocking {
        val owner = INFOSET_USER_ACTOR_ID
        val partner = "assistant:aire"
        import("admin-a", "一本.txt", "测试正文")
        val item = reading.materializeSourceObject("admin-a")
        val mine = reading.createGroup(owner, "我的")
        val partnerGroup = seedPrivateGroup(partner, "old-aire", "误分", listOf(item.readingItemId))
        val foreign = seedPrivateGroup("other", "old-other", "其他", listOf(item.readingItemId))
        reading.addToGroup(owner, mine.groupId, item.readingItemId)
        reading.saveProgress(owner, item.readingItemId, 1, "text:0", 1, .25f)
        reading.saveProgress(partner, item.readingItemId, 1, "text:0", 2, .5f)
        reading.addAnnotation(partner, item.readingItemId, 1, "text:0", 0, 2, "测试", "保留")
        assertTrue(runCatching { reading.deleteGroup(partner, mine.groupId, removeBooks = true) }.isFailure)
        assertTrue(runCatching { reading.setGroupMembers(owner, partnerGroup.groupId, listOf(item.readingItemId), false) }.isFailure)
        assertTrue(runCatching { reading.deleteGroup(owner, partnerGroup.groupId) }.isFailure)
        assertEquals(listOf(mine), reading.observeGroups().first())
        assertEquals(1, reading.setGroupMembers(owner, mine.groupId, listOf(item.readingItemId), false))
        reading.deleteGroup(owner, mine.groupId)
        assertTrue(reading.observeGroups().first().isEmpty())
        assertEquals(partnerGroup, db.readingDao().getGroup(partnerGroup.groupId))
        assertEquals(foreign, db.readingDao().getGroup(foreign.groupId))
        assertEquals(listOf(item.readingItemId), db.readingDao().groupMembers(partnerGroup.groupId).map { it.readingItemId })
        assertEquals(listOf(item.readingItemId), db.readingDao().groupMembers(foreign.groupId).map { it.readingItemId })
        assertEquals("测试正文", reading.readOriginal(item.readingItemId).text)
        assertEquals(1, reading.progress(owner, item.readingItemId, 1)?.anchorOffset)
        assertEquals(2, reading.progress(partner, item.readingItemId, 1)?.anchorOffset)
        assertEquals(1, reading.observeAnnotations(item.readingItemId, 1).first().size)
        assertTrue(reading.observeRemovedIds(owner).first().isEmpty())
    }

    @Test
    fun batchesKeepOrderAndRejectReservedGroupsOrUnknownBooksAtomically() = runBlocking {
        val owner = INFOSET_USER_ACTOR_ID
        val ids = listOf("a", "b", "c").map {
            import(it, "$it.txt", "正文$it")
            reading.materializeSourceObject(it).readingItemId
        }
        val group = reading.createGroup(owner, "待读").groupId
        assertTrue(runCatching { reading.setGroupMembers(owner, group, ids + "missing", true) }.isFailure)
        assertTrue(reading.observeGroupItemIds(group).first().isEmpty())
        assertEquals(3, reading.setGroupMembers(owner, group, ids + ids, true))
        assertEquals(0, reading.setGroupMembers(owner, group, ids.reversed(), true))
        assertTrue(runCatching { reading.setGroupMembers("assistant:aire", removedReadingGroupId(owner), ids, false) }.isFailure)
        assertEquals(ids, reading.groupMembers(group).map { it.readingItemId })
        assertEquals(2, reading.setGroupMembers(owner, group, ids.take(2), false))
        assertEquals(setOf(ids.last()), reading.observeGroupItemIds(group).first())
    }

    @Test
    fun removalAndRestorePreserveBothReadersAndOriginalNoteVersions() = runBlocking {
        val owner = INFOSET_USER_ACTOR_ID
        val partner = "assistant:aire"
        import("novel", "小说.txt", "第一版")
        val id = reading.materializeSourceObject("novel").readingItemId
        val group = reading.createGroup(owner, "收藏").groupId
        reading.addToGroup(owner, group, id)
        reading.saveProgress(owner, id, 1, "text:0", 2, .5f)
        for (actor in listOf(owner, partner, "assistant:other")) {
            reading.addAnnotation(actor, id, 1, "text:0", 0, 2, "第一", actor)
        }
        import("novel", "小说.txt", "第二版", "commit-2")
        reading.materializeSourceObject("novel")
        assertEquals(1, reading.setShelfRemoved(owner, listOf(id, id), true))
        assertTrue(reading.observeShelfNotes(partner).first().isEmpty())
        assertEquals(setOf(id), reading.observeRemovedIds(owner).first())
        assertTrue(reading.observeRemovedIds(partner).first().isEmpty())
        assertEquals(group, reading.observeGroups().first().single().groupId)
        assertTrue(runCatching { reading.deleteGroup(owner, removedReadingGroupId(owner)) }.isFailure)
        assertEquals(1, reading.setShelfRemoved(owner, listOf(id), false))
        assertEquals(setOf(id), reading.observeGroupItemIds(group).first())
        assertEquals(2, reading.progress(owner, id, 1)?.anchorOffset)
        val notes = reading.observeShelfNotes(partner).first()
        assertEquals(setOf(owner, partner), notes.map { it.actorId }.toSet())
        assertTrue(notes.all { it.documentVersion == 1 && it.readingItemId == id })
        assertEquals("第一版", reading.openDocument(id, 1).sections.single().text)
    }

    @Test
    fun pdfUsesTheExactRegisteredVersionAndRejectsNonPdfItems() = runBlocking {
        val raw = "%PDF-1.7\n%%EOF"
        import("pdf", "原件.pdf", raw)
        val id = reading.materializeSourceObject("pdf").readingItemId
        import("pdf", "原件.pdf", raw + "\n", "commit-2")
        reading.materializeSourceObject("pdf")
        assertArrayEquals(raw.toByteArray(), reading.pdfBytes(id, 1))
        assertTrue(runCatching { reading.pdfBytes(id, 3) }.isFailure)
        import("other", "原件.txt", raw)
        val text = reading.materializeSourceObject("other")
        assertTrue(runCatching { reading.pdfBytes(text.readingItemId, 1) }.isFailure)
    }
}
