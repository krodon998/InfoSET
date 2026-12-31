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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V85OwnMutationLedgerTest {
    @Test(timeout = 60_000)
    fun ownMutationRefreshesLedgerProofButExternalSourceEditDoesNot() = runBlocking {
        val koin = GlobalContext.get()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val service = koin.get<MemoryGalaxyService>()
        val db = koin.get<AppDatabase>()
        val conversations = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val owner = Assistant(name = "V85 mutation synthetic", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val message = UIMessage.user("我喜欢纸质书和清楚的目录")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id)
            .copy(title = "V85 synthetic source").updateCurrentMessages(listOf(message))
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            conversations.insertConversation(window)
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            val id = UUID.randomUUID().toString()
            val before = MemoryAtom(id = id, memoryId = library, statement = "隐偏好纸质书",
                sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = message.toText(),
                tags = listOf("偏好"), createdAt = 1L, updatedAt = 1L)
            atoms.insertRevision(AtomRevision(before, setOf("CHAT" to ref)))
            val galaxy = galaxies.create(library, "阅读", "v85 mutation synthetic")
            assertTrue(galaxies.addAtomToGalaxy(id, galaxy.id, "synthetic"))
            val row = galaxies.observeAll(library).first().single { it.id == galaxy.id }
            val session = GalaxyReviews(context, owner.id, library, row.id)
            val edges = atoms.sourcesOf(library, id).toSet()
            val members = setOf(row.id)
            val oldProof = session.liveSources(listOf(before), mapOf(id to edges))
            assertTrue(id in oldProof)
            val old = ReviewProgress(run = UUID.randomUUID().toString(), source = row.id,
                revision = row.revision, ids = listOf(id), offset = 0, portion = 1, fullReview = true,
                versions = mapOf(id to before.updatedAt),
                stamps = mapOf(id to reviewIdentity(before, row.id, members, edges).stamp),
                originalStamps = oldProof, frozenMembers = mapOf(id to members),
                pageEnds = listOf(1), ledgerIds = listOf(id))
            val after = db.withTransaction {
                atoms.upsert(before.copy(tags = listOf("偏好", "阅读"), updatedAt = 2L))
                old.afterOwnMutation(before, edges, atoms, service, library, session)
            }
            val changed = requireNotNull(atoms.getAtom(library, id))
            assertEquals(changed.updatedAt, after.versions[id])
            assertEquals(reviewIdentity(changed, row.id, members, edges).stamp, after.stamps[id])
            assertNotEquals(old.originalStamps[id], after.originalStamps[id])
            assertEquals(session.liveSources(listOf(changed), mapOf(id to edges))[id], after.originalStamps[id])
            assertEquals(listOf(id), after.ledgerIds)
            assertTrue(after.ownsReviewMember(id, members))
            assertEquals(edges, atoms.sourcesOf(library, id).toSet())

            val edited = message.copy(parts = listOf(UIMessagePart.Text("我喜欢纸质书和清楚的目录。补充修改")))
            conversations.updateConversation(window.updateCurrentMessages(listOf(edited)))
            try {
                db.withTransaction {
                    atoms.upsert(changed.copy(statement = "隐偏好清楚的目录", updatedAt = 3L))
                    after.afterOwnMutation(changed, edges, atoms, service, library, session)
                }
                fail("An externally changed source must not be silently re-authorized")
            } catch (_: IllegalStateException) {
                assertEquals(changed, atoms.getAtom(library, id))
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
