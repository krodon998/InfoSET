package me.rerere.rikkahub.ui.software

import androidx.compose.ui.test.hasAnyAncestor
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.data.ai.ledgerDocument
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.repository.MemoryRepository
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.click
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.isEnabled
import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performImeAction
import me.rerere.rikkahub.data.runtime.MemoryMeter
import androidx.compose.ui.test.performScrollToNode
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

    private data class Fixture(val galaxy: String, val name: String, val atom: String, val galaxyCount: Int)

    @Test fun compactScreens() = withMemory { _, fixture ->
        val configuration = InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration
        check(configuration.fontScale >= 1.9f && configuration.screenWidthDp <= 330)
        compose.assertGalaxyOverview(6)
        val canvas = hasTestTag("memory.galaxy.canvas")
        compose.onNode(canvas).assertIsDisplayed()
        val mode = hasTestTag("memory.mode.archive") and hasClickAction()
        compose.onNode(mode).assertIsDisplayed()
        compose.awaitUniverseFrame()
        frame("compact-sky")
        open(mode)
        val list = hasTestTag("memory.archive.list")
        val group = hasTestTag("memory.archive.galaxy/" + fixture.galaxy)
        await(list)
        settle()
        compose.onNode(list).performScrollToNode(group)
        compose.onNode(group).assertIsDisplayed()
        compose.awaitUniverseFrame()
        frame("compact-archive")
    }

    @Test fun archiveAndAtom() = withMemory(recordDemo = true) { _, fixture ->
        val canvas = hasTestTag("memory.galaxy.canvas")
        val galaxy = hasTestTag("memory.universe.semantic.galaxy/" + fixture.galaxy)
        await(canvas)
        await(galaxy)
        // Semantic nodes may publish before the native renderer has presented
        // its first frame. Match Atlas' verified six-galaxy overview handshake.
        compose.assertGalaxyOverview(6)
        compose.awaitUniverseFrame()
        Thread.sleep(900L)
        frame("01-overview")
        compose.onNode(galaxy).performSemanticsAction(SemanticsActions.OnClick)
        settle()
        await(hasTestTag("memory.galaxy.focused.info"))
        compose.awaitUniverseFrame()
        frame("02-galaxy")
        if (!atlasBefore) {
            val surface = compose.onNode(canvas)
            surface.performTouchInput {
                swipe(androidx.compose.ui.geometry.Offset(width * .56f, height * .35f),
                    androidx.compose.ui.geometry.Offset(width * .34f, height * .28f), 600)
            }
            settle()
            frame("02-orbit")
            if (!baseline1246) {
                absent(hasTestTag("memory.decision.lens"))
                absent(hasTestTag("memory.decision.archive"))
            }
        }
        open(hasTestTag("memory.record.face"))
        settle()
        await(hasTestTag("memory.record.lyrics"))
        compose.onNode(hasTestTag("memory.record.mini.disc")).assertIsDisplayed()
        frame("02-lyrics")
        open(hasTestTag("memory.record.face"))
        settle()
        val queue = hasTestTag("memory.record.queue")
        // A modal sheet over an animated sky can keep registering frame work.
        // Advance finite clock steps from entry through drag, dismissal and
        // archive transition, rather than waiting for every animation to end.
        val mode = hasTestTag("memory.mode.archive") and hasClickAction()
        val list = hasTestTag("memory.archive.list")
        val group = hasTestTag("memory.archive.galaxy/" + fixture.galaxy)
        val atom = hasTestTag("memory.archive.atom/" + fixture.atom)
        compose.mainClock.autoAdvance = false
        try {
            archiveStep("open record queue", hasContentDescription("切换星系") and hasClickAction(), queue)
            val expand = SemanticsMatcher.keyIsDefined(SemanticsActions.Expand)
            val collapse = SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse)
            boundedArchiveWait("partially expanded queue handle", expand)
            // The sheet handle is one expandable accessibility target. Its two
            // printed counts are real *children* merged by Material's semantics.
            // Capture first even on failure so a bad count can be inspected.
            frame("02-queue")
            if (atlasFollowup && !beforeFollowup) {
                val left = hasTestTag("memory.record.queue.galaxyCount") and hasText("${fixture.galaxyCount} 星系")
                val right = hasTestTag("memory.record.queue.driftCount") and hasText("1 漂流星")
                val unmerged = true
                compose.waitUntil(12_000) {
                    compose.mainClock.advanceTimeBy(160L)
                    listOf(left, right).all { compose.onAllNodes(it, useUnmergedTree = unmerged).fetchSemanticsNodes().size == 1 }
                }
                val l = compose.onNode(left, useUnmergedTree = unmerged).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                val r = compose.onNode(right, useUnmergedTree = unmerged).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
                check(l.right < r.left && kotlin.math.abs(l.center.y-r.center.y) < maxOf(l.height,r.height)*.5f) {
                    "Counts do not flank the same real playlist handle: $l $r"
                }
                if (after1249) {
                    val inset = with(compose.density) { 30.dp.toPx() }
                    val width = compose.onNode(queue).fetchSemanticsNode().boundsInRoot.width
                    val name = compose.onAllNodes(hasTestTag("memory.record.queue.name"), useUnmergedTree = true)
                        .fetchSemanticsNodes().first().boundsInRoot
                    check(l.left >= inset && width-r.right >= inset && kotlin.math.abs(l.left-name.left) <= 2f) {
                        "Queue labels do not align on the safe side margins"
                    }
                }
            }
            // Drag the actual sheet handle upward, not inside the nested
            // LazyColumn where a list scroll can consume the pointer movement.
            val queueNode = compose.onNode(queue).fetchSemanticsNode()
            val dragDistance = compose.runOnIdle { queueNode.boundsInRoot.height * .8f }
            check(dragDistance > 0f) { "Queue must have laid-out content to expand" }
            android.util.Log.i("DotMemoryPreview", "Drag queue handle to expanded state")
            compose.onNode(expand).performTouchInput {
                swipe(center, center - androidx.compose.ui.geometry.Offset(0f, dragDistance), 500)
            }
            compose.mainClock.advanceTimeBy(1_200L)
            boundedArchiveWait("fully expanded queue handle", collapse)
            frame("02-expanded")
            archiveStep("select fixture galaxy", hasText(fixture.name) and hasAnyAncestor(queue) and hasClickAction(),
                hasTestTag("memory.galaxy.focused.info"))
            boundedArchiveAbsent("record queue dismissed", queue)
            // In player mode the total archive switch belongs only to the
            // overview (GalaxyRecordSurface: focused == null).
            archiveStep("return to total sky", hasContentDescription("返回全部星系") and hasClickAction(), mode)
            archiveStep("open total archive", mode, list)
            boundedArchiveWait("archive list", list)
            frame("03-folded")
            // The new total archive folds galaxy chapters by default. It is
            // a real lazy list, so reveal this fixture's exact galaxy first.
            if (compose.onAllNodes(group).fetchSemanticsNodes().isEmpty()) {
                compose.onNode(list).performScrollToNode(group)
                compose.mainClock.advanceTimeBy(400L)
            }
            boundedArchiveWait("fixture galaxy header", group)
            if (compose.onAllNodes(atom).fetchSemanticsNodes().isEmpty()) {
                archiveStep("expand fixture galaxy", group and hasClickAction(), atom)
            }
            boundedArchiveWait("fixture atom row", atom)
            compose.onNode(atom).assertIsDisplayed()
            frame("03-galaxy-archive")
            archiveStep("open exact atom", atom and hasClickAction(),
                hasTestTag("memory.atom.details/" + fixture.atom))
            frame("04-atom")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    /** Actual user path: memory sky -> settings -> processing -> atom archive.
     * The floating capsule overlays a scrollable viewport; the last item can
     * still be brought above it, and none of its five actions can be lost.
     * All bodies are synthetic; every costly/destructive dialog is cancelled. */
    @Test fun v1260ArchiveFloatingSelection() = withMemory(isolate = true) { scenario, _ ->
        val koin = GlobalContext.get()
        val repository = koin.get<AtomicMemoryRepository>()
        val store = koin.get<SettingsStore>()
        val owner = runBlocking { store.awaitLoaded().assistantId.toString() }
        val suffix = InstrumentationRegistry.getArguments().getString("archiveDockVariant") ?: "normal"
        val config = InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration
        check((config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES)
        if (suffix == "compact") check(config.screenWidthDp <= 310 && config.fontScale >= 1.5f)
        else check(config.screenWidthDp >= 340)
        val fixtureRows = runBlocking {
            repeat(123) { i ->
                repository.create(memoryId = owner, statement = "合成多选记忆 ${i + 1}：午后的书页与观察记录，完整保留来源；这条不会发给模型。",
                    occurredAt = 1_800_000_000_000L + i * 1000L)
            }
            val directory = koin.get<MemoryGalaxyRepository>().observe(owner).first()
            me.rerere.rikkahub.ui.pages.assistant.detail.filterWorkspaceAtoms(
                repository.observeVisibleAtoms(owner).first(), directory, "drifting", false)
        }
        check(fixtureRows.size == 124)
        fun folder(id: String) = hasTestTag("memory.settings." + id)
        open(hasTestTag("memory.galaxy.settings"))
        open(folder("process"))
        open(folder("atom-hub"))
        open(folder("organize"))
        open(hasText("全部 ▾"))
        open(hasTestTag("memory.atom.filter.drifting"))
        val firstTag = "memory.atom." + fixtureRows.first().id
        await(hasTestTag(firstTag))
        val viewport = compose.onNodeWithTag("memory.atom.viewport", useUnmergedTree = true)
        val baseline = viewport.assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        val capsuleTag = "window.actionCapsule.surface"
        val capsule = compose.onNodeWithTag(capsuleTag, useUnmergedTree = true)
        val row = compose.onNodeWithTag(firstTag)
        row.assertIsDisplayed().performTouchInput { longClick() }
        await(hasText("已选 1"))
        row.assertIsSelected()
        compose.onNodeWithTag("memory.atom.action.合并").assertIsNotEnabled()
        open(hasText("全选") and hasClickAction())
        await(hasText("已选 124"))
        await(hasText("取消全选"))
        compose.onNode(hasTestTag("memory.atom.glassSource"), useUnmergedTree = true).assertExists()
        frame("archive-dock-" + suffix)
        val selectedBounds = viewport.fetchSemanticsNode().boundsInWindow
        val dock = capsule.assertIsDisplayed().fetchSemanticsNode().boundsInWindow
        check(selectedBounds.height >= baseline.height - 2f && selectedBounds.bottom > dock.bottom) {
            "Selection shrank the actual viewport instead of overlaying it: ${baseline} -> ${selectedBounds} / ${dock}"
        }
        var screenBottom = 0
        var systemBottom = 0
        scenario.onActivity { host ->
            val decor = host.window.decorView
            screenBottom = decor.height
            systemBottom = requireNotNull(ViewCompat.getRootWindowInsets(decor))
                .getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
        }
        check(systemBottom > 0 && dock.bottom <= screenBottom - systemBottom + 1f) {
            "Floating dock covers system navigation: ${dock} / ${screenBottom} / ${systemBottom}"
        }
        fun contentBehindDock(): Boolean = fixtureRows.take(12).any { atom ->
            compose.onAllNodes(hasTestTag("memory.atom." + atom.id), useUnmergedTree = true).fetchSemanticsNodes().any { node ->
                val bounds = node.boundsInWindow
                bounds.bottom > dock.top + 2f && bounds.top < dock.bottom - 2f &&
                    bounds.left < dock.right && bounds.right > dock.left
            }
        }
        check(contentBehindDock()) { "No real list row extends behind the glass capsule" }
        val actionNames = listOf("归属", "归类", "合并", "重要", "删除")
        actionNames.forEach { name ->
            compose.onNodeWithTag("memory.atom.action." + name).assertIsEnabled().assertIsDisplayed()
                .assertContentDescriptionEquals(name)
        }
        fun axis() = requireNotNull(viewport.fetchSemanticsNode().config.getOrNull(
            SemanticsProperties.VerticalScrollAxisRange))
        val beforeScroll = axis().value()
        viewport.performTouchInput { swipeUp(startY = height * .63f, endY = height * .27f) }
        compose.waitForIdle()
        check(axis().value() > beforeScroll) { "Actual swipe did not scroll the selected list" }
        val afterSwipe = capsule.fetchSemanticsNode().boundsInWindow
        check(kotlin.math.abs(dock.top - afterSwipe.top) <= 2f &&
            kotlin.math.abs(dock.bottom - afterSwipe.bottom) <= 2f) { "Floating dock moved with the list" }
        compose.onNodeWithText("已选 124").assertExists()
        frame("archive-dock-scroll-" + suffix)
        // All actions open their real dialog from the dock. Keep the exact
        // 124 selected scope; classification has its existing 80/whole option.
        actionNames.forEach { name ->
            compose.onNodeWithTag("memory.atom.action." + name).performTouchInput { click() }
            val scope = compose.onNodeWithTag("memory.atom.action.scope")
            val expected = if (name == "归类") 80 else 124
            scope.assertTextEquals(name + " · " + expected + " 颗星")
            if (name == "归类") {
                compose.onNodeWithTag("memory.drift.scope." + Int.MAX_VALUE).performClick()
                scope.assertTextEquals("归类 · 124 颗星")
                frame("archive-dock-classify-" + suffix)
            }
            compose.onNodeWithText("取消").performClick()
            await(hasText("已选 124"))
        }
        // The padding is part of scroll content: each pagination control and
        // the last of 124 selected rows must clear the floating capsule.
        fun scrollToEnd() {
            viewport.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, 100_000f) }
            compose.waitForIdle()
        }
        repeat(5) {
            val more = compose.onNodeWithText("显示更多")
            if (compose.onAllNodes(hasText("显示更多")).fetchSemanticsNodes().isNotEmpty()) {
                scrollToEnd()
                val bounds = more.assertIsDisplayed().fetchSemanticsNode().boundsInWindow
                check(bounds.bottom <= dock.top + 2f) { "Pagination is trapped under the floating capsule: " + bounds }
                more.performTouchInput { click() }
                compose.waitForIdle()
            }
        }
        scrollToEnd()
        val last = compose.onNodeWithTag("memory.atom." + fixtureRows.last().id)
        val lastBounds = last.assertIsDisplayed().assertIsSelected().fetchSemanticsNode().boundsInWindow
        check(lastBounds.bottom <= dock.top + 2f) { "Last actual selected row is trapped below the capsule: " + lastBounds }
        frame("archive-dock-last-" + suffix)

        // A synthetic ledger-source star is surfaced by the real archive.
        // Its original permission gate must still disable merge and delete.
        val ledger = runBlocking {
            repository.create(memoryId = owner, statement = "合成账本星：有独立来源，不可在档案合并或删除。",
                sourceKind = AtomicMemoryRepository.MARKDOWN_SOURCE, sourceRef = "synthetic/selection-fixture.md")
        }
        await(hasText("全选") and hasClickAction())
        open(hasText("全选") and hasClickAction())
        await(hasText("已选 125"))
        compose.onNodeWithTag("memory.atom.action.合并").assertIsNotEnabled()
        compose.onNodeWithTag("memory.atom.action.删除").assertIsNotEnabled()
        compose.onNodeWithTag("memory.atom.action.归类").assertIsEnabled()
        compose.onNodeWithTag("memory.atom.action.重要").assertIsEnabled()
        frame("archive-dock-ledger-" + suffix)
        open(hasContentDescription("取消多选"))
        await(hasTestTag("memory.atom.select-all"))
        absent(hasTestTag(capsuleTag))
        check(runBlocking { repository.getAtom(owner, ledger.id) != null })
        check(runBlocking { repository.observeVisibleAtoms(owner).first().size } == 126) {
            "Cancelling action dialogs must not modify any fixture memory"
        }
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
        open(folder("organize"))
        val fixtureAtom = hasTestTag("memory.atom." + fixture.atom)
        await(fixtureAtom)
        compose.onNode(fixtureAtom).assertIsDisplayed()
        frame("14-atom-archive")
        if (atlasFollowup) {
            open(hasText("全选"))
            await(hasText("取消全选"))
            if (!beforeFollowup) compose.onNode(fixtureAtom).assertIsSelected()
            frame("14-selected-all")
            if (after1249) {
                val selected = compose.onNode(hasTestTag("window.actionCapsule.surface"), useUnmergedTree = true)
                    .assertIsDisplayed().fetchSemanticsNode().boundsInWindow
                var screenBottom = 0
                var systemBottom = 0
                scenario.onActivity { host ->
                    val decor = host.window.decorView
                    screenBottom = decor.height
                    systemBottom = requireNotNull(ViewCompat.getRootWindowInsets(decor))
                        .getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
                }
                check(systemBottom > 0 && selected.bottom <= screenBottom-systemBottom+1f) {
                    "Real selection capsule covers the system navigation bar: $selected / $screenBottom / $systemBottom"
                }
            }
            if (beforeFollowup) open(hasText("取消全选"))
            else open(hasContentDescription("取消多选"))
            await(hasText("全选"))
            frame("14-selection-cleared")
        }
        if (!baseline1246 || atlasFollowup) {
            val searchToggle = hasContentDescription("搜索原子") and hasClickAction() and !hasSetTextAction()
            open(searchToggle)
            val field = hasTestTag("memory.tags.search") and hasSetTextAction()
            await(field)
            compose.onNode(field).assertIsDisplayed().performTextReplacement("海边")
            compose.onNode(fixtureAtom).assertIsDisplayed()
            frame("14-search")
            if (after1249) {
                open(hasContentDescription("清除搜索"))
                open(hasContentDescription("收起搜索"))
            } else open(searchToggle)
            absent(field)
        }
        back(scenario, folder("organize"))
        back(scenario, folder("galaxies"))
        open(folder("galaxies"))
        await(hasText(fixture.name))
        frame("15-galaxy-workbench")
        back(scenario, folder("decisions"))
        open(folder("decisions"))
        await(hasTestTag("memory.decide"))
        frame("17-decisions")
        await(hasText("前往启用模型处理"))
        runBlocking {
            GlobalContext.get().get<SettingsStore>().update { settings ->
                settings.copy(assistants = settings.assistants.map {
                    if (it.id == settings.assistantId) it.copy(atomizationModelEnabled = true) else it
                })
            }
        }
        await(hasTestTag("memory.decide") and isEnabled())
        if (!atlasBefore) absent(hasText("前往启用模型处理"))
        frame("17-ready")
    }

    @Test fun settingsFolders() = withMemory { scenario, _ ->
        fun folder(id: String) = hasTestTag("memory.settings." + id)
        open(hasTestTag("memory.galaxy.settings"))
        await(folder("settings"))
        open(folder("settings"))
        await(folder("base"))
        frame("20-settings")
        open(folder("base"))
        await(hasText("记忆费用"))
        if (atlasBefore) {
            open(hasText("记忆费用"))
        } else {
            await(hasText("本机记忆模型请求"))
            absent(hasText("保存每日预算和当前单价"))
            absent(hasText("每百万 token 的最高单价（¥），缓存留空按输入价"))
        }
        frame("21-base")
        if (!atlasBefore) {
            val goal = hasContentDescription("每日目标") and hasSetTextAction()
            val editor = compose.onNode(goal, useUnmergedTree = true)
            editor.performScrollTo().performTouchInput { click() }
            editor.performTextReplacement("1.25")
            editor.performImeAction()
            val meter = GlobalContext.get().get<MemoryMeter>()
            compose.waitUntil(15_000) { meter.state.value?.limits?.dailyGoal == 1_250_000L }
            frame("21-base-budget")
        }
        back(scenario, folder("base"))
        open(folder("process-settings"))
        await(folder("atom-settings"))
        frame("22-processing-settings")
        for (id in listOf("atom-settings", "galaxy-settings", "decision-settings")) {
            open(folder(id))
            absent(folder(id))
            frame("23-" + id)
            if (id == "decision-settings" && !atlasBefore) {
                open(hasTestTag("memory.ledger.pull"))
                await(hasText("确认读取"))
                frame("23-confirm")
                open(hasText("取消"))
            }
            back(scenario, folder(id))
        }
    }

    // These are real page routes with disposable local fixtures. No account, model or GitHub calls.
    @Test fun v1250Workbench() = withMemory(isolate = true) { scenario, f ->
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val actor = runBlocking { koin.get<SettingsStore>().awaitLoaded().assistantId }
        val owner = actor.toString()
        val session = me.rerere.rikkahub.data.repository.GalaxyReviews(ctx, actor, owner, f.galaxy)
        val db = koin.get<me.rerere.rikkahub.data.db.AppDatabase>()
        val path = me.rerere.rikkahub.data.repository.AIRE_LEDGER_LOCAL
        val stamp = "a".repeat(40)
        // A realistic bound ledger must be parseable by the normal local import reconciler.
        // Keep its entry outside the gallery fixture, and never fetch from GitHub.
        val ledgerText = "# 长期记忆账本（测试数据）\n\n## 其他人事物\n- 示例：图书馆门前有一棵银杏。\n"
        val ledgerBytes = ledgerText.toByteArray()
        val sha = java.security.MessageDigest.getInstance("SHA-1")
        sha.update("blob ${ledgerBytes.size}\u0000".toByteArray())
        val blob = sha.digest(ledgerBytes).joinToString("") { "%02x".format(it) }
        val bound = me.rerere.rikkahub.data.db.entity.MemoryFileEntity(owner, path,
            "---\nkind: aire_ledger\nrevision: $stamp\nblob: $blob\n---\n$ledgerText", 10L)
        check(session.read() == null)
        val p = me.rerere.rikkahub.data.repository.ReviewProgress("fixture-run", f.galaxy, 1,
            listOf(f.atom, "departed-fixture", f.atom), 0, 3, completed = 1, processedCursor = 3)
        fun folder(id: String) = hasTestTag("memory.settings." + id)
        try {
            session.save(p)
            open(hasTestTag("memory.galaxy.settings"))
            open(folder("process"))
            open(folder("galaxies"))
            await(hasText("当前 1 颗星"))
            frame("v79-list")
            open(hasText(f.name) and hasClickAction())
            await(hasTestTag("memory.review.workCount") and hasText("上轮复核 · 3/3 项"))
            await(hasTestTag("memory.review.liveCount") and hasText("当前 1 颗星"))
            frame("v79-detail")
            runBlocking {
                val galaxies = koin.get<MemoryGalaxyRepository>()
                val other = galaxies.observe(owner).first().first { it.id != f.galaxy && it.seedKey == "about_aire" }
                // Ordinary membership editing cannot delete a classified atom's last home.
                // Move the synthetic member through the real atomic replacement service.
                koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>().setMemberships(
                    library = owner,
                    actor = me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
                    atomId = f.atom,
                    galaxyIds = setOf(other.id),
                    reason = "preview fixture transfers its active home",
                )
                check(galaxies.galaxyIdsForAtom(f.atom) == setOf(other.id))
            }
            await(hasTestTag("memory.review.liveCount") and hasText("当前 0 颗星"))
            await(hasText("上轮复核 · 3/3 项"))
            check(session.read() == p)
            frame("v79-membership-changed")
            session.clear(p.run)
            absent(hasTestTag("memory.review.workCount"))
            await(hasText("当前 0 颗星"))
            back(scenario, hasText(f.name))
            back(scenario, folder("galaxies"))
            back(scenario, folder("settings"))
            // Only the decision route needs a bound ledger. Insert it after measuring
            // galaxy counts, so the legacy import reconciliation cannot add test members.
            runBlocking { db.memoryDao().upsertFile(bound) }
            open(folder("settings"))
            open(folder("process-settings"))
            open(folder("decision-settings"))
            await(hasContentDescription("刷新账本"))
            absent(hasText("查看原文"))
            compose.onNode(hasText("整理完成后同步总账本")).assertExists()
            frame("v78-decision")
            open(hasTestTag("memory.ledger.pull"))
            await(hasText("确认读取"))
            open(hasText("取消"))
            check(runBlocking { db.memoryDao().getFile(owner, path) } == bound)
        } finally {
            if (session.read()?.run == p.run) session.clear(p.run)
            runBlocking { db.memoryDao().deleteFile(owner, path) }
        }
    }

    @Test fun v1250OverviewSwipe() = withMemory(isolate = true) { _, f ->
        val tag = hasTestTag("memory.universe.semantic.galaxy/" + f.galaxy)
        val canvas = compose.onNode(hasTestTag("memory.galaxy.canvas")).assertIsDisplayed()
        compose.assertGalaxyOverview(f.galaxyCount)
        await(tag)
        compose.awaitUniverseFrame()
        frame("v80-opening")
        android.util.Log.i("DotMemoryPreview", "V1250_HORIZONTAL_BEGIN")
        // Split a single continuous touch into display-paced pieces, not a synthetic camera pose.
        canvas.performTouchInput { down(androidx.compose.ui.geometry.Offset(width * .22f, height * .47f)) }
        for (i in 1..18) {
            canvas.performTouchInput {
                moveTo(androidx.compose.ui.geometry.Offset(width * (.22f + i * .028f), height * .47f), 45L)
            }
            compose.awaitUniverseFrame()
            Thread.sleep(35L)
        }
        canvas.performTouchInput { up() }
        compose.awaitUniverseFrame()
        android.util.Log.i("DotMemoryPreview", "V1250_HORIZONTAL_END")
        frame("v80-horizontal")
        compose.onNode(tag).performSemanticsAction(SemanticsActions.OnClick)
        await(hasTestTag("memory.galaxy.focused.info"))
        settle()
        open(hasContentDescription("返回全部星系") and hasClickAction())
        compose.assertGalaxyOverview(f.galaxyCount)
        frame("v80-return")
    }

    @Test fun v1250RecordType() = withMemory(recordDemo = true, isolate = true, longTitle = true) { _, f ->
        val tag = hasTestTag("memory.universe.semantic.galaxy/" + f.galaxy)
        await(tag)
        compose.onNode(tag).performSemanticsAction(SemanticsActions.OnClick)
        val title = hasTestTag("memory.galaxy.focused.name") and hasText(f.name)
        await(title)
        settle()
        compose.onNode(title).assertIsDisplayed()
        compose.onNode(hasContentDescription("切换星系") and hasClickAction()).assertIsDisplayed()
        frame("v81-record")
        open(hasTestTag("memory.record.face"))
        await(hasTestTag("memory.record.lyrics"))
        frame("v81-lyrics")
    }

    /** Both directions go through the player's actual mode control, not a mocked sky. */
    @Test fun v1252OrbitAndArchive() = withMemory(recordDemo = true, isolate = true) { scenario, f ->
        val canvas = compose.onNode(hasTestTag("memory.galaxy.canvas"))
        compose.assertGalaxyOverview(f.galaxyCount)
        compose.awaitUniverseFrame()
        fun orbit(x: Float, y: Float) = canvas.performTouchInput {
            val start = androidx.compose.ui.geometry.Offset(width * .50f, height * .30f)
            swipe(start, start + androidx.compose.ui.geometry.Offset(width * x, height * y), 310L)
        }
        orbit(.18f, 0f)
        orbit(0f, -.08f)
        compose.assertGalaxyOverview(f.galaxyCount)
        val galaxy = hasTestTag("memory.universe.semantic.galaxy/" + f.galaxy)
        compose.onNode(galaxy).performSemanticsAction(SemanticsActions.OnClick)
        val detail = hasTestTag("memory.galaxy.focused.name") and hasText(f.name)
        await(detail)
        settle()
        // Even after the record moves left and up for the stylus, the view and drag
        // surface must still reach the physical right edge.
        val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val view = canvas.fetchSemanticsNode().boundsInRoot
        check(kotlin.math.abs(view.right - screen.right) < 2f) { "clipped sky: view=$view root=$screen" }
        // The nucleus itself is supposed to stay still. Follow the surrounding named
        // stars instead (their concrete IDs are generated for this isolated test run).
        val atoms = SemanticsMatcher("visible record stars") { node ->
            node.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("memory.universe.semantic.atom/") == true
        }
        await(atoms)
        fun stars() = compose.onAllNodes(atoms).fetchSemanticsNodes().associate {
            it.config[SemanticsProperties.TestTag] to it.boundsInRoot.center
        }
        fun moved(a: Map<String, androidx.compose.ui.geometry.Offset>, b: Map<String, androidx.compose.ui.geometry.Offset>) =
            a.any { (id, pos) -> b[id]?.let { (it - pos).getDistance() > 2f } == true }
        val before = stars()
        orbit(-.18f, 0f)
        compose.awaitUniverseFrame()
        val yawed = stars()
        orbit(0f, .10f)
        compose.awaitUniverseFrame()
        check(moved(before, yawed) && moved(yawed, stars())) { "The surrounding stars did not respond to both axes" }
        compose.onNode(detail).assertIsDisplayed()
        frame("v1252-record-edge")
        open(hasContentDescription("返回全部星系") and hasClickAction())
        compose.assertGalaxyOverview(f.galaxyCount)
        val toPaper = hasTestTag("memory.mode.archive") and hasClickAction()
        val toSky = hasTestTag("memory.mode.sky") and hasClickAction()
        fun position(tag: SemanticsMatcher) = compose.onNode(tag).fetchSemanticsNode().boundsInRoot.center.y
        val bottom = position(toPaper)
        compose.mainClock.autoAdvance = false
        try {
            fun sample(action: SemanticsMatcher, incoming: SemanticsMatcher, name: String): Float {
                val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
                fun samplePixels(input: android.graphics.Bitmap): android.graphics.Bitmap {
                    val small = android.graphics.Bitmap.createScaledBitmap(input, 90, 180, true)
                    return try { small.copy(android.graphics.Bitmap.Config.ARGB_8888, false) }
                    finally { if (small !== input) small.recycle() }
                }
                val initial = requireNotNull(automation.takeScreenshot())
                val before = try { samplePixels(initial) } finally { initial.recycle() }
                compose.onNode(action).performSemanticsAction(SemanticsActions.OnClick)
                compose.mainClock.advanceTimeBy(208L)
                compose.waitForIdle()
                val mark = position(incoming)
                // A Compose layout acknowledgement isn't a SurfaceFlinger presentation fence.
                // Hold virtual animation time and ask for a completed Android app-window frame,
                // not the old buffer UiAutomation can return immediately after a semantics update.
                val frame = java.util.concurrent.CountDownLatch(1)
                scenario.onActivity {
                    val decor = it.window.decorView
                    decor.viewTreeObserver.registerFrameCommitCallback { frame.countDown() }
                    decor.invalidate()
                    decor.findViewById<android.view.View>(android.R.id.content)?.postInvalidateOnAnimation()
                }
                frame.await(3, java.util.concurrent.TimeUnit.SECONDS)
                try {
                    fun distinct(bitmap: android.graphics.Bitmap): Boolean {
                        if (bitmap.width != before.width || bitmap.height != before.height) return false
                        var count = 0
                        var changed = 0
                        for (y in bitmap.height / 12 until bitmap.height * 11 / 12 step 2) {
                            for (x in 0 until bitmap.width step 2) {
                                val a = bitmap.getPixel(x, y)
                                val b = before.getPixel(x, y)
                                val distance = kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b)) +
                                    kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b)) +
                                    kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
                                count++
                                if (distance >= 12) changed++
                            }
                        }
                        return changed * 100 > count
                    }
                    val until = android.os.SystemClock.elapsedRealtime() + 6_000L
                    var written = false
                    while (!written && android.os.SystemClock.elapsedRealtime() < until) {
                        val current = requireNotNull(automation.takeScreenshot())
                        try {
                            val pixels = samplePixels(current)
                            val changed = try { distinct(pixels) } finally { pixels.recycle() }
                            if (changed) {
                                writeJourneyFrame("dot-memory-v1252-$name.png", current)
                                written = true
                            }
                        } finally { current.recycle() }
                        if (!written) Thread.sleep(120L)
                    }
                    check(written) { "Actual Android midpoint still showed the starting page: $name" }
                } finally { before.recycle() }
                compose.mainClock.advanceTimeBy(800L)
                compose.waitForIdle()
                return mark
            }
            val entering = sample(toPaper, toSky, "entering-archive")
            val top = position(toSky)
            check(entering > top + 6f && entering < bottom - 6f) { "Archive entrance jumped: $bottom/$entering/$top" }
            await(hasTestTag("memory.archive.list"))
            frame("v1252-archive")
            val returning = sample(toSky, toPaper, "returning-sky")
            check(returning > top + 6f && returning < bottom - 6f) { "Archive return jumped: $top/$returning/$bottom" }
            compose.assertGalaxyOverview(f.galaxyCount)
            frame("v1252-return-sky")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun withMemory(recordDemo: Boolean = false, isolate: Boolean = false, longTitle: Boolean = false, body: (ActivityScenario<RouteActivity>, Fixture) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val previous = runBlocking { store.awaitLoaded() }
        val files = koin.get<MemoryRepository>()
        var demoPath: String? = null
        val assistant = Assistant(id = if (isolate) kotlin.uuid.Uuid.random() else kotlin.uuid.Uuid.parse("5981c873-1722-438a-95b7-369cc7511aa7"),
            name = "预览专用 · 示例", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = false, atomizationModelEnabled = false)
        val owner = assistant.id.toString()
        try {
            val fixture = runBlocking {
                store.update {
                    it.copy(assistants = it.assistants + assistant, assistantId = assistant.id,
                        memoryUniverseV2 = true)
                }
                galaxies.ensurePrimaryGalaxies(owner)
                val longName = "经由遥远星尘抵达的那一束晨光与所有仍然记得的回声"
                if (longTitle) koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>()
                    .create(owner, me.rerere.rikkahub.data.memory.universe.UniverseActor.User, longName)
                val target = galaxies.observe(owner).first().first { if (longTitle) it.name == longName else it.seedKey == "about_yin" }
                val atom = atoms.create(memoryId = owner, statement = "示例：晴日读书，记录海边的微光。",
                    occurredAt = 1_900_000_000_000L, topic = "示例记忆", importance = .9, pinned = true)
                @Suppress("DEPRECATION")
                galaxies.addAtomToGalaxy(atom.id, target.id, owner)
                atoms.create(memoryId = owner, statement = "示例：暂无归属的晨间笔记。",
                    occurredAt = 1_900_000_200_000L, topic = "漂流星示例", importance = .3)
                if (recordDemo) {
                    val demo = listOf("潮水退去时，沿着沙洲往东走。", "旧灯塔旁有一家蓝色的小书店。",
                        "从窗边望出去，帆影正经过礁石。", "在书页里夹一张渡船票。", "回程的风带着海盐的气味。")
                    val members = listOf(atom) + demo.mapIndexed { i, text ->
                        val row = atoms.create(memoryId = owner, statement = text,
                            occurredAt = 1_899_999_900_000L - i * 10000L,
                            topic = if (i < 3) "潮间带" else "归途", importance = .6)
                        @Suppress("DEPRECATION")
                        galaxies.addAtomToGalaxy(row.id, target.id, owner)
                        row
                    }
                    val path = galaxyLedgerPath(target.id)
                    val facts = members.map { requireNotNull(atoms.getAtom(owner, it.id)?.ledgerFact()) }
                    check(files.getFile(owner, path) == null)
                    files.writeFile(owner, path, ledgerDocument(target.name, "atlas", facts))
                    demoPath = path
                }
                Fixture(target.id, target.name, atom.id, galaxies.observe(owner).first().size)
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
                demoPath?.let { files.deleteFile(owner, it) }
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
    // With the sky's continuously rendered background, let Compose advance
    // explicitly only while the route/accordion animation settles. Fail with
    // a named step instead of waiting for a nonexistent semantic action.
    private fun boundedArchiveWait(step: String, matcher: SemanticsMatcher) {
        android.util.Log.i("DotMemoryPreview", "Await " + step)
        try {
            compose.waitUntil(12_000) {
                compose.mainClock.advanceTimeBy(160L)
                compose.onAllNodes(matcher).fetchSemanticsNodes().size == 1
            }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Archive preview did not reach " + step + ": " + matcher, failure)
        }
    }
    private fun boundedArchiveAbsent(step: String, matcher: SemanticsMatcher) {
        android.util.Log.i("DotMemoryPreview", "Await " + step)
        try {
            compose.waitUntil(12_000) {
                compose.mainClock.advanceTimeBy(160L)
                compose.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()
            }
        } catch (failure: androidx.compose.ui.test.ComposeTimeoutException) {
            throw AssertionError("Archive preview did not leave " + step + ": " + matcher, failure)
        }
    }
    private fun archiveStep(step: String, action: SemanticsMatcher, destination: SemanticsMatcher) {
        boundedArchiveWait("action: " + step, action)
        compose.onNode(action).performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(1_200L)
        boundedArchiveWait(step, destination)
    }
    private fun settle() {
        compose.mainClock.advanceTimeBy(1_200L)
        compose.waitForIdle()
    }
    private fun frame(name: String) {
        // A successful semantics assertion does not prove a new Android
        // surface/GL buffer is already visible to screencap. Allow actual
        // presentation and then capture, instead of delaying only afterwards.
        compose.mainClock.advanceTimeBy(700L)
        compose.waitForIdle()
        Thread.sleep(750L)
        compose.waitForIdle()
        android.util.Log.i("DotMemoryPreview", "Capture " + name)
        captureJourneyWindow("dot-memory-$name.png")
        android.util.Log.i("DotMemoryPreview", "Captured " + name)
        Thread.sleep(350L)
    }
}
