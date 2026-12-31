package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyEntity
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyMembershipEntity
import me.rerere.rikkahub.data.memory.universe.events.EventRunner
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class MemoryUniverseV1254GalaxyIdentityJourneyTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun allSevenGalaxiesHaveTheSameIdentityInActualSkyRecordAndLyrics() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val database = koin.get<AppDatabase>()
        val dao = database.memoryGalaxyDao()
        val events = database.memoryUniverseDao()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(id = Uuid.parse("94852cf2-a285-458f-8fc2-94f034ad4f02"), name = "Synthetic galaxy identity", useGlobalMemory = false)
        val owner = assistant.id.toString()
        val rows: List<MemoryGalaxyEntity>
        try {
            rows = runBlocking {
                store.update { it.copy(assistants = it.assistants.filterNot { a -> a.id == assistant.id } + assistant,
                    assistantId = assistant.id, memoryUniverseV2 = true, memoryUniverseSafeView = false) }
                galaxies.ensurePrimaryGalaxies(owner)
                val definitions = galaxies.observe(owner).first()
                val forms = listOf("ring", "elliptical", "irregular", "spiral", "dwarf", "ring")
                val fixture = definitions.mapIndexed { i, item -> requireNotNull(dao.getGalaxy(item.id)).copy(formHint = forms[i]) } +
                    MemoryGalaxyEntity(id = owner + ":custom", memoryId = owner, name = "自定义星系", colorKey = "violet",
                        createdByActorId = owner, createdAt = 1_700_000_000_000L, updatedAt = 1_700_000_000_000L, formHint = "ring")
                fixture.forEachIndexed { i, row ->
                    dao.upsertGalaxy(row)
                    repeat(3) { j ->
                        val atom = atoms.create(memoryId = owner, statement = "合成测试星系 ${i+1} · 记忆 ${j+1}",
                            occurredAt = 1_700_000_000_000L + i*1000L+j, importance = if (j == 0) .9 else .5,
                            pinned = j == 0, topic = "视觉测试")
                        dao.insertMembership(MemoryGalaxyMembershipEntity(row.id, atom.id, owner, 1_700_000_000_000L + j,
                            if (j == 0) "ANCHOR" else "MEMBER"))
                    }
                }
                koin.get<EventRunner>().run(owner)
                events.markAllEventsSeen(owner, System.currentTimeMillis())
                fixture
            }
            assertEquals(7, rows.size)
            SkyRenderHealth(context).clearForRetry()
            ActivityScenario.launch<RouteActivity>(Intent(context, RouteActivity::class.java).setAction(Intent.ACTION_VIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)).use {
                val openSoftware = hasText("打开 Infoset 软件")
                val memoryAxis = hasTestTag("software.axis.memory")
                compose.waitUntil(25_000) { exists(openSoftware) || exists(memoryAxis) }
                if (exists(openSoftware)) compose.onNode(openSoftware).performClick()
                await(memoryAxis)
                compose.onNode(memoryAxis).performClick()
                fun overview() { settle(); compose.assertGalaxyOverview(7); compose.awaitUniverseFrame() }
                fun name(row: MemoryGalaxyEntity) = hasTestTag("memory.galaxy.focused.name") and hasText(row.name)
                fun face(row: MemoryGalaxyEntity) { settle(); await(name(row)); compose.onNode(name(row)).assertExists(); compose.awaitUniverseFrame() }
                fun frame(label: String) { compose.awaitUniverseFrame(); captureJourneyWindow("v1254-identity-$label.png") }
                overview()
                frame("overview")
                rows.forEachIndexed { i, row ->
                    val target = hasTestTag("memory.universe.semantic.galaxy/" + row.id)
                    await(target)
                    // First case uses the actual hit box; other cases use the same
                    // accessible user route rather than bypassing the real scene/navigation.
                    if (i == 0) compose.onNode(target).performTouchInput { click() }
                    else compose.onNode(target).performSemanticsAction(SemanticsActions.OnClick)
                    face(row)
                    frame("${i+1}-disc")
                    compose.onNodeWithTag("memory.record.face").performClick()
                    settle()
                    await(hasTestTag("memory.record.mini.disc"))
                    await(hasText(row.name))
                    frame("${i+1}-lyrics")
                    compose.onNodeWithTag("memory.record.face").performClick()
                    face(row)
                    // Cover direct record switching as well as return-to-overview.
                    if (i == rows.lastIndex) {
                        val queue = hasTestTag("memory.record.queue")
                        compose.mainClock.autoAdvance = false
                        try {
                            val action = hasContentDescription("切换星系") and hasClickAction()
                            await(action)
                            compose.onNode(action).performSemanticsAction(SemanticsActions.OnClick)
                            settle(); await(queue)
                            val expand = SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
                            await(expand)
                            val distance = compose.onNode(queue).fetchSemanticsNode().boundsInRoot.height * .8f
                            assertTrue(distance > 0f)
                            compose.onNode(expand).performTouchInput { swipe(center, center - Offset(0f, distance), 500) }
                            settle(); await(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))
                            frame("queue")
                            val first = hasText(rows.first().name) and hasAnyAncestor(queue) and hasClickAction()
                            await(first)
                            compose.onNode(first).performSemanticsAction(SemanticsActions.OnClick)
                            settle(); await(name(rows.first()))
                            compose.waitUntil(25_000) { compose.mainClock.advanceTimeBy(160); !exists(queue) }
                        } finally { compose.mainClock.autoAdvance = true }
                        face(rows.first())
                        frame("switched-disc")
                    }
                    compose.onNode(hasContentDescription("返回全部星系") and hasClickAction()).performClick()
                    overview()
                }
                frame("returned-overview")
            }
            runBlocking {
                rows.forEach { row ->
                    val after = requireNotNull(dao.getGalaxy(row.id))
                    assertEquals(row.colorKey, after.colorKey)
                    assertEquals(row.formHint, after.formHint)
                }
            }
        } finally {
            runBlocking {
                events.clearEvents(owner)
                atoms.deleteAll(owner)
                galaxies.deleteAll(owner)
                store.update { previous }
            }
        }
    }

    private fun exists(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    private fun await(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) {
            if (!compose.mainClock.autoAdvance) compose.mainClock.advanceTimeBy(160L)
            exists(matcher)
        }
    }
    private fun settle() { compose.mainClock.advanceTimeBy(1_200L); compose.waitForIdle() }
}
