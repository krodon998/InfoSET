package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Synthetic, on-device preview. All surfaces are the production routes and local DB;
 * no provider requests, memory processing or remote sync are initiated. */
@RunWith(AndroidJUnit4::class)
class DotPreviewMemoryJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    private data class Fixture(val galaxy: String, val name: String, val atom: String)

    @Test fun archiveAndAtom() = withMemory { _, fixture ->
        val canvas = hasTestTag("memory.galaxy.canvas")
        val galaxy = hasTestTag("memory.universe.semantic.galaxy/" + fixture.galaxy)
        await(canvas)
        await(galaxy)
        frame("01-overview")
        compose.onNode(galaxy).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        await(hasTestTag("memory.galaxy.focused.info"))
        frame("02-galaxy")
        open(hasTestTag("memory.mode.archive"))
        settle()
        await(hasTestTag("memory.archive.galaxy/" + fixture.galaxy))
        val atom = hasTestTag("memory.archive.atom/" + fixture.atom)
        await(atom)
        frame("03-galaxy-archive")
        open(atom)
        await(hasTestTag("memory.atom.details/" + fixture.atom))
        frame("04-atom")
    }

    @Test fun processingFolders() = withMemory { scenario, fixture ->
        fun folder(id: String) = hasTestTag("memory.settings." + id)
        open(hasTestTag("memory.galaxy.settings"))
        await(folder("process"))
        frame("10-workbench")
        open(folder("process"))
        await(folder("atom-hub"))
        frame("11-process")
        open(folder("atom-hub"))
        await(folder("organize"))
        frame("12-atom-folder")
        open(folder("windows"))
        absent(folder("windows"))
        frame("13-extraction")
        back(scenario, folder("organize"))
        open(folder("organize"))
        await(hasTestTag("memory.atom." + fixture.atom))
        frame("14-atom-archive")
        back(scenario, folder("organize"))
        back(scenario, folder("galaxies"))
        open(folder("galaxies"))
        await(hasText(fixture.name))
        frame("15-galaxy-workbench")
        open(hasText(fixture.name))
        await(hasTestTag("memory.review.page"))
        frame("16-single-galaxy-workbench")
        back(scenario, hasText(fixture.name))
        back(scenario, folder("decisions"))
        open(folder("decisions"))
        await(hasTestTag("memory.decide"))
        frame("17-decisions")
        back(scenario, folder("dream"))
        open(folder("dream"))
        absent(folder("dream"))
        frame("18-dream")
        back(scenario, folder("recall"))
        open(folder("recall"))
        absent(folder("recall"))
        frame("19-recall")
    }

    @Test fun settingsFolders() = withMemory { scenario, _ ->
        fun folder(id: String) = hasTestTag("memory.settings." + id)
        open(hasTestTag("memory.galaxy.settings"))
        await(folder("settings"))
        open(folder("settings"))
        await(folder("base"))
        frame("20-settings")
        for (id in listOf("base", "models")) {
            open(folder(id))
            absent(folder(id))
            frame("21-" + id)
            back(scenario, folder(id))
        }
        open(folder("process-settings"))
        await(folder("atom-settings"))
        frame("22-processing-settings")
        for (id in listOf("atom-settings", "galaxy-settings", "decision-settings", "dream-settings", "recall-settings")) {
            open(folder(id))
            absent(folder(id))
            frame("23-" + id)
            back(scenario, folder(id))
        }
    }

    private fun withMemory(body: (ActivityScenario<RouteActivity>, Fixture) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(name = "预览专用 · 示例", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = false, atomizationModelEnabled = false)
        val owner = assistant.id.toString()
        try {
            val fixture = runBlocking {
                store.update {
                    it.copy(assistants = it.assistants + assistant, assistantId = assistant.id,
                        memoryUniverseV2 = true)
                }
                galaxies.ensurePrimaryGalaxies(owner)
                val target = galaxies.observe(owner).first().first { it.seedKey == "about_yin" }
                val atom = atoms.create(memoryId = owner, statement = "示例：晴日读书，记录海边的微光。",
                    occurredAt = 1_900_000_000_000L, topic = "示例记忆", importance = .9, pinned = true)
                @Suppress("DEPRECATION")
                galaxies.addAtomToGalaxy(atom.id, target.id, owner)
                atoms.create(memoryId = owner, statement = "示例：暂无归属的晨间笔记。",
                    occurredAt = 1_900_000_200_000L, topic = "漂流星示例", importance = .3)
                Fixture(target.id, target.name, atom.id)
            }
            SkyRenderHealth(context).clearForRetry()
            ActivityScenario.launch<RouteActivity>(
                Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ).use { scenario ->
                val software = hasText("打开 Infoset 软件")
                val memory = hasTestTag("software.axis.memory")
                compose.waitUntil(25_000) {
                    compose.onAllNodes(software).fetchSemanticsNodes().isNotEmpty() ||
                        compose.onAllNodes(memory).fetchSemanticsNodes().isNotEmpty()
                }
                if (compose.onAllNodes(software).fetchSemanticsNodes().isNotEmpty()) open(software)
                open(memory)
                await(hasTestTag("memory.galaxy.canvas"))
                body(scenario, fixture)
            }
        } finally {
            runBlocking {
                atoms.deleteAll(owner)
                galaxies.deleteAll(owner)
                store.update { previous }
            }
        }
    }

    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun absent(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty() }
    }
    private fun open(matcher: SemanticsMatcher) {
        await(matcher)
        val node = compose.onNode(matcher)
        if (!node.isDisplayed()) node.performScrollTo()
        node.assertIsDisplayed().performClick()
        compose.waitForIdle()
    }
    private fun back(scenario: ActivityScenario<RouteActivity>, expected: SemanticsMatcher) {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        await(expected)
        compose.waitForIdle()
    }
    private fun settle() {
        compose.mainClock.advanceTimeBy(1_200L)
        compose.waitForIdle()
    }
    private fun frame(name: String) {
        compose.waitForIdle()
        // Capture the real full device, including current top bar and dock.
        captureJourneyWindow("dot-memory-$name.png")
        Thread.sleep(350)
    }
}
