package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.runtime.MemoryMeter
import me.rerere.rikkahub.data.runtime.reviewChargeKey
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** A real memory WorkManager run, actual DeepSeek-compatible chat-completions
 * transport, actual meter, and recovery consent. The endpoint is localhost only.
 * The server reads the complete first POST before returning the retryable error. */
@RunWith(AndroidJUnit4::class)
class V1252SingleDispatchRoomTest {
    @Test(timeout = 90_000)
    fun fullReview408HasOnePostAndExplicitRetryRemainsPossible() = exercise(408)

    @Test(timeout = 90_000)
    fun fullReview503RetryAfterZeroHasOnePostAndExplicitRetryRemainsPossible() = exercise(503)

    private fun exercise(status: Int) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val previousLimits = meter.load().limits
        val conversations = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val actor = Assistant(name = "Synthetic V1252 transport reviewer", enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val server = RetryFixture(status)
        var session: GalaxyReviews? = null
        var conversation: Conversation? = null
        suspend fun waitFor(predicate: () -> Boolean) = withTimeout(30_000L) {
            while (!predicate()) {
                server.failure?.let { throw AssertionError("Local HTTP fixture failed", it) }
                delay(50L)
            }
        }

        try {
            meter.configure { it.copy(enabled = false, paused = false) }
            settings.update { current -> current.copy(
                providers = listOf(server.provider), assistantId = actor.id,
                chatModelId = server.model.id, fastModelId = server.model.id, memoryModelId = server.model.id,
                memoryModelReasoningLevel = ReasoningLevel.OFF, modelRoutingPolicy = ModelRoutingPolicy(),
                assistants = current.assistants + actor,
            ) }
            val statement = "喜欢以月相图记录读书日期"
            val message = UIMessage.user(statement)
            val chat = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                .copy(title = "Synthetic loopback original").updateCurrentMessages(listOf(message))
            conversation = chat
            conversations.insertConversation(chat)
            val sourceRef = AtomicMemoryRepository.chatSourceRef(chat.id.toString(), message.id.toString())
            val time = 1_720_000_000_000L
            val atom = MemoryAtom(id = UUID.randomUUID().toString(), memoryId = library, statement = statement,
                topic = "阅读", tags = listOf("偏好"), sourceKind = "CHAT", sourceRef = sourceRef,
                sourceExcerpt = "隐：「$statement」", createdAt = time, updatedAt = time)
            atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to sourceRef)))
            val galaxy = galaxies.create(library, "合成阅读", "transport-test")
            assertTrue(galaxies.addAtomToGalaxy(atom.id, galaxy.id, "transport-test"))
            val catalog = galaxies.observeAll(library).first()
            val source = catalog.single { it.id == galaxy.id }
            val reviews = GalaxyReviews(context, actor.id, library, source.id)
            session = reviews
            assertEquals(setOf(atom.id), reviews.liveSources(listOf(atom), atoms.ledgerSourceEdges(library)).keys)
            reviews.start(source, listOf(atom), 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                allowDelete = false, full = true, catalog = catalog)
            waitFor { reviews.read()?.paused == true }
            val held = requireNotNull(reviews.read())
            assertEquals(ReviewUncertainWork.MODEL_DISPATCH, held.uncertainWork)
            assertEquals(0, held.completed)
            assertEquals(1, server.bodies.size)
            assertEquals(1, meter.load().charges.count { it.task == reviewChargeKey(held.run) &&
                it.stage == "星系复核" })
            // Ordinary resume and orphan recovery must not release the potentially paid fence.
            var refused = false
            try { reviews.pause(held.run, false, home) }
            catch (_: IllegalStateException) { refused = true }
            assertTrue(refused)
            reviews.recoverIfIdle(held)
            delay(500L)
            assertEquals(1, server.bodies.size)
            // Explicit model resend is the sole allowed path. Block the synthetic
            // second response so we can stop at this completed paid page.
            reviews.resolveUncertain(held.run, retryModel = true, home)
            waitFor { server.bodies.size >= 2 }
            assertEquals(2, server.bodies.size)
            assertEquals(server.bodies.first(), server.bodies.last())
            reviews.pause(held.run, true, home)
            server.releaseRetry.countDown()
            waitFor { reviews.read()?.let { it.paused && it.completed == 1 } == true }
            val resumed = requireNotNull(reviews.read())
            assertEquals(held.run, resumed.run)
            assertNull(resumed.uncertainWork)
            assertTrue(resumed.failure.isBlank())
            assertEquals(2, server.bodies.size)
            assertEquals(2, meter.load().charges.count { it.task == reviewChargeKey(held.run) &&
                it.stage == "星系复核" })
            assertEquals(atom.statement, atoms.getAtom(library, atom.id)?.statement)
        } finally {
            try {
                server.close()
                session?.let { reviews ->
                    WorkManager.getInstance(context).cancelUniqueWork(reviews.name).await()
                    reviews.read()?.let { current ->
                        if (!current.paused && !current.done) reviews.save(current.pauseWith())
                        reviews.clear(current.run)
                        home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", current.run)
                    }
                }
                conversation?.let { chat -> conversations.getConversationById(chat.id)?.let { conversations.deleteConversation(it) } }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally {
                meter.configure { previousLimits }
                settings.update { previous }
            }
        }
    }

    private class RetryFixture(private val status: Int) : Closeable {
        private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "deepseek-chat")
        val provider = ProviderSetting.OpenAI(name = "Synthetic DeepSeek-compatible transport",
            models = listOf(model), baseUrl = "http://127.0.0.1:${server.localPort}/v1",
            apiKey = "local-fixture", useResponseApi = false)
        val bodies = ConcurrentLinkedQueue<String>()
        val releaseRetry = CountDownLatch(1)
        @Volatile var failure: Throwable? = null
        private val worker = thread(name = "single-dispatch-loopback", isDaemon = true) {
            try {
                while (!server.isClosed) server.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    check(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val size = headers.getValue("content-length").toInt()
                    check(size in 1..1_000_000)
                    val bytes = ByteArray(size)
                    DataInputStream(input).readFully(bytes)
                    val full = bytes.decodeToString()
                    val json = Json.parseToJsonElement(full).jsonObject
                    check(json.getValue("model").jsonPrimitive.content == model.modelId)
                    bodies.add(full)
                    val output = socket.getOutputStream()
                    if (bodies.size == 1) {
                        val reason = if (status == 408) "Request Timeout" else "Service Unavailable"
                        val retry = if (status == 503) "Retry-After: 0\r\n" else ""
                        output.write("HTTP/1.1 $status $reason\r\n${retry}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                    } else {
                        // A hidden automatic retry would block the original worker before
                        // it can pause; the test will fail rather than accidentally pass.
                        check(releaseRetry.await(35, TimeUnit.SECONDS)) { "No explicit retry released" }
                        val answer = """{"changes":[],"ledger":[],"kept":[{"n":0,"reason":"no_change"}]}"""
                        val body = buildJsonObject {
                            put("id", UUID.randomUUID().toString()); put("object", "chat.completion"); put("created", 1)
                            put("model", model.modelId)
                            put("choices", buildJsonArray { add(buildJsonObject {
                                put("index", 0); put("finish_reason", "stop")
                                put("message", buildJsonObject { put("role", "assistant"); put("content", answer) })
                            }) })
                            put("usage", buildJsonObject {
                                put("prompt_tokens", 100); put("completion_tokens", 20); put("total_tokens", 120)
                            })
                        }.toString().toByteArray()
                        output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        output.write(body)
                    }
                    output.flush()
                }
            } catch (e: Exception) { if (!server.isClosed) failure = e }
        }
        private fun line(input: BufferedInputStream): String = buildString {
            while (true) {
                val ch = input.read()
                check(ch >= 0 && length < 8192)
                if (ch == 10) break
                if (ch != 13) append(ch.toChar())
            }
        }
        override fun close() { releaseRetry.countDown(); server.close(); worker.join(1000) }
    }
}
