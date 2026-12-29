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
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V85ReviewMergeMoveUndoTest {
    @Test(timeout = 90_000)
    fun mergeAndMoveUndoRequireCompleteLiveSourcesAndUnlockedHomes() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val service = koin.get<MemoryGalaxyService>()
        val merge = koin.get<AtomMergeService>()
        val db = koin.get<AppDatabase>()
        val conversations = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val owner = Assistant(name = "V85 merge move synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val messages = listOf("我喜欢阅读纸质书", "我喜欢阅读纸质书", "我喜欢清晰的书目").map { UIMessage.user(it) }
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(messages)
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            conversations.insertConversation(window)
            val ids = List(3) { UUID.randomUUID().toString() }
            val rows = ids.mapIndexed { i, id ->
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), messages[i].id.toString())
                MemoryAtom(id, library, messages[i].toText(), sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = messages[i].toText(), relations = if (i == 2) listOf(ids[1]) else emptyList(),
                    createdAt = 1, updatedAt = 1).also { atom ->
                    atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
                }
            }
            val source = galaxies.create(library, "阅读", "merge move origin")
            val target = galaxies.create(library, "目录", "merge move destination")
            ids.forEach { assertTrue(assignReviewFixture(service, galaxies, library, owner.id.toString(), it, source.id, "synthetic")) }
            val session = GalaxyReviews(context, owner.id, library, source.id)
            fun progress() = ReviewProgress(UUID.randomUUID().toString(), source.id, source.revision, ids,
                0, 3, paused = true, completed = 1)
            suspend fun undo(p: ReviewProgress): ReviewProgress {
                session.save(p)
                return p.undoReviewedMergeOrMove(p.changes.single(), session, merge, atoms, service, db, library)
            }
            suspend fun reject(p: ReviewProgress) {
                try { undo(p); fail("Unsafe historical undo succeeded") }
                catch (_: ReviewHistoryUndoUnavailable) { }
            }
            val before = ids.associateWith { atoms.revision(library, it) }
            val proof = reviewHistoryProofs(session, atoms, library, rows)
            assertEquals(ids.toSet(), proof.keys)
            val mergedReceipt = merge.merge(library, ids[0], listOf(ids[1]), "喜欢纸质阅读", preserveReviewLocks = true)
            val merged = progress().copy(merged = 1, receipts = listOf(mergedReceipt),
                changes = listOf(ReviewChange(ids[0], "已合并", mergedReceipt, priorProofs = proof)))
            val afterMerge = ids.associateWith { atoms.revision(library, it) }
            assertEquals(MemoryAtomState.TOMBSTONED, afterMerge.getValue(ids[1]).atom.state)
            reject(merged.copy(changes = merged.changes.map { it.copy(priorProofs = emptyMap()) }))
            val edited = messages.toMutableList().also { it[2] = it[2].copy(parts = listOf(UIMessagePart.Text("我不喜欢旧书目"))) }
            conversations.updateConversation(window.updateCurrentMessages(edited))
            reject(merged)
            assertEquals(afterMerge, ids.associateWith { atoms.revision(library, it) })
            conversations.updateConversation(window)
            val undoneMerge = undo(merged)
            assertEquals(0, undoneMerge.merged)
            for (id in ids) {
                val restored = atoms.revision(library, id)
                assertEquals(before.getValue(id), restored.copy(atom = restored.atom.copy(updatedAt = before.getValue(id).atom.updatedAt)))
            }

            val moving = requireNotNull(atoms.getAtom(library, ids[0]))
            val moveProof = reviewHistoryProofs(session, atoms, library, listOf(moving))
            val current = galaxies.observeAll(library).first().associateBy { it.id }
            val moveReceipt = merge.editReviewSelection(library, listOf(moving.id)) {
                service.transferMemberships(library, UniverseActor.User, listOf(moving.id), source.id, target.id,
                    current.getValue(source.id).revision, current.getValue(target.id).revision, "synthetic move")
            }
            val moved = progress().copy(placed = 1, receipts = listOf(moveReceipt),
                changes = listOf(ReviewChange(moving.id, "移到「目录」", moveReceipt,
                    operation = "memory_atom_batch", priorProofs = moveProof)))
            val afterMove = db.memoryGalaxyDao().getMembershipsForAtom(moving.id)
            service.lock(library, UniverseActor.User, source.id, "FIXED")
            reject(moved)
            assertEquals(afterMove, db.memoryGalaxyDao().getMembershipsForAtom(moving.id))
            service.unlock(library, UniverseActor.User, source.id)
            val undoneMove = undo(moved)
            assertEquals(0, undoneMove.placed)
            assertEquals(setOf(source.id), service.memberships(library, moving.id).map { it.galaxyId }.toSet())
            // Real same-home locks from the same human have identical intent.
            // The target must preserve its exact existing lock and the receipt
            // must restore each donor's original independent lock.
            ids.take(2).forEach { service.assign(library, UniverseActor.User, listOf(it), source.id,
                reason = "same-home manual fixture") }
            val lockedBefore = ids.associateWith { db.memoryGalaxyDao().getMembershipsForAtom(it) }
            assertTrue(ids.take(2).all { lockedBefore.getValue(it).single().locked })
            val currentAtoms = ids.map { requireNotNull(atoms.getAtom(library, it)) }
            val lockedProof = reviewHistoryProofs(session, atoms, library, currentAtoms)
            val lockedReceipt = merge.merge(library, ids[0], listOf(ids[1]), "喜欢纸质阅读", preserveReviewLocks = true)
            val lockedMerge = progress().copy(merged = 1, receipts = listOf(lockedReceipt),
                changes = listOf(ReviewChange(ids[0], "已合并", lockedReceipt, priorProofs = lockedProof)))
            assertEquals(lockedBefore.getValue(ids[0]), db.memoryGalaxyDao().getMembershipsForAtom(ids[0]))
            undo(lockedMerge)
            for (id in ids) assertEquals(lockedBefore.getValue(id), db.memoryGalaxyDao().getMembershipsForAtom(id))
            service.assign(library, UniverseActor.User, listOf(ids[1]), target.id, reason = "independent manual home")
            val separate = ids.associateWith { atoms.revision(library, it) }
            val separateHomes = ids.associateWith { db.memoryGalaxyDao().getMembershipsForAtom(it) }
            try {
                merge.merge(library, ids[0], listOf(ids[1]), "喜欢纸质阅读", preserveReviewLocks = true)
                fail("Unique manual home may not be consolidated away")
            } catch (_: IllegalStateException) {
                for (id in ids) {
                    assertEquals(separate.getValue(id), atoms.revision(library, id))
                    assertEquals(separateHomes.getValue(id), db.memoryGalaxyDao().getMembershipsForAtom(id))
                }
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
