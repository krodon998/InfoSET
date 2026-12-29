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
class V85VerifiedSplitRoomTest {
    @Test(timeout = 90_000)
    fun confirmedSplitCreatesIndependentlyGroundedChildrenAndCanBeUndone() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val service = koin.get<MemoryGalaxyService>()
        val merge = koin.get<AtomMergeService>()
        val db = koin.get<AppDatabase>()
        val archive = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val owner = Assistant(name = "V85 split synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val message = UIMessage.user("我喜欢蓝莓。我不喜欢红茶。")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(listOf(message))
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            archive.insertConversation(window)
            val id = UUID.randomUUID().toString()
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            val parent = MemoryAtom(id, library, message.toText(), sourceKind = "CHAT", sourceRef = ref,
                sourceExcerpt = message.toText(), tags = listOf("偏好"), createdAt = 1, updatedAt = 1)
            val revision = AtomRevision(parent, setOf("CHAT" to ref))
            atoms.insertRevision(revision)
            val galaxy = galaxies.create(library, "阅读", "split test")
            assertTrue(assignReviewFixture(service, galaxies, library, owner.id.toString(), id, galaxy.id, "synthetic"))
            val row = galaxies.observeAll(library).first().single { it.id == galaxy.id }
            val session = GalaxyReviews(context, owner.id, library, row.id)
            val proposal = StarReview(parent, splitPieces = listOf(
                AtomSplitPart("我喜欢蓝莓", "隐喜欢蓝莓"), AtomSplitPart("我不喜欢红茶", "隐不喜欢红茶")))
            val before = atoms.revision(library, id)
            val proof = session.liveSources(listOf(parent), mapOf(id to before.sources))
            val progress = ReviewProgress(UUID.randomUUID().toString(), row.id, row.revision, listOf(id), 0, 1,
                completed = 1, paused = true, fullReview = true, pageEnds = listOf(1), processedCursor = 1,
                notes = listOf(proposal.note()), versions = mapOf(id to parent.updatedAt),
                stamps = mapOf(id to reviewIdentity(parent, row.id, setOf(row.id), before.sources).stamp),
                frozenMembers = mapOf(id to setOf(row.id)), originalStamps = proof)
            session.save(progress)
            assertNotNull(session.liveSplitProof(before, proposal.splitPieces))
            archive.updateConversation(window.updateCurrentMessages(listOf(
                message.copy(parts = listOf(UIMessagePart.Text("我不喜欢蓝莓。我不喜欢红茶。"))))))
            try {
                progress.commitVerifiedSplit(session, proposal, atoms, merge, service, db)
                fail("Changed source must not create a child")
            } catch (_: IllegalStateException) {
                assertEquals(before, atoms.revision(library, id))
                assertEquals(1, atoms.getAtoms(library).size)
            } catch (_: IllegalArgumentException) {
                assertEquals(before, atoms.revision(library, id))
                assertEquals(1, atoms.getAtoms(library).size)
            }
            archive.updateConversation(window)
            val done = db.withTransaction {
                val split = progress.commitVerifiedSplit(session, proposal, atoms, merge, service, db)
                assertEquals(id, split.ids.first())
                assertEquals(2, split.ids.size)
                val result = progress.copy(notes = emptyList()).recordVerifiedSplit(split, session, atoms, service)
                val children = split.ids.map { atoms.revision(library, it) }
                assertEquals(setOf("隐喜欢蓝莓", "隐不喜欢红茶"), children.map { it.atom.statement }.toSet())
                children.forEach { child ->
                    assertEquals(setOf("CHAT" to ref), child.sources)
                    assertFalse(child.atom.sourceExcerpt.orEmpty().contains("蓝莓") && child.atom.sourceExcerpt.orEmpty().contains("红茶"))
                    assertEquals(setOf(row.id), service.memberships(library, child.atom.id).map { it.galaxyId }.toSet())
                }
                result
            }
            session.save(done)
            val item = done.changes.single()
            assertEquals("memory_atom_split", item.undoAction)
            assertTrue(item.canUndo)
            assertEquals(message.toText(), archive.getConversationById(window.id)?.currentMessages?.firstOrNull()?.toText())
            val restored = done.undoReviewedMergeOrMove(item, session, merge, atoms, service, db, library)
            session.save(restored)
            val original = atoms.revision(library, id)
            assertEquals(before, original.copy(atom = original.atom.copy(updatedAt = before.atom.updatedAt)))
            assertEquals(MemoryAtomState.TOMBSTONED, atoms.revision(library, item.splitChildIds.single()).atom.state)
            assertFalse(restored.changes.single().canUndo)
        } finally {
            try {
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally { settings.update { previous } }
        }
    }
}
