package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.repository.ReadingRepository
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Native previews on the disposable CI emulator. No remote source, model or account data. */
@RunWith(AndroidJUnit4::class)
class DotPreviewLifeJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun open(matcher: SemanticsMatcher) {
        await(matcher)
        compose.onNode(matcher).performClick()
        compose.waitForIdle()
    }

    private fun frame(name: String) {
        compose.waitForIdle()
        compose.captureJourneyFrame("dot-life-$name.png")
        // Present the verified screen long enough to read in the continuous recording.
        Thread.sleep(900)
    }

    private fun fromHome(block: (ActivityScenario<RouteActivity>) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val intent = Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            open(hasText("打开 Infoset 软件"))
            await(hasTestTag("software.timeline"))
            open(hasTestTag("software.axis.armillary"))
            await(hasTestTag("software.armillary.instrument"))
            block(activity)
        }
    }

    @Test
    fun bookshelfReaderAndReadingSettings() {
        val repository = GlobalContext.get().get<ReadingRepository>()
        val item = runBlocking {
            repository.importLocal(
                "fixture://dot-preview/reader",
                "月光之下.md",
                ("# 月光之下\n\n## 第一章 · 海边\n\n" +
                    List(18) { n -> "第${n + 1}段。海面安静下来，远处的灯火映在浪尖。我们沿着岸边散步，记下今晚的星光。" }
                        .joinToString("\n\n") +
                    "\n\n## 第二章 · 星光\n\n潮声渐远，窗边的书页还亮着。").encodeToByteArray(),
                objectId = "75fac911-0db4-49a8-a4da-100000000001"
            ).also {
                listOf("河岸", "晨光", "潮汐笔记", "海风").forEachIndexed { index, title ->
                    repository.importLocal("fixture://dot-preview/spine-$index", "$title.md",
                        ("# $title\n\n这是一页用于书脊预览的合成文本。").encodeToByteArray(),
                        objectId = "75fac911-0db4-49a8-a4da-10000000000${index + 2}")
                }
            }
        }
        fromHome { _ ->
            open(hasTestTag("software.armillary.reading"))
            await(hasTestTag("reading.shelf"))
            val volume = hasTestTag("reading.book.${item.readingItemId}")
            await(volume)
            compose.onNode(volume).assertIsDisplayed()
            frame("01-bookshelf")
            open(hasTestTag("reading.view"))
            open(hasTestTag("reading.view.Spine"))
            val spines = hasTestTag("reading.spines")
            await(spines)
            compose.onNode(spines).assertIsDisplayed()
            // The outgoing platform menu destroys its drawing surface. In day
            // mode PixelCopy on that departing root timed out on both A and B.
            // Wait for the menu to be gone, then capture the actual surface stack
            // instead of asking a disposed Compose root to force a redraw.
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("reading.view.Spine")).fetchSemanticsNodes().isEmpty()
            }
            compose.mainClock.advanceTimeBy(800)
            compose.waitForIdle()
            Thread.sleep(350)
            captureJourneyWindow("dot-life-01a-bookshelf-spine.png")
            compose.onNode(spines).assertIsDisplayed()
            open(hasTestTag("reading.view"))
            open(hasTestTag("reading.view.Flat"))
            await(volume)
            open(volume)
            await(hasTestTag("reading.detail.${item.readingItemId}"))
            val openBook = hasTestTag("reading.open.${item.readingItemId}")
            await(openBook)
            frame("02-book-detail")
            open(openBook)
            val reader = hasTestTag("reading.reader")
            await(reader)
            await(hasText("月光之下", substring = true) or hasText("海边", substring = true) or hasText("海面安静", substring = true))
            frame("03-reader")
            compose.onNode(reader).performTouchInput { click(center) }
            val settings = hasContentDescription("阅读设置")
            await(settings)
            frame("04-reader-controls")
            open(settings)
            await(hasText("亮度"))
            frame("05-reader-settings")
        }
    }

    @Test
    fun observatoryRoute() = fromHome { _ ->
        open(hasTestTag("software.armillary.shake"))
        await(hasTestTag("sky.dial"))
        compose.onNode(hasTestTag("sky.dial")).assertIsDisplayed()
        frame("observatory-route")
    }

    @Test
    fun diaryEditorAndSavedPage() {
        fromHome { _ ->
            open(hasContentDescription("日记节点"))
            await(hasTestTag("diary.curtain"))
            frame("06-diary-curtain")
            open(hasContentDescription("写一篇日记"))
            val body = hasContentDescription("日记正文") and hasSetTextAction()
            await(body)
            compose.onNode(body).performTextReplacement("今天走到海边，看见天色从淡蓝渐渐变深。\n\n把这一小段宁静留在家里。")
            await(hasText("写今天"))
            frame("07-diary-editor")
            open(hasText("完成"))
            await(hasTestTag("diary.reader.body"))
            frame("08-diary-saved")
        }
    }
}
