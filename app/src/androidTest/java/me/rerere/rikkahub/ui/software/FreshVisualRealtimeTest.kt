package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.content.res.Configuration
import android.os.SystemClock
import android.view.MotionEvent
import android.view.InputDevice
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.data.repository.MemoryRepository
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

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
            ActivityScenario.launch<RouteActivity>(
                Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ).use {
                assertTheme(expected)
                tap(By.text("打开 Infoset 软件"))
                block()
            }
        } finally {
            automation.setWaitForIdleTimeout(previousIdleWait)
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
            val (galaxy, atom) = runBlocking {
                store.update {
                    it.copy(assistants = it.assistants + assistant, assistantId = assistant.id,
                        memoryUniverseV2 = true)
                }
                galaxies.ensurePrimaryGalaxies(owner)
                val target = galaxies.observe(owner).first().first { it.seedKey == "about_yin" }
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
                target.id to members.first().id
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
                // Rotate the visible canvas using real input, not a direct camera mutation.
                val canvas = await(By.res("memory.galaxy.canvas")).visibleBounds
                device.swipe(canvas.left + canvas.width() * 56 / 100, canvas.top + canvas.height() * 35 / 100,
                    canvas.left + canvas.width() * 34 / 100, canvas.top + canvas.height() * 28 / 100, 60)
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
            runBlocking {
                demoPath?.let { files.deleteFile(owner, it) }
                atoms.deleteAll(owner)
                galaxies.deleteAll(owner)
                store.update { previous }
            }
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
