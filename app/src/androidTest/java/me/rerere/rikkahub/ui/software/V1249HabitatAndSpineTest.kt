package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.repository.ReadingRepository
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Actual native entries. Both old and new release revisions can run the same fixture. */
@RunWith(AndroidJUnit4::class)
class V1249HabitatAndSpineTest {
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrument)
    private fun await(selector: BySelector): UiObject2 =
        checkNotNull(device.wait(Until.findObject(selector), 25_000)) { "Missing real route: $selector" }

    private fun tap(selector: BySelector) {
        val r = await(selector).visibleBounds
        check(!r.isEmpty && device.click(r.centerX(),r.centerY()))
    }

    private fun frame(name: String, selector: BySelector) {
        await(selector)
        SystemClock.sleep(1_000L)
        captureJourneyWindow("v1249-$name.png")
    }

    private fun home(block: () -> Unit) {
        val config = Configurator.getInstance()
        val prior = config.getWaitForIdleTimeout()
        config.setWaitForIdleTimeout(500L)
        try {
            ActivityScenario.launch<RouteActivity>(Intent(instrument.targetContext, RouteActivity::class.java)
                .setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
                tap(By.text("打开 Infoset 软件"))
                await(By.res("software.timeline"))
                block()
            }
        } finally { config.setWaitForIdleTimeout(prior) }
    }

    @Test fun actualHabitatDeskFlight() = home {
        tap(By.res("software.axis.core"))
        val entry = By.res("habitat.desk.open")
        frame("75-atelier",entry)
        val after = InstrumentationRegistry.getArguments().getString("atlasVariant") != "before"
        val journal = if (after) By.res("habitat.activity.all") else By.text("活动账本 · 全部痕迹")
        // The old route is still reachable below its statistics. The new one
        // must sit on the statistics row with no duplicate action.
        if (after) {
            val action = await(journal).visibleBounds
            val summary = await(By.text("活动统计")).visibleBounds
            check(action.left >= summary.right && action.top < summary.bottom && action.bottom > summary.top)
            check(!device.hasObject(By.text("活动账本 · 全部痕迹")))
        } else if (!device.hasObject(journal)) {
            device.swipe(device.displayWidth/2, (device.displayHeight*.78f).toInt(),
                device.displayWidth/2, (device.displayHeight*.40f).toInt(), 30)
        }
        tap(journal)
        await(By.text("Daddy 的活动"))
        device.pressBack()
        // Restore the top of the actual habitat route after the journal.
        if (!device.hasObject(entry)) device.swipe(device.displayWidth/2, (device.displayHeight*.30f).toInt(),
            device.displayWidth/2, (device.displayHeight*.80f).toInt(), 25)
        tap(entry)
        // Separate Compose Dialog window: R and current do not inherit
        // RouteActivity's testTagsAsResourceId there. Use actual visible controls.
        val close = By.text("回到栖所")
        val tasks = By.textContains("翻开待办").enabled(true)
        frame("76-desk",close)
        val width = device.displayWidth
        val height = device.displayHeight
        // Physical tabletop drag outside the paper hit region.
        device.swipe((width*.20f).toInt(), (height*.24f).toInt(),
            (width*.58f).toInt(), (height*.24f).toInt(), 22)
        frame("76-desk-return-ready",close)
        tap(close)
        check(device.wait(Until.gone(close), 10_000))
        frame("76-atelier-return",entry)
        // The actual paper action after the real open/return round trip.
        tap(entry)
        frame("76-desk-task-entry",close)
        tap(tasks)
        check(device.wait(Until.gone(close), 10_000))
        await(By.desc("搜索待办"))
    }

    @Test fun actualBookshelfSpines() {
        val repo = GlobalContext.get().get<ReadingRepository>()
        val ids = runBlocking {
            listOf("河岸","晨光","潮汐笔记","海风","月光之下").mapIndexed { index,title ->
                repo.importLocal("fixture://v1249/spines-$index", "$title.md",
                    ("# $title\n\n用于书架实拍的合成文本。").encodeToByteArray()).readingItemId
            }
        }
        home {
            tap(By.res("software.axis.armillary"))
            tap(By.res("software.armillary.reading"))
            await(By.res("reading.shelf"))
            tap(By.res("reading.view"))
            tap(By.res("reading.view.Spine"))
            val spines = By.res("reading.spines")
            frame("77-spines",spines)
            val box = await(spines).visibleBounds
            fun centered(): Pair<String, android.graphics.Rect>? = ids.mapNotNull { id ->
                device.findObject(By.res("reading.book.$id"))?.visibleBounds?.let { id to it }
            }.filter { (_,r) ->
                r.width() >= box.width()*.46f && kotlin.math.abs(r.centerX()-box.centerX()) <= box.width()*.12f
            }.maxByOrNull { (_,r)->r.width().toLong()*r.height() }
            var central = centered()
            val deadline = SystemClock.uptimeMillis()+15_000
            while (central == null && SystemClock.uptimeMillis()<deadline) {
                SystemClock.sleep(300); central=centered()
            }
            val first = checkNotNull(central) { "No physical central book" }
            val forward = device.findObject(By.desc("下一本"))
            tap(if (forward?.isEnabled == true) By.desc("下一本") else By.desc("上一本"))
            var selected = centered()
            val moveDeadline = SystemClock.uptimeMillis()+12_000L
            while ((selected == null || selected.first == first.first) && SystemClock.uptimeMillis()<moveDeadline) {
                SystemClock.sleep(350); selected = centered()
            }
            SystemClock.sleep(1200L)
            val chosen = checkNotNull(centered()) { "No selected volume after navigation" }
            check(chosen.first != first.first) { "Spine selection did not move" }
            frame("77-spine-selected",By.res("reading.book."+chosen.first))
            tap(By.res("reading.book."+chosen.first))
            await(By.res("reading.detail."+chosen.first))
            tap(By.res("reading.open."+chosen.first))
            frame("77-spine-read",By.res("reading.reader"))
            device.pressBack()
            // A reader may restore the selected detail or the shelf directly
            // according to the persisted presentation state.
            if (device.wait(Until.hasObject(By.res("reading.detail."+chosen.first)), 4_000)) device.pressBack()
            frame("77-spine-return",spines)
        }
    }
}
