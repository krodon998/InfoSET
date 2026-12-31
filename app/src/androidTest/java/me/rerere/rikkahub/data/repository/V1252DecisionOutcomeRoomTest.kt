package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.MemoryConsolidator
import me.rerere.rikkahub.data.ai.MemoryStepObservation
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

@RunWith(AndroidJUnit4::class)
class V1252DecisionOutcomeRoomTest {
    @Test(timeout = 90_000)
    fun unchangedDecisionResultCountDoesNotImplyAWriteOrRequest() = runBlocking {
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val records = koin.get<MemoryRepository>()
        val worker = koin.get<MemoryConsolidator>()
        val meter = koin.get<MemoryMeter>()
        val old = settings.awaitLoaded()
        val oldLimits = meter.load().limits
        val owner = Assistant(name = "Synthetic decision outcome", enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = owner.memoryId
        val message = UIMessage.user("我喜欢纸质星图")
        val window = Conversation.ofId(Uuid.random(), assistantId = owner.id).updateCurrentMessages(listOf(message))
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "outcome-fixture-${UUID.randomUUID()}")
        val provider = ProviderSetting.OpenAI(name = "local-only outcome fixture", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic")
        val posts = AtomicInteger()
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    DataInputStream(input).readFully(ByteArray(headers.getValue("content-length").toInt()))
                    posts.incrementAndGet()
                    val raw = """{"keep":[0]}"""
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(raw)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"completion_tokens":20,"total_tokens":120}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body); flush()
                    }
                }
            } catch (_: java.io.IOException) { break }
        }
        try {
            settings.update { it.copy(assistants = it.assistants + owner, assistantId = owner.id,
                providers = listOf(provider), memoryModelId = model.id, chatModelId = model.id, fastModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            archive.insertConversation(window)
            val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), message.id.toString())
            val atom = MemoryAtom(UUID.randomUUID().toString(), library, message.toText(), sourceKind = "CHAT",
                sourceRef = ref, sourceExcerpt = message.toText(), createdAt = 1, updatedAt = 1)
            atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref)))
            val galaxy = galaxies.create(library, "星图", "outcome test")
            assertTrue(galaxies.addAtomToGalaxy(atom.id, galaxy.id, "synthetic"))
            val first = MemoryStepObservation()
            val count = withContext(first) { worker.publishLedger(library, owner.id, null, true) }
            assertEquals(1, count)
            assertTrue(posts.get() > 0)
            assertTrue(first.completedLabel("记忆决策", count).contains("份文件已变更"))
            assertTrue(first.completedLabel("记忆决策", count).contains("本次模型回执"))
            val fileVersions = records.getFiles(library).associate { it.path to it.version }
            val requests = posts.get()
            val second = MemoryStepObservation()
            val reused = withContext(second) { worker.publishLedger(library, owner.id, null, true) }
            assertEquals(count, reused)
            assertEquals(requests, posts.get())
            assertEquals(fileVersions, records.getFiles(library).associate { it.path to it.version })
            assertEquals("记忆决策 · 当前保留 1 条 · 本次未调用模型 · 文件未变", second.completedLabel("记忆决策", reused))
        } finally {
            listener.close(); server.join(1000)
            try {
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { meter.configure { oldLimits }; settings.update { old } }
        }
    }
}
