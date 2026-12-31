package me.rerere.rikkahub.data.repository

import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.ui.UIMessage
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

/** Actual Room selected originals + encrypted completed review snapshots. The
 * reports are synthetic completed-keep fixtures, not paid model runs. */
@RunWith(AndroidJUnit4::class)
class CrossGalaxyDecisionPlannerRoomTest {
    @Test(timeout = 75_000)
    fun separateCompletedScopedReviewsOfferCrossGalaxyShellAndRevocationInvalidatesItWithoutModelTraffic() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val koin = GlobalContext.get()
        val store = koin.get<SettingsStore>()
        val chats = koin.get<ConversationRepository>()
        val atoms = koin.get<AtomicMemoryRepository>()
        val galaxies = koin.get<MemoryGalaxyRepository>()
        val database = koin.get<AppDatabase>()
        val previous = store.awaitLoaded()
        val owner = Assistant(name = "Synthetic decision candidate observer", useGlobalMemory = false,
            enableMemory = true, atomizationEnabled = true, atomizationModelEnabled = true,
            autoConsolidateMemory = false)
        val library = owner.memoryId
        val listener = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val connections = AtomicInteger(0)
        val model = Model(modelId = "cross-preview-" + UUID.randomUUID())
        val provider = ProviderSetting.OpenAI(name = "localhost-only cross preview", models = listOf(model),
            baseUrl = "http://127.0.0.1:${listener.localPort}/v1", apiKey = "synthetic-fixture")
        val server = thread(name = "cross-decision-preview", isDaemon = true) {
            while (!listener.isClosed) try { listener.accept().use { connections.incrementAndGet() } }
            catch (_: java.io.IOException) { break }
        }
        val windows = linkedMapOf<String, Conversation>()
        val sessions = linkedMapOf<GalaxyReviews, ReviewProgress>()
        suspend fun fixture(statement: String): MemoryAtom {
            val message = UIMessage.user(statement)
            val chat = Conversation.ofId(Uuid.random(), assistantId = owner.id)
                .copy(title = "Synthetic source").updateCurrentMessages(listOf(message))
            chats.insertConversation(chat)
            val stored = requireNotNull(chats.getConversationById(chat.id))
            val ref = AtomicMemoryRepository.chatSourceRef(stored.id.toString(), stored.currentMessages.single().id.toString())
            val atom = MemoryAtom(UUID.randomUUID().toString(), library, statement,
                sourceKind = AtomicMemoryRepository.CHAT_SOURCE, sourceRef = ref,
                sourceExcerpt = "隐：「$statement」", tags = listOf("偏好"), createdAt = 1L, updatedAt = 1L)
            atoms.insertRevision(AtomRevision(atom, setOf(AtomicMemoryRepository.CHAT_SOURCE to ref)))
            windows[atom.id] = stored
            return atom
        }
        try {
            store.update { it.copy(assistants = it.assistants + owner, assistantId = owner.id,
                providers = listOf(provider), chatModelId = model.id, fastModelId = model.id,
                memoryModelId = model.id, modelRoutingPolicy = ModelRoutingPolicy()) }
            val a = fixture("我喜欢薄荷绿书签")
            val b = fixture("我喜欢薄荷绿书签")
            val ga = galaxies.create(library, "观星甲", "cross-preview-fixture")
            val gb = galaxies.create(library, "观星乙", "cross-preview-fixture")
            assertTrue(assignReviewFixture(koin.get(), galaxies, library, owner.id.toString(), a.id, ga.id, "cross-preview-fixture"))
            assertTrue(assignReviewFixture(koin.get(), galaxies, library, owner.id.toString(), b.id, gb.id, "cross-preview-fixture"))
            val catalog = galaxies.observeAll(library).first()
            val memberships = membershipIds(catalog)
            val edges = atoms.ledgerSourceEdges(library)
            for ((atom, galaxyId) in listOf(a to ga.id, b to gb.id)) {
                val session = GalaxyReviews(context, owner.id, library, galaxyId)
                val original = session.liveSources(listOf(atom), edges)
                assertEquals(setOf(atom.id), original.keys)
                val report = ReviewProgress(UUID.randomUUID().toString(), galaxyId,
                    catalog.single { it.id == galaxyId }.revision, listOf(atom.id), 0, Int.MAX_VALUE,
                    completed = 1, processedCursor = 1, pageEnds = listOf(1),
                    fullReview = true, wholeLibrary = false, pendingDecision = false,
                    versions = mapOf(atom.id to atom.updatedAt), verified = setOf(atom.id),
                    retainedReasons = mapOf(atom.id to "independent"),
                    frozenMembers = mapOf(atom.id to memberships[atom.id].orEmpty().toSet()),
                    originalStamps = original,
                    stamps = mapOf(atom.id to reviewIdentity(atom, galaxyId, memberships[atom.id].orEmpty(),
                        edges[atom.id].orEmpty()).stamp), bridgePlanned = true)
                assertTrue(report.done)
                session.save(report)
                sessions[session] = report
            }
            val planner = CrossGalaxyDecisionPlanner(context, owner.id, library)
            val plan = planner.scan()
            assertTrue(plan.valid)
            assertEquals(2, plan.completedGalaxies)
            assertEquals(2, plan.eligibleAtoms)
            val group = plan.groups.single()
            assertEquals(setOf(a.id, b.id), group.memberIds)
            assertEquals(setOf(ga.id, gb.id), group.galaxyIds)
            assertEquals(2, group.memberCount)
            assertTrue(group.label.contains("观星甲") && group.label.contains("观星乙"))
            assertFalse(group.label.contains("月相"))
            val selection = requireNotNull(planner.verify(plan, setOf(group.id)))
            assertEquals(group.memberIds, selection.memberIds)
            assertEquals(2, selection.memberProofs.size)
            // Mutation callers can revalidate inside the canonical lock/Room
            // order without recursively acquiring another review lock.
            val locked = GalaxyReviews.lock.withLock {
                database.withTransaction { planner.verifyLocked(plan, setOf(group.id)) }
            }
            assertEquals(selection, locked)
            assertNull(planner.verify(plan, setOf("arbitrary-unseen-group")))
            val (otherSession, originalReport) = sessions.entries.last().let { it.key to it.value }
            otherSession.save(originalReport.copy(notes = listOf(ReviewNote(b.id, b.updatedAt, retireReason = "待审"))))
            assertTrue(planner.scan().groups.isEmpty())
            assertNull(planner.verify(plan, setOf(group.id)))
            otherSession.save(originalReport)
            val oldWindow = windows.getValue(b.id)
            val selected = oldWindow.currentMessages.single()
            chats.updateConversation(oldWindow.updateCurrentMessages(listOf(selected.copy(hiddenSegments = setOf("fixture-revoked-part")))))
            assertTrue(planner.scan().groups.isEmpty())
            assertNull(planner.verify(plan, setOf(group.id)))
            chats.updateConversation(oldWindow)
            store.update { it.copy(assistants = it.assistants.map { row ->
                if (row.id == owner.id) row.copy(atomizationModelEnabled = false) else row
            }) }
            assertFalse(planner.scan().valid)
            assertNull(planner.verify(plan, setOf(group.id)))
            assertEquals(0, connections.get())
            assertEquals(setOf(a.id, b.id), atoms.getAtoms(library).map { it.id }.toSet())
        } finally {
            try {
                sessions.forEach { (session, report) -> session.read()?.let { session.clear(report.run) } }
                windows.values.forEach { old -> chats.getConversationById(old.id)?.let { chats.deleteConversation(it) } }
                atoms.deleteAll(library)
                galaxies.deleteAll(library)
            } finally {
                listener.close(); server.join(1_000)
                store.update { previous }
            }
        }
    }
}
