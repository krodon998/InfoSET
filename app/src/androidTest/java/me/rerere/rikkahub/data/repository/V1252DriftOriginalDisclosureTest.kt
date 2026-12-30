package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.graphics.asAndroidBitmap
import android.graphics.Bitmap
import java.io.File
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import me.rerere.rikkahub.ui.context.LocalToaster
import me.rerere.ui.toast.rememberToasterState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import me.rerere.rikkahub.ui.pages.assistant.detail.ArchiveActions
import me.rerere.rikkahub.ui.pages.assistant.detail.AtomWorkspace
import me.rerere.rikkahub.ui.pages.software.visual.InfosetVisualTheme
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.ai.MemoryConsolidationStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Rule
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
    @get:Rule val compose = createComposeRule()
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
    @Test(timeout = 240_000)
    fun manual323DriftersStopsAtMissingReceiptsAndOnlyExplicitRetryContinues() = run323Fixture(false)

    @Test(timeout = 360_000)
    fun manual323DriftersCompact4096RecoveryIsBoundedAndResumable() = run323Fixture(true)
    @Test(timeout = 360_000)
    fun manual80DriftersProviderDefaultNoArtificialLimitAdaptsTwiceAndCompletes() = run323Fixture(true, 80, true)

    private fun run323Fixture(compactRecovery: Boolean, total: Int = 323, openOutput: Boolean = false) = runBlocking<Unit> {
        val koin = GlobalContext.get()
        val settings = koin.get<SettingsStore>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val db = koin.get<AppDatabase>()
        val meter = koin.get<MemoryMeter>()
        val old = settings.awaitLoaded()
        val initialSpending = meter.load()
        val limits = initialSpending.limits
        val initialCharges = initialSpending.charges.mapTo(hashSetOf()) { it.id }
        val actor = Assistant(name = "合成漂流回归", useGlobalMemory = false, enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val requests = AtomicInteger()
        val fixtureFailure = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val assigned = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        val target = java.util.concurrent.atomic.AtomicReference<String>("")
        val successful = java.util.concurrent.atomic.AtomicReference<List<String>>(emptyList())
        val attemptSizes = java.util.concurrent.atomic.AtomicReference<List<Int>>(emptyList())
        val keepOnResume = AtomicInteger(3)
        val lengthSizes = java.util.concurrent.atomic.AtomicReference<List<Int>>(emptyList())
        val repeatCutoffUntilSingleton = java.util.concurrent.atomic.AtomicBoolean(!openOutput && compactRecovery)
        val model = if (compactRecovery) Model(modelId = "drift-compact-4096-fixture", contextLength = 64_000,
            maxOutputTokens = if (openOutput) null else 4096, abilities = listOf(me.rerere.ai.provider.ModelAbility.TOOL))
            else Model(modelId = "drift-no-result-fixture", contextLength = 64_000, maxOutputTokens = 4096) // Real declared bound for the multi-page stop/resume fixture, not an app-wide default.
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
                    var lengthCutoff = false
                    val message = if (compactRecovery) {
                        val content = request.getValue("messages").jsonArray.last().jsonObject.getValue("content")
                        val prompt = when (content) {
                            is JsonPrimitive -> content.content
                            is JsonArray -> content.mapNotNull { (it as? JsonObject)?.get("text") as? JsonPrimitive }.joinToString("\n") { it.content }
                            else -> error("Unexpected synthetic prompt structure")
                        }
                        if (openOutput) require("max_tokens" !in request)
                        else require(request["max_tokens"]?.jsonPrimitive?.int == 4096)
                        require((request["tools"] as? JsonArray)?.isNotEmpty() != true)
                        require(prompt.contains("不复述原文"))
                        val rows = Regex("""(?m)^([a-f0-9-]{36}) galaxy=[^\n]*? n=(\d+) """).findAll(prompt)
                            .map { it.groupValues[1] to it.groupValues[2].toInt() }.toList()
                        require(rows.isNotEmpty() && rows.map { it.second } == (1..rows.size).toList())
                        val galaxy = Regex("""(?m)^g=(\d+) ${Regex.escape(target.get())} """).find(prompt)
                            ?.groupValues?.get(1)?.toInt() ?: error("Target ordinal missing")
                        attemptSizes.set(attemptSizes.get() + rows.size)
                        lengthCutoff = call == 1 || if (openOutput) call == 3 else call >= 3 && repeatCutoffUntilSingleton.get()
                        if (lengthCutoff) {
                            lengthSizes.set(lengthSizes.get() + rows.size)
                            if (!openOutput && call >= 3 && rows.size == 1) repeatCutoffUntilSingleton.set(false)
                        }
                        buildJsonObject {
                            put("role", "assistant")
                            if (lengthCutoff) put("content", """{"a":[[1,$galaxy]""")
                            else {
                                val codes = rows.map { (id, n) ->
                                    val retain = if (call >= 4) keepOnResume.getAndDecrement() else 0
                                    val code = if (retain in 1..3) 1 - retain else galaxy
                                    successful.set(successful.get() + id)
                                    if (code > 0) assigned.set(assigned.get() + id)
                                    JsonArray(listOf(JsonPrimitive(n), JsonPrimitive(code)))
                                }
                                put("content", buildJsonObject { put("a", JsonArray(codes)) }.toString())
                            }
                        }
                    } else if (call in setOf(2, 4)) {
                        val content = request.getValue("messages").jsonArray.last().jsonObject.getValue("content")
                        val prompt = when (content) {
                            is JsonPrimitive -> content.content
                            is JsonArray -> content.mapNotNull { (it as? JsonObject)?.get("text") as? JsonPrimitive }.joinToString("\n") { it.content }
                            else -> error("Unexpected synthetic prompt structure")
                        }
                        val ids = Regex("""(?m)^([a-f0-9-]{36}) galaxy=""").findAll(prompt).map { it.groupValues[1] }.toList()
                        require(ids.isNotEmpty())
                        require(ids.size < total) { "The bounded stop/resume fixture needs multiple actual pages" }
                        val selected = if (call == 2) ids.take(maxOf(1, ids.size / 2)) else ids
                        assigned.set(assigned.get() + selected)
                        val args = buildJsonObject {
                            put("atom_ids", JsonArray(selected.map(::JsonPrimitive)))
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
                            })
                                if (call == 2) add(buildJsonObject {
                                    put("id", "bad-sibling"); put("type", "function")
                                    put("function", buildJsonObject {
                                        put("name", "memory_galaxy_assign"); put("arguments", "{")
                                    })
                                })
                            })
                        }
                    } else buildJsonObject {
                        put("role", "assistant")
                        when (call) {
                            1 -> put("refusal", "synthetic refusal")
                            3 -> put("content", "{")
                            else -> put("content", "")
                        }
                    }
                    val finish = if (compactRecovery) { if (lengthCutoff) "length" else "stop" }
                        else when (call) { 2, 4 -> "tool_calls"; 3 -> "length"; else -> "stop" }
                    val completion = when {
                        compactRecovery && lengthCutoff -> 4096
                        !compactRecovery && call == 3 -> 0 // contradictory/unknown output receipt: must stop, never adapt
                        else -> 20
                    }
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":$message,"finish_reason":"$finish"}],"usage":{"prompt_tokens":500,"completion_tokens":$completion,"total_tokens":${500 + completion}}}""".toByteArray()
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
        val ids = (1..total).map { UUID.randomUUID().toString() }
        try {
            settings.update { it.copy(assistants = it.assistants + actor, providers = listOf(provider),
                assistantId = actor.id, chatModelId = model.id, fastModelId = model.id, memoryModelId = model.id,
                modelRoutingPolicy = ModelRoutingPolicy(), memoryModelReasoningLevel = me.rerere.ai.core.ReasoningLevel.OFF) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap(), roundId = null) }
            target.set(galaxies.create(library, "合成观测目录", "仅用于测试").id)
            ids.forEachIndexed { index, id ->
                atoms.insertRevision(AtomRevision(MemoryAtom(id, library, "观测笔记第 $index 项" +
                    (if (compactRecovery && !openOutput) " 远处光斑和云层，仪器读数以当天日志为准。".repeat(index % 27) else ""),
                    createdAt = index.toLong() + 1, updatedAt = index.toLong() + 1), emptySet()))
            }
            val scheduler = koin.get<MemoryConsolidationScheduler>()
            val fixtureAtoms = atoms.getAtoms(library)
            var tick: MemoryLaneProgress? = null
            var firstRun = true
            val archiveHeader = ArchiveActions()
            compose.setContent {
                InfosetVisualTheme(night = true) {
                    val toastState = rememberToasterState()
                    CompositionLocalProvider(LocalToaster provides toastState) {
                    val current by scheduler.statusOf(library).collectAsState(initial = MemoryConsolidationStatus())
                    val directory by galaxies.observe(library).collectAsState(initial = emptyList())
                    val header = archiveHeader
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                        if (header.selectedCount > 0) header.selectionActions?.invoke()
                        AtomWorkspace(header, library, fixtureAtoms, directory, null, "drifting",
                            true, current.running, actor.id.toString(), current,
                            classify = { scheduler.organize(library, driftOnly = true, selectedAtoms = it, requestedBy = actor.id) },
                            onDecide = {})
                    }
                    }
                }
            }
            suspend fun run(): me.rerere.rikkahub.data.ai.MemoryConsolidationRun {
                val previous = scheduler.statusOf(library).first().lastRun
                if (firstRun || compactRecovery) {
                    // Actual 原子档案 → 漂流星 control, select all and explicitly
                    // choose full scope instead of the dialog's bounded default.
                    fun click(tag: String) {
                        compose.waitUntil(15_000) {
                            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size == 1
                        }
                        // Invoke the actual accessible click action, not coordinates in
                        // the test harness's scrollable viewport or a model callback.
                        compose.onNodeWithTag(tag).assertIsDisplayed().assertIsEnabled()
                            .performSemanticsAction(SemanticsActions.OnClick) { it() }
                        compose.waitForIdle()
                    }
                    val expected = if (firstRun) total else ids.size - db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).size
                    click("memory.atom.select-all")
                    compose.runOnIdle {
                        assertEquals("full selection must be visible in archive", expected, archiveHeader.selectedCount)
                    }
                    click("memory.atom.action.归类")
                    if (expected > 16) click("memory.drift.scope.${Int.MAX_VALUE}")
                    compose.onNodeWithTag("memory.atom.action.scope").assertTextEquals("归类 · $expected 颗星")
                    click("memory.atom.confirm-action")
                    firstRun = false
                } else {
                    val remaining = ids.toSet() - db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).map { it.atomId }.toSet()
                    scheduler.organize(library, driftOnly = true, selectedAtoms = remaining, requestedBy = actor.id)
                }
                val done = withTimeout(if (compactRecovery) 180_000 else 60_000) { scheduler.statusOf(library).first { !it.running && it.lastRun != null && it.lastRun != previous } }
                tick = done.lastDrift
                return requireNotNull(done.lastRun)
            }
            fun captureDriftEvidence(name: String, expected: String, confirmed: Int, placed: Int) {
                val diagnostic = hasTestTag("memory.drift.stop-reason") and hasText(expected, substring = true)
                val count = hasTestTag("memory.drift.confirmed-count") and hasText("已确认 $confirmed 颗 · 实际归类 $placed 颗")
                compose.waitUntil(15_000) {
                    compose.onAllNodes(diagnostic).fetchSemanticsNodes().size == 1 &&
                        compose.onAllNodes(count).fetchSemanticsNodes().size == 1
                }
                compose.onNode(count).assertIsDisplayed()
                compose.onNode(diagnostic).assertIsDisplayed()
                val cache = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
                val output = File(cache, "v1253-drift-factory/$name.png")
                output.parentFile!!.mkdirs()
                output.outputStream().use {
                    check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            if (compactRecovery) {
                if (openOutput) {
                    val complete = run()
                    fixtureFailure.get()?.let { throw AssertionError("Synthetic loopback fixture failed", it) }
                    assertNull(complete.error)
                    assertEquals(total, complete.reviewedDrifters)
                    assertEquals(total - 3, complete.placedDrifters)
                    assertEquals(ids.toSet(), successful.get().toSet())
                    assertEquals(total, successful.get().size)
                    assertEquals(2, lengthSizes.get().size)
                    assertTrue(attemptSizes.get()[1] <= attemptSizes.get()[0] / 2)
                    assertTrue(attemptSizes.get()[3] <= attemptSizes.get()[2] / 2)
                    val charges = meter.load().charges.filter { it.id !in initialCharges }
                    assertEquals(requests.get(), charges.size)
                    assertEquals(2, charges.count { it.output == 4096 })
                    assertEquals(total, atoms.getAtoms(library).size)
                    assertEquals(assigned.get().toSet(), db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).map { it.atomId }.toSet())
                    val count = hasTestTag("memory.drift.confirmed-count") and
                        hasText("已确认 $total 颗 · 实际归类 ${total - 3} 颗")
                    compose.waitUntil(15_000) { compose.onAllNodes(count).fetchSemanticsNodes().size == 1 }
                    compose.onNode(count).assertIsDisplayed()
                    compose.onNodeWithTag("memory.drift.stop-reason").assertDoesNotExist()
                    val output = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
                        "v1253-drift-factory/drift-uncapped-80.png")
                    output.parentFile!!.mkdirs()
                    output.outputStream().use {
                        check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                    return@runBlocking
                }
                val partial = run()
                fixtureFailure.get()?.let { throw AssertionError("Synthetic loopback fixture failed", it) }
                assertTrue("multiple confirmed shrinking steps before singleton stop", requests.get() >= 4)
                assertTrue(lengthSizes.get().size >= 2)
                assertEquals(1, lengthSizes.get().last())
                assertTrue(lengthSizes.get().drop(1).zipWithNext().all { (a,b) -> b < a })
                assertTrue(attemptSizes.get()[0] > 1)
                assertTrue(attemptSizes.get()[1] <= attemptSizes.get()[0] / 2)
                assertEquals(assigned.get().size, partial.placedDrifters)
                assertEquals(assigned.get().size, partial.reviewedDrifters)
                assertTrue(partial.reviewedDrifters > 0)
                assertTrue(partial.error.orEmpty().contains("单颗仍达到输出上限"))
                assertTrue((tick?.completed ?: 0) >= 1)
                val firstPlaced = assigned.get().toSet()
                assertEquals(firstPlaced, db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).map { it.atomId }.toSet())
                captureDriftEvidence("drift-length-recovery", "单颗仍达到输出上限", partial.reviewedDrifters, partial.placedDrifters)

                val resumed = run()
                fixtureFailure.get()?.let { throw AssertionError("Synthetic loopback fixture failed", it) }
                assertNull(resumed.error)
                assertEquals(323 - firstPlaced.size, resumed.reviewedDrifters)
                assertEquals(320 - firstPlaced.size, resumed.placedDrifters)
                assertEquals(323, successful.get().size)
                assertEquals(ids.toSet(), successful.get().toSet())
                assertEquals(320, assigned.get().size)
                assertEquals(assigned.get().toSet(), db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).map { it.atomId }.toSet())
                assertEquals(323, atoms.getAtoms(library).size)
                val count = hasTestTag("memory.drift.confirmed-count") and
                    hasText("已确认 ${resumed.reviewedDrifters} 颗 · 实际归类 ${resumed.placedDrifters} 颗")
                compose.waitUntil(15_000) { compose.onAllNodes(count).fetchSemanticsNodes().size == 1 }
                compose.onNode(count).assertIsDisplayed()
                compose.onNodeWithTag("memory.drift.stop-reason").assertDoesNotExist()
                val output = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
                    "v1253-drift-factory/drift-compact-complete.png")
                output.parentFile!!.mkdirs()
                output.outputStream().use {
                    check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                val receipts = meter.load().charges.filter { it.id !in initialCharges }
                assertEquals(requests.get(), receipts.size)
                assertEquals(lengthSizes.get().size, receipts.count { it.output == 4096 })
                assertTrue(receipts.all { it.input == 500 && it.responseCompleted == true })
                assertTrue(receipts.none { it.status == "请求中" })
                println("compact fixture requests=${requests.get()} sizes=${attemptSizes.get()} reviewed=323 placed=320 retained=3")
                return@runBlocking
            }
            val blocked = run()
            compose.waitForIdle()
            compose.onNodeWithTag("memory.drift.stop-reason").assertExists()
            compose.onNodeWithTag("memory.drift.confirmed-count").assertExists()
            fixtureFailure.get()?.let { throw AssertionError("Synthetic loopback fixture failed", it) }
            assertEquals(1, requests.get())
            assertEquals(0, blocked.reviewedDrifters)
            assertEquals(0, blocked.placedDrifters)
            assertTrue(blocked.error.orEmpty().contains("明确拒绝"))
            assertEquals(MemoryWorkLane.DRIFT, tick?.lane)
            assertEquals(0, tick?.completed)
            assertEquals(323, tick?.atoms)
            captureDriftEvidence("drift-refused", "明确拒绝", 0, 0)
            val mixed = run()
            fixtureFailure.get()?.let { throw AssertionError("Synthetic loopback fixture failed", it) }
            assertEquals(2, requests.get())
            assertTrue(assigned.get().isNotEmpty())
            val partial = assigned.get().toSet()
            assertEquals(partial.size, mixed.placedDrifters)
            assertEquals(partial.size, mixed.reviewedDrifters)
            assertTrue(mixed.error.orEmpty().contains("格式无效"))
            assertEquals(0, tick?.completed)
            assertEquals(partial, db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).map { it.atomId }.toSet())
            captureDriftEvidence("drift-partial", "格式无效", mixed.reviewedDrifters, mixed.placedDrifters)
            val truncated = run()
            assertEquals("length status without a positive output receipt must not retry", 3, requests.get())
            assertEquals(0, truncated.reviewedDrifters)
            assertEquals(0, truncated.placedDrifters)
            assertTrue(truncated.error.orEmpty().contains("长度上限"))
            assertEquals(partial, db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).map { it.atomId }.toSet())
            captureDriftEvidence("drift-truncated", "长度上限", 0, 0)
            val retried = run()
            fixtureFailure.get()?.let { throw AssertionError("Synthetic loopback fixture failed", it) }
            assertEquals(5, requests.get()) // one successful page then exactly one empty response
            assertEquals(assigned.get().size - partial.size, retried.placedDrifters)
            assertEquals(assigned.get().size - partial.size, retried.reviewedDrifters)
            assertEquals(assigned.get().toSet(), db.memoryGalaxyDao().getMembershipsForGalaxy(target.get()).map { it.atomId }.toSet())
            assertTrue(retried.error.orEmpty().contains("空内容"))
            assertEquals(1, tick?.completed)
            captureDriftEvidence("drift-empty", "空内容", retried.reviewedDrifters, retried.placedDrifters)
            val receipts = meter.load().charges.filter { it.id !in initialCharges }
            assertEquals(5, receipts.size)
            assertTrue(receipts.all { it.input == 500 && it.responseCompleted == true })
            assertEquals(1, receipts.count { it.output == 0 })
            assertEquals(4, receipts.count { it.output == 20 })
            assertTrue(receipts.none { it.status == "请求中" })
        } finally {
            listener.close(); reader.join(1_000)
            try { atoms.deleteAll(library); galaxies.deleteAll(library) }
            finally { meter.configure { limits }; settings.update { old } }
        }
    }

}
