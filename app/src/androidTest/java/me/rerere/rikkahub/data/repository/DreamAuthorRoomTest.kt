package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class DreamAuthorRoomTest {
    @Test(timeout = 90_000) fun realUserAndAssistantSourceRejectSymmetricAuthorSwapsThenAllowCorrectRewrite() = runBlocking<Unit> {
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val conversations = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val dream = koin.get<DreamMaintenance>()
        val old = settings.awaitLoaded()
        val actor = Assistant(name = "Aire", enableMemory = true, useGlobalMemory = false,
            atomizationEnabled = true, atomizationModelEnabled = true)
        val library = actor.memoryId
        val user = UIMessage.user("我喜欢蓝莓")
        val assistant = UIMessage.assistant("我喜欢白茶")
        val tea = UIMessage.user("我喜欢桂花茶，我喜欢茉莉茶")
        val teaA = UIMessage.user("我喜欢桂花茶")
        val teaB = UIMessage.user("我喜欢茉莉茶")
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .copy(title = "Synthetic speakers").updateCurrentMessages(listOf(user, assistant, tea, teaA, teaB))
        fun fixture(message: UIMessage, author: String, text: String): MemoryAtom {
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            return MemoryAtom(UUID.randomUUID().toString(), library, text, tags = listOf("偏好"),
                sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = "$author：「${message.toText()}」",
                createdAt = 1, updatedAt = 1)
        }
        val a = fixture(user, "隐", "我喜欢蓝莓")
        val b = fixture(assistant, "Aire", "我喜欢白茶")
        val one = fixture(tea, "隐", "我喜欢桂花茶，我喜欢茉莉茶")
        val two = fixture(teaA, "隐", "隐喜欢桂花茶，隐喜欢茉莉茶")
        val secondary = AtomicMemoryRepository.chatSourceRef(window.id.toString(), teaB.id.toString())
        try {
            settings.update { it.copy(assistants = it.assistants + actor) }
            conversations.insertConversation(window)
            listOf(a, b, one).forEach { atom -> atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to requireNotNull(atom.sourceRef)))) }
            atoms.insertRevision(AtomRevision(two, setOf("CHAT" to requireNotNull(two.sourceRef), "CHAT" to secondary)))
            val beforeA = atoms.revision(library, a.id)
            val beforeB = atoms.revision(library, b.id)
            dream.setEnabled(library, true)
            suspend fun rewrite(id: String, text: String) = dream.tool(library, actor.id,
                listOf(requireNotNull(atoms.getAtom(library, id))), mutableSetOf()).execute(buildJsonObject {
                put("edits", buildJsonArray { add(buildJsonObject { put("op", "rewrite"); put("id", id); put("quote", text) }) })
            })
            val run = UUID.randomUUID().toString()
            koin.get<DaddyHomeRepository>().grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run)
            for (row in listOf(one, two)) {
                val before = atoms.revision(library, row.id)
                rewrite(row.id, "隐喜欢桂花茶")
                assertEquals(before, atoms.revision(library, row.id))
                assertNull(dream.review(library, actor.id, row, run, ReviewNote(row.id, row.updatedAt, rewrite = "隐喜欢桂花茶")))
                assertEquals(before, atoms.revision(library, row.id))
            }
            rewrite(a.id, "Aire喜欢蓝莓")
            rewrite(b.id, "隐喜欢白茶")
            assertEquals(beforeA, atoms.revision(library, a.id))
            assertEquals(beforeB, atoms.revision(library, b.id))
            assertTrue(dream.receipts(library).first().none { it.result == "SUCCEEDED" })
            rewrite(a.id, "隐喜欢蓝莓")
            rewrite(b.id, "Aire喜欢白茶")
            assertEquals("隐喜欢蓝莓", atoms.getAtom(library, a.id)?.statement)
            assertEquals("Aire喜欢白茶", atoms.getAtom(library, b.id)?.statement)
            assertEquals(2, dream.receipts(library).first().count { it.result == "SUCCEEDED" })
        } finally {
            try { dream.setEnabled(library, false)
                conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library)
            } finally { settings.update { old } }
        }
    }
}
