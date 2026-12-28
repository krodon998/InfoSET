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
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Real WorkManager + Room + encrypted no-change receipt + localhost provider.
 * The test pauses before decision/ledger publication. No external model. */
@RunWith(AndroidJUnit4::class)
class ReviewDispositionReuseRoomTest {
    @Test(timeout = 120_000)
    fun changedEarlierPageWritesTagsButUnchangedLaterPageReusesExactReceipt() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic page receipt fixture", enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, useGlobalMemory = false,
            autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "receipt-loopback-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only receipt fixture", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val requests = ConcurrentLinkedQueue<List<String>>()
        val waiting = ConcurrentLinkedQueue<CountDownLatch>()
        val failures = ConcurrentLinkedQueue<Throwable>()
        fun line(input: BufferedInputStream) = buildString {
            while (true) { val c = input.read(); require(c >= 0); if (c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(name = "page-receipt-loopback", isDaemon = true) {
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
                    val bodyText = if (user is JsonPrimitive) user.content else user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content
                    val prompt = Json.parseToJsonElement(bodyText).jsonObject
                    val stars = prompt["stars"]?.jsonArray?.map { it.jsonObject }
                    val answer = if (stars != null) {
                        requests.add(stars.map { it.getValue("text").jsonPrimitive.content })
                        val retag = stars.filter { row ->
                            row.getValue("text").jsonPrimitive.content.let { it.startsWith("晨跑") || it.startsWith("晚餐") }
                        }
                        val result = buildJsonObject {
                            put("changes", buildJsonArray { retag.forEach { star ->
                                add(buildJsonObject {
                                    put("n", star.getValue("n"))
                                    put("tags", buildJsonArray { add(JsonPrimitive(
                                        if (star.getValue("text").jsonPrimitive.content.startsWith("晨跑")) "晨间核验" else "晚间核验")) })
                                })
                            } })
                            put("ledger", JsonArray(emptyList()))
                            put("kept", buildJsonArray { stars.filterNot { it in retag }.forEach { star ->
                                add(buildJsonObject { put("n", star.getValue("n")); put("reason", "independent") })
                            } })
                        }.toString()
                        val gate = CountDownLatch(1)
                        waiting.add(gate)
                        check(gate.await(30, TimeUnit.SECONDS))
                        result
                    } else "{\"keep\":[]}" // genuine non-review ledger request; no fake review count
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"completion_tokens":20,"total_tokens":120}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                    }
                }
            } catch (failure: Throwable) { if (!listener.isClosed) failures.add(failure) }
        }
        val windows = linkedMapOf<String, Conversation>()
        var session: GalaxyReviews? = null
        val runs = mutableListOf<String>()
        suspend fun waitFor(condition: () -> Boolean) {
            withTimeout(35_000) {
                while (!condition()) {
                    failures.peek()?.let { throw AssertionError("Synthetic provider failed", it) }
                    delay(40)
                }
            }
        }
        suspend fun fixture(statement: String): MemoryAtom {
            val chat = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                .copy(title = "Synthetic original").updateCurrentMessages(listOf(UIMessage.user(statement)))
            chats.insertConversation(chat)
            val original = requireNotNull(chats.getConversationById(chat.id))
            val ref = AtomicMemoryRepository.chatSourceRef(chat.id.toString(), original.currentMessages.single().id.toString())
            val row = MemoryAtom(UUID.randomUUID().toString(), library, statement, sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                sourceRef = ref, sourceExcerpt = "隐：「$statement」", createdAt = 1L, updatedAt = 1L)
            atoms.insertRevision(AtomRevision(row, setOf(AtomicMemoryRepository.CHAT_SOURCE to ref)))
            windows[row.id] = original
            return row
        }
        try {
            store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                providers = listOf(provider), chatModelId = model.id, fastModelId = model.id,
                memoryModelId = model.id, memoryModelReasoningLevel = ReasoningLevel.OFF,
                modelRoutingPolicy = ModelRoutingPolicy()) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            assertNotNull(reviewDispositionRoute(store.awaitLoaded(), actor.id))
            val a = fixture("晨跑后喝温水")
            val b = fixture("蓝色封面适合纸质笔记")
            val galaxy = galaxies.create(library, "合成观测", "receipt-fixture")
            assertTrue(galaxies.addAtomToGalaxy(a.id, galaxy.id, "receipt-fixture"))
            assertTrue(galaxies.addAtomToGalaxy(b.id, galaxy.id, "receipt-fixture"))
            val reviews = GalaxyReviews(context, actor.id, library, galaxy.id)
            session = reviews
            suspend fun startPages(rows: List<MemoryAtom>): String {
                val catalogue = galaxies.observeAll(library).first()
                val source = catalogue.single { it.id == galaxy.id }
                val membership = membershipIds(catalogue)
                val edges = atoms.ledgerSourceEdges(library)
                val original = reviews.liveSources(rows, edges)
                assertEquals(rows.map { it.id }.toSet(), original.keys)
                val run = UUID.randomUUID().toString().also { runs += it }
                val p = ReviewProgress(run, source.id, source.revision, rows.map { it.id }, 0, Int.MAX_VALUE,
                    fullReview = true, pendingDecision = true, pageEnds = listOf(1, 2),
                    versions = rows.associate { it.id to it.updatedAt },
                    frozenMembers = rows.associate { it.id to membership[it.id].orEmpty().toSet() },
                    originalStamps = original, stamps = rows.associate { it.id to reviewIdentity(it, source.id,
                        membership[it.id].orEmpty(), edges[it.id].orEmpty()).stamp },
                    reviewPolicy = "synthetic-exact-policy", transferCatalog = mapOf(source.id to source.name),
                    affectedGalaxyIds = setOf(source.id))
                home.grant(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", run,
                    expiresAt = System.currentTimeMillis() + 60_000L * 60)
                reviews.save(p); reviews.enqueue(p)
                return run
            }
            val first = startPages(listOf(a, b))
            waitFor { requests.size == 1 && waiting.isNotEmpty() }
            waiting.remove().countDown()
            waitFor { requests.size == 2 && waiting.isNotEmpty() }
            reviews.pause(first, true, home)
            waiting.remove().countDown()
            waitFor { reviews.read()?.let { it.paused && it.completed == 2 } == true }
            val firstFinished = requireNotNull(reviews.read())
            assertEquals(setOf(a.id, b.id), firstFinished.verified)
            assertEquals(1, firstFinished.tagged)
            assertEquals(listOf("晨间核验"), atoms.getAtom(library, a.id)?.tags)
            assertEquals(0, firstFinished.reused)
            // Wait for WorkManager's successful checkpoint/receipt persistence,
            // not just the early progress emission from save().
            withTimeout(10_000) {
                while (WorkManager.getInstance(context).getWorkInfosByTagFlow(reviews.name).first()
                        .any { !it.state.isFinished }) delay(30)
            }
            reviews.clear(first)
            home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", first)
            val changedText = "晚餐后喝热茶"
            val old = windows.getValue(a.id)
            val msg = old.currentMessages.single().copy(parts = listOf(UIMessagePart.Text(changedText)))
            chats.updateConversation(old.updateCurrentMessages(listOf(msg)))
            val currentA = requireNotNull(atoms.getAtom(library, a.id))
            val updated = currentA.copy(statement = changedText, sourceExcerpt = "隐：「$changedText」", updatedAt = currentA.updatedAt + 1L)
            atoms.upsert(updated)
            // Re-review the changed first page and actually commit another
            // tag edit before evaluating the identical later page's receipt.
            val second = startPages(listOf(updated, b))
            waitFor { requests.size == 3 && waiting.isNotEmpty() }
            assertEquals(listOf(changedText), requests.last())
            reviews.pause(second, true, home)
            waiting.remove().countDown()
            waitFor { reviews.read()?.let { it.paused && it.completed == 1 } == true }
            val changedPage = requireNotNull(reviews.read())
            assertEquals(1, changedPage.tagged)
            assertEquals(listOf("晚间核验"), atoms.getAtom(library, a.id)?.tags)
            assertEquals(0, changedPage.reused)
            reviews.pause(second, false, home)
            waitFor { reviews.read()?.let { it.completed >= 2 && it.reused == 1 } == true }
            val finished = requireNotNull(reviews.read())
            assertEquals(setOf(a.id, b.id), finished.verified)
            assertEquals(1, finished.reused)
            assertEquals("independent", finished.retainedReasons[b.id])
            assertTrue((finished.reuseMissReasons["result"] ?: 0) > 0)
            assertEquals(3, requests.size)
        } finally {
            try {
                waiting.forEach { it.countDown() }
                session?.let { reviews ->
                    WorkManager.getInstance(context).cancelUniqueWork(reviews.name).await()
                    reviews.read()?.let { p ->
                        if (!p.paused && !p.done) reviews.save(p.pauseWith())
                        reviews.clear(p.run)
                    }
                    windows.keys.forEach { reviews.discardDisposition(listOf(it)) }
                }
                runs.forEach { home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", it) }
                windows.values.forEach { chat -> chats.getConversationById(chat.id)?.let { chats.deleteConversation(it) } }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally {
                listener.close(); server.join(1_000)
                meter.configure { previousLimits }; store.update { previous }
            }
        }
    }
}
