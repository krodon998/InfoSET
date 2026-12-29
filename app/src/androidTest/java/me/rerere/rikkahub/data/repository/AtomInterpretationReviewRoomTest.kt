package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.rememberToasterState
import me.rerere.ui.toast.Toaster
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import android.graphics.Bitmap
import me.rerere.rikkahub.ui.pages.assistant.detail.AtomQueueSettings
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import java.io.File
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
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
import me.rerere.rikkahub.data.runtime.MemoryMeter
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class AtomInterpretationReviewRoomTest {
    @get:Rule val compose = createComposeRule()

    @Test(timeout = 180_000) fun noAutomaticAcceptanceStillPreservesSuggestionAndExplicitRawReview() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val archive = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val service = koin.get<AtomMergeService>()
        val meter = koin.get<MemoryMeter>()
        val previous = settings.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic interpretation queue", useGlobalMemory = false, enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val original = "我把旧书捐给了图书馆"
        val suggestion = "隐将闲置书籍捐给图书馆"
        val message = UIMessage.user(original)
        val originals = listOf(original) + (1..26).map { "我把第${it}册闲置画册放进绿色收纳盒" }
        val suggestions = listOf(suggestion) + (1..26).map {
            if (it == 1) originals[it] else "隐将第${it}册闲置画册收纳到绿色盒中"
        }
        val messages = listOf(message) + originals.drop(1).map { UIMessage.user(it) }
        val window = Conversation.ofId(Uuid.random(), assistantId = actor.id).updateCurrentMessages(messages)
        val id = window.id.toString()
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "interpretation-fixture-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only interpretation fixture", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val semanticCalls = java.util.concurrent.atomic.AtomicInteger()
        fun reply(page: Int) = """{"summary":"","quotes":[${(0..8).joinToString(",") { n ->
            val i = page * 9 + n
            """{"n":$n,"quote":${JsonPrimitive(originals[i])},"interpretation":${JsonPrimitive(suggestions[i])},"topic":"共同经历","confidence":0.99}"""
        }}]}"""
        fun line(input: BufferedInputStream): String = buildString {
            while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) }
        }
        val server = thread(name = "interpretation-loopback", isDaemon = true) {
            while (!listener.isClosed) try {
                listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt())
                    DataInputStream(input).readFully(bytes)
                    val request = bytes.toString(Charsets.UTF_8)
                    val answer = if (request.contains("独立原话核查员")) {
                        semanticCalls.incrementAndGet()
                        val messages = Json.parseToJsonElement(request).jsonObject.getValue("messages").jsonArray
                        val data = Json.parseToJsonElement(messages.last().jsonObject.getValue("content").jsonPrimitive.content).jsonObject
                        buildJsonObject { put("checks", buildJsonArray {
                            data.getValue("checks").jsonArray.forEach { item -> add(buildJsonObject {
                                put("id", item.jsonObject.getValue("id")); put("supported", false)
                                for (key in listOf("subject", "polarity", "time", "conditions", "independent")) put(key, true)
                            }) }
                        }) }.toString()
                    } else {
                        val page = calls.getAndIncrement()
                        check(page in 0..2)
                        reply(page)
                    }
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":500,"completion_tokens":200,"total_tokens":700}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                    }
                }
            } catch (_: java.io.IOException) { break }
        }
        try {
            settings.update { it.copy(providers = listOf(provider), assistants = it.assistants + actor,
                assistantId = actor.id, chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            archive.insertConversation(window)
            AtomQueue.save(context, actor, id, AtomCursor(windowLimit = 9))
            AtomQueue.enqueueTracked(context, window.id, true, "", follow = false).await()
            withTimeout(75_000) { while (!AtomQueue.read(context, actor, id).paused) delay(50) }
            val state = AtomQueue.read(context, actor, id) // independent encrypted snapshot read, not worker object
            assertEquals(27, state.position)
            assertEquals(0, state.acceptedCount)
            assertEquals(27, state.interpretationReviewCount)
            assertEquals(27, state.pending.size)
            assertEquals(3, calls.get()); assertEquals(3, semanticCalls.get())
            assertEquals(0, state.skipped)
            assertTrue(atoms.getAtoms(actor.memoryId).isEmpty())
            val pending = state.pending.first()
            assertTrue(pending.needsInterpretation)
            assertEquals(original, pending.statement)
            assertEquals(suggestion, pending.suggestedInterpretation)
            assertNull(pending.interpretation)
            assertEquals(state.pending.take(24), AtomQueue.verifiedCandidateRows(settings, archive, actor, id, atomReviewPage(state.pending, 0)))
            assertEquals(state.pending.drop(24), AtomQueue.verifiedCandidateRows(settings, archive, actor, id, atomReviewPage(state.pending, 1)))
            assertEquals(originals[8], state.pending[8].statement)
            assertEquals(originals[24], state.pending[24].statement)
            assertTrue(state.pending[1].needsInterpretation)
            assertEquals(originals[1], state.pending[1].suggestedInterpretation)
            val writing = pending.copy(needsInterpretation = false, interpretation = null) // explicit raw retention
            val ready = state.copy(pending = state.pending.drop(1), writing = listOf(writing), batchKey = "review/$id/raw-fixture")
            for (changed in listOf(message.copy(parts = listOf(UIMessagePart.Text("我没有捐书"))),
                message.copy(hiddenSegments = setOf("synthetic-hidden")))) {
                archive.updateConversation(window.updateCurrentMessages(listOf(changed) + messages.drop(1)))
                assertTrue(AtomQueue.verifiedCandidateRows(settings, archive, actor, id, listOf(pending)).isEmpty())
                assertTrue(runCatching { AtomQueue.finish(context, actor, id, ready, archive, service, settings) }.isFailure)
                assertTrue(atoms.getAtoms(actor.memoryId).isEmpty())
            }
            archive.updateConversation(window)
            AtomQueue.save(context, actor, id, ready)
            val accepted = AtomQueue.finish(context, actor, id, ready, archive, service, settings)
            assertEquals(26, accepted.pending.size)
            assertTrue(accepted.writing.isEmpty())
            assertEquals(3, calls.get()); assertEquals(3, semanticCalls.get())
            assertEquals(1, accepted.receipts.size)
            val atom = atoms.getAtoms(actor.memoryId).single()
            assertEquals(original, atom.statement)
            assertTrue(atom.sourceExcerpt.orEmpty().contains(original))
            assertFalse(atom.statement.contains(suggestion))
            // Now exercise the production factory screen using the remaining encrypted queue.
            val uiSettings = settings.awaitLoaded()
            compose.setContent { InfosetVisualTheme(night = true) {
                val toastState = rememberToasterState()
                CompositionLocalProvider(LocalToaster provides toastState) {
                    Box(Modifier.fillMaxSize()) {
                        AtomQueueSettings(actor, "windows", {}, uiSettings, {})
                        Toaster(state = toastState, modifier = Modifier.align(Alignment.TopCenter))
                    }
                }
            } }
            compose.waitUntil(15_000) {
                compose.onAllNodesWithTag("memory.atom.window/$id").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("memory.atom.window/$id").performClick()
            compose.onNodeWithText("待审 26  ›", useUnmergedTree = true).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("memory.candidate.select/0").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("全选").assertIsDisplayed()
            compose.onNodeWithTag("memory.candidate.select/0").performClick()
            compose.onNodeWithText("提交本页 1 条").assertIsEnabled()
            compose.onNodeWithTag("memory.candidate.select-all").performClick()
            compose.onNodeWithText("取消全选").assertIsDisplayed()
            compose.onNodeWithText("提交本页 24 条").assertIsEnabled()
            val frames = File(context.cacheDir, "v1253-drift-factory")
            check(frames.exists() || frames.mkdirs())
            File(frames, "factory-selected.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            compose.onNodeWithTag("memory.candidate.select-all").performClick()
            compose.onNodeWithText("全选").assertIsDisplayed()
            compose.onNodeWithText("提交本页 0 条").assertIsNotEnabled()
            compose.onNodeWithTag("memory.candidate.reject/0").performScrollTo().performClick()
            compose.waitUntil(10_000) { runBlocking { AtomQueue.read(context, actor, id).pending.size == 25 } }
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("memory.candidate.edit/0").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("memory.candidate.edit/0").performScrollTo().performClick()
            compose.onNodeWithText("保留编辑").performClick()
            compose.onNodeWithText("提交本页 1 条").assertIsEnabled()
            compose.onNodeWithTag("memory.candidate.submit").performClick()
            compose.waitUntil(15_000) { runBlocking { AtomQueue.read(context, actor, id).pending.size == 24 && AtomQueue.read(context, actor, id).writing.isEmpty() } }
            val reopened = AtomQueue.read(context, actor, id)
            assertEquals(24, reopened.pending.size)
            assertEquals(1, reopened.skipped)
            assertEquals(2, reopened.receipts.size)
            assertTrue(reopened.writing.isEmpty())
            assertEquals(2, atoms.getAtoms(actor.memoryId).size)
            assertEquals(3, calls.get()); assertEquals(3, semanticCalls.get())

        } finally {
            try {
                WorkManager.getInstance(context).cancelUniqueWork("atomize/$id").await()
                AtomQueue.invalidate(context, actor, id)
                archive.getConversationById(window.id)?.let { archive.deleteConversation(it) }
                atoms.deleteAll(actor.memoryId)
            } finally { listener.close(); server.join(1_000); meter.configure { previousLimits }; settings.update { previous } }
        }
    }
}
