package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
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
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP8JourneyTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun u1_u12_overviewGalaxyAtomDetailAndBackUseRealSemanticsTree() = visitSky(false)

    @Test
    fun orbitAndEnterFromSkyAndWave() = visitSky(true)

    private fun visitSky(touch: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(name = "P8 journey fixture", useGlobalMemory = false)
        val owner = assistant.id.toString()

        var targetGalaxyId = ""
        var currentFocusGalaxyId = ""
        var targetAtomId = ""

        try {
            runBlocking {
                store.update {
                    it.copy(
                        assistants = it.assistants + assistant,
                        assistantId = assistant.id,
                        memoryUniverseV2 = true,
                    )
                }
                galaxies.ensurePrimaryGalaxies(owner)
                val active = galaxies.observe(owner).first()
                val target = active.first { it.seedKey == "about_yin" }
                val currentFocus = active.first { it.seedKey == "current_focus" }
                targetGalaxyId = target.id
                currentFocusGalaxyId = currentFocus.id

                val targetAtom =
                    atoms.create(
                        memoryId = owner,
                        statement = "P8 semantics target memory",
                        occurredAt = 1_900_000_000_000L,
                        topic = "P8 测试记忆",
                        importance = .9,
                        pinned = true,
                    )
                val focusAtom =
                    atoms.create(
                        memoryId = owner,
                        statement = "P8 current focus near-field evidence",
                        occurredAt = 1_900_000_100_000L,
                        topic = "P8 当前关注",
                        importance = .8,
                    )
                if (touch) {
                    atoms.create(
                        memoryId = owner,
                        statement = "Unassigned archive fixture",
                        occurredAt = 1_900_000_200_000L,
                        topic = "档案测试",
                        importance = .3,
                    )
                }
                targetAtomId = targetAtom.id
                @Suppress("DEPRECATION")
                galaxies.addAtomToGalaxy(targetAtom.id, target.id, owner)
                @Suppress("DEPRECATION")
                galaxies.addAtomToGalaxy(focusAtom.id, currentFocus.id, owner)
            }

            SkyRenderHealth(context).clearForRetry()
            val intent =
                Intent(context, RouteActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            ActivityScenario.launch<RouteActivity>(intent).use {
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

                awaitNode(hasTestTag("memory.galaxy.canvas"))
                val targetGalaxy =
                    hasTestTag("memory.universe.semantic.galaxy/" + targetGalaxyId)
                val focusGalaxy =
                    hasTestTag("memory.universe.semantic.galaxy/" + currentFocusGalaxyId)
                awaitNode(targetGalaxy)
                awaitNode(focusGalaxy)
                Thread.sleep(250)
                compose.waitForIdle()

                shell("mkdir -p /sdcard/Download/InfoSET-native-preview")
                if (touch) {
                    val wave = hasTestTag("memory.record.enter")
                    val panel = hasTestTag("memory.galaxy.focused.info")
                    val atom = hasTestTag("memory.universe.semantic.atom/" + targetAtomId)
                    val current = InstrumentationRegistry.getArguments().getString("atlasVariant") != "baseline"
                    fun frame(stage: String) {
                        compose.awaitUniverseFrame()
                        captureJourneyWindow("sky-$stage.png")
                    }
                    fun overview() {
                        settleCameraFlight()
                        awaitNode(wave)
                        awaitNode(targetGalaxy)
                        compose.onNode(atom).assertDoesNotExist()
                        if (current) compose.assertGalaxyOverview(6)
                    }
                    overview()
                    frame("overview")
                    // Inject into the projected position, never call the semantic click handler.
                    compose.onNode(targetGalaxy).performTouchInput { click() }
                    settleCameraFlight()
                    awaitNode(panel)
                    awaitNode(atom)
                    frame("focus")
                    compose.onNodeWithContentDescription("返回全部星系").performTouchInput { click() }
                    overview()
                    compose.onNode(wave).performTouchInput { click() }
                    settleCameraFlight()
                    awaitNode(panel)
                    frame("wave")
                    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                    overview()
                    val start = compose.onNode(targetGalaxy).fetchSemanticsNode().boundsInRoot.center
                    compose.onNode(hasTestTag("memory.galaxy.canvas")).performTouchInput {
                        down(center)
                        for (i in 1..10) moveTo(center + Offset(width * .024f * i, -height * .007f * i), 32L)
                        up()
                    }
                    overview()
                    val end = compose.onNode(targetGalaxy).fetchSemanticsNode().boundsInRoot.center
                    assertTrue("Orbit must move the selected galaxy", (start - end).getDistance() > 2f)
                    frame("return")
                    return@use
                }
                screenshot("Memory-P8-overview")
                compose.onNode(focusGalaxy).performSemanticsAction(SemanticsActions.OnClick)
                settleCameraFlight()
                awaitNode(hasTestTag("memory.galaxy.focused.info"))
                screenshot("Memory-P8-current-focus")
                compose.onNodeWithContentDescription("返回全部星系").performClick()
                settleCameraFlight()
                awaitNode(targetGalaxy)

                compose
                    .onNode(targetGalaxy)
                    .performSemanticsAction(SemanticsActions.OnClick)
                settleCameraFlight()
                val targetAtom =
                    hasTestTag("memory.universe.semantic.atom/" + targetAtomId)
                awaitNode(targetAtom)
                screenshot("Memory-P8-focused")

                // The book is scoped to the disc. Waiting past the transition also checks
                // that return does not rely on a transient shared-element snapshot.
                compose.onNode(hasTestTag("memory.mode.archive")).performClick()
                settleCameraFlight()
                awaitNode(hasTestTag("memory.archive.galaxy/" + targetGalaxyId))
                awaitNode(hasTestTag("memory.archive.atom/" + targetAtomId))
                compose.onNode(hasTestTag("memory.archive.galaxy/" + currentFocusGalaxyId)).assertDoesNotExist()
                compose.onNode(hasTestTag("memory.mode.sky")).performClick()
                settleCameraFlight()
                awaitNode(hasTestTag("memory.galaxy.focused.info"))
                awaitNode(targetAtom)

                compose
                    .onNode(targetAtom)
                    .performSemanticsAction(SemanticsActions.OnClick)
                awaitNode(hasTestTag("memory.atom.details/" + targetAtomId))
                screenshot("Memory-P8-atom-detail")

                compose.onNodeWithContentDescription("返回星图").performClick()
                awaitNode(targetAtom)
                compose.onNodeWithContentDescription("返回全部星系").performClick()
                settleCameraFlight()
                awaitNode(targetGalaxy)
                screenshot("Memory-P8-returned-overview")

                assertTrue(
                    compose.onAllNodes(targetGalaxy).fetchSemanticsNodes().isNotEmpty()
                )
            }
        } finally {
            runBlocking {
                atoms.deleteAll(owner)
                galaxies.deleteAll(owner)
                store.update { previous }
            }
        }
    }

    private fun settleCameraFlight() {
        compose.mainClock.advanceTimeBy(1_200L)
        compose.waitForIdle()
    }

    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun screenshot(name: String) {
        compose.awaitUniverseFrame()
        shell(
            "screencap -p /sdcard/Download/InfoSET-native-preview/InfoSET-" +
                name +
                ".png"
        )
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
