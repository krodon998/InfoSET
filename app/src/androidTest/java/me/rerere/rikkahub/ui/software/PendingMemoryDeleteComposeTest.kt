package me.rerere.rikkahub.ui.software

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.runtime.CompositionLocalProvider
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.rememberToasterState
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.repository.*
import me.rerere.rikkahub.ui.pages.assistant.detail.GalaxyReviewPage
import me.rerere.rikkahub.ui.pages.assistant.detail.filterWorkspaceAtoms
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.File
import java.util.UUID
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class PendingMemoryDeleteComposeTest {
    @get:Rule val compose = createComposeRule()

    @Test fun actualPendingGroupRequiresIndividualSelectionAndUsesNativeRecycleReceipt() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val k = GlobalContext.get()
        val store = k.get<SettingsStore>()
        val db = k.get<AppDatabase>()
        val atoms = k.get<AtomicMemoryRepository>()
        val galaxies = k.get<MemoryGalaxyRepository>()
        val service = k.get<MemoryGalaxyService>()
        val editor = k.get<MemoryAtomEditService>()
        val archive = k.get<ConversationRepository>()
        val prior = runBlocking { store.awaitLoaded() }
        val owner = Assistant(name = "待审删除测试", enableMemory = true, atomizationModelEnabled = true, useGlobalMemory = false)
        val library = owner.memoryId
        val messages = listOf(UIMessage.user("我喜欢蓝色封面。"), UIMessage.user("我喜欢清楚的阅读目录。"),
            UIMessage.user("我会整理书架。"), UIMessage.user("保留原书签颜色。"), UIMessage.user("这批尚未核对的观星记录。"))
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(messages)
        val ids = List(messages.size) { UUID.randomUUID().toString() }
        val rows = runBlocking {
            store.update { it.copy(assistants = it.assistants + owner) }
            archive.insertConversation(window)
            val galaxy = galaxies.create(library, "阅读", "本地测试")
            val related = galaxies.create(library, "偏好", "本地测试")
            messages.forEachIndexed { i, message ->
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
                val atom = MemoryAtom(ids[i], library, message.toText(), sourceKind = "CHAT",
                    sourceRef = ref, sourceExcerpt = message.toText(), createdAt = 1, updatedAt = 1)
                atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
                service.assign(library, UniverseActor.User, listOf(ids[i]), galaxy.id, reason = "local fixture")
                if (i == 1) service.assign(library, UniverseActor.User, listOf(ids[i]), related.id, reason = "overlap fixture")
            }
            galaxies.observeAll(library).first()
        }
        val source = rows.single { it.name == "阅读" }
        val session = GalaxyReviews(app, owner.id, library, source.id)
        val related = rows.single { it.name == "偏好" }
        val overlapping = GalaxyReviews(app, owner.id, library, related.id)
        val versions = runBlocking { ids.associateWith { atoms.revision(library, it).atom.updatedAt } }
        val note = ReviewNote(ids[0], versions.getValue(ids[0]), merge = ids[1], mergeVersion = versions.getValue(ids[1]))
        val rewriteNote = ReviewNote(ids[2], versions.getValue(ids[2]), rewrite = "我会整理阅读书架。")
        val retainNote = ReviewNote(ids[3], versions.getValue(ids[3]), rewrite = "改写书签颜色")
        val blockedNote = ReviewNote(ids[4], versions.getValue(ids[4]), rewrite = "尚未核对的旧建议")
        val pending = ReviewProgress(UUID.randomUUID().toString(), source.id, source.revision, ids,
            0, ids.size, completed = 1, processedCursor = 4, paused = true, pendingDecision = true,
            notes = listOf(note, rewriteNote, retainNote, blockedNote), versions = versions,
            uncertainWork = ReviewUncertainWork.MODEL_DISPATCH, failure = "上次模型请求可能已计费")
        try {
            session.save(pending)
            val relatedPending = ReviewProgress(UUID.randomUUID().toString(), related.id, related.revision, listOf(ids[1]),
                0, 1, completed = 1, processedCursor = 1, paused = true, pendingDecision = true,
                notes = listOf(ReviewNote(ids[1], versions.getValue(ids[1]), rewrite = "另一项旧建议")),
                versions = mapOf(ids[1] to versions.getValue(ids[1])))
            overlapping.save(relatedPending)
            // A changed/shared destination that was not disclosed in confirmation fails before
            // deletion and before either pending report is invalidated.
            runBlocking {
                try {
                    session.deletePendingMemory(app, pending, note, atoms.revision(library, ids[1]).atom,
                        setOf(source.id), store, db, atoms, archive, service, editor)
                    fail("Undisclosed shared destination must not be deleted")
                } catch (_: IllegalStateException) {
                    assertEquals(pending, session.read())
                    assertEquals(relatedPending, overlapping.read())
                    assertTrue(editor.removed(library, owner.id.toString()).first().isEmpty())
                }
            }
            compose.setContent {
                InfosetVisualTheme(night = true) {
                    CompositionLocalProvider(LocalToaster provides rememberToasterState()) {
                        GalaxyReviewPage(source, rows, owner, "", false, {}, {}, {})
                    }
                }
            }
            val button = "memory.review.delete." + ids[0]
            compose.waitUntil(10000) { compose.onAllNodes(hasTestTag(button) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("memory.review.retain." + ids[0]).assertIsEnabled()
            compose.onNodeWithTag(button).performClick()
            compose.onNodeWithTag("memory.review.deleteConfirm").assertIsNotEnabled()
            compose.onNodeWithTag("memory.review.deleteTarget." + ids[1]).performClick()
            compose.onNodeWithTag("memory.review.deleteConfirm").assertIsEnabled()
            val screenshot = File(app.cacheDir, "pending-memory-delete.png")
            screenshot.outputStream().use {
                check(compose.onNode(isDialog()).captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            compose.onNodeWithTag("memory.review.deleteCancel").performClick()
            assertEquals(pending, session.read())
            assertEquals(relatedPending, overlapping.read())
            runBlocking { assertTrue(ids.all { atoms.revision(library, it).atom.state != MemoryAtomState.TOMBSTONED }) }
            compose.onNodeWithTag("memory.review.pendingList").performScrollToNode(hasTestTag("memory.review.delete." + ids[4]))
            compose.onNodeWithTag("memory.review.delete." + ids[4]).assertIsNotEnabled()
            compose.onNodeWithTag("memory.review.retain." + ids[4]).assertIsNotEnabled()
            compose.onNodeWithTag("memory.review.select." + ids[4]).assertIsNotEnabled()
            compose.onNodeWithTag("memory.review.pendingList").performScrollToNode(hasTestTag("memory.review.retain." + ids[3]))
            compose.onNodeWithTag("memory.review.retain." + ids[3]).performClick()
            compose.waitUntil(10000) { session.read()?.notes?.none { it.id == ids[3] } == true }
            assertEquals(ReviewUncertainWork.MODEL_DISPATCH, session.read()?.uncertainWork)
            runBlocking { assertEquals(messages[3].toText(), atoms.revision(library, ids[3]).atom.statement) }
            // The durable retain receipt may arrive before the refreshed page
            // has finished rendering and re-enabled its card actions. Wait on
            // the actual new UI rather than clicking a stale disabled card.
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("待审 3").fetchSemanticsNodes().isNotEmpty()
            }
            val select = "memory.review.select." + ids[2]
            compose.onNodeWithTag("memory.review.pendingList").performScrollToNode(hasTestTag(select))
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag(select) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag(select).assertIsOff().assertIsEnabled().performTouchInput { click() }
            compose.onNodeWithTag(select).assertIsOn()
            compose.onNodeWithTag("memory.review.submit").assertTextContains("1").assertIsEnabled().performClick()
            compose.waitUntil(10000) { session.read()?.changes?.any { it.atomId == ids[2] } == true }
            assertEquals(ReviewUncertainWork.MODEL_DISPATCH, session.read()?.uncertainWork)
            assertEquals(1, session.read()?.completed)
            runBlocking { assertEquals(rewriteNote.rewrite, atoms.revision(library, ids[2]).atom.statement) }
            compose.onNodeWithTag("memory.review.pendingList").performScrollToNode(hasTestTag(button))
            compose.onNodeWithTag(button).performClick()
            compose.onNodeWithTag("memory.review.deleteConfirm").assertIsNotEnabled()
            compose.onNodeWithTag("memory.review.deleteTarget." + ids[1]).performClick()
            compose.onNodeWithTag("memory.review.deleteConfirm").performClick()
            compose.waitUntil(10000) { session.read()?.changes?.any { it.atomId == ids[1] } == true }
            runBlocking {
                val after = requireNotNull(session.read())
                assertEquals(listOf(blockedNote), after.notes)
                assertEquals(ReviewUncertainWork.MODEL_DISPATCH, after.uncertainWork)
                assertEquals(1, after.completed)
                assertEquals(4, after.processedStart)
                assertEquals(setOf(ids[1]), after.historyInvalidatedIds)
                assertTrue(requireNotNull(overlapping.read()).notes.isEmpty())
                assertEquals(setOf(ids[1]), requireNotNull(overlapping.read()).historyInvalidatedIds)
                assertEquals(MemoryAtomState.TOMBSTONED, atoms.revision(library, ids[1]).atom.state)
                assertNotEquals(MemoryAtomState.TOMBSTONED, atoms.revision(library, ids[0]).atom.state)
                assertTrue(filterWorkspaceAtoms(atoms.observeVisibleAtoms(library).first(), galaxies.observeAll(library).first(),
                    "drifting", false).isEmpty())
                val receipt = after.changes.single { it.atomId == ids[1] }.receipt
                assertEquals(receipt, editor.removed(library, owner.id.toString()).first().single().id)
                assertTrue(WorkManager.getInstance(app).getWorkInfosByTagFlow(session.name).first().all { it.state.isFinished })
                val saved = requireNotNull(archive.getConversationById(window.id))
                assertEquals(messages.map { it.toText() }, saved.currentMessages.map { it.toText() })
                editor.restoreRemoved(library, owner.id.toString(), receipt)
                assertNotEquals(MemoryAtomState.TOMBSTONED, atoms.revision(library, ids[1]).atom.state)
                assertEquals(setOf(source.id, related.id), db.memoryGalaxyDao().getMembershipsForAtom(ids[1]).map { it.galaxyId }.toSet())
                assertTrue(filterWorkspaceAtoms(atoms.observeVisibleAtoms(library).first(), galaxies.observeAll(library).first(),
                    "drifting", false).isEmpty())
                assertTrue(requireNotNull(overlapping.read()).notes.isEmpty())
            }
        } finally {
            runBlocking {
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
                store.update { prior }
            }
        }
    }
}
