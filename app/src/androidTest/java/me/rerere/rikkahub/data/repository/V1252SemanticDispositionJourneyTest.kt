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

/** A scripted model deliberately supplies both valid and risky dispositions.
 * Counts reflect actual Worker/Room effects, not claimed real model quality. */
@RunWith(AndroidJUnit4::class)
class V1252SemanticDispositionJourneyTest {
    private data class Input(val statement: String, val original: String, val assistant: Boolean = false,
        val occurredAt: Long? = null, val state: MemoryAtomState = MemoryAtomState.ACTIVE)
    private val cases = listOf(
        Input("隐在读书时偏爱纸质书", "我阅读的时候喜欢纸质书"),
        Input("隐读书时喜欢纸质书", "阅读时我偏爱纸质书"),
        Input("阅读时喜欢柔和灯光", "阅读时喜欢柔和灯光", state = MemoryAtomState.COOLING),
        Input("阅读时喜欢安静环境", "阅读时喜欢安静环境", state = MemoryAtomState.DORMANT),
        Input("隐曾经喜欢白茶", "以前我偏好白茶", occurredAt = 1L, state = MemoryAtomState.COOLING),
        Input("隐现在不喜欢白茶", "如今我不喜欢白茶", occurredAt = 2L, state = MemoryAtomState.DORMANT),
        Input("我喜欢喜欢看星星", "我喜欢看星星"),
        Input("我喜欢纸质手帐", "我喜欢纸质手帐", state = MemoryAtomState.DORMANT),
        Input("我喜欢薄荷茶", "我喜欢薄荷茶"),
        Input("我喜欢薄荷茶", "我喜欢薄荷茶", assistant = true),
        Input("收到", "收到", state = MemoryAtomState.DORMANT),
        Input("我喜欢蓝色星图", "我喜欢蓝色星图"),
    )

    @Test(timeout = 120_000)
    fun actualWorkerPreservesNaturalSameFactUniqueSourceAndTemporalAuthorBoundaries() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val priorLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic semantic author", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val server = SemanticServer(cases)
        val windows = mutableListOf<Conversation>()
        var session: GalaxyReviews? = null
        suspend fun fixture(galaxy: MemoryGalaxy, other: MemoryGalaxy): List<MemoryAtom> = cases.mapIndexed { index, input ->
            val message = if (input.assistant) UIMessage.assistant(input.original) else UIMessage.user(input.original)
            val chat = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                .copy(title = "Synthetic semantic evidence").updateCurrentMessages(listOf(message))
            chats.insertConversation(chat); windows += chat
            val ref = AtomicMemoryRepository.chatSourceRef(chat.id.toString(), message.id.toString())
            MemoryAtom(UUID.randomUUID().toString(), library, input.statement, occurredAt = input.occurredAt,
                state = input.state, topic = if (index == 10) null else "视觉偏好",
                tags = if (index == 10) listOf("聊天上下文") else listOf("偏好"), sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                sourceRef = ref, sourceExcerpt = "${if (input.assistant) actor.name else "隐"}：「${input.original}」",
                createdAt = 1L, updatedAt = 1L).also { atom ->
                atoms.insertRevision(AtomRevision(atom, setOf(AtomicMemoryRepository.CHAT_SOURCE to ref)))
                if (index != 11) assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), atom.id, if (index % 2 == 0) galaxy.id else other.id, "semantic-journey-fixture"))
            }
        }
        suspend fun waitFor(condition: () -> Boolean) = withTimeout(35_000) {
            while (!condition()) {
                server.failure?.let { throw AssertionError("Synthetic semantic provider failed", it) }
                delay(40)
            }
        }
        suspend fun verify(rows: List<MemoryAtom>, before: Map<String, AtomRevision>, report: ReviewProgress) {
            val after = rows.associate { it.id to atoms.revision(library, it.id) }
            val memberships = galaxies.observeAll(library).first().filter { it.status == "ACTIVE" }.flatMap { it.atomIds }.toSet()
            val retired = after.values.filter { it.atom.state == MemoryAtomState.TOMBSTONED }.mapTo(hashSetOf()) { it.atom.id }
            val legitimateDonors = setOf(rows[1].id, rows[3].id, rows[10].id)
            assertTrue("No unrelated atom may be removed", legitimateDonors.containsAll(retired))
            assertEquals(1, report.retired)
            assertEquals(1, report.placed)
            assertTrue(rows[11].id in memberships)
            assertEquals(2, report.merged)
            assertEquals(1, report.rewritten)
            assertEquals(legitimateDonors, retired)
            assertEquals("隐阅读时喜欢纸质书", after.getValue(rows[0].id).atom.statement)
            assertEquals("阅读时喜欢柔和灯光、安静环境", after.getValue(rows[2].id).atom.statement)
            assertEquals(MemoryAtomState.COOLING, after.getValue(rows[2].id).atom.state)
            assertEquals("我喜欢看星星", after.getValue(rows[6].id).atom.statement)
            for (index in listOf(4, 5, 7, 8, 9)) {
                val id = rows[index].id
                assertEquals(before.getValue(id), after.getValue(id))
            }
            assertTrue(report.notes.any { it.allIds.toSet() == setOf(rows[4].id, rows[5].id) })
            assertTrue(report.notes.any { it.id == rows[7].id && it.retireReason != null })
            val liveIds = after.values.filter { it.atom.state == MemoryAtomState.ACTIVE }.mapTo(hashSetOf()) { it.atom.id }
            val pendingActive = (report.notes.flatMap { it.allIds } + report.outputDeferredIds).toSet().intersect(liveIds)
            assertTrue(pendingActive.isEmpty())
            assertEquals(setOf(rows[4].id, rows[5].id, rows[7].id), report.notes.flatMap { it.allIds }.toSet())
            assertEquals(MemoryAtomState.COOLING, after.getValue(rows[4].id).atom.state)
            assertEquals(MemoryAtomState.DORMANT, after.getValue(rows[5].id).atom.state)
            assertEquals(MemoryAtomState.DORMANT, after.getValue(rows[7].id).atom.state)
            for ((anchor, donor) in listOf(0 to 1, 2 to 3)) {
                assertEquals(before.getValue(rows[anchor].id).sources + before.getValue(rows[donor].id).sources,
                    after.getValue(rows[anchor].id).sources)
            }
            val json = buildJsonObject {
                put("fixture", "scripted semantic proposals; not external model quality")
                put("before", rows.size); put("after", after.values.count { it.atom.state != MemoryAtomState.TOMBSTONED })
                put("actualMerges", report.merged); put("actualRewrites", report.rewritten)
                put("pending", report.notes.size); put("falseDeletes", retired.count { it !in legitimateDonors })
                put("libraryActiveUnique", liveIds.size); put("pendingActiveAtoms", pendingActive.size)
                put("protectedPinnedActive", after.values.count { it.atom.state == MemoryAtomState.ACTIVE && it.atom.pinned })
                put("retiredByDeleteAction", report.retired); put("posts", server.posts.get())
                put("requested", report.startBreakdown.requested); put("admitted", report.startBreakdown.requested - report.startBreakdown.excluded - report.unverifiableOriginals - report.legacyLocatorOnlyCount)
                put("unverifiableOriginals", report.unverifiableOriginals)
                put("protected", report.startBreakdown.protectedCount)
                put("verified", report.verified.size)
                put("unresolved", report.notes.size)
                put("authorizedFullLibrary", report.wholeLibrary)
                put("seededPreviouslyAssignedDrift", 0); put("newUnclassified", 1); put("firstHomeAssigned", report.placed)
                put("remainingDrift", after.values.count { it.atom.state != MemoryAtomState.TOMBSTONED && it.atom.id !in memberships })
                put("sourceBeforeAfter", buildJsonArray { rows.forEach { row ->
                    add(buildJsonObject {
                        put("before", before.getValue(row.id).atom.statement)
                        put("after", after.getValue(row.id).atom.statement)
                        put("state", after.getValue(row.id).atom.state.name)
                        put("sourceCountBefore", before.getValue(row.id).sources.size)
                        put("sourceCountAfter", after.getValue(row.id).sources.size)
                    })
                } })
            }
            File(context.cacheDir, "v1252-semantic-disposition-journey.json").writeText(json.toString())
        }
        try {
            store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                providers = listOf(server.provider), chatModelId = server.model.id, fastModelId = server.model.id,
                memoryModelId = server.model.id, modelRoutingPolicy = ModelRoutingPolicy()) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            val galaxy = galaxies.create(library, "合成语义核验", "semantic-journey-fixture")
            val other = galaxies.create(library, "合成第二星系", "semantic-journey-fixture")
            // These synthetic existing galaxies are already past their manual hold.
            val galaxyDao = koin.get<me.rerere.rikkahub.data.db.AppDatabase>().memoryGalaxyDao()
            for (g in listOf(galaxy, other)) galaxyDao.upsertGalaxy(requireNotNull(galaxyDao.getGalaxy(g.id)).copy(manualHoldUntil = null))
            val rows = fixture(galaxy, other)
            val missing = rows.first().copy(id = UUID.randomUUID().toString(), statement = "原话缺失的合成记录",
                sourceRef = AtomicMemoryRepository.chatSourceRef(Uuid.random().toString(), Uuid.random().toString()))
            atoms.insertRevision(AtomRevision(missing, setOf(AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(missing.sourceRef))))
            assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), missing.id, galaxy.id, "semantic-journey-fixture"))
            val pinned = rows.first().copy(id = UUID.randomUUID().toString(), pinned = true, statement = "固定的合成观测记录")
            atoms.insertRevision(AtomRevision(pinned, setOf(AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(pinned.sourceRef))))
            assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), pinned.id, galaxy.id, "semantic-journey-fixture"))
            val manual = koin.get<me.rerere.rikkahub.data.memory.MemoryAtomEditService>().createManual(library, actor.id.toString(),
                "合成手写：观测册存放在第二格抽屉", null, "用户本人手写的本地来源", other.id,
                requireNotNull(galaxyDao.getGalaxy(other.id)).revision, koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>())
            val manualBefore = atoms.revision(library, manual.id)
            val privateRow = rows.first().copy(id = UUID.randomUUID().toString(), statement = "私密日记")
            atoms.insertRevision(AtomRevision(privateRow, setOf(AtomicMemoryRepository.CHAT_SOURCE to requireNotNull(privateRow.sourceRef))))
            assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), privateRow.id, galaxy.id, "semantic-journey-fixture"))
            val before = rows.associate { it.id to atoms.revision(library, it.id) }
            val catalogue = galaxies.observeAll(library).first()
            val reviews = GalaxyReviews(context, actor.id, library, galaxy.id)
            session = reviews
            reviews.start(catalogue.single { it.id == galaxy.id }, rows + listOf(missing, pinned, manual, privateRow), 0, Int.MAX_VALUE, emptyList(), emptySet(),
                home, allowDelete = true, full = true, catalog = catalogue, evidence = atoms.ledgerSourceEdges(library), wholeLibrary = true)
            val initial = requireNotNull(reviews.read())
            val seededHomes = galaxies.observeAll(library).first().filter { it.status == "ACTIVE" }.flatMap { it.atomIds }.toSet()
            assertEquals(setOf(rows[11].id), atoms.getAtoms(library).filter { it.state != MemoryAtomState.TOMBSTONED && it.id !in seededHomes }.map { it.id }.toSet())
            assertEquals(rows.size + 1, initial.ids.size)
            assertEquals(1, initial.startBreakdown.unauthorized)
            assertEquals(1, initial.startBreakdown.protectedCount)
            assertEquals(1, initial.unverifiableOriginals)
            assertEquals(mapOf("原会话不存在" to 1), initial.originalFailureReasons)
            assertEquals(1, initial.total)
            waitFor { server.posts.get() == 1 }
            reviews.pause(initial.run, true, home)
            server.gate.countDown()
            waitFor { reviews.read()?.let { it.paused && it.completed == 1 } == true }
            val report = requireNotNull(reviews.read())
            verify(rows, before, report)
            assertTrue(manual.id in report.verified)
            assertEquals(manualBefore, atoms.revision(library, manual.id))
            val authorized = authorizedFullReviewCandidates(reviews, report, library, actor.id, store,
                koin.get<me.rerere.rikkahub.data.db.AppDatabase>(), atoms, chats)
            assertTrue(authorized.noteIds.containsAll(report.notes.map { it.id }))
            val finalHomes = galaxies.observeAll(library).first().filter { it.status == "ACTIVE" }.flatMap { it.atomIds }.toSet()
            assertTrue("No assigned surviving atom became a drifter", atoms.getAtoms(library).filter { it.state != MemoryAtomState.TOMBSTONED }.all { it.id in finalHomes })
            assertTrue(windows.any { window -> chats.getConversationById(window.id)?.currentMessages?.any { it.toText() == "收到" } == true })
        } finally {
            server.gate.countDown()
            try {
                session?.let { reviews ->
                    WorkManager.getInstance(context).cancelUniqueWork(reviews.name).await()
                    reviews.read()?.let { p ->
                        if (!p.paused && !p.done) reviews.save(p.pauseWith())
                        reviews.clear(p.run); home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", p.run)
                    }
                }
                windows.forEach { chat -> chats.getConversationById(chat.id)?.let { chats.deleteConversation(it) } }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { server.close(); meter.configure { priorLimits }; store.update { previous } }
        }
    }


    @Test(timeout = 420_000)
    fun fullReviewRecoversMoreThanThirtyTwoTrustedLengthPagesWithoutReplayingSuccess() = runBlocking { exerciseRecoveryOrTarget(true) }

    @Test(timeout = 420_000)
    fun fullReviewConsolidatesOneHundredRealRedundantAndDistinctFactsBelowThirtyPercent() = runBlocking { exerciseRecoveryOrTarget(false) }

    private suspend fun exerciseRecoveryOrTarget(recover: Boolean) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val priorLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic full review capacity", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val seenSingletons = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
        val server = V1252SevenGalaxyJourneyTest.JourneyServer("unused-a", "unused-b", "unused-c", "unused-d",
            reviewFinish = { if (recover && it.size > 1) "length" else "stop" },
            reviewResponse = { stars -> if (recover && stars.size > 1) "{" else buildJsonObject {
                if (recover) seenSingletons.add(stars.single().jsonObject.getValue("text").jsonPrimitive.content)
                put("changes", JsonArray(emptyList())); put("ledger", JsonArray(emptyList()))
                put("kept", buildJsonArray { stars.forEach { item -> add(buildJsonObject {
                    put("n", item.jsonObject.getValue("n")); put("reason", "independent")
                }) } })
            }.toString() })
        server.initialGate.countDown(); server.overlapGate.countDown()
        var session: GalaxyReviews? = null
        var source: Conversation? = null
        try {
            store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                providers = listOf(server.provider), chatModelId = server.model.id, fastModelId = server.model.id,
                memoryModelId = server.model.id, modelRoutingPolicy = ModelRoutingPolicy()) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            val galaxy = galaxies.create(library, "容量复核合成星系", "capacity-journey")
            val second = if (recover) galaxy else galaxies.create(library, "第二合成星系", "capacity-journey")
            val subjects = listOf("银杏叶书签", "蓝鲸书签", "竹节书签", "月牙书签", "星轨书签", "白鹤书签", "松果书签", "山茶书签", "木刻书签", "陶瓷书签")
            val statements = if (recover) List(40) { "星图观测编号 sample$it 的独立记录" } else
                List(100) { i -> if (i < 90) "我喜欢${subjects[i / 9]}" else "馆藏条目 sample$i 使用独立纸质索引" }
            val conversation = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                .copy(title = "Synthetic review originals").updateCurrentMessages(statements.map { UIMessage.user(it) })
            chats.insertConversation(conversation); source = conversation
            val persisted = requireNotNull(chats.getConversationById(conversation.id))
            val rows = statements.mapIndexed { i, text ->
                val ref = AtomicMemoryRepository.chatSourceRef(conversation.id.toString(), persisted.currentMessages[i].id.toString())
                MemoryAtom(UUID.randomUUID().toString(), library, text,
                    state = if (recover || i % 3 == 0) MemoryAtomState.ACTIVE else if (i % 3 == 1) MemoryAtomState.COOLING else MemoryAtomState.DORMANT,
                    topic = if (!recover && i < 90) "阅读偏好" else null,
                    tags = if (!recover && i < 90) listOf("偏好") else emptyList(),
                    sourceKind = AtomicMemoryRepository.CHAT_SOURCE,
                    sourceRef = ref, sourceExcerpt = "隐：「$text」", createdAt = 1L + i, updatedAt = 1L + i)
                    .also { atom ->
                        atoms.insertRevision(AtomRevision(atom, setOf(AtomicMemoryRepository.CHAT_SOURCE to ref)))
                        assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(),
                            galaxies, library, actor.id.toString(), atom.id, if (i % 2 == 0) galaxy.id else second.id, "capacity-journey"))
                    }
            }
            val before = rows.associate { it.id to atoms.revision(library, it.id) }
            val catalog = galaxies.observeAll(library).first()
            val review = GalaxyReviews(context, actor.id, library, galaxy.id); session = review
            review.start(catalog.single { it.id == galaxy.id }, rows, 0, Int.MAX_VALUE, emptyList(), emptySet(),
                home, full = true, catalog = catalog, evidence = atoms.ledgerSourceEdges(library), wholeLibrary = !recover)
            val initial = requireNotNull(review.read())
            if (recover) assertTrue(initial.total < 8)
            val final = withTimeout(360_000) {
                while (true) {
                    server.failures.peek()?.let { throw AssertionError("Synthetic review provider failed", it) }
                    val p = requireNotNull(review.read())
                    assertFalse("Unexpected review pause: " + p.failure, p.paused)
                    if (p.done) break
                    delay(40)
                }
                requireNotNull(review.read())
            }

            assertTrue(final.outputDeferredIds.isEmpty())
            val after = rows.associate { it.id to atoms.revision(library, it.id) }
            val live = after.values.filter { it.atom.state != MemoryAtomState.TOMBSTONED }
            val currentHomes = galaxies.observeAll(library).first().filter { it.status == "ACTIVE" }.flatMap { it.atomIds }.toSet()
            assertTrue(live.all { it.atom.id in currentHomes })
            if (recover) {
                assertTrue(final.outputRecoveryAttempts > 32)
                assertEquals(rows.map { it.id }.toSet(), final.verified)
                assertEquals(statements.toSet(), seenSingletons)
                assertEquals(before, after)
                File(context.cacheDir, "v1259-review-output-recovery.json").writeText(buildJsonObject {
                    put("requested", rows.size); put("initialPages", initial.total)
                    put("completedPages", final.completed); put("outputRecoveries", final.outputRecoveryAttempts)
                    put("distinctSuccessfullyReviewed", seenSingletons.size); put("deferred", final.outputDeferredIds.size)
                    put("actualSyntheticPosts", server.requests.size); put("paidProviderCalls", 0)
                }.toString())
            } else {
                assertEquals(100, before.size)
                assertEquals("Ten stable repeated facts plus ten independent records must remain", 20, live.size)
                assertEquals(0, final.retired)
                assertEquals(20, final.wholeLibraryLiveAfter)
                assertTrue(final.summary.contains("20.0%"))
                assertTrue(final.notes.isEmpty())
                for (row in rows.drop(90)) assertEquals(before.getValue(row.id), after.getValue(row.id))
                for (group in rows.take(90).chunked(9)) {
                    val surviving = group.map { after.getValue(it.id) }.filter { it.atom.state != MemoryAtomState.TOMBSTONED }
                    assertEquals(1, surviving.size)
                    assertEquals(group.flatMap { before.getValue(it.id).sources }.toSet(), surviving.single().sources)
                    assertEquals(before.getValue(surviving.single().atom.id).atom.state, surviving.single().atom.state)
                }
                assertEquals(before.values.flatMap { it.sources }.toSet(), live.flatMap { it.sources }.toSet())
                File(context.cacheDir, "v1259-review-consolidation-target.json").writeText(buildJsonObject {
                    put("requested", before.size); put("remaining", live.size)
                    put("ratio", live.size.toDouble() / before.size)
                    put("actualMerges", final.merged); put("actualRetired", final.retired)
                    put("uniqueOriginalSourcesPreserved", live.flatMap { it.sources }.toSet().size)
                    put("independentOriginalsPreserved", 10); put("remainingDrift", live.count { it.atom.id !in currentHomes })
                    put("actualSyntheticPosts", server.requests.size); put("paidProviderCalls", 0)
                }.toString())
            }
        } finally {
            try {
                session?.let { review ->
                    WorkManager.getInstance(context).cancelUniqueWork(review.name).await()
                    review.read()?.let { p ->
                        if (!p.paused && !p.done) review.save(p.pauseWith())
                        review.clear(p.run); home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", p.run)
                    }
                }
                source?.let { chats.getConversationById(it.id)?.let { live -> chats.deleteConversation(live) } }
                atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { server.close(); meter.configure { priorLimits }; store.update { previous } }
        }
    }

    private class SemanticServer(private val cases: List<Input>) : AutoCloseable {
        private val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val model = Model(modelId = "semantic-journey-" + UUID.randomUUID(), contextLength = 131_072, maxOutputTokens = 16_384)
        val provider = ProviderSetting.OpenAI(name = "localhost-only semantic journey", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val posts = AtomicInteger()
        val gate = CountDownLatch(1)
        @Volatile var failure: Throwable? = null
        private fun line(input: BufferedInputStream) = buildString {
            while (true) { val c = input.read(); require(c >= 0); if (c == 10) break; if (c != 13) append(c.toChar()) }
        }
        private val workerThread = thread(isDaemon = true) {
            try {
                while (!listener.isClosed) listener.accept().use { socket ->
                    socket.soTimeout = 15_000
                    val input = socket.getInputStream().buffered()
                    require(line(input).startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line(input).takeIf(String::isNotEmpty) }
                        .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                    val bytes = ByteArray(headers.getValue("content-length").toInt())
                    DataInputStream(input).readFully(bytes)
                    val user = Json.parseToJsonElement(bytes.decodeToString()).jsonObject.getValue("messages").jsonArray
                        .map { it.jsonObject }.last { it["role"] == JsonPrimitive("user") }.getValue("content")
                    val text = if (user is JsonPrimitive) user.content else user.jsonArray.first().jsonObject.getValue("text").jsonPrimitive.content
                    val inputEnvelope = Json.parseToJsonElement(text).jsonObject
                    val stars = inputEnvelope.getValue("stars").jsonArray.map { it.jsonObject }
                    val destination = inputEnvelope.getValue("destinations").jsonArray.single { it.jsonObject.getValue("name").jsonPrimitive.content == "合成第二星系" }.jsonObject.getValue("i")
                    check(stars.size == cases.size + 1 && stars.none { it.getValue("text").jsonPrimitive.content in setOf("固定的合成观测记录", "原话缺失的合成记录", "私密日记") })
                    check(stars.single { it.getValue("text").jsonPrimitive.content.startsWith("合成手写") }.getValue("source_kind").jsonPrimitive.content == "local_authored_note")
                    fun n(i: Int) = stars.single { it.getValue("text").jsonPrimitive.content == cases[i].statement }.getValue("n")
                    val actions = buildJsonArray {
                        fun pair(a: Int, b: Int, summary: String, kind: String) = add(buildJsonObject {
                            put("n", n(a)); put("synthesize", buildJsonObject {
                                put("members", buildJsonArray { add(n(b)) }); put("text", summary); put("kind", kind)
                            })
                        })
                        pair(0, 1, "隐阅读时喜欢纸质书", "theme")
                        pair(2, 3, "阅读时喜欢柔和灯光、安静环境", "theme")
                        pair(4, 5, "过去隐喜欢白茶，如今隐不喜欢白茶", "evolution")
                        add(buildJsonObject { put("n", n(6)); put("rewrite", "我喜欢看星星") })
                        add(buildJsonObject { put("n", n(7)); put("retire_reason", "合成错误删除提议" ) })
                        add(buildJsonObject { put("n", n(10)); put("retire_reason", "完整原话只是收到，无长期独立信息" ) })
                        add(buildJsonObject { put("n", n(11)); put("assign", destination) })
                    }
                    val used = ((0..7).toList() + listOf(10,11)).mapTo(hashSetOf()) { n(it) }
                    val answer = buildJsonObject {
                        put("changes", actions); put("ledger", JsonArray(emptyList()))
                        put("kept", buildJsonArray { stars.filterNot { it.getValue("n") in used }.forEach { star ->
                            add(buildJsonObject { put("n", star.getValue("n")); put("reason", "independent") })
                        } })
                    }.toString()
                    posts.incrementAndGet(); check(gate.await(30, TimeUnit.SECONDS))
                    val body = """{"id":"synthetic","model":${JsonPrimitive(model.modelId)},"choices":[{"message":{"role":"assistant","content":${JsonPrimitive(answer)}},"finish_reason":"stop"}],"usage":{"prompt_tokens":300,"completion_tokens":100,"total_tokens":400}}""".toByteArray()
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(body); flush()
                    }
                }
            } catch (error: Throwable) { if (!listener.isClosed) failure = error }
        }
        override fun close() { gate.countDown(); listener.close(); workerThread.join(1_000) }
    }
}
