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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

/** Actual worker + Room, no external provider traffic. */
@RunWith(AndroidJUnit4::class)
class AtomAssertionWorkerRoomTest {
    @Test(timeout = 75_000) fun rejectedQuestionRetractionAndPastClaimNeverAutoWriteButValidAssertionDoes() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic assertion worker", useGlobalMemory = false, enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id).copy(title = "Assertion fixture")
            .updateCurrentMessages(listOf(UIMessage.user("我喜欢蓝莓吗？我可没这么说。"),
                UIMessage.user("我以前喜欢蓝莓。现在不喜欢了。"), UIMessage.user("我喜欢蓝莓。我可没这么说。"),
                UIMessage.user("我喜欢纸质书"), UIMessage.user("室友问我喜欢蓝莓还是草莓。"),
                UIMessage.user("我喜欢红茶色的头发。"), UIMessage.user("有人猜我钟爱蓝莓。"),
                UIMessage.user("别人喜欢咖啡。我喜欢白茶。"),
                UIMessage.user("我喜欢校门口的书吧。书的选品一般，我是冲着窗边能看河才去的。"),
                UIMessage.user("我喜欢附近网吧。"), UIMessage.user("我喜欢深灰色毛呢。"),
                UIMessage.user("我喜欢深蓝色毛呢。"), UIMessage.user("我真的挺喜欢浅蓝色窗帘啦")))
        val id = window.id.toString()
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "assertion-test-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only assertion fixture", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val malicious = """{"summary":"","quotes":[
            {"n":0,"quote":"喜欢蓝莓","interpretation":"隐喜欢蓝莓","topic":"偏好","confidence":0.99},
            {"n":1,"quote":"我以前喜欢蓝莓","interpretation":"隐喜欢蓝莓","topic":"偏好","confidence":0.99},
            {"n":2,"quote":"我喜欢蓝莓","interpretation":"隐喜欢蓝莓","topic":"偏好","confidence":0.99},
            {"n":3,"quote":"我喜欢纸质书","interpretation":"隐喜欢纸质书","topic":"偏好","confidence":0.99},
            {"n":4,"quote":"我喜欢蓝莓","interpretation":"隐喜欢蓝莓","topic":"偏好","confidence":0.99},
            {"n":5,"quote":"我喜欢红茶","interpretation":"隐喜欢红茶","topic":"偏好","confidence":0.99},
            {"n":6,"quote":"我钟爱蓝莓","interpretation":"隐钟爱蓝莓","topic":"偏好","confidence":0.99},
            {"n":7,"quote":"我喜欢白茶","interpretation":"隐喜欢白茶","topic":"偏好","confidence":0.99},
            {"n":8,"quote":"我喜欢校门口的书吧","interpretation":"隐喜欢校门口的书","topic":"偏好","confidence":0.99},
            {"n":9,"quote":"我喜欢附近网吧","interpretation":"隐喜欢附近网吧","topic":"偏好","confidence":0.99},
            {"n":10,"quote":"我喜欢深灰色毛呢","interpretation":"隐喜欢深灰色毛","topic":"偏好","confidence":0.99},
            {"n":11,"quote":"我喜欢深蓝色毛呢","interpretation":"隐喜欢深蓝色毛呢","topic":"偏好","confidence":0.99},
            {"n":12,"quote":"我真的挺喜欢浅蓝色窗帘啦","interpretation":"隐喜欢浅蓝色窗帘","topic":"偏好","confidence":0.99}]}"""
        val extractionCalls = java.util.concurrent.atomic.AtomicInteger()
        val semanticCalls = java.util.concurrent.atomic.AtomicInteger()
        val checkedQuotes = java.util.concurrent.ConcurrentLinkedQueue<String>()
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(name = "assertion-loopback", isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt()); DataInputStream(input).readFully(bytes)
                    val request = bytes.decodeToString()
                    val response = if ("独立原话核查员" in request) {
                        semanticCalls.incrementAndGet()
                        val messages = Json.parseToJsonElement(request).jsonObject.getValue("messages").jsonArray
                        val user = messages.map { it.jsonObject }.last { it["role"] == JsonPrimitive("user") }.getValue("content")
                        val text = if (user is JsonPrimitive) user.content else user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content
                        val checks = Json.parseToJsonElement(text).jsonObject.getValue("checks").jsonArray
                        checks.forEach { checkedQuotes.add(it.jsonObject.getValue("quote").jsonPrimitive.content) }
                        // Even an always-positive independent checker cannot
                        // override the hard object boundary; only the colloquial
                        // statement should have reached this second request.
                        """{"checks":[${checks.indices.joinToString(",") { i ->
                            """{"id":$i,"supported":true,"subject":true,"polarity":true,"time":true,"conditions":true,"independent":true}"""
                        }}]}"""
                    } else { extractionCalls.incrementAndGet(); malicious }
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(response)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":500,"completion_tokens":200,"total_tokens":700}}""".toByteArray()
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
            AtomQueue.save(context, actor, id, AtomCursor())
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            withTimeout(35_000) { while (!AtomQueue.read(context, actor, id).paused) delay(50) }
            val state = AtomQueue.read(context, actor, id)
            assertEquals(13, state.position)
            assertEquals(5, state.acceptedCount)
            val saved = atoms.getAtoms(actor.memoryId)
            assertEquals(setOf("隐喜欢纸质书", "隐喜欢白茶", "隐喜欢附近网吧", "隐喜欢深蓝色毛呢", "隐喜欢浅蓝色窗帘"), saved.map { it.statement }.toSet())
            assertFalse(saved.any { it.statement.contains("蓝莓") })
            assertFalse(saved.any { it.statement.contains("红茶") })
            assertTrue(state.pending.any { it.statement.contains("以前") && it.needsInterpretation })
            assertTrue(state.pending.any { it.statement == "我喜欢校门口的书吧" && it.needsInterpretation })
            assertTrue(state.pending.any { it.statement == "我喜欢深灰色毛呢" && it.needsInterpretation })
            assertEquals(1, extractionCalls.get()); assertEquals(1, semanticCalls.get())
            assertEquals(listOf("我真的挺喜欢浅蓝色窗帘啦"), checkedQuotes.toList())
        } finally {
            try {
                WorkManager.getInstance(context).cancelUniqueWork("atomize/$id").await()
                AtomQueue.invalidate(context, actor, id)
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(actor.memoryId)
            } finally { listener.close(); server.join(1_000); meter.configure { previousLimits }; store.update { previous } }
        }
    }
}
