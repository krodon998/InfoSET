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
import kotlinx.serialization.json.*
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.ui.asPermanentDeleteTombstone
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Actual extraction worker, Room selected versions and local-only provider. */
@RunWith(AndroidJUnit4::class)
class AtomDigestRevocationWorkerTest {
    @Test(timeout = 90_000) fun editedEarlierPageCannotLeakItsOpaqueDigest() = exercise("edit")
    @Test(timeout = 90_000) fun permanentlyDeletedEarlierPageCannotLeakItsOpaqueDigest() = exercise("delete")
    @Test(timeout = 90_000) fun changedSelectedBubbleCannotLeakItsOpaqueDigest() = exercise("version")

    @Test(timeout = 180_000) fun threePagesCarryVerifiedSemanticContextAndAttachRepeatedPreference() = exercise("rolling")
    private fun exercise(change: String) = runBlocking {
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
        val stale = "蓝杉试验杯"
        val marker = "本批后续检查"
        val older = UIMessage.user("我喜欢$stale")
        // The old source is outside the six-message live overlap of the next page.
        val firstPage = listOf(older) + List(7) { UIMessage.user("准备内容第${it+1}项") }
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .copy(title = "Synthetic digest revocation source").updateCurrentMessages(firstPage)
        val id = window.id.toString()
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "visibility-test-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only visibility fixture", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val requests = ConcurrentLinkedQueue<String>()
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(name = "atom-digest-loopback", isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt())
                    DataInputStream(input).readFully(bytes)
                    val incoming = bytes.decodeToString()
                    val response = if (incoming.contains("独立原话核查员")) {
                        val user = Json.parseToJsonElement(incoming).jsonObject.getValue("messages").jsonArray.last()
                            .jsonObject.getValue("content").jsonPrimitive.content
                        val checks = Json.parseToJsonElement(user).jsonObject.getValue("checks").jsonArray
                        buildJsonObject { put("checks", buildJsonArray {
                            checks.forEach { item -> add(buildJsonObject {
                                put("id", item.jsonObject.getValue("id")); put("supported", true)
                                for (k in listOf("subject", "polarity", "time", "conditions", "independent")) put(k, true)
                            }) }
                        }) }.toString()
                    } else {
                        requests.add(incoming)
                        val summary = if (requests.size == 1) "前批喜欢$stale" else "新的本批仅检查后续"
                        if (change != "rolling") """{"summary":"$summary","quotes":[]}""" else {
                            val fact = when(requests.size) {
                                1, 3 -> "我喜欢$stale" to "隐喜欢$stale"
                                2 -> "我喜欢红枫书签" to "隐喜欢红枫书签"
                                else -> null
                            }
                            buildJsonObject {
                                put("summary", summary)
                                put("quotes", buildJsonArray {
                                    if (fact != null) add(buildJsonObject {
                                        put("n", 0); put("quote", fact.first); put("interpretation", fact.second)
                                        put("topic", "偏好"); put("confidence", .99)
                                    })
                                })
                            }.toString()
                        }
                    }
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
            AtomQueue.save(context, actor, id, AtomCursor(windowLimit = 8))
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            withTimeout(35_000) { while (!AtomQueue.read(context, actor, id).paused) delay(50) }
            val first = AtomQueue.read(context, actor, id)
            assertEquals(8, first.position)
            assertEquals(1, first.batchNumber)
            assertEquals(1, requests.size)
            assertTrue(first.digest.contains(stale))
            assertTrue(requireNotNull(requests.peek()).contains(stale))
            if (change == "rolling") {
                fun previous(payload: String): String {
                    val user = Json.parseToJsonElement(payload).jsonObject.getValue("messages").jsonArray.last()
                        .jsonObject.getValue("content").jsonPrimitive.content
                    return Json.parseToJsonElement(user).jsonObject.getValue("previous").jsonPrimitive.content
                }
                suspend fun append(msg: UIMessage): AtomCursor {
                    val live = requireNotNull(archive.getConversationById(window.id))
                    archive.updateConversation(live.updateCurrentMessages(live.currentMessages + msg))
                    val cursor = AtomQueue.read(context, actor, id)
                    AtomQueue.save(context, actor, id, cursor.copy(paused = false))
                    AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
                    withTimeout(35_000) { while (!AtomQueue.read(context, actor, id).paused) delay(50) }
                    return AtomQueue.read(context, actor, id)
                }
                val target = atoms.getAtoms(actor.memoryId).single { it.statement == "隐喜欢$stale" }
                val secondSource = UIMessage.user("我喜欢红枫书签")
                assertEquals(9, append(secondSource).position)
                assertTrue(previous(requests.toList()[1]).contains("隐喜欢$stale"))
                val third = UIMessage.user("我喜欢$stale")
                assertEquals(10, append(third).position)
                assertTrue(previous(requests.toList()[2]).contains("隐喜欢$stale"))
                assertTrue(previous(requests.toList()[2]).contains("隐喜欢红枫书签"))
                assertEquals(3, requests.size)
                assertEquals(target.id, atoms.getAtoms(actor.memoryId).single { it.statement == "隐喜欢$stale" }.id)
                assertEquals(2, atoms.revision(actor.memoryId, target.id).sources.count { it.first == AtomicMemoryRepository.CHAT_SOURCE })
                val staleCursor = AtomQueue.read(context, actor, id)
                val old = requireNotNull(archive.getConversationById(window.id))
                archive.updateConversation(old.updateCurrentMessages(old.currentMessages.map {
                    if (it.id == secondSource.id) it.copy(parts = listOf(UIMessagePart.Text("我喜欢普通纸签"))) else it
                }))
                // Intentionally retain the cursor even if the edit path invalidates it;
                // the actual dispatch must re-check the selected source.
                AtomQueue.save(context, actor, id, staleCursor)
                assertEquals(11, append(UIMessage.user(marker)).position)
                assertEquals(4, requests.size)
                assertFalse(previous(requests.toList()[3]).contains("红枫书签"))
                assertTrue(previous(requests.toList()[3]).contains("隐喜欢$stale"))
                return@runBlocking
            }
            val replacement = when (change) {
                "edit" -> older.copy(parts = listOf(UIMessagePart.Text("我喜欢普通水杯")))
                "delete" -> older.asPermanentDeleteTombstone()
                else -> UIMessage.user("选择了新的普通水杯") // New selected bubble ID; old variant remains unselected.
            }
            val updated = requireNotNull(archive.getConversationById(window.id))
                .updateCurrentMessages(listOf(replacement) + firstPage.drop(1) + UIMessage.user(marker))
            archive.updateConversation(updated)
            val live = requireNotNull(archive.getConversationById(window.id))
            assertEquals(replacement.id, live.currentMessages.first().id)
            assertFalse(live.currentMessages.first().toText().contains(stale))
            // Deliberately retain the old opaque digest: the dispatch itself must
            // fail closed even if the editing path did not invalidate this cache.
            AtomQueue.save(context, actor, id, first.copy(paused = false))
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            withTimeout(35_000) { while (!AtomQueue.read(context, actor, id).paused) delay(50) }
            val second = AtomQueue.read(context, actor, id)
            assertNull(second.extractionDispatch)
            assertEquals(9, second.position)
            assertEquals(2, second.batchNumber)
            assertEquals(2, requests.size)
            val payload = requests.toList().last()
            assertTrue(payload.contains(marker))
            assertFalse(payload.contains(stale))
            // The actual previous wire field must not be the opaque generated prose,
            // even if the first page's summary was valid when it was produced.
            val request = kotlinx.serialization.json.Json.parseToJsonElement(payload)
            val messages = (request as kotlinx.serialization.json.JsonObject)["messages"] as kotlinx.serialization.json.JsonArray
            val user = messages.map { it as kotlinx.serialization.json.JsonObject }
                .last { (it["role"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "user" }
            val text = (user["content"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                ?: throw AssertionError("Expected a single text-only user message")
            val body = kotlinx.serialization.json.Json.parseToJsonElement(text) as kotlinx.serialization.json.JsonObject
            assertEquals("", (body["previous"] as kotlinx.serialization.json.JsonPrimitive).content)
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
