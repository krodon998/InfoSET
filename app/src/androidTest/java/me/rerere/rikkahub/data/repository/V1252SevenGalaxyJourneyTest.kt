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
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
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
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.MEMORY_DECISION_PATH
import me.rerere.rikkahub.data.ai.MEMORY_TOTAL_PATH
import me.rerere.rikkahub.data.ai.MemoryConsolidationScheduler
import me.rerere.rikkahub.data.ai.MemoryStepObservation
import me.rerere.rikkahub.data.ai.LedgerReadObservation
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.data.ai.parseLedger
import me.rerere.rikkahub.data.datastore.ModelRoutingPolicy
import me.rerere.rikkahub.data.datastore.SettingsStore
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.runtime.MemoryMeter
import me.rerere.rikkahub.data.runtime.reviewChargeKey
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

/** Seven independently authorized real scoped reviews (546 memberships, one
 * shared atom), actual HTTP and worker/ledger/decision paths. Entirely synthetic. */
@RunWith(AndroidJUnit4::class)
class V1252SevenGalaxyJourneyTest {
    @Test(timeout = 480_000)
    fun sevenScopedGalaxiesReviewPublishAndOfferCrossCandidatesWithRealHttpAndSharedMembership() = runBlocking {
        val started = android.os.SystemClock.elapsedRealtime()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val records = koin.get<MemoryRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val scheduler = koin.get<MemoryConsolidationScheduler>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic seven galaxy claimant", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true,
            autoConsolidateMemory = false)
        val library = actor.memoryId
        val names = listOf("甲", "乙", "丙", "丁", "戊", "己", "庚").map { "合成星系$it" }
        val server = JourneyServer(names[0], names[3], names[1], names[2])
        val windows = mutableListOf<Conversation>()
        val sessions = linkedMapOf<Int, GalaxyReviews>()
        val groups = linkedMapOf<Int, List<MemoryAtom>>()
        val firstReports = linkedMapOf<Int, ReviewProgress>()
        val evidenceFile = File(context.cacheDir, "v1252-seven-galaxy-journey.json").also { it.delete() }
        suspend fun waitFor(timeout: Long = 300_000, ready: () -> Boolean) {
            withTimeout(timeout) {
                while (!ready()) {
                    server.failures.peek()?.let { throw AssertionError("Local fixture provider failed", it) }
                    sessions.values.forEach { session ->
                        session.read()?.takeIf { it.paused && it.failure.isNotBlank() }?.let {
                            throw AssertionError("Unexpected review pause in ${session.source}: ${it.failure}")
                        }
                    }
                    delay(60)
                }
            }
        }
        val count = 78
        data class PreparedJourney(val catalogueRows: List<MemoryGalaxy>, val allBefore: List<MemoryAtom>,
            val before: Map<String, AtomRevision>, val catalogue: List<MemoryGalaxy>,
            val edges: Map<String, Set<Pair<String, String>>>)
        suspend fun prepareFixture(): PreparedJourney {
            store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                providers = listOf(server.provider), chatModelId = server.model.id, fastModelId = server.model.id,
                memoryModelId = server.model.id, memoryModelReasoningLevel = ReasoningLevel.OFF,
                modelRoutingPolicy = ModelRoutingPolicy()) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            val catalogueRows = names.map { galaxies.create(library, it, "seven-galaxy-fixture") }
            for (g in names.indices) {
                val ownCount = if (g == 2) count - 1 else count
                val ids = List(ownCount) { UUID.randomUUID().toString() }
                val statements = List(ownCount) { i ->
                    when {
                        g == 0 && i in 0..1 -> "我喜欢纸质星图薄荷封面"
                        g == 4 && i == 0 -> "月相星图用于记录观测日期"
                        g == 5 && i == 0 -> "月相星图用于比较观测变化"
                        g == 4 && i == 1 -> "我阅读时偏好纸质书"
                        g == 5 && i == 1 -> "我读书时喜欢纸质书"
                        g in 4..5 && i == 2 -> "我喜欢薄荷绿书签"
                        else -> "陈列册 sample${g}item$i 使用纸质索引"
                    }
                }
                val messages = statements.mapIndexed { i, text ->
                    if (g == 0 && i == 1) UIMessage.assistant(text) else UIMessage.user(text)
                }
                val chat = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                    .copy(title = "Synthetic source group $g").updateCurrentMessages(messages)
                chats.insertConversation(chat)
                windows += chat
                val stored = requireNotNull(chats.getConversationById(chat.id))
                assertEquals(ownCount, stored.currentMessages.size)
                val rows = statements.mapIndexed { i, text ->
                    val ref = AtomicMemoryRepository.chatSourceRef(chat.id.toString(), stored.currentMessages[i].id.toString())
                    MemoryAtom(ids[i], library, text, relations = if (g == 0 && i in 2..70) listOf(ids[i + 1]) else emptyList(),
                        sourceKind = AtomicMemoryRepository.CHAT_SOURCE, sourceRef = ref,
                        sourceExcerpt = "${if (g == 0 && i == 1) actor.name else "隐"}：「$text」",
                        tags = if (g in 4..5 && i in 1..2) listOf("偏好") else emptyList(),
                        createdAt = 1_720_000_000_000L + i, updatedAt = 1_720_000_000_000L + i)
                }
                // Referenced relation targets already exist when a predecessor is inserted.
                for (row in rows.asReversed()) {
                    atoms.insertRevision(AtomRevision(row, setOf(AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(row.sourceRef))))
                }
                val complete = if (g == 2) {
                    rows + groups.getValue(1).last()
                } else rows
                assertEquals(count, complete.size)
                val memberIds = complete.map { it.id }
                koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>().assign(library,
                    me.rerere.rikkahub.data.memory.universe.UniverseActor.Auto(actor.id.toString(), "consolidation"),
                    memberIds, catalogueRows[g].id, reason = "seven-galaxy-fixture")
                val memberships = koin.get<me.rerere.rikkahub.data.db.AppDatabase>().memoryGalaxyDao()
                    .getMembershipsForAtoms(memberIds).filter { it.galaxyId == catalogueRows[g].id }
                assertEquals(memberIds.toSet(), memberships.map { it.atomId }.toSet())
                assertTrue(memberships.none { it.locked })
                groups[g] = complete
            }
            val allBefore = groups.values.flatten().distinctBy { it.id }
            assertEquals(545, allBefore.size)
            val before = allBefore.associate { it.id to atoms.revision(library, it.id) }
            val catalogue = galaxies.observeAll(library).first()
            val edges = atoms.ledgerSourceEdges(library)
            return PreparedJourney(catalogueRows, allBefore, before, catalogue, edges)
        }
        suspend fun driveReviews(data: PreparedJourney): Map<Int, ReviewProgress> {
            val catalogue = data.catalogue
            val catalogueRows = data.catalogueRows
            suspend fun enroll(g: Int) {
                val source = catalogue.single { it.id == catalogueRows[g].id }
                val session = GalaxyReviews(context, actor.id, library, source.id)
                sessions[g] = session
                session.start(source, groups.getValue(g), 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                    full = true, catalog = catalogue, evidence = data.edges, wholeLibrary = false)
                val report = requireNotNull(session.read())
                firstReports[g] = report
                assertEquals(count, report.frozenMembers.size)
                assertTrue(report.fullReview && !report.wholeLibrary)
                assertTrue(report.pageEnds.size > 1)
            }
            // Prove true concurrency on two disjoint selections before any
            // response can complete, not merely two queued WorkManager jobs.
            enroll(0)
            enroll(3)
            waitFor(45_000) { server.firstSources.size == 2 }
            assertEquals(setOf(names[0], names[3]), server.firstSources)
            assertTrue(server.maxActiveReview.get() >= 2)
            server.initialGate.countDown()
            enroll(1)
            waitFor(60_000) { server.overlapFirstArrived.get() }
            enroll(2)
            val second = firstReports.getValue(2)
            waitFor(30_000) {
                GalaxyReviews.activity.value[sessions.getValue(2).tag(second)] == "等待同库任务" ||
                    server.overlapObserved
            }
            assertFalse(server.overlapObserved)
            assertFalse(server.requests.any { it.kind == "review" && it.source == names[2] })
            server.overlapGate.countDown()
            for (g in listOf(4, 5, 6)) enroll(g)
            waitFor { sessions.size == 7 && sessions.values.all { it.read()?.done == true } }
            return sessions.mapValues { (_, session) -> requireNotNull(session.read()) }
        }
        suspend fun verifyJourney(data: PreparedJourney, finished: Map<Int, ReviewProgress>) {
            val catalogueRows = data.catalogueRows
            val allBefore = data.allBefore
            val before = data.before
            suspend fun verifyScopedReports() {
                for ((g, report) in finished) {
                    assertTrue("Group $g did not finish", report.done && report.failure.isEmpty())
                    assertTrue("Group $g lost source verification", report.verified.containsAll(firstReports.getValue(g).frozenMembers.keys))
                    assertTrue("Group $g left unresolved work", report.outputDeferredIds.isEmpty() && report.notes.isEmpty())
                    assertEquals(0, report.merged)
                    assertFalse(report.wholeLibrary)
                    assertTrue(report.bridgePlanned)
                    val ledger = records.getFile(library, galaxyLedgerPath(catalogueRows[g].id))
                    assertNotNull("Missing ledger for $g", ledger)
                    assertNotNull(parseLedger(ledger?.content))
                }
                assertTrue("The relation chain must cross at least one original page",
                    finished.getValue(0).bridgeExtraPages > 0)
                assertFalse("Overlapping frozen selections dispatched concurrently", server.overlapObserved)
                assertTrue(server.maxActiveReview.get() >= 2)
            }
            verifyScopedReports()
            val afterScopedCount = atoms.getAtoms(library).count { it.state != MemoryAtomState.TOMBSTONED }
            assertEquals(545, afterScopedCount)
            // Identical literal first-person words from different actual
            // speakers and all shared-membership rows remain distinct.
            for (atom in allBefore) assertEquals(before.getValue(atom.id), atoms.revision(library, atom.id))
            val reviewPostsBeforeDecision = server.requests.count { it.kind == "review" }
            val readObservation = LedgerReadObservation()
            withContext(readObservation) { scheduler.decideMemory(library, actor.id) }
            assertNotNull(parseLedger(records.getFile(library, MEMORY_TOTAL_PATH)?.content))
            assertNotNull(parseLedger(records.getFile(library, MEMORY_DECISION_PATH)?.content))
            val postsAfterDecision = server.requests.size
            val noChangeObservation = MemoryStepObservation()
            val repeated = withContext(noChangeObservation) { scheduler.decideMemory(library, actor.id) }
            assertEquals(postsAfterDecision, server.requests.size)
            assertTrue(noChangeObservation.completedLabel("记忆决策", repeated).contains("本次未调用模型 · 文件未变"))
            assertTrue(readObservation.reads().isNotEmpty())
            // Actual per-page selector checks should load small candidate
            // sets, not the full 545 actual original rows on every call.
            assertTrue(readObservation.reads().any { it.first in 1..78 })
            val crossA = groups.getValue(4).first().id
            val crossB = groups.getValue(5).first().id
            val naturalA = groups.getValue(4)[1].id
            val naturalB = groups.getValue(5)[1].id
            val exactA = groups.getValue(4)[2].id
            val exactB = groups.getValue(5)[2].id
            val planner = CrossGalaxyDecisionPlanner(context, actor.id, library)
            val plan = planner.scan()
            assertTrue(plan.valid)
            assertEquals(7, plan.completedGalaxies)
            // Same topic is a discovery clue, not a proven duplicate. Keep
            // both complementary facts. Only the independently reviewed,
            // exact same-author stable claim is executable without a model.
            assertFalse(plan.groups.any { it.memberIds == setOf(crossA, crossB) })
            assertTrue(plan.groups.any { it.memberIds == setOf(exactA, exactB) })
            val naturalGroup = plan.groups.single { it.memberIds == setOf(naturalA, naturalB) }
            assertNotNull(planner.verify(plan, setOf(naturalGroup.id)))
            val applied = koin.get<CrossGalaxyDecisionApplyService>().apply(library, actor.id, plan, setOf(naturalGroup.id))
            assertEquals(1, applied.applied)
            assertEquals(0, applied.skipped)
            assertEquals(before.getValue(crossA), atoms.revision(library, crossA))
            assertEquals(before.getValue(crossB), atoms.revision(library, crossB))
            val mergedRows = listOf(naturalA, naturalB).map { atoms.revision(library, it) }
            assertEquals(1, mergedRows.count { it.atom.state == MemoryAtomState.TOMBSTONED })
            assertEquals(before.getValue(naturalA).sources + before.getValue(naturalB).sources,
                mergedRows.single { it.atom.state != MemoryAtomState.TOMBSTONED }.sources)
            assertEquals(before.getValue(exactA), atoms.revision(library, exactA))
            assertEquals(before.getValue(exactB), atoms.revision(library, exactB))
            assertEquals(postsAfterDecision, server.requests.size)
            assertEquals(reviewPostsBeforeDecision, server.requests.count { it.kind == "review" })
            val activeAfter = atoms.getAtoms(library).filter { it.state != MemoryAtomState.TOMBSTONED }.mapTo(hashSetOf()) { it.id }
            val catalogueAfter = galaxies.observeAll(library).first().associateBy { it.id }
            assertEquals(afterScopedCount - 1, activeAfter.size)
            val liveMemberships = catalogueRows.associate { row ->
                row.id to catalogueAfter.getValue(row.id).atomIds.count(activeAfter::contains)
            }
            // The merged anchor belongs to both original galaxies; reducing
            // the library's unique count does not reduce either membership count.
            for ((g, row) in catalogueRows.withIndex()) {
                assertEquals(groups.getValue(g).size, liveMemberships.getValue(row.id))
            }
            val survivingAnchor = mergedRows.single { it.atom.state != MemoryAtomState.TOMBSTONED }.atom.id
            assertTrue(listOf(4, 5).all { survivingAnchor in catalogueAfter.getValue(catalogueRows[it].id).atomIds })
            val charges = meter.load().charges
            fun writeMeasuredReport() {
                val report = buildJsonObject {
                    put("status", "completed")
                    put("membershipCount", groups.values.sumOf { it.size }); put("uniqueAtomsBefore", allBefore.size)
                    put("uniqueAtomsAfter", activeAfter.size)
                    put("activeMembershipsAfter", liveMemberships.values.sum())
                    put("uniqueAtomsAfterScopedReviewBeforeLocalMerge", afterScopedCount)
                    put("crossLocalApplied", applied.applied)
                    put("complementaryCrossFactsAutoMerged", false)
                    put("elapsedMillis", android.os.SystemClock.elapsedRealtime() - started)
                    put("maxParallelReviewPosts", server.maxActiveReview.get())
                    put("overlapObserved", server.overlapObserved)
                    put("totalPosts", server.requests.size)
                    put("decisionPosts", server.requests.count { it.kind == "decision" })
                    put("candidateGroups", plan.groups.size)
                    put("secondDecisionLabel", noChangeObservation.completedLabel("记忆决策", repeated))
                    put("decisionMaterialReads", buildJsonArray { readObservation.reads().forEach { (rows, edges) ->
                        add(buildJsonObject { put("atomRows", rows); put("sourceEdges", edges) })
                    } })
                    put("groups", buildJsonArray {
                        for ((g, p) in finished.toSortedMap()) add(buildJsonObject {
                            put("name", names[g]); put("before", groups.getValue(g).size)
                            put("after", catalogueAfter.getValue(catalogueRows[g].id).atomIds.count(activeAfter::contains))
                            put("activeMemberships", liveMemberships.getValue(catalogueRows[g].id))
                            put("verifiedIndependentActive", p.retainedReasons.count { (id, reason) ->
                                id in activeAfter && reason in setOf("independent", "different_subject", "no_change")
                            })
                            put("pendingActiveAtoms", (p.notes.flatMap { it.allIds } + p.outputDeferredIds).toSet().count(activeAfter::contains))
                            put("protectedAtStart", p.startBreakdown.protectedCount)
                            put("verified", p.verified.size); put("pending", p.notes.size)
                            put("unprocessed", p.ids.size - p.processedStart)
                            put("originalPages", firstReports.getValue(g).total)
                            put("bridgePages", p.bridgeExtraPages)
                            put("reviewPosts", server.requests.count { it.kind == "review" && it.source == names[g] })
                            put("receiptCalls", charges.count { it.task == reviewChargeKey(p.run) })
                            put("observedPreparationMillis", p.batchTiming.totalMillis)
                        })
                    })
                    put("requestOrder", buildJsonArray {
                        server.requests.forEachIndexed { index, request -> add(buildJsonObject {
                            put("ordinal", index + 1); put("kind", request.kind); put("source", request.source)
                            put("entries", request.entries); put("receivedAt", request.receivedAt)
                        }) }
                    })
                }
                evidenceFile.writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), report))
                android.util.Log.i("V1252SevenGalaxy", report.toString())
                println(report)
            }
            writeMeasuredReport()
        }
        try {
            val data = prepareFixture()
            val finished = driveReviews(data)
            verifyJourney(data, finished)
        } finally {
            server.initialGate.countDown()
            server.overlapGate.countDown()
            if (!evidenceFile.exists()) runCatching {
                evidenceFile.writeText(buildJsonObject {
                    put("status", "incomplete-or-failed")
                    put("elapsedMillis", android.os.SystemClock.elapsedRealtime() - started)
                    put("actualPosts", server.requests.size)
                    put("groups", buildJsonArray {
                        sessions.forEach { (g, session) ->
                            val p = session.read()
                            add(buildJsonObject {
                                put("name", names[g]); put("planned", p?.ids?.size ?: 0)
                                put("processed", p?.processedStart ?: 0); put("verified", p?.verified?.size ?: 0)
                                put("pending", p?.notes?.size ?: 0); put("done", p?.done == true)
                            })
                        }
                    })
                }.toString())
            }
            try {
                for (session in sessions.values) {
                    WorkManager.getInstance(context).cancelUniqueWork(session.name).await()
                    session.read()?.let { p ->
                        if (!p.paused && !p.done) session.save(p.pauseWith())
                        session.clear(p.run)
                        home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", p.run)
                        // Remove the fixture's derived no-change receipts only.
                        var start = 0
                        p.pageEnds.forEach { end ->
                            session.discardDisposition(p.ids.subList(start, end)); start = end
                        }
                    }
                }
                windows.forEach { window -> chats.getConversationById(window.id)?.let { chats.deleteConversation(it) } }
                records.deleteFilesOfAssistant(library)
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally {
                server.close()
                meter.configure { previousLimits }; store.update { previous }
            }
        }
    }

    internal class JourneyServer(
        private val firstA: String, private val firstB: String,
        private val overlapA: String, private val overlapB: String,
        private val reviewFinish: ((JsonArray) -> String)? = null,
        private val reviewResponse: ((JsonArray) -> String)? = null,
    ) : AutoCloseable {
        data class Event(val kind: String, val source: String, val entries: Int, val receivedAt: Long)
        private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "seven-journey-" + UUID.randomUUID(), contextLength = 131_072, maxOutputTokens = 16_384)
        val provider = ProviderSetting.OpenAI(name = "localhost-only seven galaxy", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val requests = ConcurrentLinkedQueue<Event>()
        val failures = ConcurrentLinkedQueue<Throwable>()
        val firstSources = ConcurrentHashMap.newKeySet<String>()
        val initialGate = CountDownLatch(1)
        val overlapGate = CountDownLatch(1)
        val overlapFirstArrived = java.util.concurrent.atomic.AtomicBoolean(false)
        val maxActiveReview = AtomicInteger()
        private val active = AtomicInteger()
        private val activeBySource = ConcurrentHashMap<String, AtomicInteger>()
        private val sockets = ConcurrentHashMap.newKeySet<java.net.Socket>()
        private val threads = ConcurrentLinkedQueue<Thread>()
        @Volatile var overlapObserved = false
        private fun line(input: BufferedInputStream) = buildString {
            while (true) { val c = input.read(); require(c >= 0); if (c == 10) break; if (c != 13) append(c.toChar()) }
        }
        private val acceptor = thread(name = "seven-galaxy-acceptor", isDaemon = true) {
            try {
                while (!listener.isClosed) {
                    val socket = listener.accept()
                    sockets += socket
                    threads.add(thread(isDaemon = true) {
                        try {
                            socket.use {
                                socket.soTimeout = 60_000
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
                                val stars = prompt["stars"]?.jsonArray
                                val source = (prompt["source"] ?: prompt["name"])!!.jsonPrimitive.content
                                val kind = if (stars != null) "review" else if (source in setOf("长期记忆总账本", "记忆注入")) "decision" else "ledger"
                                val entries = stars ?: prompt.getValue("entries").jsonArray
                                requests.add(Event(kind, source, entries.size, android.os.SystemClock.elapsedRealtime()))
                                val answer = if (stars != null) {
                                    val count = active.incrementAndGet()
                                    maxActiveReview.updateAndGet { maxOf(it, count) }
                                    activeBySource.computeIfAbsent(source) { AtomicInteger() }.incrementAndGet()
                                    if ((activeBySource[overlapA]?.get() ?: 0) > 0 && (activeBySource[overlapB]?.get() ?: 0) > 0)
                                        overlapObserved = true
                                    try {
                                        if (source in setOf(firstA, firstB) && firstSources.add(source))
                                            check(initialGate.await(60, TimeUnit.SECONDS))
                                        if (source == overlapA && overlapFirstArrived.compareAndSet(false, true))
                                            check(overlapGate.await(60, TimeUnit.SECONDS))
                                        reviewResponse?.invoke(stars) ?: buildJsonObject {
                                            put("changes", JsonArray(emptyList()))
                                            put("ledger", JsonArray(emptyList()))
                                            put("kept", buildJsonArray { stars.forEach { star ->
                                                add(buildJsonObject { put("n", star.jsonObject.getValue("n")); put("reason", "independent") })
                                            } })
                                        }.toString()
                                    } finally {
                                        activeBySource.getValue(source).decrementAndGet(); active.decrementAndGet()
                                    }
                                } else buildJsonObject {
                                    put("keep", buildJsonArray { entries.take(6).forEach { entry -> add(entry.jsonObject.getValue("n")) } })
                                }.toString()
                                val finish = stars?.let { reviewFinish?.invoke(it) } ?: "stop"
                                val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":${JsonPrimitive(finish)} }],"usage":{"prompt_tokens":300,"completion_tokens":100,"total_tokens":400}}""".toByteArray()
                                socket.getOutputStream().apply {
                                    write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                                }
                            }
                        } catch (failure: Throwable) { if (!listener.isClosed) failures.add(failure) }
                        finally { sockets -= socket }
                    })
                }
            } catch (failure: Throwable) { if (!listener.isClosed) failures.add(failure) }
        }
        override fun close() {
            initialGate.countDown(); overlapGate.countDown(); listener.close()
            sockets.forEach { runCatching { it.close() } }
            acceptor.join(1_000); threads.forEach { it.join(1_000) }
        }
    }
}
