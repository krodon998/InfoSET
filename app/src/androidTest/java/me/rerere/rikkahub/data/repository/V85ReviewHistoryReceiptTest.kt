package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V85ReviewHistoryReceiptTest {
    @Test(timeout = 90_000)
    fun historicalAtomEditsRestoreActualRoomRevisionAndRejectRevokedOriginal() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val service = koin.get<MemoryGalaxyService>()
        val db = koin.get<AppDatabase>()
        val merge = koin.get<AtomMergeService>()
        val editor = koin.get<MemoryAtomEditService>()
        val conversations = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val owner = Assistant(name = "V85 history synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val message = UIMessage.user("我喜欢纸质书和清楚的目录")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id)
            .copy(title = "V85 synthetic history source").updateCurrentMessages(listOf(message))
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            conversations.insertConversation(window)
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            val id = UUID.randomUUID().toString()
            val initial = MemoryAtom(id, library, "隐偏好纸质书",
                sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = message.toText(),
                tags = listOf("偏好"), createdAt = 1L, updatedAt = 1L)
            atoms.insertRevision(AtomRevision(initial, setOf("CHAT" to ref)))
            val galaxy = galaxies.create(library, "阅读", "v85 history synthetic")
            assertTrue(galaxies.addAtomToGalaxy(id, galaxy.id, "history synthetic"))
            val session = GalaxyReviews(context, owner.id, library, galaxy.id)
            for (action in listOf("已更新标签", "已改写", "已移除")) {
                val row = galaxies.observeAll(library).first().single { it.id == galaxy.id }
                val before = atoms.revision(library, id)
                val homes = db.memoryGalaxyDao().getMembershipsForAtom(id)
                val members = setOf(galaxy.id)
                val proof = session.liveSources(listOf(before.atom), mapOf(id to before.sources))
                assertTrue(id in proof)
                val p = ReviewProgress(UUID.randomUUID().toString(), row.id, row.revision, listOf(id), 0, 1,
                    completed = 1, paused = true, fullReview = true, pageEnds = listOf(1), processedCursor = 1,
                    frozenMembers = mapOf(id to members), versions = mapOf(id to before.atom.updatedAt),
                    stamps = mapOf(id to reviewIdentity(before.atom, row.id, members, before.sources).stamp),
                    originalStamps = proof)
                val edited = db.withTransaction {
                    val stamp = reviewAtomEditProof(session, p, before.atom, atoms, library)
                    val receipt = when (action) {
                        "已更新标签" -> merge.reviewAtomEdit(library, before.atom, editor,
                            tags = listOf("偏好", "阅读"), reviewActor = DADDY_ACTOR_ID)
                        "已改写" -> merge.reviewAtomEdit(library, before.atom, editor, rewrite = "隐偏好清楚的目录")
                        else -> merge.reviewAtomEdit(library, before.atom, editor, retire = true)
                    }
                    p.recordReviewAtomEdit(id, action, receipt, stamp)
                        .afterOwnMutation(before.atom, before.sources, atoms, service, library, session,
                            retired = action == "已移除")
                }
                // Reload the exact history the production screen consumes.
                session.save(edited)
                val persisted = requireNotNull(session.read())
                val item = persisted.changes.single()
                assertTrue(item.canUndo && item.isAtomEdit)
                assertEquals("memory_atom_batch", item.undoAction)
                val audit = requireNotNull(db.daddyHomeDao().atomOperationReceipt(library, DADDY_ACTOR_ID, item.receipt))
                assertEquals(item.undoAction, audit.action)
                assertEquals("SUCCEEDED", audit.result)
                val changed = atoms.revision(library, id)
                when (action) {
                    "已更新标签" -> assertEquals(listOf("偏好", "阅读"), changed.atom.tags)
                    "已改写" -> assertEquals("隐偏好清楚的目录", changed.atom.statement)
                    else -> assertEquals(MemoryAtomState.TOMBSTONED, changed.atom.state)
                }
                if (action == "已移除") {
                    val revised = message.copy(parts = listOf(UIMessagePart.Text("我不再喜欢纸质书")))
                    conversations.updateConversation(window.updateCurrentMessages(listOf(revised)))
                    try {
                        db.withTransaction { persisted.undoReviewedAtomEdit(item, session, merge, atoms, service, db, library) }
                        fail("A source change must not be undone into a stale fact")
                    } catch (_: IllegalStateException) {
                        assertEquals(changed, atoms.revision(library, id))
                    }
                    conversations.updateConversation(window)
                }
                val undone = db.withTransaction {
                    persisted.undoReviewedAtomEdit(item, session, merge, atoms, service, db, library)
                }
                session.save(undone)
                val restored = atoms.revision(library, id)
                assertEquals(before, restored.copy(atom = restored.atom.copy(updatedAt = before.atom.updatedAt)))
                assertEquals(homes, db.memoryGalaxyDao().getMembershipsForAtom(id))
                assertEquals(0, undone.rewritten + undone.retired + undone.tagged)
                assertFalse(requireNotNull(session.read()).changes.single().canUndo)
                assertEquals(proof[id], undone.originalStamps[id])
            }
        } finally {
            try {
                conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally { settings.update { previous } }
        }
    }
}
