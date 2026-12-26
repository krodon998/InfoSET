package me.rerere.rikkahub.ui.pages.reading

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.SourceIdentityKinds
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.software.SoftwareVisualHost
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class MixedShelfTest {
    @get:Rule val compose = createComposeRule()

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
                    { item, _, _, _ -> opened = item }, {}, {}, {}, Modifier, Modifier, {})
            }
        }
        fun waitFor(match: SemanticsMatcher) {
            compose.waitUntil(15_000) { compose.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        }
        val card = hasTestTag("reading.book.reading:page1")
        waitFor(card)
        val cards = SemanticsMatcher("book card") {
            it.config.getOrElse(SemanticsProperties.TestTag) { "" }.startsWith("reading.book.")
        }
        compose.onAllNodes(cards).assertCountEquals(1)
        compose.onNodeWithText("未分组").performClick()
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
}
