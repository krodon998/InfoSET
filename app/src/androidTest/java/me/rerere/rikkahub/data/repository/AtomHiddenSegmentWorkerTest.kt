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
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.AssistantMessageBreakMode
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.derivedMessageSegments
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.runtime.MemoryMeter
import me.rerere.rikkahub.ui.components.message.visibilityKey
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Source visibility fixtures use actual UI-generated bubble keys, Room selected
 * versions, and a local-only provider. No external network or personal source. */
@RunWith(AndroidJUnit4::class)
class AtomHiddenSegmentWorkerTest {
    @Test(timeout = 75_000) fun partiallyHiddenMessageAndOpaquePreviousDigestNeverLeaveDevice() = exercise(false)
    @Test(timeout = 75_000) fun hidingAfterPreparationInvalidatesDispatchProofAndHiddenOnlyWorkerDoesNotSend() = exercise(true)

    private fun exercise(hideAfterPreparation: Boolean) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic visibility tester", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true,
            autoConsolidateMemory = false)
        val visibleA = "我喜欢淡蓝色封面 ALPHA_VISIBLE"
        val hiddenB = "我喜欢红色封面 BRAVO_HIDDEN"
        val visibleC = "我喜欢纸质观星日志 CHARLIE_VISIBLE"
        val both = UIMessage.assistant(visibleA).copy(parts = listOf(UIMessagePart.Text(visibleA), UIMessagePart.Text(hiddenB)))
        fun hideSecond(message: UIMessage): UIMessage {
            val segments = message.derivedMessageSegments(AssistantMessageBreakMode.OFF)
            assertEquals(2, segments.size)
            return message.copy(hiddenSegments = setOf(segments[1].visibilityKey(message)))
        }
        val partial = hideSecond(both)
        assertNull(partial.evidenceLine("source", actor))
        val messages = if (hideAfterPreparation) listOf(both) else listOf(partial, UIMessage.user(visibleC))
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .copy(title = "Synthetic visibility source").updateCurrentMessages(messages)
        val id = window.id.toString()
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "visibility-test-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only visibility fixture", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val requests = ConcurrentLinkedQueue<String>()
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(name = "atom-hidden-loopback", isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt())
                    DataInputStream(input).readFully(bytes)
                    requests.add(bytes.decodeToString())
                    // A malicious quote from the hidden message is not an allowed
                    // evidence ordinal even if the provider invents it.
                    val response = """{"summary":"","quotes":[{"n":0,"quote":"我喜欢红色封面","topic":"偏好","confidence":0.99}]}"""
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(response)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"completion_tokens":20,"total_tokens":120}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body); flush()
                    }
                }
            } catch (_: java.io.IOException) { break }
        }
        try {
            store.update { it.copy(providers = listOf(provider), assistants = it.assistants + actor,
                assistantId = actor.id, chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            archive.insertConversation(window)
            val cursor = if (hideAfterPreparation) AtomCursor() else
                AtomCursor(position = 1, anchor = both.id.toString(), digest = "旧摘要 BRAVO_HIDDEN")
            if (hideAfterPreparation) {
                // This is the exact production Room snapshot and pre-dispatch
                // guard, with a selected message mutation between the two.
                val prepared = requireNotNull(archive.readAtomExtractionBatch(window.id, actor, cursor))
                assertTrue(prepared.lines.values.any { hiddenB in it.text })
                assertTrue(archive.atomDispatchSourceUnchanged(window.id, actor, prepared, cursor))
                val stored = requireNotNull(archive.getConversationById(window.id))
                val hidden = hideSecond(stored.currentMessages.single())
                archive.updateConversation(stored.updateCurrentMessages(listOf(hidden)))
                assertFalse(archive.atomDispatchSourceUnchanged(window.id, actor, prepared, cursor))
            }
            AtomQueue.save(context, actor, id, cursor)
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            withTimeout(35_000) { while (!AtomQueue.read(context, actor, id).paused) delay(50) }
            val state = AtomQueue.read(context, actor, id)
            assertNull(state.extractionDispatch)
            if (hideAfterPreparation) {
                assertEquals(0, requests.size)
                assertEquals(1, state.position)
                assertTrue(atoms.getAtoms(actor.memoryId).isEmpty())
            } else {
                assertEquals(1, requests.size)
                val payload = requireNotNull(requests.peek())
                assertTrue(payload.contains("CHARLIE_VISIBLE"))
                assertFalse(payload.contains("BRAVO_HIDDEN"))
                assertFalse(payload.contains("ALPHA_VISIBLE"))
                assertFalse(atoms.getAtoms(actor.memoryId).any { it.statement.contains("红色封面") })
                assertFalse(state.pending.any { it.statement.contains("红色封面") })
            }
        } finally {
            try {
                WorkManager.getInstance(context).cancelUniqueWork("atomize/$id").await()
                AtomQueue.invalidate(context, actor, id)
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(actor.memoryId)
            } finally {
                listener.close(); server.join(1_000)
                meter.configure { previousLimits }; store.update { previous }
            }
        }
    }
}
