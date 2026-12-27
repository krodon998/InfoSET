package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.repository.ReadingRepository
import org.junit.Rule
import org.junit.rules.TestRule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Native previews on the disposable CI emulator. No remote source, model or account data. */
@RunWith(AndroidJUnit4::class)
class DotPreviewLifeJourneyTest {
    private val compose by lazy { createEmptyComposeRule() }

    // The bookshelf orbit proof must run with the real Android frame clock.
    // Installing the Compose rule even without calling captureToImage() swaps
    // production frame scheduling for the test clock. Keep it for other
    // journeys, but do not install it on this one native method.
    @get:Rule val rule = TestRule { base, description ->
        if (description.methodName == "bookshelfReaderAndReadingSettings") base
        else compose.apply(base, description)
    }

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
        val allBookIds = mutableListOf<String>()
        val item = runBlocking {
            repository.importLocal(
                "fixture://dot-preview/reader",
                "月光之下.md",
                ("# 月光之下\n\n## 第一章 · 海边\n\n" +
                    List(18) { n -> "第${n + 1}段。海面安静下来，远处的灯火映在浪尖。我们沿着岸边散步，记下今晚的星光。" }
                        .joinToString("\n\n") +
                    "\n\n## 第二章 · 星光\n\n潮声渐远，窗边的书页还亮着。").encodeToByteArray(),
                objectId = "75fac911-0db4-49a8-a4da-100000000001"
            ).also { primary ->
                allBookIds.add(primary.readingItemId)
                listOf("河岸", "晨光", "潮汐笔记", "海风").forEachIndexed { index, title ->
                    repository.importLocal("fixture://dot-preview/spine-$index", "$title.md",
                        ("# $title\n\n这是一页用于书脊预览的合成文本。").encodeToByteArray(),
                        objectId = "75fac911-0db4-49a8-a4da-10000000000${index + 2}")
                        .also { allBookIds.add(it.readingItemId) }
                }
            }
        }
        val instrument = InstrumentationRegistry.getInstrumentation()
        val device = UiDevice.getInstance(instrument)
        val previousIdle = Configurator.getInstance().getWaitForIdleTimeout()
        Configurator.getInstance().setWaitForIdleTimeout(1_000L)
        fun shot(): Bitmap {
            val bitmap = requireNotNull(instrument.uiAutomation.takeScreenshot()) {
                "Android compositor did not supply a real screen image"
            }
            // Android versions differ in whether UiAutomation hands back a
            // hardware bitmap. Validation needs readable pixels, not a second
            // screen or Compose render. This is just a lossless memory copy.
            if (bitmap.config != Bitmap.Config.HARDWARE) return bitmap
            return try {
                requireNotNull(bitmap.copy(Bitmap.Config.ARGB_8888, false))
            } finally { bitmap.recycle() }
        }
        fun save(name: String, bitmap: Bitmap) {
            if (InstrumentationRegistry.getArguments().getString("captureSoftwareHome") != "true") return
            val resolver = instrument.targetContext.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "dot-life-$name.png")
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/InfoSET-native-preview")
            }
            val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
            requireNotNull(resolver.openOutputStream(uri)).use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        fun nativeAwait(selector: BySelector): UiObject2 =
            device.wait(Until.findObject(selector), 25_000) ?: run {
                shot().useBitmap { save("bookshelf-native-missing-target", it) }
                error("Missing real native shelf target: $selector")
            }
        fun nativeTap(selector: BySelector) {
            val visible = nativeAwait(selector).visibleBounds
            check(!visible.isEmpty && device.click(visible.centerX(), visible.centerY())) {
                "Real touch rejected: $selector"
            }
        }
        fun nativeFrame(name: String, selector: BySelector) {
            nativeAwait(selector)
            SystemClock.sleep(900)
            captureJourneyWindow("dot-life-$name.png")
            SystemClock.sleep(700)
        }
        val shelf = By.res("reading.shelf")
        val view = By.res("reading.view")
        val spineButton = By.res("reading.view.Spine")
        val spines = By.res("reading.spines")
        val volume = By.res("reading.book.${item.readingItemId}")
        try {
            // Same application and route as the other life journey fixtures,
            // but physical touch and Android Choreographer draw every frame.
            ActivityScenario.launch<RouteActivity>(
                Intent(instrument.targetContext, RouteActivity::class.java)
                    .setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            nativeTap(By.text("打开 Infoset 软件"))
            nativeAwait(By.res("software.timeline"))
            nativeTap(By.res("software.axis.armillary"))
            nativeAwait(By.res("software.armillary.instrument"))
            nativeTap(By.res("software.armillary.reading"))
            nativeAwait(shelf)
            nativeAwait(volume)
            SystemClock.sleep(1_000)
            shot().useBitmap { flat ->
                save("01-bookshelf", flat)
                nativeTap(view)
                nativeAwait(spineButton)
                SystemClock.sleep(700)
                shot().useBitmap { menu ->
                    nativeTap(spineButton)
                    var passed = false
                    var lastDiagnostic = "native shelf switch did not draw"
                    val deadline = SystemClock.uptimeMillis() + 20_000
                    // Must independently establish the geometry *and* the pixels
                    // from the same real display. Accessibility alone advanced
                    // while the old physical surface was still visible.
                    while (!passed && SystemClock.uptimeMillis() < deadline) {
                        SystemClock.sleep(450)
                        val physicalShelf = device.findObject(spines)?.visibleBounds
                        val oldMenuGone = !device.hasObject(spineButton)
                        val centralEntry = physicalShelf?.let { box ->
                            allBookIds.mapNotNull { id ->
                                device.findObject(By.res("reading.book.$id"))?.visibleBounds?.let { id to it }
                            }.filter { (_, bounds) ->
                                bounds.width() >= box.width() * .46f &&
                                    bounds.height() >= box.width() * .46f &&
                                    abs(bounds.centerX() - box.centerX()) <= box.width() * .12f
                            }.maxByOrNull { (_, bounds) -> bounds.width().toLong() * bounds.height() }
                        }
                        val central = centralEntry?.second
                        val foreground = device.currentPackageName == instrument.targetContext.packageName
                        // Grid books are about one third of the viewport; the
                        // actual SpineShelf's centered book has .664 viewport
                        // width at ordinary phone aspect ratios. Its center crop
                        // is well inside the drawn hardback, not the title/dock.
                        if (!foreground || physicalShelf == null || !oldMenuGone || centralEntry == null || central == null) {
                            lastDiagnostic = "appForeground=$foreground, menuGone=$oldMenuGone, spine=$physicalShelf, centeredBook=$central"
                            continue
                        }
                        val core = Rect(central).apply {
                            inset((width()*.19f).toInt(), (height()*.15f).toInt())
                        }
                        shot().useBitmap { candidate ->
                            val changedFromGrid = pixelChange(flat, candidate, core)
                            val changedFromMenu = pixelChange(menu, candidate, core)
                            // An actual cover occupying the new center-sized
                            // geometry differs from *both* prior display states;
                            // merely closing the tools row cannot satisfy this.
                            val diverse = pixelDiversity(candidate, core)
                            lastDiagnostic = "geometry=$central, core=$core, " +
                                "gridDiff=$changedFromGrid, menuDiff=$changedFromMenu, coverTones=$diverse"
                            if (changedFromGrid >= .22f && changedFromMenu >= .22f && diverse >= 7) {
                                // Allow one more genuine display frame and compare
                                // the same cover crop. Do not re-label a stale grid.
                                SystemClock.sleep(650)
                                shot().useBitmap { stable ->
                                    val settled = pixelChange(candidate, stable, core)
                                    val stillNew = pixelChange(menu, stable, core)
                                    lastDiagnostic += ", settledDiff=$settled, finalMenuDiff=$stillNew"
                                    val sameGeometry = device.currentPackageName == instrument.targetContext.packageName &&
                                        device.findObject(spines)?.visibleBounds == physicalShelf &&
                                        device.findObject(By.res("reading.book.${centralEntry.first}"))?.visibleBounds == central &&
                                        !device.hasObject(spineButton)
                                    if (settled <= .13f && stillNew >= .22f && sameGeometry) {
                                        save("01a-bookshelf-spine", stable)
                                        passed = true
                                    }
                                }
                            }
                        }
                    }
                    if (!passed) {
                        save("01a-spine-failure-before-grid", flat)
                        save("01a-spine-failure-before-menu", menu)
                        shot().useBitmap { save("01a-spine-failure-real-window", it) }
                    }
                    android.util.Log.i("DotLifePreview", "Native spine pixels: $lastDiagnostic")
                    check(passed) { "Real spine geometry/pixels were not verified: $lastDiagnostic" }
                }
            }
            SystemClock.sleep(900)
            nativeTap(view)
            nativeTap(By.res("reading.view.Flat"))
            nativeAwait(volume)
            check(device.wait(Until.gone(spines), 10_000)) { "Spine view did not return to the grid" }
            nativeTap(volume)
            nativeAwait(By.res("reading.detail.${item.readingItemId}"))
            val openBook = By.res("reading.open.${item.readingItemId}")
            nativeFrame("02-book-detail", openBook)
            nativeTap(openBook)
            val reader = By.res("reading.reader")
            nativeAwait(reader)
            val readText = listOf("月光之下", "海边", "海面安静")
            val readerDeadline = SystemClock.uptimeMillis() + 25_000
            while (readText.none { device.hasObject(By.textContains(it)) } &&
                SystemClock.uptimeMillis() < readerDeadline) SystemClock.sleep(150)
            check(readText.any { device.hasObject(By.textContains(it)) }) { "Native reader text missing" }
            nativeFrame("03-reader", reader)
            nativeTap(reader)
            val settings = By.desc("阅读设置")
            nativeFrame("04-reader-controls", settings)
            nativeTap(settings)
            nativeAwait(By.textContains("亮度"))
            nativeFrame("05-reader-settings", By.textContains("亮度"))
        } finally {
            // The current native screenshot route must not hang waiting for a
            // busy test-clock ActivityScenario close. Request an actual finish
            // on main, then let the instrumentation harness own process cleanup.
            Configurator.getInstance().setWaitForIdleTimeout(previousIdle)
            val finishRequested = CountDownLatch(1)
            Handler(Looper.getMainLooper()).post {
                try {
                    val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                    (monitor.getActivitiesInStage(Stage.RESUMED) +
                        monitor.getActivitiesInStage(Stage.STARTED) +
                        monitor.getActivitiesInStage(Stage.PAUSED))
                        .filterIsInstance<RouteActivity>().distinct().forEach { it.finish() }
                } finally {
                    finishRequested.countDown()
                }
            }
            check(finishRequested.await(5, TimeUnit.SECONDS)) { "Native bookshelf finish not dispatched" }
        }
    }

    private inline fun Bitmap.useBitmap(block: (Bitmap) -> Unit) {
        try { block(this) } finally { recycle() }
    }

    private fun pixelChange(first: Bitmap, second: Bitmap, region: Rect): Float {
        check(first.width == second.width && first.height == second.height) {
            "Physical display size changed between shelf frames"
        }
        val left = region.left.coerceIn(0, first.width)
        val right = region.right.coerceIn(left, first.width)
        val top = region.top.coerceIn(0, first.height)
        val bottom = region.bottom.coerceIn(top, first.height)
        var different = 0
        var total = 0
        for (y in top until bottom step 5) for (x in left until right step 5) {
            val a = first.getPixel(x, y)
            val b = second.getPixel(x, y)
            val distance = maxOf(abs(Color.red(a)-Color.red(b)),
                abs(Color.green(a)-Color.green(b)), abs(Color.blue(a)-Color.blue(b)))
            if (distance >= 22) different++
            total++
        }
        return different.toFloat() / total.coerceAtLeast(1)
    }

    private fun pixelDiversity(bitmap: Bitmap, region: Rect): Int {
        val colors = mutableSetOf<Int>()
        for (y in region.top.coerceAtLeast(0) until region.bottom.coerceAtMost(bitmap.height) step 7)
            for (x in region.left.coerceAtLeast(0) until region.right.coerceAtMost(bitmap.width) step 7) {
                val color = bitmap.getPixel(x,y)
                colors.add((Color.red(color) / 24 shl 8) or
                    (Color.green(color) / 24 shl 4) or (Color.blue(color) / 24))
            }
        return colors.size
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
