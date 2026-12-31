package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.RouteActivity
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP9JourneyTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun p9VisualEvidenceAndConflictFlow() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(name = "P9 visual fixture", useGlobalMemory = false)
        val owner = assistant.id.toString()

        var targetGalaxyId = ""
        var highCoreId = ""
        var longAtomId = ""
        var markdownId = ""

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
                val secondary = active.first { it.seedKey == "about_aire" }
                targetGalaxyId = target.id

                val oldLow =
                    atoms.create(
                        memoryId = owner,
                        statement = "P9 oldest low core",
                        occurredAt = 1_600_000_000_000L,
                        topic = "OLD LOW CORE",
                        importance = .05,
                    )
                val highCore =
                    atoms.create(
                        memoryId = owner,
                        statement = "P9 newest pinned high core",
                        occurredAt = 1_990_000_000_000L,
                        topic = "HIGH CORE PINNED",
                        importance = 1.0,
                        pinned = true,
                    )
                val partner =
                    atoms.create(
                        memoryId = owner,
                        statement = "P9 binary partner",
                        occurredAt = 1_980_000_000_000L,
                        topic = "BINARY PARTNER",
                        importance = .72,
                        relations = listOf(highCore.id),
                    )
                atoms.upsert(
                    highCore.copy(
                        stability = .95,
                        confidence = .92,
                        relations = listOf(partner.id),
                        updatedAt = highCore.updatedAt + 1L,
                    )
                )
                val dormant =
                    atoms.create(
                        memoryId = owner,
                        statement = "P9 dormant white dwarf",
                        occurredAt = 1_900_000_000_000L,
                        topic = "DORMANT WHITE DWARF",
                        importance = .82,
                    )
                atoms.upsert(
                    dormant.copy(
                        state = MemoryAtomState.DORMANT,
                        updatedAt = dormant.updatedAt + 1L,
                    )
                )
                val markdown =
                    atoms.create(
                        memoryId = owner,
                        statement = "P9 markdown projected atom",
                        occurredAt = 1_970_000_000_000L,
                        topic = "MARKDOWN ATOM",
                        sourceKind = AtomicMemoryRepository.MARKDOWN_SOURCE,
                        sourceRef = "docs/p9-evidence.md",
                        importance = .55,
                    )
                val longAtom =
                    atoms.create(
                        memoryId = owner,
                        statement =
                        buildString {
                            repeat(520) { index ->
                                append("P9 long detail paragraph ")
                                append(index)
                                append(" · 这是一段用于长正文可达性和编辑冲突截图的记忆内容。")
                                append('\n')
                            }
                        },
                        occurredAt = 1_960_000_000_000L,
                        topic = "P9 LONG DETAIL",
                        importance = .65,
                    )
                highCoreId = highCore.id
                longAtomId = longAtom.id
                markdownId = markdown.id

                val incoming =
                    (1..4).map { index ->
                        atoms.create(
                            memoryId = owner,
                            statement = "P9 evidence $index",
                            occurredAt = 1_950_000_000_000L + index,
                            topic = "EVIDENCE $index",
                            importance = .3,
                            relations = listOf(highCore.id),
                        )
                    }

                val all = listOf(oldLow, highCore, partner, dormant, markdown, longAtom) + incoming
                all.forEach { atom ->
                    @Suppress("DEPRECATION")
                    galaxies.addAtomToGalaxy(atom.id, target.id, owner)
                }
                @Suppress("DEPRECATION")
                galaxies.addAtomToGalaxy(highCore.id, secondary.id, owner)
            }

            SkyRenderHealth(context).clearForRetry()
            shell("mkdir -p /sdcard/Download/InfoSET-native-preview")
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
                awaitNode(targetGalaxy)
                compose.onNode(targetGalaxy).performSemanticsAction(SemanticsActions.OnClick)
                settleFlight()

                val highCore = hasTestTag("memory.universe.semantic.atom/" + highCoreId)
                val longAtom = hasTestTag("memory.universe.semantic.atom/" + longAtomId)
                awaitNode(highCore)
                awaitNode(longAtom)
                compose.waitForIdle()

                // Distinct feature close-ups are projected and checked in MemoryUniverseP14SkyTest.
                // Keep the complete real host, then open an actual Markdown atom before capturing it.
                screenshot("Memory-P9-focused-host")
                val markdownAtom = hasTestTag("memory.universe.semantic.atom/" + markdownId)
                awaitNode(markdownAtom)
                compose.onNode(markdownAtom).performSemanticsAction(SemanticsActions.OnClick)
                settleFlight()
                awaitNode(hasTestTag("memory.atom.details/" + markdownId))
                compose.onNodeWithContentDescription("在文档中编辑").assertExists()
                screenshot("Memory-P9-markdown-atom")
                compose.onNodeWithContentDescription("返回星图").performClick()
                settleFlight()
                awaitNode(longAtom)

                compose.onNode(longAtom).performSemanticsAction(SemanticsActions.OnClick)
                settleFlight()
                awaitNode(hasTestTag("memory.atom.details/" + longAtomId))
                screenshot("Memory-P9-long-detail")
                val reader = compose.onNodeWithTag("memory.atom.detail.body", useUnmergedTree = true)
                fun position() = reader.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
                val initial = position()
                reader.performTouchInput { swipeUp() }
                compose.waitForIdle()
                val after = position()
                assertTrue("The actual detail host must scroll", after > initial)
                reader.performTouchInput { swipeDown() }
                compose.waitForIdle()
                assertTrue(position() < after)
                compose.onNodeWithContentDescription("删除记忆").performClick()
                compose.onNodeWithTag("memory.atom.delete.confirm").assertExists()
                compose.onNode(hasText("取消")).performClick()
                compose.onNodeWithTag("memory.atom.delete.confirm").assertDoesNotExist()

                compose.onNodeWithContentDescription("编辑记忆").performClick()
                awaitNode(hasTestTag("memory.atom.edit/" + longAtomId))
                screenshot("Memory-P9-edit-screen")

                compose
                    .onNodeWithTag("memory.atom.edit.statement")
                    .performTextReplacement("P9 my draft while another path edits the atom")

                runBlocking {
                    val current = requireNotNull(atoms.getAtom(owner, longAtomId))
                    atoms.upsert(
                        current.copy(
                            statement = "P9 database version changed elsewhere",
                            updatedAt = current.updatedAt + 10_000L,
                        )
                    )
                }

                compose.onNodeWithTag("memory.atom.edit.save").performClick()
                awaitNode(hasTestTag("memory.atom.edit.conflict"))
                screenshot("Memory-P9-optimistic-conflict")

                compose.onNodeWithContentDescription("返回记忆详情").performClick()
                awaitNode(hasTestTag("memory.atom.details/" + longAtomId))
                compose.onNodeWithContentDescription("返回星图").performClick()
                awaitNode(longAtom)

                compose.onNodeWithTag("memory.galaxy.focused.info").performClick()
                awaitUnmergedNode(hasTestTag("memory.galaxy.card.scrim"))
                screenshot("Memory-P9-galaxy-card-read-only")
            }
        } finally {
            runBlocking {
                atoms.deleteAll(owner)
                galaxies.deleteAll(owner)
                store.update { previous }
            }
        }
    }

    private fun settleFlight() {
        compose.mainClock.advanceTimeBy(1_200L)
        compose.waitForIdle()
    }

    private fun awaitNode(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) {
            compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun awaitUnmergedNode(matcher: SemanticsMatcher) {
        compose.waitUntil(25_000) {
            compose.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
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
