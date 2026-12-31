package me.rerere.rikkahub.ui.software

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import androidx.work.await
import me.rerere.rikkahub.data.repository.memoryId
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.UsageSource
import me.rerere.rikkahub.data.ai.UsageTag
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.repository.MemoryGalaxy
import me.rerere.rikkahub.data.repository.GalaxyReviews
import me.rerere.rikkahub.data.repository.ReviewBatchTiming
import me.rerere.rikkahub.data.repository.ReviewProgress
import me.rerere.rikkahub.data.runtime.MemoryWorkObserver
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewPage
import me.rerere.rikkahub.data.repository.StarReview
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewMode
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewScopePicker
import me.rerere.rikkahub.ui.pages.assistant.detail.WholeLibraryReviewConfirmation
import me.rerere.rikkahub.ui.pages.assistant.detail.GroupReviewEvidence
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyPageFrame
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MemoryUniverseV85ReviewScopeComposeTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(name: String, dialog: Boolean = false) {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "v85-review-frames")
        check(dir.exists() || dir.mkdirs())
        val node = if (dialog) compose.onNode(isDialog()) else compose.onRoot()
        File(dir, "$name.png").outputStream().use {
            check(node.captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun completedOldReportShowsFourStaleNotesNotPendingOrGlobalDecisionAndRetriesOnlyThose() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val k = GlobalContext.get()
        val db = k.get<AppDatabase>()
        val store = k.get<SettingsStore>()
        val atoms = k.get<me.rerere.rikkahub.data.repository.AtomicMemoryRepository>()
        val galaxies = k.get<me.rerere.rikkahub.data.repository.MemoryGalaxyRepository>()
        val service = k.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>()
        val chats = k.get<me.rerere.rikkahub.data.repository.ConversationRepository>()
        val meter = k.get<me.rerere.rikkahub.data.runtime.MemoryMeter>()
        val prior = runBlocking { store.awaitLoaded() }
        val previousLimits = runBlocking { meter.load().limits }
        val owner = Assistant(name = "合成旧报告", enableMemory = true, atomizationModelEnabled = true, useGlobalMemory = false)
        val library = owner.memoryId
        val messages = List(16) { UIMessage.user("独立阅读记录第 $it 页") }
        val window = me.rerere.rikkahub.data.model.Conversation.ofId(kotlin.uuid.Uuid.random(), assistantId = owner.id)
            .updateCurrentMessages(messages)
        val ids = List(16) { UUID.randomUUID().toString() }
        val rows = runBlocking {
            store.update { it.copy(assistants = it.assistants + owner) }
            // No provider request may be dispatched by this synthetic UI journey.
            meter.configure { it.copy(enabled = true, paused = true) }
            chats.insertConversation(window)
            val g = galaxies.create(library, "Infoset设定", "synthetic")
            messages.forEachIndexed { i, msg ->
                val ref = me.rerere.rikkahub.data.repository.AtomicMemoryRepository.chatSourceRef(window.id.toString(), msg.id.toString())
                val atom = MemoryAtom(ids[i], library, msg.toText(), sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = msg.toText(), createdAt = 1, updatedAt = 1)
                atoms.insertRevision(me.rerere.rikkahub.data.repository.AtomRevision(atom, setOf("CHAT" to ref)))
                service.assign(library, me.rerere.rikkahub.data.memory.universe.UniverseActor.User,
                    listOf(atom.id), g.id, reason = "synthetic")
            }
            galaxies.observeAll(library).first()
        }
        val source = rows.single { it.name == "Infoset设定" }
        val session = GalaxyReviews(app, owner.id, library, source.id)
        val old = ReviewProgress(UUID.randomUUID().toString(), source.id, source.revision, ids, 0, 16,
            completed = 9, processedCursor = 16, pendingDecision = false, globalDecisionDeferred = true,
            decisionSteps = 1, versions = ids.associateWith { 1L },
            notes = ids.take(4).map { me.rerere.rikkahub.data.repository.ReviewNote(it, -1L, rewrite = "旧建议") })
        session.save(old)
        try {
            compose.setContent {
                var opened by remember { mutableStateOf(false) }
                InfosetVisualTheme(night = true) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        me.rerere.rikkahub.ui.context.LocalToaster provides me.rerere.ui.toast.rememberToasterState()) {
                        if (!opened) me.rerere.rikkahub.ui.pages.assistant.detail.ObservedGalaxyWorkspaceRow(
                            owner, library, source, 16) { _, _ -> opened = true }
                        else GalaxyReviewPage(source, rows, owner, "", false, {}, {}, {})
                    }
                }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithText("待复核 4").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("待复核 4").assertIsDisplayed()
            compose.onAllNodesWithText("待审 4").assertCountEquals(0)
            compose.onNodeWithTag("memory.galaxy.workspace.row/" + source.id).performClick()
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("memory.review.retryStale").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("memory.review.workCount").assertTextContains("16/16", substring = true)
            compose.onNodeWithText("9/9 批").assertIsDisplayed()
            compose.onNodeWithTag("memory.review.warning").assertTextContains("4 条建议已失效", substring = true)
            compose.onAllNodesWithText("总决策待更新", substring = true).assertCountEquals(0)
            compose.onAllNodesWithText("继续决策").assertCountEquals(0)
            compose.onAllNodesWithText("整理结束 · 部分完成").assertCountEquals(0)
            compose.onAllNodesWithTag("memory.review.pendingList").assertCountEquals(0)
            compose.onNodeWithTag("memory.review.retryStale").assertIsEnabled().performClick()
            compose.onNodeWithText("复核失效建议？").assertIsDisplayed()
            compose.onNodeWithText("继续复核").performClick()
            compose.waitUntil(10_000) { session.read()?.run != old.run }
            val retry = requireNotNull(session.read())
            assertEquals(ids.take(4).toSet(), retry.ids.toSet())
            assertEquals(old, session.readRun(old.run))
            assertEquals(9, session.readRun(old.run)?.completed)
            assertEquals(16, session.readRun(old.run)?.processedStart)
        } finally {
            runBlocking {
                androidx.work.WorkManager.getInstance(app).cancelUniqueWork(session.name).await()
                chats.getConversationById(window.id)?.let { chats.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
                meter.configure { previousLimits }
                store.update { prior }
            }
        }
    }

    @Test fun modesDiscloseWholeLibraryAndRequireConfirmation() {
        val started = mutableListOf<GalaxyReviewMode>()
        compose.setContent {
            var mode by remember { mutableStateOf(GalaxyReviewMode.INCREMENTAL) }
            var confirm by remember { mutableStateOf(false) }
            InfosetVisualTheme(night = true) {
                GalaxyPageFrame("天文笔记", {}) {
                    GalaxyReviewScopePicker(mode, true) { mode = it }
                    TextButton({ if (mode.whole) confirm = true else started += mode }) { Text("更新") }
                }
                if (confirm) WholeLibraryReviewConfirmation({ confirm = false }, {
                    confirm = false
                    started += mode
                })
            }
        }
        val row = compose.onNodeWithTag("memory.review.scope.row").fetchSemanticsNode().boundsInRoot
        val widths = GalaxyReviewMode.entries.map { item ->
            compose.onNodeWithTag("memory.review.scope/${item.name}").fetchSemanticsNode().boundsInRoot
        }
        widths.forEach { bounds ->
            assertEquals(widths.first().width, bounds.width, 1f)
            assertEquals(widths.first().height, bounds.height, 1f)
        }
        assertEquals(row.left, widths.first().left, 1f)
        assertEquals(row.right, widths.last().right, 1f)
        compose.onNodeWithTag("memory.review.scope/INCREMENTAL").assertIsSelected()
        compose.onNodeWithTag("memory.review.scope/FULL_GALAXY").performClick().assertIsSelected()
        compose.onNodeWithText("更新").performClick()
        assertEquals(listOf(GalaxyReviewMode.FULL_GALAXY), started)
        compose.onNodeWithTag("memory.review.scope/FULL_LIBRARY").performClick().assertIsSelected()
        capture("InfoSET-V85-review-scope")
        compose.onNodeWithText("更新").performClick()
        compose.onNodeWithText("整库全量复核？").assertIsDisplayed()
        assertEquals(1, started.size)
        capture("InfoSET-V85-whole-library-confirmation", dialog = true)
        compose.onNodeWithText("取消").performClick()
        assertEquals(1, started.size)
        compose.onNodeWithText("更新").performClick()
        compose.onNodeWithTag("memory.review.scope.confirm").performClick()
        assertEquals(listOf(GalaxyReviewMode.FULL_GALAXY, GalaxyReviewMode.FULL_LIBRARY), started)
    }

    @Test fun roundBudgetAndDeletePermissionAreDisclosedInExistingConfirmation() {
        val routes = mapOf("test/model" to me.rerere.rikkahub.data.runtime.MemoryPrice("1", "2", "0.1"))
        val state = me.rerere.rikkahub.data.runtime.MemorySpending(
            me.rerere.rikkahub.data.runtime.MemoryLimits(roundId = "synthetic", roundCeiling = 2_000_000L, prices = routes))
        val summary = me.rerere.rikkahub.data.runtime.fullReviewBudget(state, "2026-12-28", routes.keys)
        val taps = mutableListOf<String>()
        compose.setContent { InfosetVisualTheme(night = true) {
            var allow by remember { mutableStateOf(false) }
            WholeLibraryReviewConfirmation({}, { taps += "start" }, whole = false, budget = summary,
                settings = { taps += "settings" }, allowDelete = allow, onDeleteChange = { allow = it })
        } }
        compose.onNodeWithText("本轮跨日总预算尚余 ¥2 / ¥2", substring = true).assertIsDisplayed()
        compose.onNode(isToggleable()).assertIsOff()
        capture("InfoSET-V1252-cross-day-budget-confirmation", dialog = true)
        compose.onNodeWithTag("memory.review.budget.settings").performClick()
        assertEquals(listOf("settings"), taps)
    }

    @Test fun productionReviewPageDisclosesScopeBeforeAnyWholeLibraryWork() {
        // Use a unique synthetic local coordinator, so reading the real page cannot
        // load or start the person's review. Cancel before any model/tool request.
        val assistant = Assistant(name = "V85 UI fixture", enableMemory = true,
            atomizationModelEnabled = true, useGlobalMemory = false)
        val owner = assistant.id.toString()
        val source = MemoryGalaxy(id = "v85-scope-$owner", memoryId = owner, name = "天文笔记",
            description = null, colorKey = null, createdByActorId = "fixture",
            createdAt = 1L, updatedAt = 1L, atomIds = emptySet(), revision = 1)
        compose.setContent {
            InfosetVisualTheme(night = true) {
                GalaxyReviewPage(source, listOf(source), assistant, "", false, {}, {}, {})
            }
        }
        compose.waitUntil(8_000) {
            compose.onAllNodes(hasTestTag("memory.review.scope/FULL_LIBRARY") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("memory.review.scope/FULL_LIBRARY").performClick().assertIsSelected()
        compose.onNodeWithTag("memory.review.page").assertIsDisplayed()
        val row = compose.onNodeWithTag("memory.review.scope.row").fetchSemanticsNode().boundsInRoot
        val cells = GalaxyReviewMode.entries.map { item ->
            compose.onNodeWithTag("memory.review.scope/${item.name}").fetchSemanticsNode().boundsInRoot
        }
        cells.forEach { bounds ->
            assertEquals(cells.first().width, bounds.width, 1f)
            assertEquals(cells.first().height, bounds.height, 1f)
        }
        assertEquals(row.left, cells.first().left, 1f)
        assertEquals(row.right, cells.last().right, 1f)
        capture("InfoSET-V85-production-review-scope")
        captureJourneyWindow("v1253-review-scope.png")
        compose.onNodeWithText("更新").performClick()
        compose.onNodeWithTag("memory.review.scope.confirm").assertIsDisplayed()
        compose.waitUntil(8_000) {
            compose.onAllNodes(hasTestTag("memory.review.budget.summary") and
                androidx.compose.ui.test.hasText("未设置每日或本轮跨日上限", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        capture("InfoSET-V85-production-whole-disclosure", dialog = true)
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithTag("memory.review.scope.confirm").assertDoesNotExist()
    }

    @Test fun evidencePanelIncludesEveryDonorBeforeGroupConfirmation() {
        fun atom(id: String, statement: String) = MemoryAtom(id, "test:v85",
            statement, occurredAt = 1000L, sourceKind = "chat", sourceRef = id,
            createdAt = 1000L, updatedAt = 1000L)
        val anchor = atom("one", "使用圆形天球仪绘制星图。")
        val donors = listOf(atom("two", "在星图上记录观测日期。"), atom("three", "将观测笔记放入书架。"))
        val proposal = StarReview(atom = anchor, merge = donors.first(), donors = donors.drop(1),
            mergeSummary = "以圆形天球仪绘制星图，记录观测日期，并将笔记收入书架。", mergeKind = "theme")
        compose.setContent {
            InfosetVisualTheme(night = true) {
                Column(Modifier.fillMaxSize()) { GroupReviewEvidence(proposal) }
            }
        }
        compose.onNodeWithText("保留 3 条原文与来源").assertIsDisplayed()
        (listOf(anchor) + donors).forEach { atom ->
            compose.onNodeWithTag("memory.review.group.atom/" + atom.id).assertIsDisplayed()
        }
        capture("InfoSET-V85-group-evidence")
    }

    @Test fun separateGalaxyPagesCanStartTheirOwnReviewWhileLibraryIsBusy() {
        // Local-only UI fixture: no configured provider, approval, or actual review.
        val assistant = Assistant(name = "V1252 queue fixture", enableMemory = true,
            atomizationModelEnabled = true, useGlobalMemory = false)
        val owner = assistant.id.toString()
        val rows = listOf("甲", "乙").map { name ->
            MemoryGalaxy(id = "v1252-$owner-$name", memoryId = owner, name = "测试星系$name",
                description = null, colorKey = null, createdByActorId = "fixture",
                createdAt = 1L, updatedAt = 1L, atomIds = setOf("v1252-atom-$owner-$name"), revision = 1)
        }
        val dao = GlobalContext.get().get<AppDatabase>().memoryAtomDao()
        runBlocking {
            for (row in rows) dao.upsertAtom(MemoryAtomEntity(row.atomIds.single(), owner,
                "测试观星记录：喜欢清楚的星图与目录。", createdAt = 1L, updatedAt = 1L))
        }
        try {
            var index by mutableIntStateOf(0)
            var libraryBusy by mutableStateOf(false)
            compose.setContent {
                InfosetVisualTheme(night = true) {
                    key(rows[index].id) {
                        GalaxyReviewPage(rows[index], rows, assistant, "", libraryBusy, {}, {}, {})
                    }
                }
            }
            compose.waitUntil(8_000) {
                compose.onAllNodes(hasText("更新") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            // Whole-library authorization cannot slip through a previously opened dialog.
            compose.onNodeWithTag("memory.review.scope/FULL_LIBRARY").performClick()
            compose.onNodeWithText("更新").performClick()
            compose.onNodeWithTag("memory.review.scope.confirm").assertIsEnabled()
            compose.runOnIdle { libraryBusy = true }
            compose.onNodeWithTag("memory.review.scope.confirm").assertIsNotEnabled()
            compose.onNodeWithText("取消").performClick()

            for (i in rows.indices) {
                compose.runOnIdle { index = i }
                compose.waitUntil(8_000) {
                    compose.onAllNodes(hasTestTag("memory.review.scope/FULL_GALAXY") and isEnabled())
                        .fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithTag("memory.review.scope/FULL_LIBRARY").assertIsNotEnabled()
                compose.onNodeWithTag("memory.review.scope/FULL_GALAXY").performClick().assertIsSelected()
                compose.onNodeWithTag("memory.review.scope/INCREMENTAL").assertIsEnabled()
                compose.waitUntil(8_000) {
                    compose.onAllNodes(hasText("更新") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
                capture("InfoSET-V1252-independent-review-$i")
            }
        } finally {
            runBlocking { for (row in rows) dao.deleteAtom(row.atomIds.single()) }
        }
    }

    @Test fun productionGalaxyReviewDisplaysObservedTimingAndOpensScopedObserverWithoutModelCall() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val store = GlobalContext.get().get<SettingsStore>()
        val previous = runBlocking { store.awaitLoaded() }
        val assistant = Assistant(name = "V1252 observer fixture", enableMemory = true,
            atomizationModelEnabled = true, useGlobalMemory = false)
        val owner = assistant.id.toString()
        val source = MemoryGalaxy(id = "v1252-observe-$owner", memoryId = owner,
            name = "测试观星", description = null, colorKey = null, createdByActorId = "fixture",
            createdAt = 1L, updatedAt = 1L, atomIds = emptySet(), revision = 1)
        val session = GalaxyReviews(app, assistant.id, owner, source.id)
        val progress = ReviewProgress(UUID.randomUUID().toString(), source.id, source.revision,
            List(32) { "test-$it" }, 0, Int.MAX_VALUE, completed = 1, paused = true,
            batchTiming = ReviewBatchTiming(1, 3_000L, 3_000L))
        var lease: me.rerere.rikkahub.data.runtime.MemoryWorkLease? = null
        try {
            runBlocking {
                store.update { it.copy(assistantId = assistant.id, assistants = it.assistants + assistant) }
                val settings = store.awaitLoaded()
                // Only synthetic bounded preview is injected into the real in-process
                // observer, never Runtime, a provider, a tool, or actual user memory.
                lease = requireNotNull(MemoryWorkObserver.begin(settings,
                    UsageTag(UsageSource.MEMORY, assistant.id, memoryTask = "galaxy-review/" + source.id),
                    "v1252-synthetic-attempt-$owner", "星系复核", "测试观测模型",
                    listOf(UIMessage.user("合成测试输入：记录清楚的星图。")), streaming = false))
                MemoryWorkObserver.finish(lease, settings, UIMessage.assistant("合成测试回复：已核对。"))
                session.save(progress)
            }
            compose.setContent {
                InfosetVisualTheme(night = true) {
                    GalaxyReviewPage(source, listOf(source), assistant, "", true, {}, {}, {})
                }
            }
            compose.waitUntil(8_000) {
                compose.onAllNodes(hasTestTag("memory.review.details.open"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("memory.review.workCount").assertTextEquals("本轮复核 · 16/32 项")
            compose.onNodeWithTag("memory.review.details.open").performClick()
            compose.onNodeWithTag("memory.review.observedTiming").assertTextEquals("已计时 1 批 · 最近准备 3 秒")
            capture("InfoSET-V1252-observed-review-timing", dialog = true)
            compose.onNodeWithText("收起详情").performClick()
            compose.onNodeWithTag("memory.workObserver.entry").performClick()
            compose.onNodeWithTag("memory.workObserver.page").assertIsDisplayed()
            compose.onNodeWithText("合成测试回复：已核对。").assertIsDisplayed()
            compose.onNodeWithText("查看实际请求上下文").performClick()
            compose.onNodeWithText("合成测试输入：记录清楚的星图。").assertIsDisplayed()
            capture("InfoSET-V1252-galaxy-observer-preview", dialog = true)
            compose.onNode(hasContentDescription("返回") and hasAnyAncestor(hasTestTag("memory.workObserver.page"))).performClick()
            compose.onNodeWithTag("memory.workObserver.page").assertDoesNotExist()
        } finally {
            try {
                if (session.read()?.run == progress.run) session.clear(progress.run)
            } finally {
                runBlocking {
                    store.update { previous }
                    MemoryWorkObserver.finish(lease, previous, failed = true)
                }
            }
        }
    }
}
