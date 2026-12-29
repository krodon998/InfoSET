package me.rerere.rikkahub.data.repository

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import androidx.work.await
import java.io.File
import java.util.UUID
import kotlin.uuid.Uuid
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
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

/** A single authorized >500-member galaxy, not seven small scopes. A local
 * deterministic provider keeps every model-reviewed member; actual duplicate
 * merges require the production same-author/original-evidence guard. */
@RunWith(AndroidJUnit4::class)
class V1252LargeGalaxyJourneyTest {
    @Test(timeout = 420_000)
    fun fiveHundredTenActualMembersKeepIndependentFactsAndOnlyMergeEightProvenPairs() = runBlocking {
        val started = android.os.SystemClock.elapsedRealtime()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val records = koin.get<MemoryRepository>()
        val home = koin.get<DaddyHomeRepository>()
        val meter = koin.get<MemoryMeter>()
        val previous = store.awaitLoaded()
        val previousLimits = meter.load().limits
        val actor = Assistant(name = "Synthetic large galaxy claimant", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true, autoConsolidateMemory = false)
        val library = actor.memoryId
        val server = V1252SevenGalaxyJourneyTest.JourneyServer("unused-a", "unused-b", "unused-c", "unused-d")
        server.initialGate.countDown(); server.overlapGate.countDown()
        var window: Conversation? = null
        var session: GalaxyReviews? = null
        val evidenceFile = File(context.cacheDir, "v1252-large-galaxy-journey.json").also { it.delete() }
        suspend fun seed(galaxy: MemoryGalaxy): List<MemoryAtom> {
            // Stable eventless preferences from independent messages. Numeric IDs
            // are intentionally not used as factual subjects or occurrence markers.
            val favourites = listOf("银杏叶书签","蓝鲸书签","竹节书签","月牙书签","星轨书签","白鹤书签","松果书签","山茶书签")
            val statements = List(510) { i ->
                if (i < 16) "我喜欢${favourites[i / 2]}" else "馆藏条目 sample$i 使用独立纸质索引"
            }
            val messages = statements.map { UIMessage.user(it) }
            val source = Conversation.ofId(Uuid.random(), assistantId = actor.id)
                .copy(title = "Synthetic large source").updateCurrentMessages(messages)
            chats.insertConversation(source); window = source
            val stored = requireNotNull(chats.getConversationById(source.id))
            assertEquals(510, stored.currentMessages.size)
            val rows = mutableListOf<MemoryAtom>()
            for ((i, text) in statements.withIndex()) {
                val ref = AtomicMemoryRepository.chatSourceRef(source.id.toString(), stored.currentMessages[i].id.toString())
                val atom = MemoryAtom(UUID.randomUUID().toString(), library, text,
                    topic = if (i < 16) "阅读偏好" else null, tags = if (i < 16) listOf("偏好") else emptyList(),
                    pinned = i == 509,
                    sourceKind = AtomicMemoryRepository.CHAT_SOURCE, sourceRef = ref, sourceExcerpt = "隐：「$text」",
                    createdAt = 1_720_000_000_000L + i, updatedAt = 1_720_000_000_000L + i)
                atoms.insertRevision(AtomRevision(atom, setOf(AtomicMemoryRepository.CHAT_SOURCE to ref)))
                assertTrue(assignReviewFixture(koin.get<me.rerere.rikkahub.data.memory.universe.MemoryGalaxyService>(), galaxies, library, actor.id.toString(), atom.id, galaxy.id, "large-journey-fixture"))
                rows += atom
            }
            return rows
        }
        suspend fun verify(rows: List<MemoryAtom>, before: Map<String, AtomRevision>, report: ReviewProgress, galaxy: MemoryGalaxy) {
            val after = rows.associate { it.id to atoms.revision(library, it.id) }
            val legitimate = rows.take(16).mapTo(hashSetOf()) { it.id }
            val removed = after.values.filter { it.atom.state == MemoryAtomState.TOMBSTONED }.mapTo(hashSetOf()) { it.atom.id }
            assertEquals(8, report.merged)
            assertEquals(0, report.retired)
            assertEquals(8, removed.size)
            assertTrue(legitimate.containsAll(removed))
            for (pair in rows.take(16).chunked(2)) {
                val states = pair.map { after.getValue(it.id) }
                assertEquals(1, states.count { it.atom.state == MemoryAtomState.TOMBSTONED })
                assertEquals(pair.flatMap { before.getValue(it.id).sources }.toSet(),
                    states.single { it.atom.state != MemoryAtomState.TOMBSTONED }.sources)
            }
            for (row in rows.drop(16)) assertEquals(before.getValue(row.id), after.getValue(row.id))
            val active = after.values.count { it.atom.state != MemoryAtomState.TOMBSTONED }
            assertEquals(502, active)
            assertTrue(active > 500) // no arbitrary quota-driven removal
            val liveIds = after.values.filter { it.atom.state == MemoryAtomState.ACTIVE }.mapTo(hashSetOf()) { it.atom.id }
            val membershipCount = galaxies.observeAll(library).first().single { it.id == galaxy.id }.atomIds.count(liveIds::contains)
            assertEquals(502, liveIds.size)
            assertEquals(502, membershipCount)
            assertEquals(1, report.startBreakdown.protectedCount)
            assertFalse(rows.last().id in report.frozenMembers)
            assertTrue(rows.last().id in liveIds)
            assertEquals(0, report.ids.size - report.processedStart)
            assertTrue(report.notes.isEmpty() && report.outputDeferredIds.isEmpty())
            // A pinned row was intentionally excluded from the paid selection.
            // Full-scope ledger publication must not invent coverage for it.
            assertTrue(report.globalDecisionDeferred)
            assertNull(records.getFile(library, galaxyLedgerPath(galaxy.id)))
            evidenceFile.writeText(buildJsonObject {
                put("status", "completed")
                put("before", rows.size); put("after", active); put("actualMerges", report.merged)
                put("libraryActiveUnique", liveIds.size); put("galaxyActiveMemberships", membershipCount)
                put("independentOriginalActive", rows.drop(16).count { it.id in liveIds && !it.pinned })
                put("protectedPinnedActive", after.values.count { it.atom.state == MemoryAtomState.ACTIVE && it.atom.pinned })
                put("pendingActiveAtoms", (report.notes.flatMap { it.allIds } + report.outputDeferredIds).toSet().count(liveIds::contains))
                put("globalDecisionDeferred", report.globalDecisionDeferred)
                put("falseDeletes", removed.count { it !in legitimate }); put("verified", report.verified.size)
                put("pending", report.notes.size); put("unprocessed", report.ids.size - report.processedStart)
                put("reviewPosts", server.requests.count { it.kind == "review" })
                put("ledgerPosts", server.requests.count { it.kind == "ledger" })
                put("elapsedMillis", android.os.SystemClock.elapsedRealtime() - started)
            }.toString())
        }
        try {
            store.update { it.copy(assistants = it.assistants + actor, assistantId = actor.id,
                providers = listOf(server.provider), chatModelId = server.model.id, fastModelId = server.model.id,
                memoryModelId = server.model.id, modelRoutingPolicy = ModelRoutingPolicy()) }
            meter.configure { it.copy(enabled = false, paused = false, prices = emptyMap()) }
            val galaxy = galaxies.create(library, "合成大规模星系", "large-journey-fixture")
            val rows = seed(galaxy)
            val before = rows.associate { it.id to atoms.revision(library, it.id) }
            val catalogue = galaxies.observeAll(library).first()
            val reviews = GalaxyReviews(context, actor.id, library, galaxy.id)
            session = reviews
            reviews.start(catalogue.single { it.id == galaxy.id }, rows, 0, Int.MAX_VALUE, emptyList(), emptySet(),
                home, allowDelete = false, full = true, catalog = catalogue, evidence = atoms.ledgerSourceEdges(library))
            val initial = requireNotNull(reviews.read())
            assertEquals(509, initial.frozenMembers.size)
            assertTrue(initial.total > 1)
            withTimeout(330_000) {
                while (reviews.read()?.done != true) {
                    server.failures.peek()?.let { throw AssertionError("Synthetic local provider failed", it) }
                    reviews.read()?.takeIf { it.paused && it.failure.isNotBlank() }?.let {
                        throw AssertionError("Unexpected large review pause: ${it.failure}")
                    }
                    delay(70)
                }
            }
            verify(rows, before, requireNotNull(reviews.read()), galaxy)
        } finally {
            if (!evidenceFile.exists()) runCatching {
                val p = session?.read()
                evidenceFile.writeText(buildJsonObject {
                    put("status", "incomplete-or-failed"); put("actualPosts", server.requests.size)
                    put("elapsedMillis", android.os.SystemClock.elapsedRealtime() - started)
                    put("planned", p?.ids?.size ?: 0); put("processed", p?.processedStart ?: 0)
                    put("verified", p?.verified?.size ?: 0); put("pending", p?.notes?.size ?: 0)
                    put("actualMerges", p?.merged ?: 0); put("done", p?.done == true)
                }.toString())
            }
            try {
                session?.let { reviews ->
                    WorkManager.getInstance(context).cancelUniqueWork(reviews.name).await()
                    reviews.read()?.let { p ->
                        if (!p.paused && !p.done) reviews.save(p.pauseWith())
                        reviews.clear(p.run); home.revoke(DaddyCapability.MEMORY_WRITE, "GALAXY_REVIEW", p.run)
                    }
                }
                window?.let { source -> chats.getConversationById(source.id)?.let { chats.deleteConversation(it) } }
                records.deleteFilesOfAssistant(library); atoms.deleteAll(library); galaxies.deleteAll(library)
            } finally { server.close(); meter.configure { previousLimits }; store.update { previous } }
        }
    }
}
