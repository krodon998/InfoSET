package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.memory.MemoryAtomEditService
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class CompoundVerifiedRewriteRoomTest {
    @Test(timeout = 90_000) fun fullAuthorProofMustPassBeforeAllCompoundEffectsCommit() = runBlocking<Unit> {
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val db = koin.get<AppDatabase>()
        val merge = koin.get<AtomMergeService>()
        val editor = koin.get<MemoryAtomEditService>()
        val maintenance = koin.get<DreamMaintenance>()
        val home = koin.get<DaddyHomeRepository>()
        val previous = settings.awaitLoaded()
        val owner = Assistant(name = "Aire", enableMemory = true, useGlobalMemory = false,
            atomizationModelEnabled = true, atomizationEnabled = true)
        val library = owner.memoryId
        val message = UIMessage.user("我喜欢纸质书，我喜欢清楚的目录")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(listOf(message))
        val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
        val id = UUID.randomUUID().toString()
        val run = UUID.randomUUID().toString()
        val atom = MemoryAtom(id, library, "我喜欢纸质书，我喜欢清楚的目录", tags = listOf("偏好"), sourceKind = "CHAT",
            sourceRef = ref, sourceExcerpt = "隐：「${message.toText()}」", createdAt = 1, updatedAt = 1)
        val requested = "隐喜欢纸质书，隐喜欢清楚的目录"
        try {
            settings.update { it.copy(assistants = it.assistants + owner) }
            archive.insertConversation(window)
            atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
            val before = atoms.revision(library, id)
            suspend fun apply(text: String): String? = db.withTransaction {
                val verified = maintenance.reviewVerifiedRewrite(library, owner.id, before.atom, run, text)
                    ?: return@withTransaction null
                merge.reviewCompoundEdit(library, before.atom, editor, verified, listOf("阅读"), null,
                    reviewActor = DADDY_ACTOR_ID)
            }
            assertNull(apply(requested)) // no active review grant
            home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run)
            assertNull(apply("Aire喜欢纸质书，Aire喜欢清楚的目录"))
            assertNull(apply("隐喜欢纸质书")) // silently dropping second claim is not complete
            assertNull(apply("隐不喜欢纸质书，隐喜欢清楚的目录"))
            assertEquals(before, atoms.revision(library, id))
            assertNotNull(apply(requested))
            val after = atoms.revision(library, id)
            assertEquals(requested, after.atom.statement)
            assertEquals(listOf("阅读"), after.atom.tags)
            assertEquals(before.sources, after.sources)
            assertEquals(before.atom.sourceExcerpt, after.atom.sourceExcerpt)
        } finally {
            try { home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run)
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }; atoms.deleteAll(library)
            } finally { settings.update { previous } }
        }
    }
}
