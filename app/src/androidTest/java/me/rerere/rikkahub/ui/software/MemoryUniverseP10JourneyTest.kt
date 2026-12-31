package me.rerere.rikkahub.ui.software

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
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
import me.rerere.rikkahub.data.db.entity.MemoryGalaxyProposalEntity
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.AtomicMemoryRepository
import me.rerere.rikkahub.data.repository.MemoryGalaxyRepository
import me.rerere.rikkahub.ui.pages.software.SkyRenderHealth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MemoryUniverseP10JourneyTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun u3_archiveSearchFiltersMultiMembershipRestoreAndLocate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxyRepository = koin.get<MemoryGalaxyRepository>()
        val galaxyService = koin.get<MemoryGalaxyService>()
        val database = koin.get<AppDatabase>()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(name = "P10 archive journey", useGlobalMemory = false)
        val owner = assistant.id.toString()

        val chapterIds = mutableListOf<String>()
        var multiId = ""
        var dormantId = ""
        var reviewAtomId = ""
        var reviewGalaxyId = ""
        var archivedSeedId = ""

        try {
            runBlocking {
                store.update {
                    it.copy(
                        assistants = it.assistants + assistant,
                        assistantId = assistant.id,
                        memoryUniverseV2 = true,
                    )
                }
                galaxyRepository.ensurePrimaryGalaxies(owner)
                val active = galaxyRepository.observe(owner).first()
                val first = active.first { it.seedKey == "about_yin" }
                val second = active.first { it.seedKey == "about_aire" }
                chapterIds.addAll(listOf(first.id, second.id))
                val archivedSeed = active.first { it.seedKey == "long_arcs" }
                archivedSeedId = archivedSeed.id

                repeat(18) { i ->
                    atoms.create(
                        memoryId = owner,
                        statement = "P10 scroll fixture $i",
                        topic = "Scroll $i",
                    )
                }
                val multi =
                    atoms.create(
                        memoryId = owner,
                        statement = "P10 searchable multi membership memory",
                        topic = "P10 SEARCHABLE MULTI",
                        importance = .9,
                        pinned = true,
                    )
                multiId = multi.id
                @Suppress("DEPRECATION")
                galaxyRepository.addAtomToGalaxy(multi.id, first.id, owner)
                @Suppress("DEPRECATION")
                galaxyRepository.addAtomToGalaxy(multi.id, second.id, owner)

                val dormant =
                    atoms.create(
                        memoryId = owner,
                        statement = "P10 dormant archive filter memory",
                        topic = "P10 DORMANT",
                        importance = .7,
                    )
                dormantId = dormant.id
                atoms.upsert(
                    dormant.copy(
                        state = MemoryAtomState.DORMANT,
                        updatedAt = dormant.updatedAt + 1L,
                    )
                )
                @Suppress("DEPRECATION")
                galaxyRepository.addAtomToGalaxy(dormant.id, first.id, owner)

                val reviewAtom =
                    atoms.create(
                        memoryId = owner,
                        statement = "P10 review proposal memory",
                        topic = "P10 REVIEW PROPOSAL",
                    )
                reviewAtomId = reviewAtom.id
                reviewGalaxyId = "p10-review:" + UUID.randomUUID()
                val now = System.currentTimeMillis()
                database
                    .memoryGalaxyDao()
                    .upsertGalaxy(
                        MemoryGalaxyEntity(
                            id = reviewGalaxyId,
                            memoryId = owner,
                            name = "P10 历史待整理",
                            description = "P10 read-only review fixture",
                            colorKey = "silver",
                            createdByActorId = "migration:test",
                            createdAt = now - 86_400_000L,
                            updatedAt = now,
                            origin = "MIGRATION",
                            status = "REVIEW",
                            revision = 1,
                        )
                    )
                database
                    .memoryGalaxyDao()
                    .upsertMembership(
                        MemoryGalaxyMembershipEntity(
                            galaxyId = reviewGalaxyId,
                            atomId = reviewAtom.id,
                            addedByActorId = "migration:test",
                            createdAt = now,
                            origin = "MIGRATION",
                        )
                    )
                database
                    .memoryUniverseDao()
                    .upsertProposal(
                        MemoryGalaxyProposalEntity(
                            id = "p10-proposal:" + UUID.randomUUID(),
                            memoryId = owner,
                            kind = "CAPTURE",
                            status = "PENDING",
                            fingerprint = "p10:" + UUID.randomUUID(),
                            payloadJson =
                            "{\"sourceIds\":[],\"targetId\":\"" +
                                first.id +
                                "\",\"atomIds\":[\"" +
                                reviewAtom.id +
                                "\"],\"expectedRevisions\":{\"" +
                                first.id +
                                "\":" +
                                first.revision +
                                "}}",
                            basisJson =
                            "{\"memberIds\":[\"" +
                                reviewAtom.id +
                                "\"]}",
                            score = .9,
                            runsObserved = 2,
                            firstSeenAt = now - 1_000L,
                            lastSeenAt = now,
                            createdAt = now - 1_000L,
                            updatedAt = now,
                        )
                    )

                galaxyService.archive(
                    library = owner,
                    actor = UniverseActor.User,
                    galaxyId = archivedSeed.id,
                    expectedRevision = archivedSeed.revision,
                    reason = "P10 archived Seed fixture",
                )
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
                compose.onNodeWithTag("memory.mode.archive").performClick()
                awaitNode(hasTestTag("memory.archive.list"))
                for (id in chapterIds) {
                    val chapter = hasTestTag("memory.archive.galaxy/$id")
                    awaitNode(chapter)
                    compose.onNode(chapter).performClick()
                }

                compose.waitUntil(15_000) {
                    compose
                        .onAllNodes(hasTestTag("memory.archive.atom/" + multiId))
                        .fetchSemanticsNodes()
                        .size >= 2
                }
                screenshot("Memory-P10-archive-multi-membership")
                val list = compose.onNodeWithTag("memory.archive.list")
                // The eighteen scroll fixtures are intentionally unassigned.
                // The daily archive now folds drifting stars by design: reveal
                // that real chapter before asserting physical lazy-list scrolling.
                val drift = hasTestTag("memory.archive.drift.toggle")
                list.performScrollToNode(drift)
                awaitNode(drift and hasStateDescription("已收起"))
                compose.onNode(drift).assertIsDisplayed().performClick()
                awaitNode(drift and hasStateDescription("已展开"))
                list.performScrollToIndex(0)
                compose.waitForIdle()
                fun axis() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                fun position() = axis().value()
                val initial = position()
                assertTrue("Expanded drifting chapter must provide actual scroll range", axis().maxValue() > initial)
                // Start and end inside the reading surface, not the floating Dock.
                list.performTouchInput { swipeUp(startY = height * .72f, endY = height * .30f) }
                compose.waitForIdle()
                assertTrue("A drag in the daily archive must move the list", position() > initial)
                compose.onNodeWithTag("memory.archive.search.open").assertIsDisplayed()
                list.performScrollToIndex(0)

                // The daily player index is intentionally compact. Open the
                // existing archive search surface to reveal its filter strip.
                compose.onNodeWithTag("memory.archive.more").assertDoesNotExist()
                compose.onNodeWithTag("memory.archive.search.open").performClick()
                awaitNode(hasTestTag("memory.archive.search"))
                val more = hasTestTag("memory.archive.more")
                val dormant = hasTestTag("memory.archive.filter/dormant")
                awaitNode(more and hasStateDescription("已收起"))
                // Search and keyboard can move the top inset. Let their
                // layout settle before touching the actual More button.
                compose.waitForIdle()
                list.performScrollToIndex(0)
                compose.waitForIdle()
                compose.onNode(more and hasStateDescription("已收起")).assertIsDisplayed()
                    .performTouchInput { click() }
                try {
                    awaitNode(more and hasStateDescription("已展开"))
                    awaitNode(dormant)
                } catch (failure: Exception) {
                    // Log only stable control tags/states, never archive text.
                    val controls = compose.onAllNodes(SemanticsMatcher("archive filter controls") { node ->
                        node.config.getOrNull(SemanticsProperties.TestTag)?.let {
                            it == "memory.archive.more" || it.startsWith("memory.archive.filter/")
                        } == true
                    }, useUnmergedTree = true).fetchSemanticsNodes().take(12).map {
                        it.config.getOrNull(SemanticsProperties.TestTag) to
                            it.config.getOrNull(SemanticsProperties.StateDescription)
                    }
                    android.util.Log.e("P10ArchiveFilter", controls.toString())
                    throw failure
                }
                fun selectFilter(name: String) {
                    list.performScrollToIndex(0)
                    val selector = hasTestTag("memory.archive.filter/" + name)
                    awaitNode(selector)
                    compose.onNode(selector).performSemanticsAction(SemanticsActions.OnClick)
                    awaitNode(selector and isSelected())
                }
                selectFilter("dormant")
                val dormantRow = hasTestTag("memory.archive.atom/" + dormantId)
                list.performScrollToNode(dormantRow)
                awaitNode(dormantRow)
                compose.onNode(dormantRow).assertIsDisplayed()

                selectFilter("review_galaxies")
                val reviewRow = hasTestTag("memory.archive.review/" + reviewGalaxyId)
                list.performScrollToNode(reviewRow)
                awaitNode(reviewRow)
                compose.onNode(reviewRow).assertIsDisplayed()
                screenshot("Memory-P10-review-read-only")

                selectFilter("archived_galaxies")
                val archivedRow = hasTestTag("memory.archive.archived/" + archivedSeedId)
                list.performScrollToNode(archivedRow)
                awaitNode(archivedRow)
                compose.onNode(archivedRow).assertIsDisplayed()
                awaitNode(hasText("默认 Galaxy"))
                compose
                    .onNodeWithTag("memory.archive.archived.restore/" + archivedSeedId)
                    .performClick()
                compose.waitUntil(15_000) {
                    compose
                        .onAllNodes(hasTestTag("memory.archive.archived/" + archivedSeedId))
                        .fetchSemanticsNodes()
                        .isEmpty()
                }
                assertEquals(
                    "ACTIVE",
                    runBlocking {
                        database
                            .memoryGalaxyDao()
                            .getGalaxy(archivedSeedId)
                            ?.status
                    },
                )

                selectFilter("all")
                // Search is already open: continue typing into the same field.
                awaitNode(hasTestTag("memory.archive.search"))
                compose
                    .onNodeWithTag("memory.archive.search")
                    .performTextInput("P10 SEARCHABLE MULTI")
                compose.waitUntil(15_000) {
                    compose
                        .onAllNodes(hasTestTag("memory.archive.atom/" + multiId))
                        .fetchSemanticsNodes()
                        .size == 1
                }
                screenshot("Memory-P10-search")

                compose.onNode(hasTestTag("memory.archive.atom/" + multiId)).performClick()
                awaitNode(hasTestTag("memory.atom.details/" + multiId))
                screenshot("Memory-P10-detail")

                captureLocatedStar(multiId)
                // The helper has already checked the real sky and then
                // pressed its Back control. The expected destination is the
                // same archive detail, not a second sky canvas.
                awaitNode(hasTestTag("memory.atom.details/" + multiId))
                compose.onNodeWithTag("memory.atom.details/" + multiId).assertIsDisplayed()
                compose.onNode(hasTestTag("memory.universe.semantic.atom/" + multiId) and isSelected())
                    .assertDoesNotExist()

                assertTrue(
                    compose
                        .onAllNodes(hasTestTag("memory.atom.details/" + multiId))
                        .fetchSemanticsNodes()
                        .isNotEmpty()
                )
            }
        } finally {
            runBlocking {
                atoms.deleteAll(owner)
                galaxyRepository.deleteAll(owner)
                store.update { previous }
            }
        }
    }

    private fun captureLocatedStar(atomId: String) {
        // Stop on the real selection before verifying that Back restores the reader.
        val target = hasTestTag("memory.universe.semantic.atom/" + atomId) and isSelected()
        val clock = compose.mainClock
        val previous = clock.autoAdvance
        clock.autoAdvance = false
        try {
            compose.onNode(hasText("◎ 在星图中定位")).performClick()
            compose.waitUntil(25_000) {
                clock.advanceTimeBy(64L)
                compose.onAllNodes(target).fetchSemanticsNodes().size == 1
            }
            compose.onNodeWithTag("memory.atom.details/" + atomId).assertDoesNotExist()
            val star = compose.onNode(target).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val sky = compose.onNodeWithTag("memory.galaxy.canvas").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            // Atom semantics exist only inside a focused galaxy. The total map
            // exposes galaxies, never atom entry points.
            val overviewGalaxies = SemanticsMatcher("total map galaxy nodes") { node ->
                node.config.getOrNull(SemanticsProperties.TestTag)
                    ?.startsWith("memory.universe.semantic.galaxy/") == true
            }
            assertTrue("Locate must target a single galaxy, not the total map",
                compose.onAllNodes(overviewGalaxies).fetchSemanticsNodes().isEmpty())
            assertTrue("Located star is off centre: $star in $sky", (star.center - sky.center).getDistance() <= 2f)
            screenshot("Memory-P10-locate")
        } finally {
            clock.autoAdvance = previous
        }
        // A timeout may fade the marker, never reopen the sheet while the user is exploring.
        clock.advanceTimeBy(4_000L)
        compose.waitForIdle()
        compose.onNodeWithTag("memory.atom.details/" + atomId).assertDoesNotExist()
        compose.onNodeWithContentDescription("返回记忆详情").performClick()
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
