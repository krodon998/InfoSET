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
import java.util.concurrent.LinkedBlockingQueue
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
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V85SemanticSchemaRoomTest {
    @Test(timeout = 150_000) fun realReviewCommitsGroundedNaturalSummaryAndRejectsConditionPolarityLoss() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>(); val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>(); val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>(); val meter = koin.get<MemoryMeter>()
        val previous = settings.awaitLoaded(); val previousLimits = meter.load().limits
        val actor = Assistant(name = "Semantic schema localhost fixture", enableMemory = true, useGlobalMemory = false,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "semantic-schema-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost only", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val summary = "隐阅读时偏好纸质书与柔和灯光，晚上喜欢安静环境"
        val gates = LinkedBlockingQueue<CountDownLatch>(); val sessions = mutableListOf<GalaxyReviews>()
        val windows = mutableListOf<Conversation>(); val requests = java.util.concurrent.atomic.AtomicInteger()
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(name = "schema-loopback", isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt()); DataInputStream(input).readFully(bytes)
                    val body = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                    val user = body.getValue("messages").jsonArray.map { it.jsonObject }.last { it["role"] == JsonPrimitive("user") }.getValue("content")
                    val prompt = Json.parseToJsonElement(if (user is JsonPrimitive) user.content else user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content).jsonObject
                    val stars = prompt.getValue("stars").jsonArray.map { it.jsonObject }
                    require(stars.size == 3)
                    val anchor = stars.single { "纸质书" in it.getValue("text").jsonPrimitive.content }
                    val answer = buildJsonObject {
                        put("changes", buildJsonArray { add(buildJsonObject {
                            put("n", anchor.getValue("n")); put("synthesize", buildJsonObject {
                                put("members", buildJsonArray { stars.filterNot { it == anchor }.forEach { add(it.getValue("n")) } })
                                put("text", summary); put("kind", "theme")
                            })
                        }) }); put("kept", JsonArray(emptyList())); put("ledger", JsonArray(emptyList()))
                    }.toString()
                    requests.incrementAndGet(); val gate = CountDownLatch(1); gates.add(gate); check(gate.await(30, TimeUnit.SECONDS))
                    val response = """{"id":"fixture","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":700,"completion_tokens":200,"total_tokens":900}}""".toByteArray()
                    socket.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(response); flush() }
                }
            } catch (_: java.io.IOException) { break }
        }
        try {
            settings.update { it.copy(providers = listOf(provider), assistants = it.assistants + actor,
                assistantId = actor.id, chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            for (negative in listOf(false, true)) {
                val galaxy = galaxies.create(library, if (negative) "条件反例" else "语义正例", "fixture")
                val pairs = listOf("隐在读书时偏爱纸质书" to "我阅读的时候喜欢纸质书",
                    "隐阅读时喜欢柔和灯光" to "读书时我偏好柔和灯光",
                    if (negative) "隐夜晚不喜欢安静环境" to "晚上我不喜欢安静环境"
                    else "隐夜晚偏好安静环境" to "晚上我喜欢安静环境")
                val members = mutableListOf<MemoryAtom>()
                for ((statement, original) in pairs) {
                    val message = UIMessage.user(original)
                    val window = Conversation.ofId(Uuid.random(), assistantId = actor.id).updateCurrentMessages(listOf(message))
                    windows += window; archive.insertConversation(window)
                    val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
                    val atom = MemoryAtom(UUID.randomUUID().toString(), library, statement, topic = "阅读", tags = listOf("偏好"),
                        sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = "隐：「$original」", createdAt = 1, updatedAt = 1)
                    atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref))); members += atom
                    // Deliberate same-home human placement: a verified semantic
                    // synthesis must retain that existing actual lock, not turn it automatic.
                    koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>().assign(
                        library, me.rerere.rikkahub.data.memory.universe.UniverseActor.User, listOf(atom.id), galaxy.id,
                        reason = "same-home human semantic fixture")
                    assertTrue(koin.get<me.rerere.rikkahub.data.db.AppDatabase>().memoryGalaxyDao()
                        .getMembershipsForAtom(atom.id).single().locked)
                }
                val before = members.associate { it.id to atoms.revision(library, it.id) }
                val membershipsBefore = members.associate { it.id to koin.get<me.rerere.rikkahub.data.db.AppDatabase>()
                    .memoryGalaxyDao().getMembershipsForAtom(it.id) }
                val catalog = galaxies.observeAll(library).first(); val row = catalog.single { it.id == galaxy.id }
                val session = GalaxyReviews(context, actor.id, library, row.id); sessions += session
                session.start(row, members, 0, Int.MAX_VALUE, emptyList(), emptySet(), home, full = true,
                    catalog = catalog, evidence = atoms.ledgerSourceEdges(library))
                val run = requireNotNull(session.read()).run
                withTimeout(35_000) { while (gates.isEmpty()) delay(50) }
                session.pause(run, true, home); gates.remove().countDown()
                withTimeout(35_000) { while (session.read()?.let { it.paused && it.completed == 1 && it.processedStart == 3 } != true) delay(50) }
                val state = requireNotNull(session.read())
                if (!negative) {
                    val survivor = atoms.revision(library, members.first().id)
                    assertEquals(summary, survivor.atom.statement)
                    assertEquals(before.values.flatMap { it.sources }.toSet(), survivor.sources)
                    for (donor in members.drop(1)) assertEquals(MemoryAtomState.TOMBSTONED, atoms.getAtom(library, donor.id)?.state)
                    assertEquals(1, state.changes.size)
                    assertTrue(state.notes.isEmpty())
                    assertEquals(membershipsBefore.getValue(members.first().id),
                        koin.get<me.rerere.rikkahub.data.db.AppDatabase>().memoryGalaxyDao().getMembershipsForAtom(members.first().id))
                } else {
                    assertTrue(state.notes.any { it.allIds.toSet() == members.map { row -> row.id }.toSet() })
                    assertTrue(state.changes.isEmpty())
                    for (atom in members) {
                        assertEquals(before.getValue(atom.id), atoms.revision(library, atom.id))
                        assertEquals(membershipsBefore.getValue(atom.id),
                            koin.get<me.rerere.rikkahub.data.db.AppDatabase>().memoryGalaxyDao().getMembershipsForAtom(atom.id))
                    }
                }
            }
            assertEquals(2, requests.get())
        } finally {
            try {
                gates.forEach { it.countDown() }; listener.close(); server.join(1_000)
                for (session in sessions) {
                    WorkManager.getInstance(context).cancelUniqueWork(session.name).await()
                    session.read()?.let { state ->
                        if (!state.paused && !state.done) session.save(state.pauseWith())
                        session.clear(state.run); home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", state.run)
                    }
                }
                for (window in windows) archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { meter.configure { previousLimits }; settings.update { previous } }
        }
    }
}
