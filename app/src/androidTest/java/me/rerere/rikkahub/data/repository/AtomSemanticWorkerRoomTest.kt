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
import java.util.concurrent.atomic.AtomicInteger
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
class AtomSemanticWorkerRoomTest {
    private val natural = "以后碰头前咱俩先确认地点吧"
    private val two = "我喜欢山茶，我打算周五去青岛"
    private val uncertain = "我把旧蓝色杯子放回橱柜了"
    private val agreement = "以后每次编译完成，先告诉我成没成功，报错只贴第一条"
    private val long = List(32) { "今天整理了宿舍的东西" }.joinToString("，") + "，下次只要我说准备晚归，请先提醒我带宿舍钥匙"
    private val first = """{"summary":"","quotes":[
        {"n":0,"quote":"$natural","interpretation":"隐希望两人见面前先确认地点","topic":"约定","confidence":0.99},
        {"n":1,"quote":"$two","interpretation":"隐喜欢山茶","topic":"偏好","confidence":0.99},
        {"n":1,"quote":"$two","interpretation":"隐打算周五去青岛","topic":"计划","confidence":0.99},
        {"n":2,"quote":"$uncertain","interpretation":"隐把旧杯子送给朋友","topic":"共同经历","confidence":0.99},
        {"n":3,"quote":"$agreement","interpretation":"隐要求编译完成先报告结果，报错只贴第一条","topic":"约定","confidence":0.99},
        {"n":4,"quote":"$long","interpretation":"只要隐准备晚归，就先提醒她带宿舍钥匙","topic":"约定","confidence":0.99}]}"""

    @Test(timeout = 90_000) fun oneBoundedVerificationCallCreatesNaturalFactAndBothIndependentEvents() = runBlocking<Unit> {
        exercise(false)
    }
    @Test(timeout = 90_000) fun recoveredFirstResponseDoesNotDispatchPrimaryOrUncertainVerifierAgain() = runBlocking<Unit> {
        exercise(true)
    }
    private suspend fun exercise(recover: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = settings.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Semantic synthetic", useGlobalMemory = false, enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .updateCurrentMessages(listOf(natural, two, uncertain, agreement, long).map { UIMessage.user(it) })
        val id = window.id.toString()
        val real = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "semantic-fixture-" + UUID.randomUUID())
        val route = ProviderSetting.OpenAI(name = "localhost semantic", models = listOf(model),
            baseUrl = "http://127.0.0.1:" + real.localPort + "/v1", apiKey = "synthetic-fixture")
        val primaryPosts = AtomicInteger()
        val verificationPosts = AtomicInteger()
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val responder = thread(isDaemon = true, name = "semantic-local-provider") {
            while (!real.isClosed) try {
                real.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt())
                    DataInputStream(input).readFully(bytes)
                    val request = bytes.toString(Charsets.UTF_8)
                    val answer = if (request.contains("独立原话核查员")) {
                        verificationPosts.incrementAndGet()
                        val messages = Json.parseToJsonElement(request).jsonObject.getValue("messages").jsonArray
                        val payload = Json.parseToJsonElement(messages.last().jsonObject.getValue("content").jsonPrimitive.content).jsonObject
                        buildJsonObject { put("checks", buildJsonArray {
                            payload.getValue("checks").jsonArray.forEach { item -> add(buildJsonObject {
                                val c = item.jsonObject
                                put("id", c.getValue("id")); put("supported", c.getValue("n").jsonPrimitive.int != 2)
                                for (key in listOf("subject", "polarity", "time", "conditions", "independent")) put(key, true)
                            }) }
                        }) }.toString()
                    } else { primaryPosts.incrementAndGet(); first }
                    val body = buildJsonObject {
                        put("id", "synthetic"); put("model", model.modelId)
                        put("choices", buildJsonArray { add(buildJsonObject {
                            put("message", buildJsonObject { put("role", "assistant"); put("content", answer) })
                            put("finish_reason", "stop")
                        }) })
                        put("usage", buildJsonObject { put("prompt_tokens", 500); put("completion_tokens", 200); put("total_tokens", 700) })
                    }.toString().toByteArray()
                    socket.getOutputStream().apply {
                        write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.size +
                            "\r\nConnection: close\r\n\r\n").toByteArray()); write(body); flush()
                    }
                }
            } catch (_: java.io.IOException) { break }
        }
        try {
            settings.update { it.copy(providers = listOf(route), assistants = it.assistants + actor,
                assistantId = actor.id, chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            archive.insertConversation(window)
            val initial = AtomCursor()
            if (recover) {
                val snapshot = requireNotNull(archive.readAtomExtractionBatch(window.id, actor, initial))
                val digest = parseWindowDigest(first, snapshot.lines.mapValues { it.value.text })
                val token = "synthetic-recovered"
                val basis = snapshot.dispatchBasis(initial)
                AtomQueue.save(context, actor, id, initial.copy(
                    extractionDispatch = AtomDispatchFence(token, basis),
                    semanticReceipt = AtomSemanticReceipt(token, basis, digest.summary, digest.entries, checking = true)))
            } else AtomQueue.save(context, actor, id, initial)
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            withTimeout(55_000) { while (!AtomQueue.read(context, actor, id).paused) delay(50) }
            val state = AtomQueue.read(context, actor, id)
            assertEquals(5, state.position)
            assertNull(state.extractionDispatch); assertNull(state.semanticReceipt)
            val saved = atoms.getAtoms(actor.memoryId).map { it.statement }.toSet()
            assertTrue(saved.contains("隐喜欢山茶")); assertTrue(saved.contains("隐打算周五去青岛"))
            assertFalse(saved.contains("隐把旧杯子送给朋友"))
            assertTrue(state.pending.any { it.suggestedInterpretation == "隐把旧杯子送给朋友" && it.needsInterpretation })
            if (recover) {
                assertEquals(0, primaryPosts.get()); assertEquals(0, verificationPosts.get())
                assertFalse(saved.contains("隐希望两人见面前先确认地点"))
                assertTrue(state.pending.any { it.suggestedInterpretation == "隐希望两人见面前先确认地点" })
            } else {
                assertEquals(1, primaryPosts.get()); assertEquals(1, verificationPosts.get())
                assertTrue(saved.contains("隐希望两人见面前先确认地点"))
                assertTrue(saved.contains("隐要求编译完成先报告结果，报错只贴第一条"))
                assertTrue(saved.contains("只要隐准备晚归，就先提醒她带宿舍钥匙"))
            }
        } finally {
            try {
                WorkManager.getInstance(context).cancelUniqueWork("atomize/$id").await()
                AtomQueue.invalidate(context, actor, id)
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(actor.memoryId)
            } finally { real.close(); responder.join(1_000); meter.configure { previousLimits }; settings.update { previous } }
        }
    }
}
