package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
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
import me.rerere.rikkahub.data.ai.*
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryFile
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V1252LedgerDisclosureAndDispatchTest {
    @Test(timeout = 60_000)
    fun hiddenAndReplacedChatSourcesCannotReachManualLedgerOrDecisionInjection() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val conversations = koin.get<ConversationRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val old = settings.awaitLoaded()
        val owner = Assistant(name = "Synthetic ledger only", enableMemory = true,
            atomizationModelEnabled = true, atomizationEnabled = true, autoConsolidateMemory = false)
        val library = owner.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val posts = AtomicInteger()
        val receiver = thread(isDaemon = true) {
            try { while (!listener.isClosed) listener.accept().use { posts.incrementAndGet() } }
            catch (_: java.net.SocketException) {}
        }
        val model = Model(modelId = "ledger-test-local")
        val provider = ProviderSetting.OpenAI(name = "Synthetic ledger local", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val hidden = UIMessage.user("我喜欢蓝色围巾").copy(hiddenSegments = setOf("fixture-hidden"))
        val replaced = UIMessage.user("现在完全替换了旧句子")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id)
            .copy(title = "Synthetic ledger source").updateCurrentMessages(listOf(hidden, replaced))
        try {
            settings.update { it.copy(assistants = it.assistants + owner, providers = listOf(provider),
                memoryModelId = model.id, chatModelId = model.id, fastModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy()) }
            conversations.insertConversation(window)
            val row = galaxies.create(library, "Synthetic galaxy", "synthetic")
            val created = listOf(hidden to "我喜欢蓝色围巾", replaced to "我喜欢金色戒指").map { (line, text) ->
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), line.id.toString())
                val atom = MemoryAtom(id = UUID.randomUUID().toString(), memoryId = library,
                    statement = text, sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = text,
                    createdAt = 5L, updatedAt = 5L)
                atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
                assertTrue(galaxies.addAtomToGalaxy(atom.id, row.id, "synthetic"))
                atom
            }
            val facts = created.map { requireNotNull(it.ledgerFact(atoms.sourcesOf(library, it.id).toSet())) }
            val stale = MemoryFile(MEMORY_DECISION_PATH, ledgerDocument("Synthetic decision", "old", facts), 5L)
            assertEquals("", liveDecision(stale, atoms, library, RecallIntent(""), created,
                context = context, actor = owner))
            koin.get<MemoryConsolidator>().publishLedger(library, owner.id, null, true)
            assertEquals(0, posts.get())
        } finally {
            listener.close(); receiver.join(1000)
            try {
                conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { settings.update { old } }
        }
    }

    @Test fun dispatchReceiptSurvivesReopenAndIsScopedToExactEvidencePage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "ledger-dispatch-" + UUID.randomUUID())
        val page = listOf(LedgerFact("a", "synthetic", "metadata", "proof-a"))
        val key = ledgerPageDispatchKey("library/actor/page", "basis", page)
        val distinct = ledgerPageDispatchKey("library/actor/page", "basis", page.map { it.copy(sourceProof = "proof-b") })
        try {
            LedgerSnapshots(directory).saveDispatch(key, LedgerDispatchReceipt("stamp"))
            assertNull(LedgerSnapshots(directory).loadDispatch(key)?.selected)
            assertNotNull(LedgerSnapshots(directory).loadDispatch(key))
            assertNull(LedgerSnapshots(directory).loadDispatch(distinct))
            LedgerSnapshots(directory).saveDispatch(key, LedgerDispatchReceipt("stamp", listOf(0)))
            assertEquals(listOf(0), LedgerSnapshots(directory).loadDispatch(key)?.selected)
            val stale = LedgerDispatchUnconfirmed(LedgerSnapshots(directory), key, LedgerDispatchReceipt("stamp"))
            try {
                stale.clearAfterConfirmation()
                fail("A stale consent must not clear a newer receipt")
            } catch (_: IllegalStateException) {
                assertEquals(listOf(0), LedgerSnapshots(directory).loadDispatch(key)?.selected)
            }
            val exact = LedgerDispatchUnconfirmed(LedgerSnapshots(directory), key,
                LedgerDispatchReceipt("stamp", listOf(0)))
            exact.clearAfterConfirmation()
            assertNull(LedgerSnapshots(directory).loadDispatch(key))
        } finally { directory.deleteRecursively() }
    }
}
