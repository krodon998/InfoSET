package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.BufferedInputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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

/** Real independent FULL_GALAXY workers: two socket handlers can wait at once,
 * so the HTTP fixture does not accidentally serialize the production scheduler. */
@RunWith(AndroidJUnit4::class)
class V85DisjointGalaxyLoopbackTest {
    @Test(timeout = 120_000)
    fun independentFullGalaxyRequestsOverlapButWritesWaitForBothReadResponses() = exercise(false)

    @Test(timeout = 120_000)
    fun overlappingFullGalaxyRequestsSerializeAndRetainSeparateUsageReceipts() = exercise(true)

    @Test(timeout = 120_000)
    fun actualDifferentSpeakersCannotFoldTheSameFirstPersonWords() = exercise(false, true)

    @Test(timeout = 120_000)
    fun unverifiedNaturalSummaryRemainsPendingAndHiddenWhenOriginalChanges() = exercise(false, unverified = true)

    private fun exercise(overlap: Boolean, authors: Boolean = false, unverified: Boolean = false) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val conversations = koin.get<ConversationRepository>()
        val previous = settings.awaitLoaded()
        val actor = Assistant(name = "V85 disjoint fixture", enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true,
            autoConsolidateMemory = false, useGlobalMemory = false)
        val library = actor.memoryId
        val server = DualReviewServer(retag = !overlap && !authors && !unverified, unverified = unverified)
        val sessions = mutableListOf<GalaxyReviews>()
        val windows = mutableListOf<Conversation>()
        suspend fun fixture(statement: String, assistantSpeaker: Boolean = false): MemoryAtom {
            val message = if (assistantSpeaker) UIMessage.assistant(statement) else UIMessage.user(statement)
            val conversation = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                .copy(title = "V85 concurrent isolated source")
                .updateCurrentMessages(listOf(message))
            conversations.insertConversation(conversation)
            windows += conversation
            val stored = requireNotNull(conversations.getConversationById(conversation.id))
            assertEquals(actor.id, stored.assistantId)
            val source = AtomicMemoryRepository.chatSourceRef(stored.id.toString(), message.id.toString())
            val time = 1_720_000_000_000L
            val atom = MemoryAtom(UUID.randomUUID().toString(), library, statement,
                topic = "并发测试资料", tags = listOf("偏好"), sourceKind = "CHAT", sourceRef = source,
                sourceExcerpt = "${if (assistantSpeaker) actor.name else "隐"}：「$statement」", createdAt = time, updatedAt = time)
            atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to source)))
            return atom
        }
        suspend fun waitFor(predicate: () -> Boolean) {
            withTimeout(35_000) {
                while (!predicate()) {
                    server.failure?.let { throw AssertionError("Dual loopback provider failed", it) }
                    delay(40)
                }
            }
        }
        // Keep each scenario's suspend state machine separate. Combining all
        // four into one runBlocking coroutine can exceed JVM method limits.
        suspend fun unverifiedCase(ga: MemoryGalaxy) {
                val a = fixture("阅读时喜欢纸质书")
                val b = fixture("阅读时喜欢柔和灯光")
                val selected = listOf(a, b)
                koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>().assign(library,
                    me.rerere.rikkahub.data.memory.universe.UniverseActor.Auto(actor.id.toString(), "consolidation"),
                    selected.map { it.id }, ga.id, reason = "fixture")
                val before = selected.associate { it.id to atoms.revision(library, it.id) }
                val catalog = galaxies.observeAll(library).first()
                val review = GalaxyReviews(context, actor.id, library, ga.id).also(sessions::add)
                review.start(catalog.single { it.id == ga.id }, selected, 0, Int.MAX_VALUE, emptyList(), emptySet(),
                    home, full = true, catalog = catalog, evidence = atoms.ledgerSourceEdges(library))
                val start = requireNotNull(review.read())
                waitFor { server.requests.size == 1 }
                review.pause(start.run, true, home)
                server.requests.peek().gate.countDown()
                waitFor { review.read()?.let { it.paused && it.completed == 1 } == true }
                val stopped = requireNotNull(review.read())
                val note = stopped.notes.single()
                assertTrue(note.unverifiedSynthesis)
                assertEquals(selected.map { it.id }.toSet(), note.allIds.toSet())
                assertEquals(0, stopped.merged)
                assertTrue(note.allIds.none { it in stopped.ledgerIds || it in stopped.verified })
                for ((id, revision) in before) assertEquals(revision, atoms.revision(library, id))
                val db = koin.get<me.rerere.rikkahub.data.db.AppDatabase>()
                assertEquals(setOf(note.id), authorizedUnverifiedReviewNotes(review, stopped, library, actor.id,
                    settings, db, atoms, conversations))
                val window = windows.first()
                val actual = requireNotNull(conversations.getConversationById(window.id))
                val changed = actual.currentMessages.single().copy(parts = listOf(
                    me.rerere.ai.ui.UIMessagePart.Text("阅读时不喜欢纸质书")))
                conversations.updateConversation(actual.updateCurrentMessages(listOf(changed)))
                assertTrue(authorizedUnverifiedReviewNotes(review, stopped, library, actor.id,
                    settings, db, atoms, conversations).isEmpty())
                assertEquals(note, requireNotNull(review.read()).notes.single())
        }
        suspend fun authorsCase(ga: MemoryGalaxy) {
                // Two separate windows of the actual USER, plus one ASSISTANT
                // literally repeating the same first-person text/metadata.
                val text = "我喜欢薄荷茶"
                val userA = fixture(text)
                val userB = fixture(text)
                val other = fixture(text, assistantSpeaker = true)
                val selected = listOf(userA, userB, other)
                koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>().assign(library,
                    me.rerere.rikkahub.data.memory.universe.UniverseActor.Auto(actor.id.toString(), "consolidation"),
                    selected.map { it.id }, ga.id, reason = "fixture")
                val otherBefore = atoms.revision(library, other.id)
                val catalog = galaxies.observeAll(library).first()
                val review = GalaxyReviews(context, actor.id, library, ga.id).also(sessions::add)
                review.start(catalog.single { it.id == ga.id }, selected, 0, Int.MAX_VALUE, emptyList(), emptySet(),
                    home, full = true, catalog = catalog, evidence = atoms.ledgerSourceEdges(library))
                val start = requireNotNull(review.read())
                // Only the two proven same-person stable claims may use the local
                // duplicate path; the third speaker must remain a separate model row.
                waitFor { server.requests.size == 1 }
                assertEquals(listOf(text), server.requests.peek().statements)
                review.pause(start.run, true, home)
                server.requests.peek().gate.countDown()
                waitFor { review.read()?.let { it.paused && it.completed == 1 } == true }
                val stopped = requireNotNull(review.read())
                assertEquals(1, stopped.merged)
                val actual = stopped.changes.single { it.canUndo }
                assertEquals(setOf(userA.id, userB.id), actual.contributors.keys)
                assertEquals(otherBefore, atoms.revision(library, other.id))
                assertTrue(meter.load().charges.any { it.task == reviewChargeKey(start.run) && it.stage == "星系复核" })
        }
        suspend fun concurrentCase(ga: MemoryGalaxy, gb: MemoryGalaxy) {
            val a = fixture("阅读时喜欢纸质书")
            val b = fixture("夜晚喜欢柔光照明")
            val shared = if (overlap) fixture("习惯阅读城市地图") else null
            val aRows = listOfNotNull(a, shared)
            val bRows = listOfNotNull(b, shared)
            for (row in aRows) assertTrue(galaxies.addAtomToGalaxy(row.id, ga.id, "fixture"))
            for (row in bRows) assertTrue(galaxies.addAtomToGalaxy(row.id, gb.id, "fixture"))
            val before = (aRows + bRows).distinctBy { it.id }.associate { it.id to atoms.revision(library, it.id) }
            val catalog = galaxies.observeAll(library).first()
            val ra = GalaxyReviews(context, actor.id, library, ga.id).also(sessions::add)
            val rb = GalaxyReviews(context, actor.id, library, gb.id).also(sessions::add)
            ra.start(catalog.single { it.id == ga.id }, aRows, 0, Int.MAX_VALUE,
                emptyList(), emptySet(), home, full = true, catalog = catalog,
                evidence = atoms.ledgerSourceEdges(library))
            val aStart = requireNotNull(ra.read())
            waitFor { server.requests.size == 1 }
            val first = requireNotNull(server.requests.peek())
            assertEquals("并行甲", first.source)
            assertEquals(aRows.map { it.statement }.toSet(), first.statements.toSet())
            rb.start(catalog.single { it.id == gb.id }, bRows, 0, Int.MAX_VALUE,
                emptyList(), emptySet(), home, full = true, catalog = catalog,
                evidence = atoms.ledgerSourceEdges(library))
            val bStart = requireNotNull(rb.read())
            assertTrue(aStart.run != bStart.run && ra.name != rb.name)
            assertFalse(aStart.wholeLibrary || bStart.wholeLibrary)
            assertEquals(aRows.map { it.id }.toSet(), aStart.frozenMembers.keys)
            assertEquals(bRows.map { it.id }.toSet(), bStart.frozenMembers.keys)

            if (!overlap) {
                // This is the actual concurrent network proof: both POST bodies
                // arrived while neither gate has been released.
                waitFor { server.requests.size == 2 }
                val second = server.requests.single { it.source == "并行乙" }
                assertEquals(bRows.map { it.statement }.toSet(), second.statements.toSet())
                assertEquals(2, server.maxActive.get())
                assertEquals(2, server.active.get())
                ra.pause(aStart.run, true, home)
                rb.pause(bStart.run, true, home)
                assertTrue(requireNotNull(ra.read()).pauseRequested)
                assertTrue(requireNotNull(rb.read()).pauseRequested)
                first.gate.countDown()
                // A paid response is durably prepared, but the other read still
                // owns the shared library lane. No Room mutation can overtake it.
                waitFor { ra.read()?.prepared != null }
                assertEquals(0, requireNotNull(ra.read()).completed)
                assertEquals(before.getValue(a.id), atoms.revision(library, a.id))
                assertEquals(before.getValue(b.id), atoms.revision(library, b.id))
                assertEquals(1, server.active.get())
                second.gate.countDown()
            } else {
                // Two separate clicks containing the same atom must not share
                // the read cohort. They may still each reread that atom, because
                // the two independent frozen authorizations are not one global run.
                waitFor { GalaxyReviews.activity.value[rb.tag(bStart)] == "等待同库任务" }
                assertEquals(1, server.requests.size)
                assertEquals(1, server.active.get())
                ra.pause(aStart.run, true, home)
                first.gate.countDown()
                waitFor { server.requests.size == 2 }
                val second = server.requests.single { it.source == "并行乙" }
                assertEquals(bRows.map { it.statement }.toSet(), second.statements.toSet())
                assertEquals(1, server.maxActive.get())
                assertTrue(requireNotNull(shared).statement in first.statements && shared.statement in second.statements)
                rb.pause(bStart.run, true, home)
                second.gate.countDown()
            }
            waitFor { ra.read()?.let { it.paused && it.completed == 1 } == true &&
                rb.read()?.let { it.paused && it.completed == 1 } == true }
            val x = requireNotNull(ra.read())
            val y = requireNotNull(rb.read())
            assertEquals(aStart.run, x.run); assertEquals(bStart.run, y.run)
            assertEquals(aStart.ids.size, x.processedStart); assertEquals(bStart.ids.size, y.processedStart)
            assertTrue(x.failure.isEmpty() && y.failure.isEmpty())
            assertEquals(1, x.batchTiming.batches); assertEquals(1, y.batchTiming.batches)
            assertEquals(2, server.requests.size)
            val charges = meter.load().charges
            val aCharge = charges.single { it.task == reviewChargeKey(x.run) && it.stage == "星系复核" }
            val bCharge = charges.single { it.task == reviewChargeKey(y.run) && it.stage == "星系复核" }
            assertTrue(aCharge.id != bCharge.id)
            assertEquals(111, aCharge.input); assertEquals(33, aCharge.output)
            assertEquals(222, bCharge.input); assertEquals(44, bCharge.output)
            if (!overlap) {
                assertEquals(1, x.tagged); assertEquals(1, y.tagged)
                assertEquals(listOf("并行甲已核验"), atoms.revision(library, a.id).atom.tags)
                assertEquals(listOf("并行乙已核验"), atoms.revision(library, b.id).atom.tags)
            } else {
                assertEquals(0, x.tagged); assertEquals(0, y.tagged)
                for ((id, revision) in before) assertEquals(revision, atoms.revision(library, id))
            }
        }
        try {
            // Only this isolated localhost provider can receive any model request.
            settings.update { current -> current.copy(providers = listOf(server.provider),
                chatModelId = server.model.id, fastModelId = server.model.id, memoryModelId = server.model.id,
                memoryModelReasoningLevel = ReasoningLevel.OFF, modelRoutingPolicy = ModelRoutingPolicy(),
                assistants = current.assistants + actor) }
            val ga = galaxies.create(library, "并行甲", "v85-concurrent-fixture")
            val gb = galaxies.create(library, "并行乙", "v85-concurrent-fixture")
            when {
                unverified -> unverifiedCase(ga)
                authors -> authorsCase(ga)
                else -> concurrentCase(ga, gb)
            }
        } finally {
            try {
                server.close()
                for (review in sessions) {
                    WorkManager.getInstance(context).cancelUniqueWork(review.name).await()
                    review.read()?.let { progress ->
                        if (!progress.paused && !progress.done) review.save(progress.pauseWith())
                        review.clear(progress.run)
                        home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", progress.run)
                    }
                }
                for (window in windows) conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                // The ID was generated for this synthetic assistant; no existing library is touched.
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally {
                settings.update { previous }
            }
        }
    }

    private data class Pending(val source: String, val statements: List<String>, val gate: CountDownLatch = CountDownLatch(1))

    private class DualReviewServer(private val retag: Boolean, private val unverified: Boolean = false) : Closeable {
        private val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "v85-dual-local-review")
        val provider = ProviderSetting.OpenAI(name = "V85 dual localhost only", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val requests = ConcurrentLinkedQueue<Pending>()
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        private val handlers = ConcurrentLinkedQueue<Thread>()
        @Volatile var failure: Throwable? = null
        private val accept = thread(name = "v85-dual-accept", isDaemon = true) {
            try {
                while (!listener.isClosed) {
                    val socket = listener.accept()
                    handlers += thread(name = "v85-dual-client", isDaemon = true) {
                        try { socket.use(::serve) } catch (e: Exception) { if (!listener.isClosed) failure = e }
                    }
                }
            } catch (e: Exception) { if (!listener.isClosed) failure = e }
        }
        private fun line(input: BufferedInputStream): String = buildString {
            while (true) {
                val ch = input.read()
                require(ch >= 0 && length < 8192)
                if (ch == 10) break
                if (ch != 13) append(ch.toChar())
            }
        }
        private fun serve(socket: Socket) {
            socket.soTimeout = 15_000
            val input = socket.getInputStream().buffered()
            require(line(input).startsWith("POST /v1/chat/completions "))
            val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            val size = headers.getValue("content-length").toInt()
            require(size in 1..8_388_608)
            val bytes = ByteArray(size)
            java.io.DataInputStream(input).readFully(bytes)
            val body = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
            val user = body.getValue("messages").jsonArray.map { it.jsonObject }
                .last { it["role"] == JsonPrimitive("user") }.getValue("content")
            val text = if (user is JsonPrimitive) user.content else user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content
            val prompt = Json.parseToJsonElement(text).jsonObject
            val source = prompt.getValue("source").jsonPrimitive.content
            require(source in setOf("并行甲", "并行乙"))
            val stars = prompt.getValue("stars").jsonArray.map { it.jsonObject }
            val pending = Pending(source, stars.map { it.getValue("text").jsonPrimitive.content })
            val concurrent = active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, concurrent) }
            requests.add(pending)
            try {
                check(pending.gate.await(35, TimeUnit.SECONDS)) { "Fixture did not release $source" }
            } finally { active.decrementAndGet() }
            val reply = buildJsonObject {
                put("changes", buildJsonArray {
                    if (unverified) {
                        require(stars.size == 2)
                        add(buildJsonObject {
                            put("n", stars[0].getValue("n"))
                            put("synthesize", buildJsonObject {
                                put("members", buildJsonArray { add(stars[1].getValue("n")) })
                                put("text", "阅读习惯舒适"); put("kind", "theme")
                            })
                        })
                    }
                    if (retag) for (star in stars) add(buildJsonObject {
                        put("n", star.getValue("n")); put("tags", buildJsonArray { add(JsonPrimitive("${source}已核验")) })
                    })
                })
                put("ledger", buildJsonArray { if (unverified) for (star in stars) add(star.getValue("n")) })
                put("kept", buildJsonArray {
                    if (!retag && !unverified) for (star in stars) add(buildJsonObject {
                        put("n", star.getValue("n")); put("reason", "independent")
                    })
                })
            }.toString()
            val a = source == "并行甲"
            val response = buildJsonObject {
                put("id", UUID.randomUUID().toString()); put("object", "chat.completion"); put("created", 1)
                put("model", model.modelId)
                put("choices", buildJsonArray { add(buildJsonObject {
                    put("index", 0); put("message", buildJsonObject { put("role", "assistant"); put("content", reply) })
                    put("finish_reason", "stop")
                }) })
                put("usage", buildJsonObject {
                    put("prompt_tokens", if (a) 111 else 222); put("completion_tokens", if (a) 33 else 44)
                    put("total_tokens", if (a) 144 else 266)
                })
            }.toString().toByteArray()
            val output = socket.getOutputStream()
            output.write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
            output.write(response); output.flush()
        }
        override fun close() {
            listener.close()
            requests.forEach { it.gate.countDown() }
            accept.join(1000)
            handlers.forEach { it.join(1000) }
        }
    }
}
