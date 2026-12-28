package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.MemoryConsolidator
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V1252DriftOriginalDisclosureTest {
    @Test(timeout = 60_000)
    fun manualDriftNeverSendsStaleTextFromHiddenEditedOrUnverifiedManualSources() = runBlocking<Unit> {
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val conversations = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val db = koin.get<AppDatabase>()
        val old = settings.awaitLoaded()
        val actor = Assistant(name = "漂流原话回归", useGlobalMemory = false, enableMemory = true, atomizationEnabled = true,
            atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val requests = AtomicInteger()
        val reader = thread(isDaemon = true) {
            try { while (!listener.isClosed) listener.accept().use { requests.incrementAndGet() } }
            catch (_: java.net.SocketException) {}
        }
        val model = Model(modelId = "drift-local-only")
        val provider = ProviderSetting.OpenAI(name = "loopback only", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val hidden = UIMessage.user("这是一条仅供测试的旧蓝色围巾").copy(hiddenSegments = setOf("fixture-hidden"))
        val edited = UIMessage.user("现在这个内容已完全替换")
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .copy(title = "漂流原话验证").updateCurrentMessages(listOf(hidden, edited))
        val inputs = listOf(hidden to "这是一条仅供测试的旧蓝色围巾", edited to "旧文字是虚构的纸书书签")
        val ids = mutableSetOf<String>()
        try {
            settings.update { it.copy(assistants = it.assistants + actor, providers = listOf(provider),
                chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy()) }
            conversations.insertConversation(window)
            for ((line, original) in inputs) {
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), line.id.toString())
                val id = UUID.randomUUID().toString()
                val atom = MemoryAtom(id, library, original, sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = "隐：「$original」", createdAt = 5, updatedAt = 5)
                atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref))); ids += id
            }
            // Neither a MANUAL self-edge nor supplementary MANUAL provenance
            // proves user creation. No corresponding local create audit receipt.
            val manualId = UUID.randomUUID().toString()
            val manual = MemoryAtom(manualId, library, "合成未验证手写原子", sourceKind = "MANUAL",
                sourceRef = manualId, createdAt = 5, updatedAt = 5)
            atoms.insertRevision(AtomRevision(manual, setOf("MANUAL" to manualId)))
            ids += manualId
            val mixedId = UUID.randomUUID().toString()
            val mixed = MemoryAtom(mixedId, library, "合成混合来源原子", sourceKind = "MANUAL",
                sourceRef = mixedId, createdAt = 5, updatedAt = 5)
            atoms.insertRevision(AtomRevision(mixed, setOf("MANUAL" to mixedId, "MANUAL" to manualId)))
            ids += mixedId
            val run = requireNotNull(koin.get<MemoryConsolidator>().organizeDrifters(library, actor.id))
            assertEquals(0, requests.get())
            assertEquals(0, run.reviewedDrifters)
            assertEquals(0, run.placedDrifters)
            assertTrue(run.error.orEmpty().contains("4"))
            assertTrue(ids.all { db.memoryGalaxyDao().getMembershipsForAtom(it).isEmpty() })
        } finally {
            listener.close(); reader.join(1_000)
            try { conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { settings.update { old } }
        }
    }
}
