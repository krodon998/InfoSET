package me.rerere.rikkahub.ui.software

import android.content.Intent
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.ui.pages.software.FloatingDockHeight
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP7VisualTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun oldAndNewEngineKeepTheSameScreenshotStructure() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(name = "P7 visual fixture", useGlobalMemory = false)
        val owner = assistant.id.toString()

        try {
            runBlocking {
                store.update {
                    it.copy(
                        assistants = it.assistants + assistant,
                        assistantId = assistant.id,
                        memoryUniverseV2 = false,
                    )
                }
                val created =
                    List(8) { index ->
                        atoms.create(
                            memoryId = owner,
                            statement = "P7 visual atom $index",
                            occurredAt = 1_800_000_000_000L + index * 86_400_000L,
                            topic = "P7 parity",
                            importance = 0.55 + index * 0.05,
                            pinned = index == 0,
                        )
                    }
                galaxies.ensurePrimaryGalaxies(owner)
                val targets =
                    galaxies
                        .observe(owner)
                        .first()
                        .filter { it.seedKey == "about_yin" || it.seedKey == "about_aire" }
                        .sortedBy { it.seedKey }
                check(targets.size == 2)
                created.forEachIndexed { index, atom ->
                    galaxies.addAtomToGalaxy(atom.id, targets[index % targets.size].id, owner)
                }
            }

            val legacy = capture(context, store, useV2 = false, fileSuffix = "old")
            val next = capture(context, store, useV2 = true, fileSuffix = "new")
            assertScreenshotParity(legacy, next)
        } finally {
            runBlocking {
                atoms.deleteAll(owner)
                galaxies.deleteAll(owner)
                store.update { previous }
            }
        }
    }

    private data class SkyCapture(
        val image: ImageBitmap,
        val origin: Offset,
        val reservedBottomPx: Int,
    )

    private fun capture(
        context: android.content.Context,
        store: SettingsStore,
        useV2: Boolean,
        fileSuffix: String,
    ): SkyCapture {
        runBlocking {
            store.update { it.copy(memoryUniverseV2 = useV2) }
        }
        SkyRenderHealth(context).clearForRetry()

        val intent =
            Intent(context, RouteActivity::class.java)
                .setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return ActivityScenario.launch<RouteActivity>(intent).use { activity ->
            val openSoftware = hasText("打开 Infoset 软件")
            val memoryAxis = hasTestTag("software.axis.memory")
            compose.waitUntil(25_000) {
                compose.onAllNodes(openSoftware).fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodes(memoryAxis).fetchSemanticsNodes().isNotEmpty()
            }
            if (compose.onAllNodes(openSoftware).fetchSemanticsNodes().isNotEmpty()) {
                compose.onNode(openSoftware).performClick()
            }
            awaitNode(memoryAxis)
            compose.onNode(memoryAxis).performClick()

            val canvas = hasTestTag("memory.galaxy.canvas")
            awaitNode(canvas)
            if (useV2) {
                awaitNode(hasUniverseOverviewCounts(galaxies = 6, drifting = 0))
            } else {
                awaitNode(hasText("GLOBAL · 6 GALAXIES · 0 FREE", substring = true))
            }
            Thread.sleep(650)
            compose.waitForIdle()
            // V1 ends above the controls. V2 paints behind them to the bottom of the window.
            // Measure the inset independently so a clipped or oversized canvas still fails.
            var reservedBottomPx = 0
            if (!useV2) {
                val sideRail = compose.onAllNodes(hasTestTag("software.axis.rail"), useUnmergedTree = true)
                val dockPx = if (sideRail.fetchSemanticsNodes().isEmpty()) {
                    with(compose.density) { FloatingDockHeight.roundToPx() }
                } else {
                    0
                }
                activity.onActivity { host ->
                    val insets = checkNotNull(ViewCompat.getRootWindowInsets(host.window.decorView))
                    reservedBottomPx = dockPx + insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                }
            }
            val node = compose.onNode(canvas)
            val bounds = node.fetchSemanticsNode().boundsInRoot
            val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
            assertEquals("$fileSuffix sky bottom", root.bottom - reservedBottomPx, bounds.bottom, 0.5f)
            val image = node.captureToImage()

            shell("mkdir -p /sdcard/Download/InfoSET-native-preview")
            shell(
                "screencap -p /sdcard/Download/InfoSET-native-preview/" +
                    "InfoSET-Memory-P7-$fileSuffix.png"
            )
            SkyCapture(image, bounds.topLeft, reservedBottomPx)
        }
    }

    private fun assertScreenshotParity(
        oldSky: SkyCapture,
        newSky: SkyCapture,
    ) {
        val legacy = oldSky.image
        val next = newSky.image
        assertEquals(oldSky.origin, newSky.origin)
        assertEquals(legacy.width, next.width)
        assertEquals(legacy.height + oldSky.reservedBottomPx, next.height)

        // With the same origin, every legacy sample is in the shared viewport.
        val before = legacy.toPixelMap()
        val after = next.toPixelMap()
        var samples = 0
        var changed = 0
        var totalDifference = 0.0
        val step = 2

        var y = 8
        while (y < legacy.height - 8) {
            var x = 8
            while (x < legacy.width - 8) {
                val a = before[x, y]
                val b = after[x, y]
                val diff =
                    (
                        abs(a.red - b.red) +
                            abs(a.green - b.green) +
                            abs(a.blue - b.blue)
                        ) / 3f
                totalDifference += diff
                if (diff > 0.12f) changed += 1
                samples += 1
                x += step
            }
            y += step
        }

        val changedRatio = changed.toDouble() / samples
        val meanDifference = totalDifference / samples
        Log.i(
            "P7Parity",
            "samples=$samples changedRatio=$changedRatio meanDifference=$meanDifference"
        )
        assertTrue(
            "old/new screenshot drift: changedRatio=$changedRatio meanDifference=$meanDifference",
            changedRatio < 0.25 && meanDifference < 0.08,
        )
    }

    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun shell(command: String): String {
        val fd =
            InstrumentationRegistry
                .getInstrumentation()
                .uiAutomation
                .executeShellCommand(command)
        return android.os.ParcelFileDescriptor.AutoCloseInputStream(fd)
            .bufferedReader()
            .use { it.readText().trim() }
    }
}
