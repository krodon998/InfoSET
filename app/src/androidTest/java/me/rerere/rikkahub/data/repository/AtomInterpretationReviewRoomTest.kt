package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class AtomInterpretationReviewRoomTest {
    @Test(timeout = 90_000) fun noAutomaticAcceptanceStillPreservesSuggestionAndExplicitRawReview() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val service = koin.get<AtomMergeService>()
        val meter = koin.get<MemoryMeter>()
        val previous = settings.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic interpretation queue", useGlobalMemory = false, enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val original = "我把旧书捐给了图书馆"
        val suggestion = "隐将闲置书籍捐给图书馆"
        val message = UIMessage.user(original)
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id).updateCurrentMessages(listOf(message))
        val id = window.id.toString()
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "interpretation-fixture-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only interpretation fixture", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val reply = """{"summary":"","quotes":[{"n":0,"quote":"$original","interpretation":"$suggestion","topic":"共同经历","confidence":0.99}]}"""
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(name = "interpretation-loopback", isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    DataInputStream(input).readFully(ByteArray(headers.getValue("content-length").toInt()))
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(reply)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":500,"completion_tokens":200,"total_tokens":700}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                    }
                }
            } catch (_: java.io.IOException) { break }
        }
        try {
            settings.update { it.copy(providers = listOf(provider), assistants = it.assistants + actor,
                assistantId = actor.id, chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            archive.insertConversation(window)
            AtomQueue.save(context, actor, id, AtomCursor())
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            withTimeout(35_000) { while (!AtomQueue.read(context, actor, id).paused) delay(50) }
            val state = AtomQueue.read(context, actor, id) // independent encrypted snapshot read, not worker object
            assertEquals(1, state.position)
            assertEquals(0, state.acceptedCount)
            assertEquals(1, state.interpretationReviewCount)
            assertTrue(atoms.getAtoms(actor.memoryId).isEmpty())
            val pending = state.pending.single()
            assertTrue(pending.needsInterpretation)
            assertEquals(original, pending.statement)
            assertEquals(suggestion, pending.suggestedInterpretation)
            assertNull(pending.interpretation)
            assertEquals(listOf(pending), AtomQueue.verifiedCandidateRows(settings, archive, actor, id, state.pending))
            val writing = pending.copy(needsInterpretation = false, interpretation = null) // explicit raw retention
            val ready = state.copy(pending = emptyList(), writing = listOf(writing), batchKey = "review/$id/raw-fixture")
            for (changed in listOf(message.copy(parts = listOf(UIMessagePart.Text("我没有捐书"))),
                message.copy(hiddenSegments = setOf("synthetic-hidden")))) {
                archive.updateConversation(window.updateCurrentMessages(listOf(changed)))
                assertTrue(AtomQueue.verifiedCandidateRows(settings, archive, actor, id, state.pending).isEmpty())
                assertTrue(runCatching { AtomQueue.finish(context, actor, id, ready, archive, service, settings) }.isFailure)
                assertTrue(atoms.getAtoms(actor.memoryId).isEmpty())
            }
            archive.updateConversation(window.updateCurrentMessages(listOf(message)))
            AtomQueue.save(context, actor, id, ready)
            val accepted = AtomQueue.finish(context, actor, id, ready, archive, service, settings)
            assertTrue(accepted.pending.isEmpty() && accepted.writing.isEmpty())
            assertEquals(1, accepted.receipts.size)
            val atom = atoms.getAtoms(actor.memoryId).single()
            assertEquals(original, atom.statement)
            assertTrue(atom.sourceExcerpt.orEmpty().contains(original))
            assertFalse(atom.statement.contains(suggestion))
        } finally {
            try {
                WorkManager.getInstance(context).cancelUniqueWork("atomize/$id").await()
                AtomQueue.invalidate(context, actor, id)
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(actor.memoryId)
            } finally { listener.close(); server.join(1_000); meter.configure { previousLimits }; settings.update { previous } }
        }
    }
}
