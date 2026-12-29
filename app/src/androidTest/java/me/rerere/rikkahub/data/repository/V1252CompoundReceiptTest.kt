package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlin.uuid.Uuid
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
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V1252CompoundReceiptTest {
    @Test(timeout = 90_000) fun combinedRewriteTagAndMoveAreOneRollbackableRoomReceipt() = runBlocking {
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
        val owner = Assistant(name = "compound synthetic", enableMemory = true, atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val message = UIMessage.user("我喜欢纸质书和清楚的目录")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id)
            .copy(title = "compound source").updateCurrentMessages(listOf(message))
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            conversations.insertConversation(window)
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            val id = UUID.randomUUID().toString()
            val initial = MemoryAtom(id, library, "隐喜欢纸质书", sourceKind = "CHAT", sourceRef = ref,
                sourceExcerpt = message.toText(), tags = listOf("偏好"), createdAt = 1L, updatedAt = 1L)
            atoms.insertRevision(AtomRevision(initial, setOf("CHAT" to ref)))
            val source = galaxies.create(library, "旧归属", "compound synthetic")
            val dest = galaxies.create(library, "阅读", "compound synthetic")
            assertTrue(assignReviewFixture(service, galaxies, library, owner.id.toString(), id, source.id, "compound synthetic"))
            val rows = galaxies.observeAll(library).first().associateBy { it.id }
            val from = rows.getValue(source.id)
            val to = rows.getValue(dest.id)
            val before = atoms.revision(library, id)
            val homes = db.memoryGalaxyDao().getMembershipsForAtom(id)
            val session = GalaxyReviews(context, owner.id, library, source.id)
            val proof = reviewHistoryProofs(session, atoms, library, listOf(before.atom))
            assertTrue(id in proof)
            val note = ReviewNote(id, before.atom.updatedAt, destination = dest.id, destinationVersion = to.revision,
                tags = listOf("阅读"), rewrite = "隐偏好纸质书和清楚的目录", moveFromId = source.id, moveFromRevision = from.revision)
            val p = ReviewProgress(UUID.randomUUID().toString(), from.id, from.revision, listOf(id), 0, 1,
                completed = 1, paused = true)
            // First simulate a failure AFTER the new atom draft was written, before the move commits.
            try {
                merge.reviewCompoundEdit(library, before.atom, editor, note.rewrite, note.tags, {
                    error("synthetic transfer failure")
                })
                fail("must rollback every effect")
            } catch (_: IllegalStateException) {
                assertEquals(before, atoms.revision(library, id))
                assertEquals(homes, db.memoryGalaxyDao().getMembershipsForAtom(id))
            }
            val receipt = merge.reviewCompoundEdit(library, before.atom, editor, note.rewrite, note.tags, {
                service.transferMemberships(library, UniverseActor.User, listOf(id), from.id, to.id,
                    from.revision, to.revision, "compound synthetic")
            })
            assertEquals(note.rewrite, atoms.revision(library, id).atom.statement)
            assertEquals(note.tags, atoms.revision(library, id).atom.tags)
            assertTrue(db.memoryGalaxyDao().getMembershipsForAtom(id).any { it.galaxyId == to.id })
            val settled = p.recordReviewCompound(note, receipt, proof[id]).bindHistoryProofs(receipt, proof)
            session.save(settled)
            val fresh = requireNotNull(session.read())
            assertEquals(1, fresh.rewritten); assertEquals(1, fresh.tagged); assertEquals(1, fresh.placed)
            val undone = fresh.undoReviewedMergeOrMove(fresh.changes.single(), session, merge, atoms, service, db, library)
            val restored = atoms.revision(library, id)
            assertEquals(before, restored.copy(atom = restored.atom.copy(updatedAt = before.atom.updatedAt)))
            assertEquals(homes, db.memoryGalaxyDao().getMembershipsForAtom(id))
            assertEquals(0, undone.rewritten + undone.tagged + undone.placed)

            // A genuine human assignment is locked. A write which only changes
            // the text and tags can be undone without changing that assignment.
            service.assign(library, UniverseActor.User, listOf(id), source.id, reason = "synthetic human lock")
            val lockedHomes = db.memoryGalaxyDao().getMembershipsForAtom(id)
            assertTrue(lockedHomes.single().locked)
            val lockedBase = atoms.revision(library, id)
            val lockedProof = reviewHistoryProofs(session, atoms, library, listOf(lockedBase.atom))
            assertTrue(id in lockedProof)
            val editOnly = note.copy(version = lockedBase.atom.updatedAt, destination = null, destinationVersion = null, moveFromId = null, moveFromRevision = null)
            val editReceipt = merge.reviewCompoundEdit(library, lockedBase.atom, editor, editOnly.rewrite, editOnly.tags, null)
            assertEquals(lockedHomes, db.memoryGalaxyDao().getMembershipsForAtom(id))
            val editHistory = p.recordReviewCompound(editOnly, editReceipt, lockedProof[id]).bindHistoryProofs(editReceipt, lockedProof)
            session.save(editHistory)
            editHistory.undoReviewedMergeOrMove(editHistory.changes.single(), session, merge, atoms, service, db, library)
            val afterTextUndo = atoms.revision(library, id)
            assertEquals(lockedBase, afterTextUndo.copy(atom = afterTextUndo.atom.copy(updatedAt = lockedBase.atom.updatedAt)))
            assertEquals(lockedHomes, db.memoryGalaxyDao().getMembershipsForAtom(id))
            val currentHomes = galaxies.observeAll(library).first().associateBy { it.id }
            try {
                merge.reviewCompoundEdit(library, afterTextUndo.atom, editor, note.rewrite, note.tags, {
                    service.transferMemberships(library, UniverseActor.User, listOf(id), from.id, to.id,
                        currentHomes.getValue(from.id).revision, currentHomes.getValue(to.id).revision, "synthetic locked move")
                })
                fail("Review cannot transfer an existing locked membership")
            } catch (_: IllegalStateException) {
                assertEquals(afterTextUndo, atoms.revision(library, id))
                assertEquals(lockedHomes, db.memoryGalaxyDao().getMembershipsForAtom(id))
            }
        } finally {
            try {
                conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { settings.update { previous } }
        }
    }
}
