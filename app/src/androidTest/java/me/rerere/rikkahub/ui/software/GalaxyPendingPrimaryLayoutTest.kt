package me.rerere.rikkahub.ui.software

import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewPage
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.rememberToasterState
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Real GalaxyReviewPage, actual Room source authorization and pending note rendering.
 * Synthetic data only; submission/continuation confirmation is cancelled before dispatch. */
@RunWith(AndroidJUnit4::class)
class GalaxyPendingPrimaryLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun normalPhoneMakesRealPendingEvidencePrimary() = journey(false)
    @Test fun narrowLargeFontKeepsEvidenceAndFixedControlsReachable() = journey(true)

    private fun journey(narrow: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val db = koin.get<AppDatabase>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val archive = koin.get<ConversationRepository>()
        val homeRepo = koin.get<DaddyHomeRepository>()
        val prior = runBlocking { store.awaitLoaded() }
        val owner = Assistant(name = "待审布局合成测试", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true, useGlobalMemory = false)
        val library = owner.memoryId
        val messages = listOf(
            UIMessage.user("我喜欢蓝莓。我不喜欢红茶。"),
            UIMessage.user("我喜欢在桌前阅读，在每一本书上记录可供日后检索的阅读主题和页码。"),
            UIMessage.user("这个旧摘录后来已撤回。"),
            UIMessage.user("新的待处理内容。"),
        )
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(messages)
        val ids = messages.map { UUID.randomUUID().toString() }
        val failure = "当前模型本批输出未达到完整的拆分约束，已停止本轮后续请求。已经保存的原话和记忆均未被覆盖，继续前请确认模型与输出额度，未完成的条目仍留待复核。"
        var session: GalaxyReviews? = null
        var run: String? = null
        try {
            val source = runBlocking {
                store.update { it.copy(assistants = it.assistants + owner) }
                archive.insertConversation(window)
                val home = galaxies.create(library, "当前关注", "合成布局")
                messages.forEachIndexed { i, msg ->
                    val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), msg.id.toString())
                    val statement = msg.toText()
                    val atom = MemoryAtom(ids[i], library, statement, sourceKind = "CHAT", sourceRef = ref,
                        sourceExcerpt = msg.toText(), createdAt = 1, updatedAt = 1)
                    atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
                    assertTrue("Real fixture membership assignment", assignReviewFixture(koin.get(), galaxies, library,
                        owner.id.toString(), ids[i], home.id, "synthetic"))
                }
                galaxies.observeAll(library).first().single { it.id == home.id }
            }
            val shown = GalaxyReviews(context, owner.id, library, source.id)
            session = shown
            val progression = runBlocking {
                val revisions = ids.associateWith { atoms.revision(library, it) }
                val proof = shown.liveSources(revisions.values.map { it.atom }, revisions.mapValues { it.value.sources })
                assertEquals("Each fixture original must have a live source proof", ids.toSet(), proof.keys)
                val versions = revisions.mapValues { it.value.atom.updatedAt }
                val notes = listOf(
                    ReviewNote(ids[0], versions.getValue(ids[0]), splitPieces = listOf(
                        AtomSplitPart("我喜欢蓝莓", "喜欢蓝莓"),
                        AtomSplitPart("我不喜欢红茶", "不喜欢红茶"),
                    )),
                    ReviewNote(ids[1], versions.getValue(ids[1]), rewrite = "阅读时记录每一本书的主题与页码。"),
                    ReviewNote(ids[2], versions.getValue(ids[2]), rewrite = "过期建议不得提交"),
                )
                val p = ReviewProgress(UUID.randomUUID().toString(), source.id, source.revision, ids, 0, ids.size,
                    completed = 3, fullReview = true, pageEnds = listOf(1,2,3,4), processedCursor = 3,
                    paused = true, failure = failure, notes = notes, versions = versions,
                    frozenMembers = ids.associateWith { setOf(source.id) },
                    transferCatalog = mapOf(source.id to source.name),
                    originalStamps = proof, stamps = revisions.mapValues { (_, row) ->
                        reviewIdentity(row.atom, source.id, setOf(source.id), row.sources).stamp
                    },
                    outputDeferredIds = setOf(ids[3]),
                    batchTiming = ReviewBatchTiming(3, 231_000L, 77_000L),
                    reuseMissReasons = mapOf("changed" to 1, "route" to 1, "proof" to 1))
                // Same run-scoped local capability that actual GalaxyReviews.start grants.
                // No model is enqueued; revoke this unique fixture grant during cleanup.
                run = p.run
                homeRepo.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", p.run,
                    expiresAt = System.currentTimeMillis() + 300_000L)
                assertNotNull(db.daddyHomeDao().findActiveGrant(DADDY_ACTOR_ID, DaddyCapability.MEMORY_WRITE.name,
                    "GALAXY_REVIEW", p.run, System.currentTimeMillis()))
                shown.save(p)
                val initial = authorizedFullReviewCandidates(shown, p, library, owner.id, store, db, atoms, archive)
                assertEquals("All exact source-backed notes are authorized before revocation", ids.take(3).toSet(), initial.noteIds)
                val changed = messages.toMutableList()
                changed[2] = changed[2].copy(hiddenSegments = setOf("synthetic revoked segment"))
                archive.updateConversation(window.updateCurrentMessages(changed))
                val authorized = authorizedFullReviewCandidates(shown, p, library, owner.id, store, db, atoms, archive)
                assertEquals(setOf(ids[0], ids[1]), authorized.noteIds)
                p
            }
            run = progression.run
            val suffix = if (narrow) "large-font" else "normal"
            compose.setContent {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, if (narrow) 1.6f else 1f)) {
                    InfosetVisualTheme(night = true) {
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                            contentAlignment = Alignment.TopCenter) {
                            Box((if (narrow) Modifier.width(310.dp) else Modifier.fillMaxWidth()).fillMaxHeight()) {
                                CompositionLocalProvider(LocalToaster provides rememberToasterState()) {
                                    GalaxyReviewPage(source, listOf(source), owner, "", false, {}, {}, {})
                                }
                            }
                        }
                    }
                }
            }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText("待审 2").fetchSemanticsNodes().isNotEmpty()
            }
            val before = InstrumentationRegistry.getArguments().getString("reviewLayoutBefore") == "true"
            if (before) {
                // Exact prior production layout, same authorized fixture. Record
                // what was actually visible instead of making a simulated image.
                captureJourneyWindow("v1258-review-pending-before-$suffix.png")
                return
            }

            val page = compose.onNodeWithTag("memory.review.page").fetchSemanticsNode().boundsInRoot
            val listNode = compose.onNodeWithTag("memory.review.pendingList")
            val list = listNode.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val controls = compose.onNodeWithTag("memory.review.controls").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val status = compose.onNodeWithTag("memory.review.compactStatus").fetchSemanticsNode().boundsInRoot
            Log.i("ReviewLayout", "$suffix page=${page.height} pending=${list.height} status=${status.height} controls=${controls.height}")
            assertTrue("The pending evidence, not the status header, owns the remaining screen",
                list.height >= page.height * (if (narrow) .42f else .50f))
            assertTrue("Bottom controls cannot overlap the actual pending list", controls.top >= list.bottom - 2f)
            assertTrue("Status and candidate scrolling are distinct", status.bottom <= list.top + 2f)
            compose.onNodeWithTag("memory.review.warning").assertTextContains("1 项未完成", substring = true)
            compose.onNodeWithTag("memory.review.warning").assertTextContains("1 条建议已失效", substring = true)
            compose.onNodeWithTag("memory.review.failure").assertDoesNotExist()
            compose.onNodeWithTag("memory.review.reuseReceipt").assertDoesNotExist()
            val first = compose.onNodeWithTag("memory.review.select." + ids[0])
            first.assertIsDisplayed()
            compose.onNodeWithText("喜欢蓝莓 · 原话：我喜欢蓝莓", substring = true).assertIsDisplayed()
            compose.onNodeWithText(messages[0].toText()).assertIsDisplayed()
            compose.onNodeWithTag("memory.review.continue").assertIsDisplayed().assertIsEnabled().assertTextContains("继续")
            compose.onNodeWithText("已暂停，进度已保存", substring = true).assertIsDisplayed()
            compose.onNodeWithTag("memory.review.submit").assertIsDisplayed().assertIsNotEnabled()
            compose.onNodeWithTag("memory.review.details.open").assertContentDescriptionEquals("整理详情")
            compose.onNodeWithTag("memory.review.selectAll").assertContentDescriptionEquals("全选")
            captureJourneyWindow("v1258-review-pending-after-$suffix.png")

            // Detail modal retains the full error and receipts, never crowding
            // the pending viewport. Scroll to actual advanced content.
            compose.onNodeWithTag("memory.review.details.open").performClick()
            compose.onNodeWithTag("memory.review.details.page").assertIsDisplayed()
            compose.onNodeWithTag("memory.review.observedTiming").assertExists()
            compose.onNodeWithTag("memory.review.reuseReceipt").assertExists()
            compose.onNodeWithTag("memory.review.currentScope").assertExists()
            compose.onNodeWithTag("memory.review.failure").performScrollTo().assertTextEquals(failure)
            compose.onNodeWithTag("memory.review.outputDeferred").assertExists()
            captureJourneyWindow("v1258-review-pending-details-$suffix.png")
            compose.onNodeWithText("收起详情").performClick()
            compose.onNodeWithTag("memory.review.details.page").assertDoesNotExist()

            listNode.performScrollToNode(hasTestTag("memory.review.delete." + ids[0]))
            compose.onNodeWithTag("memory.review.delete." + ids[0]).assertIsDisplayed().assertIsEnabled()
                .assertContentDescriptionEquals("删除记忆")
            compose.onNodeWithTag("memory.review.retain." + ids[0]).assertIsDisplayed().assertIsEnabled()
                .assertContentDescriptionEquals("保留原条")
            listNode.performScrollToNode(hasTestTag("memory.review.select." + ids[0]))
            // The card body and its separate checkbox both toggle exactly once.
            // A real tap on the text area avoids every nested icon target.
            val cardTag = "memory.review.pendingCard." + ids[0]
            listNode.performScrollToNode(hasTestTag(cardTag))
            compose.onNodeWithTag(cardTag).performTouchInput { click(Offset(width * .70f, height * .14f)) }
            first.assertIsOn()
            first.assertIsEnabled().performTouchInput { click() }
            first.assertIsOff()
            first.performTouchInput { click() }
            first.assertIsOn()
            compose.onNodeWithTag("memory.review.submit").assertContentDescriptionEquals("提交")
                .assertTextContains("1").assertIsEnabled().performTouchInput { click() }
            compose.onNodeWithText("提交拆分候选？").assertIsDisplayed()
            captureJourneyWindow("v1258-review-pending-submit-$suffix.png")
            compose.onNodeWithText("取消").performClick()
            assertEquals(progression, shown.read()) // never committed the proposal

            // In-flight work must not disable the human's local selection. The
            // existing commit gate remains closed until the checkpoint is ready.
            val active = progression.copy(paused = false, failure = "")
            shown.save(active)
            compose.waitUntil(15_000) {
                compose.onAllNodes(hasTestTag("memory.review.select." + ids[0]) and isEnabled()).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasTestTag("memory.review.submit") and isNotEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            first.performTouchInput { click() }
            first.assertIsOff()
            first.performTouchInput { click() }
            first.assertIsOn()
            compose.onNodeWithTag("memory.review.submit").assertIsNotEnabled().assertTextContains("1")
            listNode.performScrollToNode(hasTestTag("memory.review.attention." + ids[3]))
            compose.waitUntil(15_000) {
                compose.onAllNodesWithText(messages[3].toText()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("memory.review.attention." + ids[3]).assertIsDisplayed()
            listNode.performScrollToNode(hasTestTag("memory.review.attention." + ids[2]))
            compose.waitUntil(15_000) {
                compose.onAllNodes(hasText("当前原话不可核验") and hasAnyAncestor(hasTestTag("memory.review.attention." + ids[2]))).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(messages[2].toText()).assertDoesNotExist()
            assertEquals(active, shown.read())
            shown.save(progression)
            listNode.performScrollToNode(hasTestTag("memory.review.select." + ids[0]))
            compose.waitUntil(15_000) {
                compose.onAllNodes(hasTestTag("memory.review.submit") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("memory.review.submit").assertTextContains("1").assertIsEnabled()

            // When the original continuation state requires confirmation, the
            // same bottom action must open it. Cancel before a provider call.
            val uncertain = progression.copy(uncertainWork = ReviewUncertainWork.MODEL_DISPATCH)
            shown.save(uncertain)
            compose.waitUntil(15_000) {
                val warning = compose.onAllNodes(hasTestTag("memory.review.warning") and hasText("上一批待处理", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
                val fresh = compose.onAllNodes(hasTestTag("memory.review.select." + ids[0]) and isEnabled())
                    .fetchSemanticsNodes().isNotEmpty()
                warning && fresh
            }
            // Completed first-page selection is disjoint from the unresolved
            // fourth page. It stays actionable even though no replay is allowed.
            compose.onNodeWithTag("memory.review.submit").assertIsEnabled().assertTextContains("1")
            captureJourneyWindow("v1258-review-pending-selected-paused-$suffix.png")
            compose.onNodeWithTag("memory.review.continue").performTouchInput { click() }
            compose.onNodeWithText("继续整理？").assertIsDisplayed()
            compose.onNodeWithText("上一批可能已收费。继续会重试这一批，可能再次收费。已完成的进度不变。").assertIsDisplayed()
            compose.onNodeWithText("跳过这批，继续其他批次").assertIsDisplayed()
            captureJourneyWindow("v1258-review-pending-resume-$suffix.png")
            compose.onNodeWithText("暂不").performClick()
            assertEquals(uncertain, shown.read())
        } finally {
            runBlocking {
                try {
                    session?.let { s -> if (run != null && s.read()?.run == run) s.clear(requireNotNull(run)) }
                    run?.let { homeRepo.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", it) }
                    archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                    atoms.deleteAll(library)
                    galaxies.deleteAll(library)
                } finally { store.update { prior } }
            }
        }
    }
}
