package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import java.io.BufferedInputStream
import java.io.DataInputStream
import me.rerere.rikkahub.data.runtime.MemoryMeter
import me.rerere.rikkahub.data.ai.MemoryWorkLane
import me.rerere.rikkahub.data.ai.MemoryLaneProgress
import me.rerere.rikkahub.data.ai.MemoryLaneReporter
import kotlinx.coroutines.withContext
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.MemoryConsolidator
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V1252DriftOriginalDisclosureTest {
    @Test(timeout = 60_000)
    fun manualDriftNeverSendsStaleTextFromHiddenEditedOrUnverifiedManualSources() = runBlocking<Unit> {
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val conversations = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val db = koin.get<AppDatabase>()
        val old = settings.awaitLoaded()
        val actor = Assistant(name = "漂流原话回归", useGlobalMemory = false, enableMemory = true, atomizationEnabled = true,
            atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val requests = AtomicInteger()
        val reader = thread(isDaemon = true) {
            try { while (!listener.isClosed) listener.accept().use { requests.incrementAndGet() } }
            catch (_: java.net.SocketException) {}
        }
        val model = Model(modelId = "drift-local-only")
        val provider = ProviderSetting.OpenAI(name = "loopback only", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val hidden = UIMessage.user("这是一条仅供测试的旧蓝色围巾").copy(hiddenSegments = setOf("fixture-hidden"))
        val edited = UIMessage.user("现在这个内容已完全替换")
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id)
            .copy(title = "漂流原话验证").updateCurrentMessages(listOf(hidden, edited))
        val inputs = listOf(hidden to "这是一条仅供测试的旧蓝色围巾", edited to "旧文字是虚构的纸书书签")
        val ids = mutableSetOf<String>()
        try {
            settings.update { it.copy(assistants = it.assistants + actor, providers = listOf(provider),
                chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy()) }
            conversations.insertConversation(window)
            for ((line, original) in inputs) {
                val ref = AtomicMemoryRepository.chatSourceRef(window.id.toString(), line.id.toString())
                val id = UUID.randomUUID().toString()
                val atom = MemoryAtom(id, library, original, sourceKind = "CHAT", sourceRef = ref,
                    sourceExcerpt = "隐：「$original」", createdAt = 5, updatedAt = 5)
                atoms.insertRevision(AtomRevision(atom, setOf("CHAT" to ref))); ids += id
            }
            // Neither a MANUAL self-edge nor supplementary MANUAL provenance
            // proves user creation. No corresponding local create audit receipt.
            val manualId = UUID.randomUUID().toString()
            val manual = MemoryAtom(manualId, library, "合成未验证手写原子", sourceKind = "MANUAL",
                sourceRef = manualId, createdAt = 5, updatedAt = 5)
            atoms.insertRevision(AtomRevision(manual, setOf("MANUAL" to manualId)))
            ids += manualId
            val mixedId = UUID.randomUUID().toString()
            val mixed = MemoryAtom(mixedId, library, "合成混合来源原子", sourceKind = "MANUAL",
                sourceRef = mixedId, createdAt = 5, updatedAt = 5)
            atoms.insertRevision(AtomRevision(mixed, setOf("MANUAL" to mixedId, "MANUAL" to manualId)))
            ids += mixedId
            val run = requireNotNull(koin.get<MemoryConsolidator>().organizeDrifters(library, actor.id))
            assertEquals(0, requests.get())
            assertEquals(0, run.reviewedDrifters)
            assertEquals(0, run.placedDrifters)
            assertTrue(run.error.orEmpty().contains("4"))
            assertTrue(ids.all { db.memoryGalaxyDao().getMembershipsForAtom(it).isEmpty() })
        } finally {
            listener.close(); reader.join(1_000)
            try { conversations.getConversationById(window.id)?.let { conversations.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { settings.update { old } }
        }
    }
    @Test(timeout = 120_000)
    fun manual320DriftersStopsAtMissingReceiptsAndOnlyExplicitRetryContinues() = runBlocking<Unit> {
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val db = koin.get<AppDatabase>()
        val meter = koin.get<MemoryMeter>()
        val old = settings.awaitLoaded()
        val limits = meter.load().limits
        val actor = Assistant(name = "合成漂流回归", useGlobalMemory = false, enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val requests = AtomicInteger()
        val fixtureFailure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val assigned = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        val target = java.util.concurrent.atomic.AtomicReference<String>("")
        val model = Model(modelId = "drift-no-result-fixture")
        val provider = ProviderSetting.OpenAI(name = "loopback only", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val reader = thread(isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt())
                    DataInputStream(input).readFully(bytes)
                    val call = requests.incrementAndGet()
                    val request = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
                    val message = if (call == 2) {
                        val content = request.getValue("messages").jsonArray.last().jsonObject.getValue("content")
                        val prompt = when (content) {
                            is JsonPrimitive -> content.content
                            is JsonArray -> content.mapNotNull { (it as? JsonObject)?.get("text") as? JsonPrimitive }.joinToString("\n") { it.content }
                            else -> error("Unexpected synthetic prompt structure")
                        }
                        val ids = Regex("""(?m)^([a-f0-9-]{36}) galaxy=""").findAll(prompt).map { it.groupValues[1] }.toList()
                        require(ids.isNotEmpty())
                        assigned.set(ids)
                        val args = buildJsonObject {
                            put("atom_ids", JsonArray(ids.map(::JsonPrimitive)))
                            put("galaxy_ids", JsonArray(listOf(JsonPrimitive(target.get()))))
                            put("mode", "add")
                        }
                        buildJsonObject {
                            put("role", "assistant")
                            put("tool_calls", buildJsonArray { add(buildJsonObject {
                                put("id", "fixture-assign"); put("type", "function")
                                put("function", buildJsonObject {
                                    put("name", "memory_galaxy_assign"); put("arguments", args.toString())
                                })
                            }) })
                        }
                    } else buildJsonObject { put("role", "assistant"); put("content", "没有可核验的归类结论。") }
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":$message,"finish_reason":"${if (call == 2) "tool_calls" else "stop"}"}],"usage":{"prompt_tokens":500,"completion_tokens":20,"total_tokens":520}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(body); flush()
                    }
                }
            } catch (e: Exception) {
                if (!listener.isClosed) fixtureFailure.compareAndSet(null, e)
                break
            }
        }
        val ids = (1..320).map { UUID.randomUUID().toString() }
        try {
            settings.update { it.copy(assistants = it.assistants + actor, providers = listOf(provider),
                assistantId = actor.id, chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = me.rerere.ai.core.ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap(), roundId = null) }
            target.set(galaxies.create(library, "合成观测目录", "仅用于测试").id)
            ids.forEachIndexed { index, id ->
                atoms.insertRevision(AtomRevision(MemoryAtom(id, library, "观测笔记第 $index 项",
                    createdAt = index.toLong() + 1, updatedAt = index.toLong() + 1), emptySet()))
            }
            var tick: MemoryLaneProgress? = null
            suspend fun run() = withContext(MemoryLaneReporter { tick = it }) {
                requireNotNull(koin.get<MemoryConsolidator>().organizeDrifters(library, actor.id))
            }
            val blocked = run()
            fixtureFailure.get()?.let { throw AssertionError("Synthetic loopback fixture failed", it) }
            assertEquals(1, requests.get())
            assertEquals(0, blocked.reviewedDrifters)
            assertEquals(0, blocked.placedDrifters)
            assertTrue(blocked.error.orEmpty().contains("模型已响应"))
            assertEquals(MemoryWorkLane.DRIFT, tick?.lane)
            assertEquals(0, tick?.completed)
            assertEquals(320, tick?.atoms)
            val retried = run()
            fixtureFailure.get()?.let { throw AssertionError("Synthetic loopback fixture failed", it) }
            assertEquals(3, requests.get()) // one assignment then exactly one missing-receipt page
            assertTrue(assigned.get().isNotEmpty())
            assertEquals(assigned.get().size, retried.placedDrifters)
            assertEquals(assigned.get().size, retried.reviewedDrifters)
            assertEquals(assigned.get().toSet(), db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).map { it.atomId }.toSet())
            assertTrue(retried.error.orEmpty().contains("模型已响应"))
            assertEquals(1, tick?.completed)
        } finally {
            listener.close(); reader.join(1_000)
            try { atoms.deleteAll(library); galaxies.deleteAll(library) }
            finally { meter.configure { limits }; settings.update { old } }
        }
    }

}
