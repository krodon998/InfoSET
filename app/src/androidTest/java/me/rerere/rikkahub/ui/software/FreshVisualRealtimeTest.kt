package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.InputDevice
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.data.ai.ledgerDocument
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** No Compose test rule or test frame clock. UIAutomator injects ordinary physical
 *  taps and swipes, including sky targets located by accessibility bounds;
 *  Android's production Choreographer drives all frames. */
@RunWith(AndroidJUnit4::class)
class FreshVisualRealtimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)

    private fun await(selector: BySelector): UiObject2 {
        android.util.Log.i("DotMemoryPreview", "Native await: $selector")
        device.wait(Until.findObject(selector), 25_000)?.let { return it }
        // The stock emulator launcher can put an ANR modal above our actual
        // screen. Distinguish that specific external blocker from missing UI.
        // The recorder's existing full-window check detects it and marks the
        // captured failure, enabling at most one independently proven retry.
        captureJourneyWindow("fresh-native-missing-target.png")
        error("Missing native target: $selector")
    }

    private fun tap(selector: BySelector) {
        await(selector).click()
    }

    // Locate the production sky body by stable tag, immediately send its
    // actual pointer coordinates to the renderer. The prior direct
    // AccessibilityNodeInfo lookup stalled on the continuously rotating
    // virtual tree after the overview screenshot; do not repeat that binder
    // request. The next exact route/atom assertion still guards against
    // tapping an overlapping neighbor.
    private fun activateSky(tag: String) {
        android.util.Log.i("DotMemoryPreview", "Native sky tap: $tag")
        val target = await(By.res(tag)).visibleBounds
        check(!target.isEmpty) { "Sky target not visibly tappable: $tag" }
        check(device.click(target.centerX(), target.centerY())) { "Sky pointer rejected: $tag" }
        android.util.Log.i("DotMemoryPreview", "Native sky tap finished: $tag")
    }

    private fun frame(name: String, target: BySelector) {
        await(target)
        android.util.Log.i("DotMemoryPreview", "Native capture: $name")
        SystemClock.sleep(1500)
        captureJourneyWindow("fresh-$name.png")
        android.util.Log.i("DotMemoryPreview", "Native screenshot committed: $name")
        SystemClock.sleep(700)
    }

    private fun assertTheme(expected: String) {
        // The capture adapter sets the OS theme before launch. Verify the actual
        // configuration rather than assuming a dark capture from its filename.
        val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        check(dark == (expected == "dark")) { "Requested theme $expected, configuration dark=$dark" }
    }

    private fun launch(expected: String, block: () -> Unit) {
        // The sky and desk deliberately animate; a global accessibility-idle
        // wait can cost 10 seconds repeatedly despite a visible target.
        // Bound that wait without accelerating production rendering.
        val automation = Configurator.getInstance()
        val previousIdleWait = automation.getWaitForIdleTimeout()
        automation.setWaitForIdleTimeout(1_000L)
        try {
            // Each capture method owns a freshly pm-cleared CI debug process.
            // ActivityScenario.close synchronously awaits DESTROYED; two
            // successful held-desk endpoint journeys on CI stalled there for
            // >6 minutes after all assertions and screenshots. Do not wait
            // indefinitely for an animation-heavy activity lifecycle.
            ActivityScenario.launch<RouteActivity>(
                Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            assertTheme(expected)
            tap(By.text("打开 Infoset 软件"))
            block()
            android.util.Log.i("DotMemoryPreview", "All native route endpoint assertions finished")
        } finally {
            // This is still an actual Android finish on the UI thread. A
            // bounded latch verifies the request really ran. The runner
            // handles process teardown and the capture script clears only
            // this synthetic debug package before the next method.
            val finished = CountDownLatch(1)
            val invoked = java.util.concurrent.atomic.AtomicBoolean()
            android.util.Log.i("DotMemoryPreview", "Posting native activity finish")
            Handler(Looper.getMainLooper()).post {
                try {
                    val monitor = ActivityLifecycleMonitorRegistry.getInstance()
                    val activity = (monitor.getActivitiesInStage(Stage.RESUMED) +
                        monitor.getActivitiesInStage(Stage.STARTED) +
                        monitor.getActivitiesInStage(Stage.PAUSED))
                        .filterIsInstance<RouteActivity>().firstOrNull()
                    if (activity != null) {
                        activity.finish()
                        invoked.set(true)
                    }
                } finally {
                    finished.countDown()
                }
            }
            try {
                check(finished.await(5, TimeUnit.SECONDS) && invoked.get()) {
                    "Actual native Activity.finish request did not run"
                }
                android.util.Log.i("DotMemoryPreview", "Native activity finish requested; runner owns remaining cleanup")
            } finally {
                automation.setWaitForIdleTimeout(previousIdleWait)
            }
        }
    }

    @Test fun memoryMotionLight() = memoryMotion("light")
    @Test fun memoryMotionDark() = memoryMotion("dark")

    private fun memoryMotion(expected: String) {
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val files = koin.get<MemoryRepository>()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(
            id = kotlin.uuid.Uuid.parse("5981c873-1722-438a-95b7-369cc7511aa7"),
            name = "预览专用 · 示例", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = false, atomizationModelEnabled = false
        )
        val owner = assistant.id.toString()
        var demoPath: String? = null
        try {
            val (galaxy, atom, starIds) = runBlocking {
                store.update {
                    it.copy(assistants = it.assistants + assistant, assistantId = assistant.id,
                        memoryUniverseV2 = true)
                }
                galaxies.ensurePrimaryGalaxies(owner)
                val seeded = galaxies.observe(owner).first()
                val target = seeded.first { it.seedKey == "about_yin" }
                // Populate two independently shaped real catalogue galaxies,
                // through the same service/repository as production. The
                // remaining three empty folders must stay empty.
                val service = koin.get<MemoryGalaxyService>()
                for ((key, form, notes) in listOf(
                    Triple("about_aire", "spiral", listOf("合成：晨间整理书架。", "合成：抄录一页天气。", "合成：记录木桌尺寸。", "合成：收好一张素描。", "合成：整理一盒旧书签。")),
                    Triple("us", "ring", listOf("合成：沿河步行。", "合成：记下窗外的云。", "合成：查看远处的塔。", "合成：翻阅地图。", "合成：给纸页编号。"))
                )) {
                    val other = seeded.first { it.seedKey == key }
                    service.setVisual(library = owner, actor = UniverseActor.User,
                        galaxyId = other.id, colorKey = other.colorKey, formHint = form,
                        expectedRevision = other.revision, reason = "synthetic native visual fixture")
                    for ((i, note) in notes.withIndex()) {
                        val row = atoms.create(memoryId = owner, statement = note,
                            occurredAt = 1_899_500_000_000L - i * 30_000L,
                            topic = "合成展示", importance = .55)
                        @Suppress("DEPRECATION")
                        galaxies.addAtomToGalaxy(row.id, other.id, owner)
                    }
                }
                val members = listOf("示例：晴日读书，记录海边的微光。", "潮水退去时，沿着沙洲往东走。",
                    "旧灯塔旁有一家蓝色的小书店。", "从窗边望出去，帆影正经过礁石。",
                    "在书页里夹一张渡船票。", "回程的风带着海盐的气味。").mapIndexed { index, statement ->
                    val row = atoms.create(memoryId = owner, statement = statement,
                        occurredAt = 1_900_000_000_000L - index * 10_000L,
                        topic = "示例记忆", importance = if (index == 0) .9 else .6, pinned = index == 0)
                    @Suppress("DEPRECATION")
                    galaxies.addAtomToGalaxy(row.id, target.id, owner)
                    row
                }
                val path = galaxyLedgerPath(target.id)
                val facts = members.map { requireNotNull(atoms.getAtom(owner, it.id)?.ledgerFact()) }
                check(files.getFile(owner, path) == null)
                files.writeFile(owner, path, ledgerDocument(target.name, "fresh-visual", facts))
                demoPath = path
                Triple(target.id, members.first().id, members.map { it.id })
            }
            SkyRenderHealth(context).clearForRetry()
            launch(expected) {
                tap(By.res("software.axis.memory"))
                val target = By.res("memory.universe.semantic.galaxy/$galaxy")
                val focus = By.res("memory.galaxy.focused.info")
                val face = By.res("memory.record.face")
                val star = By.res("memory.universe.semantic.atom/$atom")
                frame("sky", target)
                activateSky("memory.universe.semantic.galaxy/$galaxy")
                frame("disc", focus)
                // Rotate the real canvas with a sustained vertical gesture,
                // away from the lower record lyrics/control region. Verify a
                // stable star's projected accessibility geometry actually
                // changed, rather than relying on changing light/ambient pixels.
                // Turn off actual record playback before measuring so the
                // auto-following camera cannot masquerade as touch movement.
                val pause = By.desc("暂停轮播")
                val play = By.desc("播放记忆")
                device.findObject(pause)?.click()
                await(play)
                SystemClock.sleep(500)
                val canvas = await(By.res("memory.galaxy.canvas")).visibleBounds
                val threshold = (canvas.width() * .025).coerceAtLeast(14.0)
                fun visibleWitnesses(): Map<String, android.graphics.Point> =
                    starIds.mapNotNull { id ->
                        val tag = "memory.universe.semantic.atom/$id"
                        device.findObject(By.res(tag))?.visibleBounds?.takeIf { !it.isEmpty &&
                            it.centerX() in (canvas.left + canvas.width() / 8)..(canvas.right - canvas.width() / 8) &&
                            it.centerY() in (canvas.top + canvas.height() / 8)..(canvas.bottom - canvas.height() / 8)
                        }?.let { tag to android.graphics.Point(it.centerX(), it.centerY()) }
                    }.toMap()
                fun geometryDrag(fromY: Int, toY: Int): List<Pair<String, Double>> {
                    await(play) // the camera must remain paused across both samples
                    val before = visibleWitnesses()
                    check(before.size >= 2) { "Need two visible stable same-ID stars before native orbit" }
                    check(device.swipe(canvas.left + canvas.width() * 65 / 100,
                        canvas.top + canvas.height() * fromY / 100,
                        canvas.left + canvas.width() * 65 / 100,
                        canvas.top + canvas.height() * toY / 100, 76)) { "Native sky orbit drag rejected" }
                    SystemClock.sleep(450)
                    await(play)
                    val after = visibleWitnesses()
                    return before.mapNotNull { (tag, a) ->
                        after[tag]?.let { b ->
                            val dx = b.x-a.x
                            val dy = b.y-a.y
                            tag to kotlin.math.sqrt((dx*dx+dy*dy).toDouble())
                        }
                    }.sortedByDescending { it.second }
                }
                fun substantial(moves: List<Pair<String,Double>>): Boolean =
                    moves.size >= 2 && moves[0].second >= threshold && moves[1].second >= 4.0
                var moved = geometryDrag(30,60)
                android.util.Log.i("DotMemoryPreview", "Native orbit same-ID witnesses=$moved threshold=$threshold")
                if (!substantial(moved)) {
                    // If the first direction hits an axis or camera limit,
                    // perform a second actual, longer reverse vertical drag.
                    // The second comparison uses its own before/after same IDs.
                    moved = geometryDrag(63,24)
                    android.util.Log.i("DotMemoryPreview", "Native second orbit same-ID witnesses=$moved threshold=$threshold")
                }
                check(substantial(moved)) {
                    "Native orbit must move one same projected star >=$threshold px and another >=4px; measured $moved"
                }
                frame("orbit", focus)
                tap(face)
                frame("lyrics", By.res("memory.record.lyrics"))
                tap(face)
                frame("disc-return", focus)
                // The focused star itself must be exposed by the actual native sky.
                // If it is not tappable, leave a failed chapter with partial files.
                await(star)
                activateSky("memory.universe.semantic.atom/$atom")
                frame("passage-arrival", By.res("memory.atom.details/$atom"))
                device.pressBack()
                check(device.wait(Until.gone(By.res("memory.atom.details/$atom")), 15_000)) { "Atom reader did not close" }
                frame("passage-return", focus)
            }
        } finally {
            android.util.Log.i("DotMemoryPreview", "Native synthetic memory fixture cleanup begin")
            runBlocking {
                demoPath?.let { files.deleteFile(owner, it) }
                atoms.deleteAll(owner)
                galaxies.deleteAll(owner)
                store.update { previous }
            }
            android.util.Log.i("DotMemoryPreview", "Native synthetic memory fixture cleanup end")
        }
    }

    @Test fun habitatMotionLight() = habitatMotion("light")
    @Test fun habitatMotionDark() = habitatMotion("dark")

    private fun habitatMotion(expected: String) = launch(expected) {
        tap(By.res("software.axis.core"))
        val desk = By.res("habitat.desk.open")
        // Desktop is a new Dialog window, outside RouteActivity's inherited
        // testTagsAsResourceId semantics. The actual capture proves entry and
        // this unique close control belongs only to the desktop dialog.
        val close = By.text("回到栖所")
        frame("habitat", desk)
        tap(desk)
        frame("desk", close)
        val width = device.displayWidth.toFloat()
        val height = device.displayHeight.toFloat()
        val y = height * .72f // bare table, not the clickable/scrolled task sheet
        val downAt = SystemClock.uptimeMillis()
        fun pointer(action: Int, x: Float) {
            val event = MotionEvent.obtain(downAt, SystemClock.uptimeMillis(), action, x, y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                check(instrumentation.uiAutomation.injectInputEvent(event, true)) { "Desk input rejected" }
            } finally {
                event.recycle()
            }
        }
        // The camera returns to its neutral pose on release. Capture and
        // verify the held pose while the pointer really remains down.
        val before = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        pointer(MotionEvent.ACTION_DOWN, width * .82f)
        try {
            for (step in 1..32) {
                pointer(MotionEvent.ACTION_MOVE, width * (.82f - .57f * step / 32))
                SystemClock.sleep(24)
            }
            SystemClock.sleep(500)
            val held = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                check(before.width == held.width && before.height == held.height)
                var samples = 0
                var changed = 0
                for (yy in (held.height * .25f).toInt() until (held.height * .8f).toInt() step 12) {
                    for (xx in (held.width * .08f).toInt() until (held.width * .92f).toInt() step 12) {
                        samples++
                        val a = before.getPixel(xx, yy)
                        val b = held.getPixel(xx, yy)
                        val difference = kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) +
                            kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) +
                            kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
                        if (difference > 24) changed++
                    }
                }
                check(changed > samples / 50) { "Held desk gesture did not visibly alter the tabletop" }
                captureJourneyWindow("fresh-desk-orbit.png")
                SystemClock.sleep(700)
            } finally {
                held.recycle()
            }
        } finally {
            pointer(MotionEvent.ACTION_UP, width * .25f)
            before.recycle()
        }
        tap(close)
        frame("habitat-return", desk)
    }
}
