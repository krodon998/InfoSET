package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Actual WorkManager worker, isolated synthetic conversation and localhost-only route.
 * Neither test may connect to the provider. */
@RunWith(AndroidJUnit4::class)
class AtomDispatchFenceWorkerTest {
    @Test(timeout = 75_000) fun orphanedPaidExtractionPausesWithoutResending() = exercise(true)
    @Test(timeout = 75_000) fun definiteLocalBudgetRejectPausesWithoutUncertainFence() = exercise(false)

    private fun exercise(orphan: Boolean) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic atom dispatch tester", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true,
            autoConsolidateMemory = false)
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .copy(title = "Synthetic source")
            .updateCurrentMessages(listOf(UIMessage.user("测试观测偏好：喜欢清楚的星图。")))
        val id = window.id.toString()
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val connections = AtomicInteger(0)
        val model = Model(modelId = "atom-test-" + UUID.randomUUID().toString())
        val provider = ProviderSetting.OpenAI(name = "localhost-only fence fixture", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val server = thread(name = "atom-fence-loopback", isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { connections.incrementAndGet() }
            } catch (_: java.io.IOException) { break }
        }
        try {
            store.update { current ->
                current.copy(providers = listOf(provider), assistants = current.assistants + actor,
                    assistantId = actor.id, chatModelId = model.id, fastModelId = model.id,
                    memoryModelId = model.id, modelRoutingPolicy = ModelRoutingPolicy(),
                    memoryModelReasoningLevel = ReasoningLevel.OFF)
            }
            meter.configure { it.copy(enabled = !orphan, paused = false, prices = emptyMap()) }
            archive.insertConversation(window)
            val initial = AtomCursor(extractionDispatch = if (orphan) AtomDispatchFence("synthetic-lost-process", "proof") else null)
            AtomQueue.save(context, actor, id, initial)
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            withTimeout(35_000) {
                while (!AtomQueue.read(context, actor, id).paused) delay(50)
            }
            val paused = AtomQueue.read(context, actor, id)
            assertEquals(0, connections.get())
            assertEquals(0, paused.position)
            assertEquals(0, paused.batchNumber)
            assertEquals(initial.receipts, paused.receipts)
            if (orphan) {
                assertEquals(initial.extractionDispatch, paused.extractionDispatch)
                assertTrue(paused.status.contains("不会自动重发"))
            } else {
                assertNull(paused.extractionDispatch)
                assertTrue(paused.status.contains("人民币单价"))
                assertFalse(paused.status.contains("可能已经发送"))
            }
            delay(1_000)
            assertEquals(0, connections.get())
            assertEquals(paused, AtomQueue.read(context, actor, id))
            assertTrue(meter.load().charges.none { it.model.contains(model.modelId) })
        } finally {
            try {
                WorkManager.getInstance(context).cancelUniqueWork("atomize/$id").await()
                AtomQueue.invalidate(context, actor, id)
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
            } finally {
                listener.close()
                server.join(1_000)
                meter.configure { previousLimits }
                store.update { previous }
            }
        }
    }
}
