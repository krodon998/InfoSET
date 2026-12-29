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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import kotlin.uuid.Uuid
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
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Real FULL_GALAXY worker through localhost, complete long originals and Room. */
@RunWith(AndroidJUnit4::class)
class V85LongReviewEditRoomTest {
    @Test(timeout = 180_000) fun longLiteralCompactionCommitsButDroppedTailAndRetirementRemainVisible() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val archive = koin.get<ConversationRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = settings.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Long review synthetic fixture", enableMemory = true, useGlobalMemory = false,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "long-review-fixture-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost only", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val gates = LinkedBlockingQueue<CountDownLatch>()
        val sessions = mutableListOf<GalaxyReviews>()
        val windows = mutableListOf<Conversation>()
        val requestCounts = java.util.concurrent.ConcurrentHashMap<String, Int>()
        val requested = mutableMapOf<String, JsonObject>()
        val sent = mutableMapOf<String, String>()
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(isDaemon = true, name = "long-review-loopback") {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt()); DataInputStream(input).readFully(bytes)
                    val body = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                    val user = body.getValue("messages").jsonArray.map { it.jsonObject }
                        .last { it["role"] == JsonPrimitive("user") }.getValue("content")
                    val prompt = Json.parseToJsonElement(if (user is JsonPrimitive) user.content else
                        user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content).jsonObject
                    val answer = if ("entries" in prompt) """{"keep":[0]}""" else {
                    val star = prompt.getValue("stars").jsonArray.single().jsonObject
                    val statement = star.getValue("text").jsonPrimitive.content
                    val key = statement.substringBefore('：')
                    requestCounts.merge(key, 1) { a,b -> a+b }
                    synchronized(sent) { sent[key] = statement }
                    val edit = synchronized(requested) { requested.getValue(key) }
                    val decision = buildJsonObject {
                        put("changes", buildJsonArray { add(buildJsonObject { put("n", star.getValue("n")); edit.forEach { (k,v) -> put(k,v) } }) })
                        put("kept", JsonArray(emptyList())); put("ledger", JsonArray(emptyList()))
                    }.toString()
                    val gate = CountDownLatch(1); gates.add(gate); check(gate.await(30, TimeUnit.SECONDS))
                    decision
                    }
                    val response = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":1000,"completion_tokens":1000,"total_tokens":2000}}""".toByteArray()
                    socket.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(response); flush() }
                }
            } catch (_: java.io.IOException) { break }
        }
        try {
            settings.update { it.copy(providers = listOf(provider), assistants = it.assistants + actor,
                assistantId = actor.id, chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            for (kind in listOf("单项", "组合", "截尾", "移除")) {
                val stem = "$kind：" + "青石道路与海风记录".repeat(95) + "。"
                val tail = "我不喜欢薄荷茶。"
                val original = stem + tail
                val stored = if (kind in setOf("单项", "组合")) stem + stem + tail else original
                assertTrue(original.length > 800)
                val message = UIMessage.user(original)
                val window = Conversation.ofId(Uuid.random(), assistantId = actor.id).updateCurrentMessages(listOf(message))
                windows += window; archive.insertConversation(window)
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
                val atom = MemoryAtom(UUID.randomUUID().toString(), library, stored, tags = listOf("日常"),
                    sourceKind = "CHAT", sourceRef = ref, sourceExcerpt = "隐：「$original」", createdAt = 1, updatedAt = 1)
                atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
                val before = atoms.revision(library, atom.id)
                val galaxy = galaxies.create(library, "合成$kind", "fixture")
                assertTrue(galaxies.addAtomToGalaxy(atom.id, galaxy.id, "fixture"))
                val catalog = galaxies.observeAll(library).first()
                val row = catalog.single { it.id == galaxy.id }
                val session = GalaxyReviews(context, actor.id, library, row.id); sessions += session
                synchronized(requested) { requested[kind] = buildJsonObject {
                    when (kind) {
                        "单项" -> put("rewrite", original)
                        "组合" -> put("edit", buildJsonObject { put("rewrite", original); put("tags", buildJsonArray { add("阅读") }) })
                        "截尾" -> put("rewrite", stem)
                        else -> put("retire_reason", "建议移除")
                    }
                } }
                session.start(row, listOf(atom), 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                    full = true, catalog = catalog, evidence = atoms.ledgerSourceEdges(library))
                val run = requireNotNull(session.read()).run
                withTimeout(30_000) { while (gates.isEmpty()) delay(40) }
                assertEquals(stored, synchronized(sent) { sent[kind] })
                session.pause(run, true, home); gates.remove().countDown()
                withTimeout(30_000) { while (session.read()?.let { it.paused && it.completed >= 1 } != true) delay(40) }
                val progress = requireNotNull(session.read())
                val after = atoms.revision(library, atom.id)
                if (kind in setOf("单项", "组合")) {
                    assertEquals(original, after.atom.statement)
                    assertEquals(before.sources, after.sources)
                    assertEquals(1, progress.rewritten)
                    assertEquals(1, progress.changes.size)
                    if (kind == "组合") assertEquals(listOf("阅读"), after.atom.tags)
                } else {
                    assertEquals(before, after)
                    assertTrue(progress.notes.any { it.id == atom.id })
                    assertTrue(progress.changes.isEmpty())
                    val kept = GalaxyReviews.lock.withLock { session.retainProposals(progress, setOf(atom.id)) }
                    assertTrue(kept.notes.isEmpty())
                    assertTrue(atom.id in kept.userRetained)
                    assertEquals(before, atoms.revision(library, atom.id))
                    session.pause(run, false, home)
                    withTimeout(30_000) { while (session.read()?.done != true) delay(40) }
                    val first = requireNotNull(session.read())
                    assertTrue(runCatching { session.start(row, emptyList(), 0, Int.MAX_VALUE, emptyList(), emptySet(),
                        home, full = true, catalog = catalog, replaceCompleted = first) }.isFailure)
                    assertEquals(first, session.read())
                    assertEquals(1, requestCounts[kind])
                    val freshCatalog = galaxies.observeAll(library).first()
                    session.start(freshCatalog.single { it.id == row.id }, listOf(after.atom), 0, Int.MAX_VALUE,
                        emptyList(), emptySet(), home, full = true, catalog = freshCatalog, replaceCompleted = first)
                    withTimeout(30_000) { while (session.read()?.done != true) delay(40) }
                    assertEquals("no extra unchanged review POST for explicit retention", 1, requestCounts[kind])
                    assertTrue(requireNotNull(session.read()).reused > 0)
                    assertEquals(first, session.readRun(first.run))
                    assertTrue(first.run in session.priorRuns())
                    assertEquals(before, atoms.revision(library, atom.id))
                }
            }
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
