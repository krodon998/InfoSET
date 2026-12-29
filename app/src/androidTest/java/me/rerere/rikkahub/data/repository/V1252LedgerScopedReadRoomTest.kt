package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.LedgerReadObservation
import me.rerere.rikkahub.data.ai.MemoryConsolidator
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V1252LedgerScopedReadRoomTest {
    @Test(timeout = 75_000)
    fun localLedgerLoadsOnlyExactCompleteMemberSetAndConcurrentTailRemovalRejectsPaidResult() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val galaxyService = koin.get<MemoryGalaxyService>()
        val records = koin.get<MemoryRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic scoped ledger read", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "ledger-scope-read-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only scope read", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val posts = AtomicInteger(0)
        val gate = CountDownLatch(1)
        val observedEntries = AtomicInteger(0)
        val observedStatements = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        val failure = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        fun line(input: BufferedInputStream) = buildString {
            while (true) { val c = input.read(); require(c >= 0); if (c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(isDaemon = true) {
            try {
                while (!listener.isClosed) listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt())
                    DataInputStream(input).readFully(bytes)
                    val user = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("messages").jsonArray
                        .map { it.jsonObject }.last { it["role"] == JsonPrimitive("user") }.getValue("content")
                    val text = if (user is JsonPrimitive) user.content else user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content
                    val entries = Json.parseToJsonElement(text).jsonObject.getValue("entries").jsonArray
                    observedEntries.set(entries.size)
                    observedStatements.set(entries.map { it.jsonObject.getValue("text").jsonPrimitive.content })
                    posts.incrementAndGet()
                    check(gate.await(30, TimeUnit.SECONDS))
                    val answer = "{\"keep\":[0]}"
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"completion_tokens":20,"total_tokens":120}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                    }
                }
            } catch (error: Throwable) { if (!listener.isClosed) failure.add(error) }
        }
        val messages = List(23) { UIMessage.user("合成馆藏条目 sample$it 使用纸质索引") }
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .copy(title = "Synthetic scope source").updateCurrentMessages(messages)
        try {
            store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                providers = listOf(provider), chatModelId = model.id, fastModelId = model.id,
                memoryModelId = model.id, modelRoutingPolicy = ModelRoutingPolicy()) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            chats.insertConversation(window)
            val source = galaxies.create(library, "合成局部甲", "scope-read-fixture")
            val unrelated = galaxies.create(library, "合成局部乙", "scope-read-fixture")
            val rows = messages.mapIndexed { i, message ->
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
                MemoryAtom(UUID.randomUUID().toString(), library, message.toText(),
                    sourceKind = AtomicMemoryRepository.CHAT_SOURCE, sourceRef = ref,
                    sourceExcerpt = "隐：「${message.toText()}」", createdAt = 1L, updatedAt = 1L).also { atom ->
                    atoms.insertRevision(AtomRevision(atom, setOf(AtomicMemoryRepository.CHAT_SOURCE to ref)))
                    assertTrue(galaxies.addAtomToGalaxy(atom.id, if (i < 3) source.id else unrelated.id, "scope-read-fixture"))
                }
            }
            val allowed = rows.take(3).mapTo(hashSetOf()) { it.id }
            assertEquals(23, atoms.ledgerSourceEdges(library).size)
            assertEquals(allowed, atoms.ledgerSourceEdges(library, allowed).keys)
            val observation = LedgerReadObservation()
            val job = async {
                withContext(observation) {
                    koin.get<MemoryConsolidator>().publishScopedReviewStep(library, actor.id, source.id, setOf(source.id)) { allowed }
                }
            }
            withTimeout(30_000) { while (posts.get() == 0) {
                failure.peek()?.let { throw AssertionError("Local fixture failed", it) }; delay(40)
            } }
            assertEquals(3, observedEntries.get())
            // A tail member changes after payment but before CAS. Move it
            // explicitly to another active galaxy with the real user transfer
            // service: ordinary unassign forbids dropping the last home.
            val tail = rows.single { it.id == allowed.maxOrNull() }
            assertTrue(observedStatements.get().last().contains(tail.statement))
            assertFalse(observedStatements.get().first().contains(tail.statement))
            val live = galaxies.observeAll(library).first().associateBy { it.id }
            galaxyService.transferMemberships(library, UniverseActor.User, listOf(tail.id), source.id, unrelated.id,
                live.getValue(source.id).revision, live.getValue(unrelated.id).revision, "synthetic user transfers tail while ledger response is held")
            val moved = galaxies.observeAll(library).first().associateBy { it.id }
            assertEquals(allowed - tail.id, moved.getValue(source.id).atomIds.toSet())
            assertTrue(tail.id in moved.getValue(unrelated.id).atomIds)
            assertEquals(21, moved.getValue(unrelated.id).atomIds.size)
            gate.countDown()
            val result = job.await()
            assertTrue(result.globalDeferred)
            assertNull(records.getFile(library, galaxyLedgerPath(source.id)))
            assertEquals(1, posts.get())
            val reads = observation.reads()
            assertTrue(reads.isNotEmpty())
            assertTrue(reads.all { (count, edges) -> count <= 3 && edges <= 3 })
            assertTrue(reads.any { it.first == 3 && it.second == 3 })
            assertEquals(23, atoms.getAtoms(library).size)
            // Positive control is a new explicitly authorized call for the
            // now-current two-member scope; no stale call was auto-replayed.
            val freshObservation = LedgerReadObservation()
            withContext(freshObservation) {
                koin.get<MemoryConsolidator>().publishScopedReviewStep(library, actor.id, source.id, setOf(source.id)) { allowed - tail.id }
            }
            assertEquals(2, posts.get())
            assertEquals(2, observedEntries.get())
            assertNotNull(records.getFile(library, galaxyLedgerPath(source.id)))
            assertTrue(freshObservation.reads().all { (count, edges) -> count <= 2 && edges <= 2 })
            assertTrue(freshObservation.reads().any { it.first == 2 && it.second == 2 })
            android.util.Log.i("V1252LedgerScopedRead", "libraryRows=23, materialReads=$reads, posts=${posts.get()}")
        } finally {
            gate.countDown()
            try {
                chats.getConversationById(window.id)?.let { chats.deleteConversation(it) }
                records.deleteFilesOfAssistant(library); atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally {
                listener.close(); server.join(1_000)
                meter.configure { previousLimits }; store.update { previous }
            }
        }
    }
}
