package me.rerere.rikkahub.data.repository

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
class V85CrossGalaxyApplyRoomTest {
    @Test(timeout = 90_000)
    fun onlySelectedScopedDuplicatesAreMergedAndHistoryIsSourceVerified() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val archive = koin.get<ConversationRepository>()
        val db = koin.get<AppDatabase>()
        val service = koin.get<MemoryGalaxyService>()
        val apply = koin.get<CrossGalaxyDecisionApplyService>()
        val prior = settings.awaitLoaded()
        val owner = Assistant(name = "V85 cross galaxy synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val message = UIMessage.user("我喜欢阅读纸质书")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(listOf(message))
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            archive.insertConversation(window)
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            val ids = List(2) { UUID.randomUUID().toString() }
            val parents = ids.map { id ->
                MemoryAtom(id, library, message.toText(), sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = message.toText(), tags = listOf("偏好"), createdAt = 1, updatedAt = 1)
                    .also { atoms.insertRevision(AtomRevision(it, setOf("CHAT" to ref))) }
            }
            val homes = listOf(galaxies.create(library, "阅读", "test"), galaxies.create(library, "书目", "test"))
            ids.zip(homes).forEach { (id, home) -> assertTrue(galaxies.addAtomToGalaxy(id, home.id, "test")) }
            val catalog = galaxies.observeAll(library).first().associateBy { it.id }
            for ((atom, home) in parents.zip(homes)) {
                val row = catalog.getValue(home.id)
                val session = GalaxyReviews(context, owner.id, library, row.id)
                val revision = atoms.revision(library, atom.id)
                val proof = session.liveSources(listOf(revision.atom), mapOf(atom.id to revision.sources))
                assertEquals(setOf(atom.id), proof.keys)
                val progress = ReviewProgress(UUID.randomUUID().toString(), row.id, row.revision, listOf(atom.id),
                    0, 1, completed = 1, fullReview = true, pageEnds = listOf(1), processedCursor = 1,
                    verified = setOf(atom.id), retainedReasons = mapOf(atom.id to "no_change"),
                    versions = mapOf(atom.id to revision.atom.updatedAt), frozenMembers = mapOf(atom.id to setOf(row.id)),
                    originalStamps = proof,
                    stamps = mapOf(atom.id to reviewIdentity(revision.atom, row.id, setOf(row.id), revision.sources).stamp))
                session.save(progress)
            }
            val planner = CrossGalaxyDecisionPlanner(context, owner.id, library)
            val plan = planner.scan()
            val group = plan.groups.single { it.memberIds == ids.toSet() }
            val before = ids.associateWith { atoms.revision(library, it) }
            val none = apply.apply(library, owner.id, plan, emptySet())
            assertEquals(0, none.applied)
            assertEquals(before, ids.associateWith { atoms.revision(library, it) })
            val bad = apply.apply(library, owner.id, plan, setOf("not-selected"))
            assertEquals(0, bad.applied)
            assertTrue(apply.history(library, owner.id).isEmpty())
            val result = apply.apply(library, owner.id, plan, setOf(group.id))
            assertEquals(1, result.applied)
            assertEquals(0, result.skipped)
            assertEquals(1, result.historyIds.size)
            val target = ids.min()
            val donor = ids.single { it != target }
            assertEquals(MemoryAtomState.TOMBSTONED, atoms.revision(library, donor).atom.state)
            assertEquals(homes.map { it.id }.toSet(), service.memberships(library, target).map { it.galaxyId }.toSet())
            val repeat = apply.apply(library, owner.id, plan, setOf(group.id))
            assertEquals(0, repeat.applied)
            val journal = apply.history(library, owner.id).single()
            assertEquals(result.historyIds.single(), journal.id)
            assertFalse(journal.undone)
            val committed = ids.associateWith { atoms.revision(library, it) }
            archive.updateConversation(window.updateCurrentMessages(listOf(
                message.copy(parts = listOf(UIMessagePart.Text("我不喜欢阅读纸质书"))))))
            try {
                apply.undo(library, owner.id, journal.id)
                fail("Source revocation must prevent old fact restoration")
            } catch (_: IllegalStateException) {
                assertEquals(committed, ids.associateWith { atoms.revision(library, it) })
            }
            archive.updateConversation(window)
            assertTrue(apply.undo(library, owner.id, journal.id).isNotBlank())
            assertTrue(apply.history(library, owner.id).single().undone)
            for (id in ids) {
                val restored = atoms.revision(library, id)
                assertEquals(before.getValue(id), restored.copy(atom = restored.atom.copy(updatedAt = before.getValue(id).atom.updatedAt)))
            }
            assertEquals(setOf(homes[0].id), service.memberships(library, ids[0]).map { it.galaxyId }.toSet())
            assertEquals(setOf(homes[1].id), service.memberships(library, ids[1]).map { it.galaxyId }.toSet())
        } finally {
            try {
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally { settings.update { prior } }
        }
    }
}
