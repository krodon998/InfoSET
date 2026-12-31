package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.net.InetAddress
import java.net.ServerSocket
import java.io.BufferedInputStream
import java.io.DataInputStream
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.*
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class V1252ObservedDateWorkerTest {
    @Test(timeout = 150_000)
    fun observationsOnTwoActualSourceDatesConsolidateWithoutErasingEitherOriginal() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val service = koin.get<MemoryGalaxyService>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded(); val limits = meter.load().limits
        val actor = Assistant(name="Observed date fixture", useGlobalMemory=false, enableMemory=true,
            atomizationEnabled=true, atomizationModelEnabled=true, autoConsolidateMemory=false)
        val library = actor.memoryId
        val quote = "我喜欢薄荷绿书签"
        val messages = listOf(
            UIMessage.user(quote).copy(createdAt = LocalDateTime(2024,7,1,12,0)),
            UIMessage.user(quote).copy(createdAt = LocalDateTime(2024,7,2,12,0)))
        val window = Conversation.ofId(Uuid.random(), assistantId=actor.id).updateCurrentMessages(messages)
        val id = window.id.toString()
        val endpoint = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "observed-date-" + Uuid.random())
        val provider = ProviderSetting.OpenAI(name="Observed date local", models=listOf(model),
            baseUrl="http://127.0.0.1:${endpoint.localPort}/v1", apiKey="synthetic-fixture")
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val posts = java.util.concurrent.atomic.AtomicInteger()
        fun line(input: BufferedInputStream) = buildString {
            while (true) { val c=input.read(); if (c < 0 || c == 10) break; if(c != 13) append(c.toChar()) }
        }
        val server = thread(isDaemon=true) {
            try {
                while (!endpoint.isClosed) endpoint.accept().use { socket ->
                    val input=socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers=generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes=ByteArray(headers.getValue("content-length").toInt()); DataInputStream(input).readFully(bytes)
                    val request=bytes.decodeToString()
                    check("独立原话核查员" !in request)
                    posts.incrementAndGet()
                    val answer=buildJsonObject {
                        put("summary",""); put("quotes",buildJsonArray { repeat(2) { n -> add(buildJsonObject {
                            put("n",n); put("quote",quote); put("interpretation","隐喜欢薄荷绿书签")
                            put("topic","偏好"); put("confidence",.99)
                        }) } })
                    }.toString()
                    val response="""{"id":"fixture","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":100,"completion_tokens":100,"total_tokens":200}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${response.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(response); flush()
                    }
                }
            } catch (e:Throwable) { if(!endpoint.isClosed) failures.add(e) }
        }
        val reviewEndpoint=V1252SevenGalaxyJourneyTest.JourneyServer("none-a","none-b","none-c","none-d")
        var session:GalaxyReviews?=null
        try {
            store.update { it.copy(assistants=it.assistants+actor, assistantId=actor.id, providers=listOf(provider),
                chatModelId=model.id, fastModelId=model.id, memoryModelId=model.id, modelRoutingPolicy=ModelRoutingPolicy()) }
            meter.configure { it.copy(enabled=false,paused=false,prices=emptyMap()) }
            chats.insertConversation(window)
            AtomQueue.save(context,actor,id,AtomCursor())
            AtomQueue.enqueueTracked(context,window.id,true,"",follow=false).await()
            withTimeout(45_000) { while(!AtomQueue.read(context,actor,id).paused) {
                failures.peek()?.let { throw AssertionError(it) }; delay(50)
            } }
            assertEquals(1,posts.get())
            val rows=atoms.getAtoms(library)
            assertEquals(2,rows.size)
            assertTrue(rows.all { it.topic=="偏好" && it.statement=="隐喜欢薄荷绿书签" })
            val sourceDates=requireNotNull(chats.getConversationById(window.id)).currentMessages.associate { it.id.toString() to it.createdAt }
            assertEquals(2,sourceDates.values.toSet().size)
            val before=rows.associate { it.id to atoms.revision(library,it.id) }
            val galaxy=galaxies.create(library,"隔日观察","observed-date-fixture")
            service.assign(library,UniverseActor.Auto(actor.id.toString(),"consolidation"),rows.map { it.id },galaxy.id,reason="fixture")
            store.update { it.copy(providers=listOf(reviewEndpoint.provider),chatModelId=reviewEndpoint.model.id,
                fastModelId=reviewEndpoint.model.id,memoryModelId=reviewEndpoint.model.id) }
            val catalogue=galaxies.observeAll(library).first()
            val review=GalaxyReviews(context,actor.id,library,galaxy.id); session=review
            review.start(catalogue.single { it.id==galaxy.id },rows,0,Int.MAX_VALUE,emptyList(),emptySet(),home,
                full=true,catalog=catalogue,evidence=atoms.ledgerSourceEdges(library))
            withTimeout(65_000) { while(review.read()?.done!=true) {
                reviewEndpoint.failures.peek()?.let { throw AssertionError(it) }; delay(50)
            } }
            assertEquals(1,requireNotNull(review.read()).merged)
            val survivor=rows.map { atoms.revision(library,it.id) }.single { it.atom.state==MemoryAtomState.ACTIVE }
            assertEquals(before.values.flatMap { it.sources }.toSet(),survivor.sources)
            assertEquals(2,survivor.sources.size)
            assertEquals(sourceDates,requireNotNull(chats.getConversationById(window.id)).currentMessages.associate { it.id.toString() to it.createdAt })
        } finally {
            try {
                WorkManager.getInstance(context).cancelUniqueWork("atomize/$id").await()
                AtomQueue.invalidate(context,actor,id)
                session?.let { s -> WorkManager.getInstance(context).cancelUniqueWork(s.name).await()
                    s.read()?.let { p -> s.clear(p.run); home.revoke(DaddyCapability.MEMORY_WRITE,"GALAXY_REVIEW",p.run) } }
                chats.getConversationById(window.id)?.let { chats.deleteConversation(it) }
                atoms.deleteAll(library); galaxies.deleteAll(library); koin.get<MemoryRepository>().deleteFilesOfAssistant(library)
            } finally { endpoint.close(); server.join(1000); reviewEndpoint.close(); meter.configure { limits }; store.update { previous } }
        }
    }
}
