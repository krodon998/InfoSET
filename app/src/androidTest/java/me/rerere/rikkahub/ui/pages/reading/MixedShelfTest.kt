package me.rerere.rikkahub.ui.pages.reading

import me.rerere.rikkahub.ui.software.atlasBefore
import me.rerere.rikkahub.ui.software.captureJourneyWindow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNotEquals
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.SourceIdentityKinds
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MixedShelfTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shelfUsesOneSharedMovingLensAndKeepsTabNavigation() {
        compose.setContent {
            SoftwareVisualHost {
                var notes by remember { mutableStateOf(false) }
                ShelfDock(
                    modifier = Modifier, lens = Modifier, notes = notes, edit = false,
                    count = 0, tray = false, quiet = true,
                    home = { notes = false }, journal = { notes = true }, settings = {},
                    group = {}, remove = {}, purge = {},
                )
            }
        }
        compose.onAllNodesWithTag("reading.dock.lens").assertCountEquals(1)
        compose.onNodeWithTag("reading.dock.Library").assertIsSelected()
        compose.onNodeWithTag("reading.dock.Journal").performClick()
        compose.onNodeWithTag("reading.dock.Journal").assertIsSelected()
        compose.onAllNodesWithTag("reading.dock.lens").assertCountEquals(1)
    }

    /** Run once normally, or run seed / reopen in separate instrumentation processes. */
    @Test fun oneCardOpensTenChapters() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val phase = InstrumentationRegistry.getArguments().getString("shelfPhase")
        val file = "test-mixed-shelf-only.db"
        if (phase != "reopen") context.deleteDatabase(file)
        val db = Room.databaseBuilder(context, AppDatabase::class.java, file).build()
        val books = ReadingRepository(context, db)
        val sid = "life:fixture"
        val title = "测试连载"
        val text = "🌙" + "字".repeat(9000)
        val id = readingItemIdForSource(authoredSource("writer", "root", "reading", text).objectId)
        if (phase != "reopen") runBlocking {
            for (i in 1..9) {
                val data = "# 合成章节 $i".toByteArray()
                SourceMigrationStore(db).importSnapshot(SourceSnapshotInput(
                    "page$i", "test", "test/repo", "book/$i.md", "v1", "blob$i", data,
                    "markdown", "reading", SourceIdentityKinds.SIDECAR, sourceSha256(data),
                ))
                books.materializeSourceObject("page$i", seriesIdOverride = sid, seriesTitleOverride = title,
                    seriesOrderOverride = i)
            }
            val group = books.createGroup(INFOSET_USER_ACTOR_ID, "测试分类")
            books.addToGroup(INFOSET_USER_ACTOR_ID, group.groupId, "reading:page1")
            books.setFavorite("reading:page1", true)
            books.writeChapter("writer", "root", null, title, "合成续章", text, "Aire")
            books.addToSeries("writer", sid, id)
        }
        if (phase == "seed") {
            db.close()
            return
        }
        var opened: String? = null
        compose.setContent {
            DisposableEffect(db) {
                onDispose { db.close(); context.deleteDatabase(file) }
            }
            SoftwareVisualHost {
                ShelfScene(books, "writer", remember { SnackbarHostState() },
                    { item, _, _, _ -> opened = item }, {}, {}, Modifier, Modifier, {})
            }
        }
        fun waitFor(match: SemanticsMatcher) {
            compose.waitUntil(15_000) { compose.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        }
        compose.onNodeWithTag("reading.dock.Settings").performClick()
        waitFor(hasTestTag("reading.settings"))
        compose.onNodeWithTag("reading.dock.lens").assertIsDisplayed()
        compose.onNodeWithTag("reading.dock.Settings").assertIsSelected()
        compose.onNodeWithTag("reading.dock.Journal").performClick()
        waitFor(hasText("见闻"))
        compose.onNodeWithTag("reading.dock.Library").performClick()
        val card = hasTestTag("reading.book.reading:page1")
        waitFor(card)
        val cards = SemanticsMatcher("book card") {
            it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("reading.book.")
        }
        compose.onAllNodes(cards).assertCountEquals(1)
        compose.onNodeWithText(if (baseline1246) "我的未分组" else "未分组").performClick()
        compose.waitUntil(15_000) { compose.onAllNodes(cards).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("收藏").performClick()
        waitFor(card)
        compose.onAllNodes(cards).assertCountEquals(1)
        compose.onNode(card).assertIsDisplayed().performClick()
        val detail = hasTestTag("reading.detail.reading:page1")
        waitFor(hasText("第 1 章") and hasAnyAncestor(detail))
        val list = hasScrollToIndexAction() and hasAnyAncestor(detail)
        compose.onNode(list).performScrollToKey(id)
        compose.onNode(hasText("第 10 章") and hasText("合成续章")).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(id, opened) }
        runBlocking {
            val original = books.readOriginal(id, maxChars = 10000)
            assertEquals(9002, original.totalLength)
            assertEquals(sourceSha256(text.toByteArray()), original.contentSha256)
            assertEquals(text, original.text)
            assertEquals((1..10).toList(), books.seriesMembers(sid).map { it.orderIndex })
            assertEquals(List(10) { sid }, books.search(title).map { it.item.seriesId })
        }
    }

    private val baseline1246 get() = androidx.test.platform.app.InstrumentationRegistry.getArguments().let {
        it.getString("atlasVariant") == "before" && it.getString("atlasFollowup") != "1" && it.getString("atlas1249") != "1"
    }
    private val followup get() = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("atlasFollowup") == "1"
    private val followupAfter get() = followup && androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("atlasVariant") != "before"
    private val before1249 get() = InstrumentationRegistry.getArguments().getString("atlas1249") == "1" &&
        InstrumentationRegistry.getArguments().getString("atlasVariant") == "before"
    private val legacyComparison get() = baseline1246 || before1249 ||
        (followup && InstrumentationRegistry.getArguments().getString("atlasVariant") == "before")

    @Test fun longPressOwnAndPartnerFoldersUsesTheirRealPermissions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val books = ReadingRepository(context, db)
        val owner = INFOSET_USER_ACTOR_ID
        val partner = "writer"
        val book = runBlocking { books.writeChapter(partner, "group-fixture", null, "一本书", "第一章", "正文", "Aire") }
        val mine = runBlocking { books.createGroup(owner, "自己的分类") }
        val other = runBlocking {
            books.saveProgress(partner, book.readingItemId, 1, "text:0", 1, .5f)
            if (legacyComparison) {
                books.createGroup(partner, if (followup || before1249) "共同新建" else "伙伴分类").also {
                    books.addToGroup(partner, it.groupId, book.readingItemId)
                }
            } else {
                assertTrue(runCatching { books.createGroup(partner, "共同新建") }.isFailure)
                mine.copy(groupId = "actor-private", ownerActorId = partner, name = "旧私人文件夹").also {
                    db.readingDao().upsertGroup(it)
                    db.readingDao().upsertGroupMembership(
                        me.rerere.rikkahub.data.db.entity.ReadingGroupMembershipEntity(it.groupId, book.readingItemId, 0))
                }
            }
        }
        val userBook = if (!legacyComparison || before1249) runBlocking {
            val data = "隐的合成测试书正文".toByteArray()
            SourceMigrationStore(db).importSnapshot(SourceSnapshotInput(
                "local-legacy-source", "test", "test/repo", "档案/来源文件夹/我的书.md", "v1", "blob",
                data, "markdown", "reading", SourceIdentityKinds.SIDECAR, sourceSha256(data)))
            books.materializeSourceObject("local-legacy-source")
        } else null
        val privateLegacy = if (legacyComparison && (followup || before1249)) runBlocking {
            val old = other.copy(groupId = "legacy-private", ownerActorId = partner, name = "旧私人文件夹")
            db.readingDao().upsertGroup(old)
            db.readingDao().upsertGroupMembership(db.readingDao().groupMembers(other.groupId).single().copy(groupId = old.groupId))
            old
        } else null
        compose.setContent {
            DisposableEffect(db) { onDispose { db.close() } }
            SoftwareVisualHost {
                ShelfScene(books, partner, remember { SnackbarHostState() },
                    { _, _, _, _ -> }, {}, {}, Modifier, Modifier, {})
            }
        }
        fun waitFor(match: SemanticsMatcher) {
            compose.waitUntil(15_000) { compose.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        }
        // Compose UI test geometry helpers can read transformed LayoutCoordinates on the
        // instrumentation thread (notably performScrollTo before dispatching ScrollBy).
        // Keep all live layout reads and scroll semantics on main. Real pointer down/up
        // below still exercises the production combinedClickable long-press recognizer.
        fun visible(node: SemanticsNodeInteraction) {
            val target = node.fetchSemanticsNode()
            compose.runOnIdle {
                val bounds = target.boundsInWindow
                assertTrue("Expected a laid-out visible target", bounds.width > 0f && bounds.height > 0f)
            }
        }
        fun click(node: SemanticsNodeInteraction) {
            visible(node)
            node.performSemanticsAction(SemanticsActions.OnClick)
        }
        fun scrollToAction(node: SemanticsNodeInteraction, capture: String? = null) {
            val target = node.fetchSemanticsNode()
            compose.runOnIdle {
                val parent = generateSequence(target.parent) { it.parent }
                    .first { it.config.contains(SemanticsActions.ScrollBy) }
                val viewport = parent.boundsInRoot
                val start = target.positionInRoot.x
                val end = start + target.size.width
                val delta = when {
                    start < viewport.left -> start - viewport.left
                    end > viewport.right -> end - viewport.right
                    else -> 0f
                }
                if (delta != 0f) {
                    assertTrue(parent.config[SemanticsActions.ScrollBy].action!!.invoke(delta, 0f))
                }
            }
            compose.waitForIdle()
            if (capture != null) captureJourneyWindow(capture)
            click(node)
        }
        fun longPress(node: SemanticsNodeInteraction) {
            val target = node.fetchSemanticsNode()
            val center = compose.runOnIdle {
                val bounds = target.boundsInWindow
                assertTrue(bounds.width > 0f && bounds.height > 0f)
                // Convert the clipped window rect to the screen (including status bar/window offset).
                bounds.center + target.positionOnScreen - target.positionInWindow
            }
            val inst = InstrumentationRegistry.getInstrumentation()
            val automation = inst.uiAutomation
            // createComposeRule uses a test-host window. Android 15's
            // Instrumentation.sendPointerSync targets only the caller's UID,
            // which is not necessarily the active test host in an entire shard.
            // Wait for the actual fixture package and bounds, then dispatch a
            // genuine touchscreen gesture through UiAutomation (not a semantics shortcut).
            val owners = setOf(inst.targetContext.packageName, inst.context.packageName)
            compose.waitUntil(15_000) {
                val active = automation.rootInActiveWindow ?: return@waitUntil false
                val bounds = android.graphics.Rect()
                try {
                    active.getBoundsInScreen(bounds)
                    active.packageName?.toString() in owners &&
                        bounds.contains(center.x.toInt(), center.y.toInt())
                } finally {
                    active.recycle()
                }
            }
            val down = SystemClock.uptimeMillis()
            fun send(action: Int) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, center.x, center.y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try {
                    assertTrue("Real shelf input rejected by the fixture window", automation.injectInputEvent(event, true))
                } finally { event.recycle() }
            }
            send(MotionEvent.ACTION_DOWN)
            try {
                val holdMillis = ViewConfiguration.getLongPressTimeout().toLong() + 100L
                compose.mainClock.advanceTimeBy(holdMillis)
                SystemClock.sleep(holdMillis)
            } finally {
                send(MotionEvent.ACTION_UP)
            }
            compose.waitForIdle()
        }
        waitFor(hasContentDescription("展开分组"))
        click(compose.onNodeWithContentDescription("展开分组"))
        waitFor(hasTestTag("reading.group." + mine.groupId))
        if (!legacyComparison) {
            // Prove actual historical actor groups/source paths remain stored but are
            // not another editable classification or entry point on the user's shelf.
            compose.onNodeWithTag("reading.group." + other.groupId).assertDoesNotExist()
            compose.onNodeWithText("旧私人文件夹").assertDoesNotExist()
            compose.onNodeWithText("共同新建").assertDoesNotExist()
            compose.onNodeWithText("来源文件夹").assertDoesNotExist()
            compose.onNodeWithTag("reading.source.directory").assertDoesNotExist()
            compose.onNodeWithText("整理伙伴分类").assertDoesNotExist()
            val bookCard = hasTestTag("reading.book." + book.readingItemId)
            val ownCard = hasTestTag("reading.book." + requireNotNull(userBook).readingItemId)
            waitFor(bookCard)
            waitFor(ownCard)
            captureJourneyWindow("dot-life-13-shelf-own-groups.png")
            longPress(compose.onNodeWithTag("reading.group." + mine.groupId))
            visible(compose.onNodeWithText("编辑分类"))
            captureJourneyWindow("dot-life-12-shelf-group-menu.png")
            captureJourneyWindow("dot-life-14-shelf-partner-group.png")
            click(compose.onNodeWithText("取消"))
            longPress(compose.onNode(bookCard))
            click(compose.onNodeWithContentDescription("归类"))
            compose.onNodeWithText("移出 旧私人文件夹").assertDoesNotExist()
            scrollToAction(compose.onNodeWithText("加入 自己的分类"), "dot-life-13-shelf-classify.png")
            waitFor(hasTestTag("reading.group." + mine.groupId) and isSelected())
            waitFor(bookCard)
            runBlocking {
                assertEquals(listOf(book.readingItemId), books.groupMembers(mine.groupId).map { it.readingItemId })
                assertEquals(other, db.readingDao().getGroup(other.groupId))
                assertEquals(listOf(book.readingItemId), db.readingDao().groupMembers(other.groupId).map { it.readingItemId })
                assertEquals(listOf(mine), books.observeGroups().first())
            }
            longPress(compose.onNode(bookCard))
            click(compose.onNodeWithContentDescription("归类"))
            scrollToAction(compose.onNodeWithText("移出 自己的分类"))
            compose.waitUntil(15_000) { compose.onAllNodes(bookCard).fetchSemanticsNodes().isEmpty() }
            longPress(compose.onNodeWithTag("reading.group." + mine.groupId))
            click(compose.onNodeWithContentDescription("删除分类"))
            click(compose.onNodeWithText("确认删除"))
            waitFor(hasText("分类已删除，书籍保留"))
            Thread.sleep(340)
            captureJourneyWindow("dot-life-15-shelf-notice.png")
            runBlocking {
                assertTrue(books.observeGroups().first().isEmpty())
                assertEquals(other, db.readingDao().getGroup(other.groupId))
                assertEquals(listOf(book.readingItemId), db.readingDao().groupMembers(other.groupId).map { it.readingItemId })
                assertEquals(2, books.allItems().size)
                assertEquals(1, books.progress(partner, book.readingItemId, 1)?.anchorOffset)
            }
            waitFor(bookCard)
            waitFor(ownCard)
            return
        }
        if (baseline1246) {
            waitFor(hasText("整理伙伴分类"))
            compose.onNode(hasTestTag("reading.group." + other.groupId)).assertDoesNotExist()
        }
        if (followupAfter) {
            compose.onNode(hasTestTag("reading.group.legacy-private")).assertDoesNotExist()
            compose.onNodeWithText("旧私人文件夹").assertDoesNotExist()
            compose.onNodeWithText("整理伙伴分类").assertDoesNotExist()
        }
        captureJourneyWindow("dot-life-13-shelf-own-groups.png")
        if (baseline1246) click(compose.onNodeWithText("整理伙伴分类"))
        waitFor(hasTestTag("reading.group." + mine.groupId))
        longPress(compose.onNodeWithTag("reading.group." + mine.groupId))
        visible(compose.onNodeWithText("编辑分类"))
        captureJourneyWindow("dot-life-12-shelf-group-menu.png")
        if (baseline1246) visible(compose.onNodeWithText("删除分类")) else visible(compose.onNodeWithContentDescription("删除分类"))
        click(compose.onNodeWithText("取消"))
        waitFor(hasTestTag("reading.group." + other.groupId))
        click(compose.onNodeWithTag("reading.group." + other.groupId))
        val bookCard = hasTestTag("reading.book." + book.readingItemId)
        waitFor(bookCard)
        longPress(compose.onNode(bookCard))
        click(compose.onNodeWithContentDescription("归类"))
        scrollToAction(compose.onNodeWithText("加入 自己的分类"), "dot-life-13-shelf-classify.png")
        waitFor(hasTestTag("reading.group." + mine.groupId) and isSelected())
        waitFor(bookCard)
        runBlocking {
            assertEquals(listOf(book.readingItemId), books.groupMembers(mine.groupId).map { it.readingItemId })
            assertEquals(listOf(book.readingItemId), books.groupMembers(other.groupId).map { it.readingItemId })
        }
        longPress(compose.onNode(bookCard))
        click(compose.onNodeWithContentDescription("归类"))
        scrollToAction(compose.onNodeWithText("移出 自己的分类"))
        compose.waitUntil(15_000) { compose.onAllNodes(bookCard).fetchSemanticsNodes().isEmpty() }
        runBlocking {
            assertTrue(books.groupMembers(mine.groupId).isEmpty())
            assertEquals(listOf(book.readingItemId), books.groupMembers(other.groupId).map { it.readingItemId })
        }
        if (!baseline1246) {
            compose.onNodeWithText("整理伙伴分类").assertDoesNotExist()
            longPress(compose.onNodeWithTag("reading.group." + other.groupId))
            visible(compose.onNodeWithText("编辑分类"))
            captureJourneyWindow("dot-life-14-shelf-partner-group.png")
            click(compose.onNodeWithContentDescription("删除分类"))
            click(compose.onNodeWithText("确认删除"))
            waitFor(hasText("分类已删除，书籍保留"))
            Thread.sleep(340)
            captureJourneyWindow("dot-life-15-shelf-notice.png")
            runBlocking {
                val visible = books.observeGroups().first()
                if (followupAfter) {
                    assertEquals(listOf(mine), visible)
                    assertEquals(privateLegacy, db.readingDao().getGroup("legacy-private"))
                    assertEquals(listOf(book.readingItemId), db.readingDao().groupMembers("legacy-private").map { it.readingItemId })
                } else if (before1249) {
                    assertEquals(listOf(mine), visible)
                    assertEquals(privateLegacy, db.readingDao().getGroup("legacy-private"))
                } else if (followup) {
                    assertEquals(setOf(mine.groupId, "legacy-private"), visible.map { it.groupId }.toSet())
                } else assertEquals(listOf(mine), visible)
                assertEquals(if (before1249) 2 else 1, books.allItems().size)
                assertEquals(1, books.progress(partner, book.readingItemId, 1)?.anchorOffset)
            }
            return
        }
        click(compose.onNodeWithText("我的未分组"))
        waitFor(bookCard)
        longPress(compose.onNodeWithTag("reading.group." + other.groupId))
        visible(compose.onNodeWithText("Aire 的分类"))
        captureJourneyWindow("dot-life-14-shelf-partner-group.png")
        visible(compose.onNodeWithText("删除分类"))
        click(compose.onNodeWithText("复制为我的分类"))
        waitFor(hasText("已复制为我的分类，原分类未改动"))
        Thread.sleep(350)
        captureJourneyWindow("dot-life-15-shelf-notice.png")
        waitFor(hasText("伙伴分类（我的副本）"))
        runBlocking {
            val groups = books.observeGroups().first()
            val copied = groups.single { it.ownerActorId == owner && it.name == "伙伴分类（我的副本）" }
            assertNotEquals(other.groupId, copied.groupId)
            assertTrue(groups.contains(other))
            assertEquals(listOf(book.readingItemId), books.groupMembers(other.groupId).map { it.readingItemId })
            assertEquals(listOf(book.readingItemId), books.groupMembers(copied.groupId).map { it.readingItemId })
            assertEquals(1, books.progress(partner, book.readingItemId, 1)?.anchorOffset)
            assertEquals(1, books.allItems().size)
        }
        // Unlink the selected book from Aire's group, then delete only the empty relation.
        click(compose.onNodeWithTag("reading.group." + other.groupId))
        waitFor(bookCard)
        longPress(compose.onNode(bookCard))
        click(compose.onNodeWithContentDescription("归类"))
        scrollToAction(compose.onNodeWithText("移出 Aire 的分类"))
        click(compose.onNodeWithText("确认移出"))
        waitFor(hasText("已移出此分类，书籍与阅读记录保留"))
        compose.waitUntil(15_000) { compose.onAllNodes(bookCard).fetchSemanticsNodes().isEmpty() }
        longPress(compose.onNodeWithTag("reading.group." + other.groupId))
        click(compose.onNodeWithText("删除分类"))
        click(compose.onNodeWithText("确认删除分类（保留书籍）"))
        waitFor(hasText("分类已删除，全部书籍和阅读记录保留"))
        runBlocking {
            assertTrue(books.observeGroups().first().none { it.groupId == other.groupId })
            assertEquals(1, books.allItems().size)
            assertEquals(1, books.progress(partner, book.readingItemId, 1)?.anchorOffset)
        }
    }

}
