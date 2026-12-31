package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.time.LocalDate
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
import me.rerere.rikkahub.data.runtime.MemoryPrice
import me.rerere.rikkahub.data.runtime.reviewChargeKey
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Run on the clean disposable emulator BEFORE unpriced-provider tests.
 * Unknown existing reservations intentionally block new work; do not erase or
 * manually reconcile another test/user's usage ledger to force this assertion. */
@RunWith(AndroidJUnit4::class)
class V1252BudgetStopJourneyTest {
    @Test(timeout = 120_000)
    fun actualDailyCeilingStopsSecondPageAndResumeNeverReplaysFirstPaidPage() = exercise(false)

    @Test(timeout = 120_000)
    fun actualCrossDayRoundCeilingStopsSecondRequestWithDailyGuardOff() = exercise(true)

    private fun exercise(round: Boolean) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousSpending = meter.load()
        val today = LocalDate.now().toString()
        val existing = previousSpending.charges.filter { (!round && it.day == today) || it.unresolved }
        assertTrue("Run this budget fixture on a fresh/fully priced disposable meter",
            existing.all { it.counted != null })
        val baseline = existing.sumOf { requireNotNull(it.counted) }
        val actor = Assistant(name = "Synthetic daily ceiling fixture", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "budget-stop-" + UUID.randomUUID(), contextLength = 32_768, maxOutputTokens = 1800)
        val provider = ProviderSetting.OpenAI(name = "localhost-only daily ceiling", models = listOf(model),
            baseUrl = "https://api.deepseek.com/v1", apiKey = "synthetic-fixture")
        val providers = koin.get<me.rerere.ai.provider.ProviderManager>()
        val originalProvider = providers.getProvider("openai")
        val requests = ConcurrentLinkedQueue<List<String>>()
        val failure = ConcurrentLinkedQueue<Throwable>()
        val secondGate = CountDownLatch(1)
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
                    val request = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                    assertTrue("Certified output cap missing from actual HTTP request",
                        request.getValue("max_tokens").jsonPrimitive.int in 1301..1800)
                    val user = request.getValue("messages").jsonArray
                        .map { it.jsonObject }.last { it["role"] == JsonPrimitive("user") }.getValue("content")
                    val text = if (user is JsonPrimitive) user.content else user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content
                    val stars = Json.parseToJsonElement(text).jsonObject.getValue("stars").jsonArray.map { it.jsonObject }
                    requests.add(stars.map { it.getValue("text").jsonPrimitive.content })
                    if (requests.size == 2) check(secondGate.await(30, TimeUnit.SECONDS))
                    val answer = buildJsonObject {
                        put("changes", JsonArray(emptyList())); put("ledger", JsonArray(emptyList()))
                        put("kept", buildJsonArray { stars.forEach { row ->
                            add(buildJsonObject { put("n", row.getValue("n")); put("reason", "independent") })
                        } })
                    }.toString()
                    // Synthetic provider reports a known 500 completion-token
                    // charge. Input is configured at zero, output at ¥1/M.
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"completion_tokens":500,"total_tokens":600,"prompt_tokens_details":{"cached_tokens":0}}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                    }
                }
            } catch (error: Throwable) { if (!listener.isClosed) failure.add(error) }
        }
        val windows = mutableListOf<Conversation>()
        var session: GalaxyReviews? = null
        suspend fun waitFor(condition: () -> Boolean) {
            withTimeout(35_000) {
                while (!condition()) {
                    failure.peek()?.let { throw AssertionError("Synthetic provider failed", it) }
                    delay(40)
                }
            }
        }
        try {
            providers.registerProvider("openai", me.rerere.ai.provider.providers.openai.OpenAIProvider(budgetFixtureClient(listener.localPort), context))
            store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                providers = listOf(provider), chatModelId = model.id, fastModelId = model.id,
                memoryModelId = model.id, memoryModelReasoningLevel = ReasoningLevel.OFF,
                modelRoutingPolicy = ModelRoutingPolicy()) }
            val priceKey = "${provider.id}/${model.id}/${model.modelId}"
            val ceiling = baseline + 1800L
            val roundId = if (round) UUID.randomUUID().toString() else null
            meter.configure { it.copy(enabled = !round, roundId = roundId, roundCeiling = ceiling, paused = false, daily = ceiling, task = ceiling,
                prices = it.prices + (priceKey to MemoryPrice("0", "1", "0"))) }
            val galaxy = galaxies.create(library, "合成预算星系", "budget-journey-fixture")
            val members = listOf("晨跑后喝温水", "蓝色封面适合纸质笔记").map { text ->
                val message = UIMessage.user(text)
                val chat = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                    .copy(title = "Synthetic budget source").updateCurrentMessages(listOf(message))
                chats.insertConversation(chat); windows += chat
                val ref = AtomicMemoryRepository.chatSourceRef(chat.id.toString(), message.id.toString())
                MemoryAtom(UUID.randomUUID().toString(), library, text, sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                    sourceRef = ref, sourceExcerpt = "隐：「$text」", createdAt = 1L, updatedAt = 1L).also { atom ->
                    atoms.insertRevision(AtomRevision(atom, setOf(AtomicMemoryRepository.CHAT_SOURCE to ref)))
                    assertTrue(galaxies.addAtomToGalaxy(atom.id, galaxy.id, "budget-journey-fixture"))
                }
            }
            val catalogue = galaxies.observeAll(library).first()
            val reviews = GalaxyReviews(context, actor.id, library, galaxy.id)
            session = reviews
            reviews.start(catalogue.single { it.id == galaxy.id }, members, 0, Int.MAX_VALUE, emptyList(), emptySet(),
                home, full = true, catalog = catalogue, evidence = atoms.ledgerSourceEdges(library))
            val initial = requireNotNull(reviews.read())
            assertEquals(listOf(1, 2), initial.pageEnds)
            waitFor { reviews.read()?.paused == true }
            val stopped = requireNotNull(reviews.read())
            assertTrue(stopped.failure.contains(if (round) "跨日总预算" else "今日记忆预算"))
            assertNull(stopped.uncertainWork)
            assertEquals(1, stopped.completed)
            assertEquals(1, requests.size)
            val firstCharge = meter.load().charges.single { it.task == reviewChargeKey(initial.run) }
            assertEquals(500L, firstCharge.counted)
            assertEquals(roundId, firstCharge.roundId)
            delay(1_000)
            assertEquals(1, requests.size)
            assertEquals(stopped, reviews.read())
            meter.configure { it.copy(daily = baseline + 6_000L, task = baseline + 6_000L, roundCeiling = baseline + 6_000L) }
            reviews.pause(initial.run, false, home)
            waitFor { requests.size == 2 }
            assertEquals(members.single { it.id == initial.ids[1] }.statement, requests.last().single())
            assertEquals(members.single { it.id == initial.ids[0] }.statement, requests.first().single())
            reviews.pause(initial.run, true, home)
            secondGate.countDown()
            waitFor { reviews.read()?.let { it.paused && it.completed == 2 } == true }
            val finished = requireNotNull(reviews.read())
            assertEquals(2, requests.size)
            assertEquals(2, finished.verified.size)
            assertEquals(2, meter.load().charges.count { it.task == reviewChargeKey(initial.run) })
            File(context.cacheDir, if (round) "v1252-round-budget-stop-journey.json" else "v1252-budget-stop-journey.json").writeText(buildJsonObject {
                put("ceilingMicros", ceiling); put("baselineMicros", baseline)
                put("postsWhenStopped", 1); put("postsAfterResume", requests.size)
                put("completedWhenStopped", stopped.completed); put("completedAfterResume", finished.completed)
                put("firstSettledMicros", requireNotNull(firstCharge.counted))
                put("uncertainDispatch", stopped.uncertainWork != null)
            }.toString())
        } finally {
            secondGate.countDown()
            try {
                session?.let { reviews ->
                    WorkManager.getInstance(context).cancelUniqueWork(reviews.name).await()
                    reviews.read()?.let { p ->
                        if (!p.paused && !p.done) reviews.save(p.pauseWith())
                        reviews.clear(p.run); home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", p.run)
                    }
                }
                windows.forEach { chat -> chats.getConversationById(chat.id)?.let { chats.deleteConversation(it) } }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally {
                listener.close(); server.join(1_000)
                meter.configure { previousSpending.limits }; store.update { previous }
                providers.registerProvider("openai", originalProvider)
            }
        }
    }
}
