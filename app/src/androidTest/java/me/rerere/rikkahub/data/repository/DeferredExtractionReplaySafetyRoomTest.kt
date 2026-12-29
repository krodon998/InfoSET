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
import kotlinx.serialization.json.*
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
class DeferredExtractionReplaySafetyRoomTest {
    @Test(timeout = 120_000) fun editedDeferredPageCannotDispatchAndASecondFailureReturnsToOriginalCursor() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Deferred replay safety", useGlobalMemory = false, enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val messages = listOf("青苹果", "白茉莉", "蓝蝴蝶").map { UIMessage.user("我喜欢" + it) }
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id).updateCurrentMessages(messages)
        val id = window.id.toString()
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "deferred-safety-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only deferred safety", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val posted = java.util.concurrent.CopyOnWriteArrayList<String>()
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(name = "deferred-safety-loopback", isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val raw = ByteArray(headers.getValue("content-length").toInt()).also { DataInputStream(input).readFully(it) }
                    val parts = Json.parseToJsonElement(raw.decodeToString()).jsonObject.getValue("messages").jsonArray
                        .last().jsonObject.getValue("content")
                    val user = if (parts is JsonPrimitive) parts.content else parts.jsonArray.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.content.orEmpty() }
                    posted += Json.parseToJsonElement(user).jsonObject.getValue("messages").jsonArray.map { it.jsonObject }
                        .single { it.getValue("n").jsonPrimitive.int >= 0 }.getValue("text").jsonPrimitive.content
                    val answer = if (posted.size in setOf(2, 4)) "not-json" else """{"summary":"","quotes":[]}"""
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":500,"completion_tokens":200,"total_tokens":700}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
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
            AtomQueue.save(context, actor, id, AtomCursor(windowLimit = 1))
            suspend fun waitFor(check: (AtomCursor) -> Boolean) = withTimeout(40_000) {
                while (!check(AtomQueue.read(context, actor, id))) delay(40)
                AtomQueue.read(context, actor, id)
            }
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            val failed = waitFor { it.paused && it.extractionDispatch?.token?.let { token -> token !in AtomQueue.activeDispatches } == true }
            AtomQueue.resolveUncertainExtraction(context, actor, id, failed, false, archive)
            val completed = waitFor { it.paused && it.position == 3 && it.deferredPages.size == 1 }
            val page = completed.deferredPages.single()
            assertEquals(3, posted.size)
            for (changed in listOf(messages[1].copy(parts = listOf(UIMessagePart.Text("我没有说喜欢白茉莉"))),
                messages[1].copy(hiddenSegments = setOf("synthetic-hidden")))) {
                archive.updateConversation(window.updateCurrentMessages(listOf(messages[0], changed, messages[2])))
                assertTrue(runCatching { AtomQueue.reopenDeferredPage(context, actor, id, completed, page.id, archive) }.isFailure)
                assertEquals(completed, AtomQueue.read(context, actor, id))
                assertEquals(3, posted.size)
            }
            archive.updateConversation(window)
            AtomQueue.reopenDeferredPage(context, actor, id, completed, page.id, archive)
            val failedAgain = waitFor { it.paused && it.deferredReplay?.pageId == page.id &&
                it.extractionDispatch?.token?.let { token -> token !in AtomQueue.activeDispatches } == true }
            assertEquals(1, failedAgain.position)
            assertEquals(4, posted.size)
            AtomQueue.resolveUncertainExtraction(context, actor, id, failedAgain, false, archive)
            val returned = waitFor { it.paused && it.position == 3 && it.deferredReplay == null }
            assertEquals(listOf(page), returned.deferredPages)
            assertEquals(completed.anchor, returned.anchor)
            assertEquals(4, posted.size)
            // Recreate a persisted replay fence left by a process that died after
            // claiming a paid request. No in-process active dispatch token exists.
            val orphan = returned.beginDeferred(page.id).copy(
                extractionDispatch = AtomDispatchFence("synthetic-dead-process", page.basis))
            AtomQueue.save(context, actor, id, orphan)
            AtomQueue.enqueueTracked(context, window.id, true, "deferred/${page.id}", follow = false).await()
            val recovered = waitFor { it.paused && it.extractionDispatch?.token == "synthetic-dead-process" }
            assertEquals(4, posted.size)
            AtomQueue.resolveUncertainExtraction(context, actor, id, recovered, false, archive)
            val restored = waitFor { it.paused && it.position == 3 && it.deferredReplay == null }
            assertEquals(listOf(page), restored.deferredPages)
            AtomQueue.reopenDeferredPage(context, actor, id, restored, page.id, archive)
            waitFor { it.paused && it.position == 3 && it.deferredPages.isEmpty() }
            assertEquals(listOf("我喜欢青苹果", "我喜欢白茉莉", "我喜欢蓝蝴蝶", "我喜欢白茉莉", "我喜欢白茉莉"), posted.toList())
        } finally {
            try { WorkManager.getInstance(context).cancelUniqueWork("atomize/$id").await(); AtomQueue.invalidate(context, actor, id)
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }; atoms.deleteAll(actor.memoryId)
            } finally { listener.close(); server.join(1_000); meter.configure { previousLimits }; store.update { previous } }
        }
    }
}
