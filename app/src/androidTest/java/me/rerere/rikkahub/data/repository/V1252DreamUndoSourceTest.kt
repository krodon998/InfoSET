package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V1252DreamUndoSourceTest {
    @Test(timeout = 90_000)
    fun dreamUndoRechecksOriginalEvenWhenRewriteNeverChangedAnySourceEdge() = runBlocking<Unit> {
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val conversations = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val dream = koin.get<DreamMaintenance>()
        val old = settings.awaitLoaded()
        val actor = Assistant(name = "梦回执合成验证", enableMemory = true, useGlobalMemory = false,
            atomizationEnabled = true, atomizationModelEnabled = true)
        val library = actor.memoryId
        val message = UIMessage.user("我喜欢蓝莓")
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .copy(title = "合成蓝莓").updateCurrentMessages(listOf(message))
        val id = UUID.randomUUID().toString()
        val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
        val before = MemoryAtom(id, library, "隐谈过水果", tags = listOf("偏好"),
            sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = "隐：「我喜欢蓝莓」",
            createdAt = 1, updatedAt = 1)
        try {
            settings.update { it.copy(assistants = it.assistants + actor) }
            conversations.insertConversation(window)
            atoms.insertRevision(AtomRevision(before, setOf("CHAT" to ref)))
            dream.setEnabled(library, true)
            suspend fun apply() = dream.tool(library, actor.id, listOf(requireNotNull(atoms.getAtom(library,id))),
                mutableSetOf()).execute(buildJsonObject { put("edits", buildJsonArray {
                    add(buildJsonObject { put("op","rewrite"); put("id",id); put("quote","隐喜欢蓝莓") })
                }) })
            apply()
            val first = dream.receipts(library).first().first()
            assertEquals("REWRITE", first.action)
            assertEquals("隐喜欢蓝莓", atoms.getAtom(library, id)?.statement)
            dream.undo(library, actor.id, first)
            assertEquals("隐谈过水果", atoms.getAtom(library, id)?.statement)
            apply()
            val held = dream.receipts(library).first().single { it.result == "SUCCEEDED" }
            val revised = atoms.revision(library, id)
            for (changed in listOf(message.copy(hiddenSegments = setOf("one-hidden-bubble")),
                    message.copy(parts = listOf(UIMessagePart.Text("我喜欢蓝莓。只是帮朋友转述的。"))))) {
                conversations.updateConversation(window.updateCurrentMessages(listOf(changed)))
                assertTrue(runCatching { dream.undo(library, actor.id, held) }.isFailure)
                assertEquals(revised, atoms.revision(library, id))
                assertEquals("SUCCEEDED", dream.receipts(library).first().single { it.id == held.id }.result)
            }
        } finally {
            try { dream.setEnabled(library, false)
                conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library)
            } finally { settings.update { old } }
        }
    }
}
