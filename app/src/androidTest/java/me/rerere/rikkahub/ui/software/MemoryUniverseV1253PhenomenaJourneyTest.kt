package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryUniverseEventEntity
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import me.rerere.rikkahub.ui.pages.software.universe.events.SkyIdleMotionAllowed
import me.rerere.rikkahub.ui.pages.software.universe.events.SkyPhenomenonKind
import me.rerere.rikkahub.ui.pages.software.universe.events.SkyPhenomenonProgress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class MemoryUniverseV1253PhenomenaJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test
    fun overviewShowsActualBurstAndCaptureMissingLensNeverLocksAndFocusFinishesInterruptedEvent() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val dao = koin.get<AppDatabase>().memoryUniverseDao()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(name = "Synthetic sky journey", useGlobalMemory = false)
        val owner = assistant.id.toString()
        val ids = mutableListOf<String>()
        val targetGalaxy: String
        try {
            targetGalaxy = runBlocking {
                store.update {
                    it.copy(
                        assistants = it.assistants + assistant, assistantId = assistant.id,
                        memoryUniverseV2 = true, memoryUniverseSafeView = false,
                    )
                }
                galaxies.ensurePrimaryGalaxies(owner)
                val target = galaxies.observe(owner).first().first { it.seedKey == "current_focus" }.id
                repeat(4) { i ->
                    val atom = atoms.create(memoryId = owner, statement = "Synthetic visible star " + i,
                        occurredAt = System.currentTimeMillis() - i * 1000L, topic = "合成星轨", importance = .8)
                    ids += atom.id
                    @Suppress("DEPRECATION")
                    galaxies.addAtomToGalaxy(atom.id, target, owner)
                }
                // A clean viewing session: the real projector has already
                // generated these setup events, so they do not steal the quota.
                koin.get<EventRunner>().run(owner)
                dao.markAllEventsSeen(owner, System.currentTimeMillis())
                target
            }

            fun insert(id: String, kind: String, subjectKind: String, subject: String, related: List<String>) {
                val now = System.currentTimeMillis()
                runBlocking {
                    check(dao.insertEvent(MemoryUniverseEventEntity(
                        id = owner + id, memoryId = owner, kind = kind,
                        subjectKind = subjectKind, subjectId = subject,
                        relatedIdsJson = if (related.isEmpty()) "[]" else related.joinToString(prefix = "[\"", separator = "\",\"", postfix = "\"]"),
                        occurredAt = now, sourceKind = "ATOM", sourceId = "synthetic-" + id,
                        intensity = .9, payloadJson = "{}", createdAt = now,
                    )) != -1L)
                }
            }
            fun seen(id: String) = runBlocking {
                dao.events(owner, System.currentTimeMillis(), 200, 0).single { it.id == owner + id }.seenAt
            }
            fun canvasConfig() = compose.onNodeWithTag("memory.galaxy.canvas").fetchSemanticsNode().config
            fun kind() = canvasConfig().getOrNull(SkyPhenomenonKind).orEmpty()
            fun progress() = canvasConfig().getOrNull(SkyPhenomenonProgress) ?: 0f
            fun tick() {
                compose.mainClock.advanceTimeBy(48L)
                compose.waitForIdle()
                Thread.sleep(15L)
            }
            fun until(reason: String, condition: () -> Boolean) {
                repeat(300) { if (condition()) return; tick() }
                error(reason + "; last=" + kind() + " progress=" + progress())
            }
            fun mid(expected: String) {
                until("No rendered mid-frame " + expected) { kind() == expected && progress() in .24f..0.72f }
            }

            SkyRenderHealth(context).clearForRetry()
            val intent = Intent(context, RouteActivity::class.java)
                .setAction(Intent.ACTION_VIEW).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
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
                compose.waitUntil(25_000) { compose.onAllNodes(memoryAxis).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(memoryAxis).performClick()
                val galaxyTag = hasTestTag("memory.universe.semantic.galaxy/" + targetGalaxy)
                compose.waitUntil(25_000) { compose.onAllNodes(galaxyTag).fetchSemanticsNodes().isNotEmpty() }
                compose.awaitUniverseFrame()
                compose.mainClock.autoAdvance = false
                try {
                    val atomTag = "memory.universe.semantic.atom/" + ids.first()
                    compose.onNodeWithTag(atomTag).assertDoesNotExist()
                    // A visible primary, missing second anchor. It must not
                    // lock the sky or use a viewing receipt, even after 4s.
                    insert("lens", "LENS", "ATOM", ids.first(), listOf("not-present"))
                    repeat(90) { tick(); assertTrue("Invisible lens took playback", kind().isEmpty()) }
                    assertNull(seen("lens"))
                    assertTrue("Idle sky gate must remain open", canvasConfig().getOrNull(SkyIdleMotionAllowed) == true)

                    insert("burst", "STARBURST", "SOURCE", "synthetic-source", ids)
                    mid("STARBURST")
                    assertFalse(canvasConfig().getOrNull(SkyIdleMotionAllowed) == true)
                    compose.awaitUniverseFrame()
                    captureJourneyWindow("v1253-phenomena-overview-starburst.png")
                    assertNull(seen("burst"))
                    until("Burst never gained an actual completion receipt") { seen("burst") != null && kind().isEmpty() }

                    insert("capture", "CAPTURE", "GALAXY", targetGalaxy, ids)
                    mid("CAPTURE")
                    compose.awaitUniverseFrame()
                    captureJourneyWindow("v1253-phenomena-overview-capture.png")
                    compose.onNodeWithTag(atomTag).assertDoesNotExist()
                    // The user can still enter the galaxy in the middle of the
                    // animation. The interrupted overview does not mark seen.
                    compose.onNode(galaxyTag).performSemanticsAction(SemanticsActions.OnClick)
                    assertNull(seen("capture"))
                    until("Focus not reached") {
                        compose.onAllNodes(hasTestTag(atomTag)).fetchSemanticsNodes().isNotEmpty()
                    }
                    mid("CAPTURE")
                    compose.awaitUniverseFrame()
                    captureJourneyWindow("v1253-phenomena-focused-capture.png")
                    until("Focused event never completed") { seen("capture") != null && kind().isEmpty() }

                    compose.onNodeWithContentDescription("返回全部星系").performClick()
                    until("Overview not restored") { compose.onAllNodes(galaxyTag).fetchSemanticsNodes().isNotEmpty() }
                    repeat(65) { tick(); assertTrue("Completed event replayed", kind().isEmpty()) }
                    assertNull(seen("lens"))
                    assertTrue(seen("burst") != null && seen("capture") != null)
                    compose.onNodeWithTag(atomTag).assertDoesNotExist()
                } finally {
                    compose.mainClock.autoAdvance = true
                }
            }
        } finally {
            runBlocking {
                dao.clearEvents(owner)
                atoms.deleteAll(owner)
                galaxies.deleteAll(owner)
                store.update { previous }
            }
        }
    }
}
