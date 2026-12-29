package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.Proxy
import java.net.UnknownHostException
import me.rerere.ai.provider.ProviderManager
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import okhttp3.OkHttpClient
import androidx.room.withTransaction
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
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.runtime.MemoryPrice
import me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService
import me.rerere.rikkahub.data.memory.universe.UniverseActor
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

/** Device-only stress gate. Membership counts reproduce the shape, never a person's data.
 * Only the local exact-source merger is authorized to combine identical stable preferences;
 * the loopback model explicitly retains its remaining evidence and cannot infer deletions. */
@RunWith(AndroidJUnit4::class)
class V1252FullScale5448JourneyTest {
    @Test(timeout = 8_100_000)
    fun sevenFrozenFullReviewsStopAndResumeBeforeManualDecision() = runBlocking { Harness().exercise() }

    private class Harness {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val db = koin.get<AppDatabase>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val universe = koin.get<MemoryGalaxyService>()
        val records = koin.get<MemoryRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val store = koin.get<SettingsStore>()
        val scheduler = koin.get<MemoryConsolidationScheduler>()
        val actor = Assistant(name = "合成馆员", useGlobalMemory = false, enableMemory = true,
            atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val names = listOf("青岸", "绘册", "薄雾", "黄铜", "飞鸟", "山茶", "河谷").map { "合成星系" + it }
        val counts = listOf(1286, 684, 1009, 1381, 478, 505, 105)
        val pairs = listOf(24, 15, 20, 28, 8, 8, 3)
        val share = 24 // Only groups 1 and 2 overlap; these 24 are unpinned independent rows.
        val restricted = linkedMapOf<String, String>()
        val groups = linkedMapOf<Int, List<MemoryAtom>>()
        val catalogueRows = mutableListOf<MemoryGalaxy>()
        var catalogue = emptyList<MemoryGalaxy>()
        val sessions = linkedMapOf<Int, GalaxyReviews>()
        val startedRuns = linkedMapOf<Int, ReviewProgress>()
        val result = linkedMapOf<String, JsonElement>()
        val server = JourneyServer(names[4], names[6], names[1], names[2])
        val initialTime = android.os.SystemClock.elapsedRealtime()
        val evidence = File(context.cacheDir, "v1252-fullscale-5448.json")
        val marks = linkedMapOf<String, Long>()
        var lastWrite = initialTime
        var phase = "created"

        fun elapsed() = android.os.SystemClock.elapsedRealtime() - initialTime
        fun mark(label: String) { phase = label; marks[label] = elapsed(); checkpoint() }
        fun checkpoint() {
            val snap = buildJsonObject {
                put("status", phase); put("elapsedMillis", elapsed()); put("totalPosts", server.requests.size)
                put("disjointPeak", server.maxActiveReview.get()); put("overlapObserved", server.overlapObserved)
                put("individuallyAuthorized", sessions.size); put("seededMemberships", groups.values.sumOf { it.size })
                put("phaseAtMillis", buildJsonObject { marks.forEach { (k, v) -> put(k, v) } })
                result.forEach { (k, v) -> put(k, v) }
            }.toString()
            val tmp = File(context.cacheDir, "v1252-fullscale-5448.tmp")
            tmp.writeText(snap); check(tmp.renameTo(evidence))
            lastWrite = android.os.SystemClock.elapsedRealtime()
            android.util.Log.i("V1252FullScale", "phase=$phase elapsedMs=" + elapsed() + " posts=" + server.requests.size)
        }
        fun reportProgress() {
            result["workers"] = buildJsonArray {
                sessions.forEach { (g, s) -> val p = s.read()
                    add(buildJsonObject {
                        put("g", g); put("count", counts[g]); put("cursor", p?.processedStart ?: -1)
                        put("pages", p?.completed ?: 0); put("merged", p?.merged ?: 0)
                        put("verified", p?.verified?.size ?: 0); put("done", p?.done == true)
                        put("paused", p?.paused == true); put("error", p?.failure.orEmpty().take(240))
                    })
                }
            }
            checkpoint()
        }
        suspend fun until(timeout: Long, tolerateBudget: Boolean = false, condition: () -> Boolean) {
            withTimeout(timeout) {
                while (!condition()) {
                    server.failures.peek()?.let { throw AssertionError("Local synthetic HTTP failed", it) }
                    if (!tolerateBudget) for (s in sessions.values) {
                        val p = s.read()
                        if (p != null && p.paused && p.failure.isNotBlank()) error("Unplanned pause: " + p.failure)
                    }
                    if (android.os.SystemClock.elapsedRealtime() - lastWrite >= 30_000) reportProgress()
                    delay(900)
                }
            }
        }

        // Stable UUIDs for repeatable sources and assertions: original permissions and
        // private-marker checks remain part of the production read path.
        fun fixtureId(kind: Int, group: Int, index: Int): Uuid {
            var owner = kind * 100_000 + group * 2_000 + index
            val suffix = CharArray(12) { val digit = owner % 6; owner /= 6; 'a' + digit }.concatToString()
            return Uuid.parse("abceabcd-deab-4ace-acde-" + suffix)
        }
        suspend fun seed() {
            assertEquals(5448, counts.sum())
            for (name in names) catalogueRows += galaxies.create(library, name, "stress-fixture")
            for (g in counts.indices) {
                mark("seeding-" + g)
                val n = counts[g] - if (g == 2) share else 0
                val rows = mutableListOf<MemoryAtom>()
                for (chunk in (0 until n).chunked(48)) {
                    val texts = chunk.map { i ->
                        when {
                            i < pairs[g] * 2 -> {
                                // No date or numeral: original distinct messages assert the same enduring preference.
                                val token = "" + ('a' + g) + ('a' + (i / 2 / 26)) + ('a' + (i / 2 % 26))
                                "我喜欢阅读时用款式 $token 的布面书签"
                            }
                            i == pairs[g] * 2 || i == pairs[g] * 2 + 1 ->
                                "我喜欢在" + names[g] + "使用棉质书套"
                            i == n - 2 -> "SYNTHSCOPEDCANARY" + g + " 合成限域记录"
                            else -> "馆藏登记 sample" + g + "item" + i + " 对应独立的纸张样本"
                        }
                    }
                    val messages = chunk.zip(texts).map { (i, text) ->
                        (if (i == pairs[g] * 2 + 1) UIMessage.assistant(text) else UIMessage.user(text)).copy(id = fixtureId(1, g, i))
                    }
                    val source = Conversation.ofId(fixtureId(2, g, chunk.first()), assistantId = actor.id)
                        .copy(title = "Synthetic source " + g + "/" + chunk.first()).updateCurrentMessages(messages)
                    db.withTransaction {
                        chats.insertConversation(source)
                        val stored = requireNotNull(chats.getConversationById(source.id))
                        assertEquals(messages.size, stored.currentMessages.size)
                        val batch = chunk.mapIndexed { j, i ->
                            val ref = AtomicMemoryRepository.chatSourceRef(source.id.toString(), stored.currentMessages[j].id.toString())
                            val who = if (i == pairs[g] * 2 + 1) actor.name else "隐"
                            val text = texts[j]
                            MemoryAtom(fixtureId(3, g, i).toString(), library, text,
                                topic = if (i < pairs[g] * 2) text else null,
                                tags = if (i <= pairs[g] * 2 + 1) listOf("偏好") else emptyList(),
                                pinned = i == n - 1,
                                sourceKind = AtomicMemoryRepository.CHAT_SOURCE, sourceRef = ref, sourceExcerpt = "$who：「$text」",
                                createdAt = 1_720_000_000_000L + i, updatedAt = 1_720_000_000_000L + i).also {
                                    val scope = if (i == n - 2) "conversation:" + source.id else "library"
                                    atoms.insertRevision(AtomRevision(it, setOf(AtomicMemoryRepository.CHAT_SOURCE to ref), scope))
                                    if (scope != "library") restricted[it.id] = scope
                                }
                        }
                        universe.assign(library, UniverseActor.Aire("stress-fixture"), batch.map { it.id }, catalogueRows[g].id,
                            reason = "disposable synthetic fixture")
                        rows += batch
                    }
                }
                if (g == 2) {
                    val shared = groups.getValue(1).dropLast(2).takeLast(share)
                    universe.assign(library, UniverseActor.Aire("stress-fixture"), shared.map { it.id }, catalogueRows[g].id,
                        reason = "shared original synthetic IDs")
                    rows += shared
                }
                assertEquals(counts[g], rows.size); groups[g] = rows
            }
            catalogue = galaxies.observeAll(library).first()
            for (g in counts.indices) assertEquals(groups.getValue(g).map { it.id }.toSet(),
                catalogue.single { it.id == catalogueRows[g].id }.atomIds.toSet())
            assertEquals(5448 - share, atoms.getAtoms(library).size)
            result["uniqueBefore"] = JsonPrimitive(5448 - share)
            result["sharedMembershipsBeyondDistinct"] = JsonPrimitive(share)
            mark("fixture-verified")
        }

        suspend fun enroll(g: Int) {
            val row = catalogue.single { it.id == catalogueRows[g].id }
            val session = GalaxyReviews(context, actor.id, library, row.id)
            sessions[g] = session
            session.start(row, groups.getValue(g), 0, Int.MAX_VALUE, emptyList(), emptySet(), home,
                allowDelete = false, full = true, catalog = catalogue, wholeLibrary = false)
            val p = requireNotNull(session.read()); startedRuns[g] = p
            assertTrue(p.fullReview && !p.wholeLibrary)
            assertEquals(1, p.startBreakdown.protectedCount)
            val extra = groups.getValue(g).filter { !it.pinned && it.id !in restricted && it.id !in p.frozenMembers }.take(6)
            assertEquals("unexpected exclusions g=" + g + " synthetic rows=" + extra.map { it.statement to it.sourceRef }, 1, p.startBreakdown.unauthorized)
            assertEquals(groups.getValue(g).filterNot { it.pinned || it.id in restricted }.map { it.id }.toSet(), p.frozenMembers.keys)
            assertTrue("expected multiple actual pages", p.pageEnds.size > 1)
        }

        suspend fun runWorkers() {
            mark("waiting-for-disjoint-http")
            enroll(6); enroll(4)
            until(60_000) { server.firstSources.size == 2 }
            assertTrue(server.maxActiveReview.get() >= 2)
            // Lower the local campaign ceiling while the two measured POSTs are held
            // by the loopback provider. Their existing responses must commit and the
            // next paid reservation must fail BEFORE another socket sees a request.
            meter.configure { it.copy(roundCeiling = 0) }
            server.initialGate.countDown()
            mark("waiting-for-budget-stop")
            until(120_000, tolerateBudget = true) {
                listOf(4, 6).all { sessions.getValue(it).read()?.paused == true }
            }
            val stopped = listOf(4, 6).associateWith { requireNotNull(sessions.getValue(it).read()) }
            val firstWirePages = stopped.keys.associateWith { g ->
                server.requests.single { it.kind == "review" && it.source == names[g] }.page
            }
            for ((_, p) in stopped) {
                assertTrue("not a budget pause: " + p.failure, p.failure.contains("跨日总预算"))
                assertNull(p.uncertainWork); assertTrue(p.completed >= 1 && p.processedStart > 0)
            }
            val atLimit = server.requests.size
            delay(1_600)
            assertEquals(2, atLimit); assertEquals(atLimit, server.requests.size)
            result["budgetStopPosts"] = JsonPrimitive(atLimit)
            result["budgetStopCursors"] = buildJsonObject { stopped.forEach { (g, p) -> put(g.toString(), p.processedStart) } }
            mark("resuming-unfinished")
            meter.configure { it.copy(roundCeiling = 1_000_000_000L) }
            for ((g, p) in stopped) sessions.getValue(g).pause(p.run, false, home)
            until(120_000, tolerateBudget = true) {
                stopped.keys.all { g -> server.requests.count { it.kind == "review" && it.source == names[g] } >= 2 }
            }
            for ((g, first) in firstWirePages) {
                val next = server.requests.filter { it.kind == "review" && it.source == names[g] }[1].page
                assertFalse("immediate replay of a paid page for group " + g, first == next)
                assertEquals(stopped.getValue(g).run, requireNotNull(sessions.getValue(g).read()).run)
            }
            result["resumeAdvancedWithoutFirstPageReplay"] = JsonPrimitive(true)

            mark("enrolling-overlapping-selections")
            enroll(1)
            until(160_000) { server.overlapFirstArrived.get() }
            enroll(2)
            val second = startedRuns.getValue(2)
            until(35_000) {
                GalaxyReviews.activity.value[sessions.getValue(2).tag(second)] == "等待同库任务" || server.overlapObserved
            }
            assertFalse(server.overlapObserved)
            assertFalse(server.requests.any { it.kind == "review" && it.source == names[2] })
            server.overlapGate.countDown()
            for (g in listOf(0, 3, 5)) enroll(g)
            mark("seven-enrolled")
            until(6_600_000) { sessions.size == 7 && sessions.values.all { it.read()?.done == true } }
            reportProgress()
            assertFalse(server.overlapObserved)
            assertTrue(server.failures.isEmpty())
            mark("seven-reviews-finished")
        }

        suspend fun verifyAndDecide() {
            val before = groups.values.flatten().associateBy { it.id }
            val after = atoms.getAtoms(library).associateBy { it.id }
            val live = after.filterValues { it.state == MemoryAtomState.ACTIVE }
            val edges = atoms.ledgerSourceEdges(library)
            val membership = galaxies.observeAll(library).first().associateBy { it.id }
            assertEquals("no atom may disappear physically or be silently introduced", before.keys, after.keys)
            val metrics = mutableListOf<JsonObject>()
            for (g in counts.indices) {
                val members = groups.getValue(g)
                val p = requireNotNull(sessions.getValue(g).read())
                val pairAtoms = members.take(2 * pairs[g])
                val allowed = pairAtoms.mapTo(hashSetOf()) { it.id }
                val removed = members.filter { it.id !in live }
                val homeIds = membership.getValue(catalogueRows[g].id).atomIds.filter(live::containsKey).toSet()
                val actualRefs = members.filter { it.id in live }.flatMap { edges[it.id].orEmpty() }.toSet()
                val expectedRefs = members.map { AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(it.sourceRef) }.toSet()
                val eventCounts = server.requests.count { it.kind == "review" && it.source == names[g] }
                metrics += buildJsonObject {
                    put("g", g); put("name", names[g]); put("before", members.size); put("after", homeIds.size)
                    put("mergedOperations", p.merged); put("removedOriginals", removed.size)
                    put("verifiedIndependentInputs", members.count { it.id !in allowed && it.id in p.verified && it.id in live })
                    put("restrictedAtStart", p.startBreakdown.unauthorized); put("protectedAtStart", p.startBreakdown.protectedCount); put("unprocessed", p.ids.size - p.processedStart)
                    put("pending", p.notes.size); put("deferred", p.outputDeferredIds.size)
                    put("knownDuplicatePairs", pairs[g]); put("independentOrProtected", members.size - pairAtoms.size)
                    put("candidateSourceCount", expectedRefs.size); put("activeSourceCount", actualRefs.size)
                    put("originalPages", startedRuns.getValue(g).pageEnds.size); put("bridgePages", p.bridgeExtraPages)
                    put("reviewPass", p.reviewPass); put("actualReviewPosts", eventCounts)
                    put("reusedItemsLocal", p.reused); put("measuredPreparationMillis", p.batchTiming.totalMillis)
                    put("cacheMissReasonsLocal", buildJsonObject { p.reuseMissReasons.forEach { (k, v) -> put(k, v) } })
                }
            }
            result["galaxies"] = JsonArray(metrics)
            result["uniqueAfter"] = JsonPrimitive(live.size)
            result["liveMembershipsAfter"] = JsonPrimitive(catalogueRows.sumOf { row -> membership.getValue(row.id).atomIds.count(live::containsKey) })
            mark("checking-raw-sources")
            val deferredLocal = linkedSetOf<Int>()
            for (g in counts.indices) {
                val members = groups.getValue(g)
                val p = requireNotNull(sessions.getValue(g).read())
                assertTrue(p.done && !p.paused && p.failure.isBlank() && !p.wholeLibrary)
                assertTrue(p.notes.isEmpty() && p.outputDeferredIds.isEmpty() && p.uncertainWork == null)
                assertEquals(0, p.ids.size - p.processedStart); assertEquals(0, p.retired)
                assertEquals("safe pairs expected g=" + g, pairs[g], p.merged)
                for (pair in members.take(2 * pairs[g]).chunked(2)) {
                    val survivors = pair.filter { it.id in live }
                    assertEquals("not exactly one survivor for a documented duplicate", 1, survivors.size)
                    assertEquals(1, pair.count { after.getValue(it.id).state == MemoryAtomState.TOMBSTONED })
                    assertEquals(pair.map { AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(it.sourceRef) }.toSet(),
                        edges[survivors.single().id].orEmpty())
                }
                for (original in members.drop(2 * pairs[g])) {
                    assertEquals("independent or protected original changed: " + original.id, original, live[original.id])
                    assertEquals(setOf(AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(original.sourceRef)), edges[original.id])
                    if (!original.pinned && original.id !in restricted) assertTrue("unverified independent original", original.id in p.verified)
                }
                val expectedMembers = members.mapNotNull { live[it.id]?.id }.toSet()
                assertEquals(counts[g] - pairs[g], expectedMembers.size)
                assertEquals(expectedMembers, membership.getValue(catalogueRows[g].id).atomIds.filter(live::containsKey).toSet())
                val localFile = records.getFile(library, galaxyLedgerPath(catalogueRows[g].id))
                if (localFile == null) {
                    // Every group includes a fixed fact outside the worker's write grant.
                    // Declining to publish a partially authorized galaxy is valid only with
                    // an explicit deferred receipt; ALL seven are mandatory after manual decision.
                    assertTrue("missing local ledger without a deferred receipt: " + g, p.globalDecisionDeferred)
                    deferredLocal += g
                } else assertNotNull("malformed local ledger " + g, parseLedger(localFile.content))
            }
            assertEquals(before.size - pairs.sum(), live.size)
            val allRefs = before.values.map { AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(it.sourceRef) }.toSet()
            assertEquals(allRefs, live.keys.flatMap { edges[it].orEmpty() }.toSet())
            assertEquals(7, restricted.size)
            assertEquals(restricted, atoms.recallScopes(library))
            result["unchangedScopedCanaries"] = JsonPrimitive(restricted.size)
            assertEquals(0, server.requests.count { it.kind == "decision" })
            result["scopedLedgersDeferred"] = buildJsonArray { deferredLocal.forEach { add(it) } }
            mark("manual-decision")
            scheduler.decideMemory(library, actor.id)
            for (g in counts.indices) assertNotNull("missing galaxy ledger after explicit manual decision: " + g,
                parseLedger(records.getFile(library, galaxyLedgerPath(catalogueRows[g].id))?.content))
            result["validGalaxyLedgersAfterManualDecision"] = JsonPrimitive(counts.size)
            assertNotNull(parseLedger(records.getFile(library, MEMORY_TOTAL_PATH)?.content))
            assertNotNull(parseLedger(records.getFile(library, MEMORY_DECISION_PATH)?.content))
            assertTrue(server.requests.count { it.kind == "decision" } > 0)
            val first = server.requests.size
            val observation = MemoryStepObservation()
            val again = withContext(observation) { scheduler.decideMemory(library, actor.id) }
            assertEquals(first, server.requests.size)
            val label = observation.completedLabel("记忆决策", again)
            assertTrue(label.contains("本次未调用模型 · 文件未变"))
            result["unchangedDecisionNewPosts"] = JsonPrimitive(server.requests.size - first)
            result["repeatedDecisionLabel"] = JsonPrimitive(label)
            result["actualPostsByKind"] = buildJsonObject { server.requests.groupingBy { it.kind }.eachCount().forEach { (k,v) -> put(k,v) } }
            val charges = meter.load().charges
            result["localReceiptCount"] = JsonPrimitive(charges.size)
            result["syntheticCacheInputTokens"] = JsonPrimitive(charges.sumOf { it.hits?.toLong() ?: 0L })
            result["receiptsWithReportedCacheRead"] = JsonPrimitive(charges.count { it.cacheReadReported == true })
            result["sourceRefsPreserved"] = JsonPrimitive(allRefs.size)
            result["liveUniqueAfterDecision"] = JsonPrimitive(atoms.getAtoms(library).count { it.state == MemoryAtomState.ACTIVE })
            assertEquals(live.size, atoms.getAtoms(library).count { it.state == MemoryAtomState.ACTIVE })
            mark("completed")
        }
        suspend fun exercise() {
            val settings = store.awaitLoaded()
            val limits = meter.load().limits
            assertFalse("dedicated clean emulator required", evidence.exists())
            val providers = koin.get<ProviderManager>()
            val original = providers.getProvider("openai")
            val intercepted = server.localOnlyClient()
            providers.registerProvider("openai", OpenAIProvider(intercepted, context))
            try {
                store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                    providers = listOf(server.provider), chatModelId = server.model.id, fastModelId = server.model.id,
                    memoryModelId = server.model.id, memoryModelReasoningLevel = ReasoningLevel.OFF, modelRoutingPolicy = ModelRoutingPolicy()) }
                val key = "${server.provider.id}/${server.model.id}/${server.model.modelId}"
                meter.configure { it.copy(enabled = false, paused = false, roundId = UUID.randomUUID().toString(),
                    roundCeiling = 1_000_000_000L, prices = mapOf(key to MemoryPrice("0", "1", "0"))) }
                mark("starting")
                seed(); runWorkers(); verifyAndDecide()
            } catch (err: Throwable) {
                result["failedPhase"] = JsonPrimitive(phase)
                result["failureType"] = JsonPrimitive(err.javaClass.name)
                result["failure"] = JsonPrimitive(err.message.orEmpty().take(900))
                phase = "failed"; runCatching { reportProgress() }; throw err
            } finally {
                server.initialGate.countDown(); server.overlapGate.countDown()
                // Dedicated new emulator per run. Test data stay available until logs are
                // harvested. No real app data is opened and no release artifacts are built.
                try {
                    for (session in sessions.values) WorkManager.getInstance(context).cancelUniqueWork(session.name).await()
                } finally {
                    try {
                        server.close(); meter.configure { limits }; store.update { settings }
                    } finally {
                        providers.registerProvider("openai", original)
                        intercepted.connectionPool.evictAll(); intercepted.dispatcher.executorService.shutdown()
                    }
                }
            }
        }
    }
    internal class JourneyServer(
        private val firstA: String, private val firstB: String,
        private val overlapA: String, private val overlapB: String,
    ) : AutoCloseable {
        data class Event(val kind: String, val source: String, val entries: Int, val receivedAt: Long, val page: List<String>)
        private val listener = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "seven-journey-" + UUID.randomUUID(), contextLength = 131_072, maxOutputTokens = 16_384)
        val provider = ProviderSetting.OpenAI(name = "localhost-only seven galaxy", models = listOf(model),
            baseUrl = "https://api.deepseek.com/v1", apiKey = "synthetic-fixture")
        // Keep the real recognized Chat Completions serializer and hard-budget checks.
        // Test-only application interceptor runs before routing and only forwards
        // this one synthetic credential and exact endpoint to our local listener.
        fun localOnlyClient(): OkHttpClient = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).readTimeout(100, TimeUnit.SECONDS)
            .dns(object : okhttp3.Dns {
                override fun lookup(hostname: String): List<InetAddress> {
                    if (hostname != "127.0.0.1") throw UnknownHostException("External DNS is disabled for this fixture")
                    return listOf(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)))
                }
            })
            .addInterceptor { chain ->
                val request = chain.request()
                check(request.method == "POST" && request.url.toString() == "https://api.deepseek.com/v1/chat/completions")
                check(request.header("Authorization") == "Bearer synthetic-fixture")
                chain.proceed(request.newBuilder()
                    .url("http://127.0.0.1:${listener.localPort}/v1/chat/completions").build())
            }.build()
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
                                check(!bytes.decodeToString().contains("SYNTHSCOPEDCANARY")) { "A scoped fixture marker crossed the HTTP boundary" }
                                val payload = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                                val cap = payload.getValue("max_tokens").jsonPrimitive.int
                                check(cap in 1..16_384) { "missing or invalid serialized model output cap" }
                                val user = payload.getValue("messages").jsonArray
                                    .map { it.jsonObject }.last { it["role"] == JsonPrimitive("user") }.getValue("content")
                                val bodyText = if (user is JsonPrimitive) user.content else user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content
                                val prompt = Json.parseToJsonElement(bodyText).jsonObject
                                val stars = prompt["stars"]?.jsonArray
                                val source = (prompt["source"] ?: prompt["name"])!!.jsonPrimitive.content
                                val kind = if (stars != null) "review" else if (source in setOf("长期记忆总账本", "记忆注入")) "decision" else "ledger"
                                val entries = stars ?: prompt.getValue("entries").jsonArray
                                requests.add(Event(kind, source, entries.size, android.os.SystemClock.elapsedRealtime(), stars?.map { it.jsonObject.getValue("text").jsonPrimitive.content }.orEmpty()))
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
                                        buildJsonObject {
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
                                // Fixture tokenizer charges one unit per UTF-8 output byte. Reject
                                // an oversized reply rather than claiming a cap without enforcing it.
                                val used = answer.toByteArray(Charsets.UTF_8).size
                                check(used in 1..cap) { "synthetic model refused reply of $used units over cap $cap" }
                                val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":300,"completion_tokens":$used,"total_tokens":${300 + used},"prompt_tokens_details":{"cached_tokens":0}}}""".toByteArray()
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
