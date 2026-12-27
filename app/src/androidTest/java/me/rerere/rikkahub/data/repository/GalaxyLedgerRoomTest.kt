package me.rerere.rikkahub.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.ai.RecallIntent
import me.rerere.rikkahub.data.ai.galaxyLedgerPath
import me.rerere.rikkahub.data.ai.ledgerDocument
import me.rerere.rikkahub.data.ai.ledgerFact
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryFile
import me.rerere.rikkahub.data.model.MemoryRecallResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable

@RunWith(AndroidJUnit4::class)
class GalaxyLedgerRoomTest {
    @Test
    fun switchesAreIndependentOnTheSameTurn() = runBlocking {
        World().use { w ->
            w.seed()
            val files = listOf(w.report(w.first))
            assertTrue(w.recall(emptyList()).hits().isEmpty())
            val atoms = w.recall(emptyList(), atoms = true)
            assertEquals(setOf("a", "b"), atoms.hits())
            assertTrue(atoms.candidates.all { it.galaxyLedger == null })
            val ledger = w.recall(files)
            assertEquals(setOf("a"), ledger.hits())
            assertEquals("当前关注", ledger.candidates.single().galaxyLedger)
            val both = w.recall(files, atoms = true)
            assertEquals(setOf("a", "b"), both.hits())
            assertEquals(setOf("a"), both.candidates.filter { it.galaxyLedger != null }.map { it.atom.id }.toSet())
        }
    }

    @Test
    fun overlappingGalaxiesAndAtomsShareOneRankingOneCounterAndOneReplay() = runBlocking {
        World().use { w ->
            w.seed()
            val files = listOf(w.report(w.first), w.report(w.first, id = "other"))
            val galaxies = listOf(w.galaxy, w.galaxy.copy(id = "other", name = "其他"))
            val result = w.recall(files, atoms = true, galaxies = galaxies, topK = 1)
            val replay = w.recall(files.reversed(), atoms = true, galaxies = galaxies.reversed(), topK = 1)
            assertEquals(result.traceId, replay.traceId)
            assertEquals(setOf("a"), result.hits())
            assertEquals(result.hits(), replay.hits())
            val stored = w.dao.getCandidates(result.traceId)
            assertEquals(listOf("a", "b"), stored.map { it.atomId })
            assertEquals(listOf(1, 2), stored.map { it.rank })
            assertTrue(stored.single { it.injected }.sourceSummary.orEmpty().contains("星系账本"))

            // Ranking/replay are only preparation. The completed provider step
            // confirms the real projected atoms through the repository, once.
            assertEquals("PASSIVE_SURFACE_PENDING", w.dao.getTrace(result.traceId)?.destination)
            assertEquals(0, w.dao.getAtom("a")?.surfaceCount)
            assertEquals(0, w.dao.getAtom("b")?.surfaceCount)
            assertFalse(w.repository.confirmPassiveUse(result.traceId, emptyMap()))
            assertFalse(w.repository.confirmPassiveUse(result.traceId, mapOf("b" to 1)))
            assertEquals("PASSIVE_SURFACE_PENDING", w.dao.getTrace(result.traceId)?.destination)
            assertEquals(0, w.dao.getAtom("a")?.surfaceCount)
            assertEquals(0, w.dao.getAtom("b")?.surfaceCount)

            val actual = result.projectedAtomCosts()
            assertEquals(setOf("a"), actual.keys)
            assertTrue(actual.values.all { it > 0 })
            assertEquals(actual, replay.projectedAtomCosts())
            assertTrue(w.repository.confirmPassiveUse(result.traceId, actual))
            assertFalse(w.repository.confirmPassiveUse(replay.traceId, replay.projectedAtomCosts()))
            val confirmed = w.dao.getTrace(result.traceId)!!
            assertEquals("PASSIVE_SURFACE", confirmed.destination)
            assertEquals(actual.values.sum(), confirmed.injectedTokens)
            assertEquals(w.first.statement, confirmed.injectedContent)
            assertEquals(listOf("a"), w.dao.getCandidates(result.traceId).filter { it.injected }.map { it.atomId })
            assertEquals(1, w.dao.getAtom("a")?.surfaceCount)
            assertEquals(0, w.dao.getAtom("b")?.surfaceCount)
            assertEquals(0, w.dao.getAtom("a")?.recallCount)
            assertEquals(0, w.dao.getAtom("b")?.recallCount)
        }
    }

    @Test
    fun standingFactLeavesShortQuerySlotForAnotherDetail() = runBlocking {
        World().use { w ->
            w.seed()
            val files = listOf(w.report(w.first, w.second))
            val result = w.recall(files, query = "待办提醒", topK = 1, decision = "- " + w.first.statement)
            assertEquals(setOf("b"), result.hits())
            assertEquals("PASSIVE_SURFACE_PENDING", w.dao.getTrace(result.traceId)?.destination)
            assertEquals(0, w.dao.getAtom("a")?.surfaceCount)
            assertEquals(0, w.dao.getAtom("b")?.surfaceCount)
            val actual = result.projectedAtomCosts()
            assertEquals(setOf("b"), actual.keys)
            assertTrue(actual.values.all { it > 0 })
            assertTrue(w.repository.confirmPassiveUse(result.traceId, actual))
            assertEquals("PASSIVE_SURFACE", w.dao.getTrace(result.traceId)?.destination)
            assertEquals(w.second.statement, w.dao.getTrace(result.traceId)?.injectedContent)
            assertEquals(0, w.dao.getAtom("a")?.surfaceCount)
            assertEquals(1, w.dao.getAtom("b")?.surfaceCount)
            val withoutDecision = w.recall(files, query = "待办提醒", topK = 1)
            assertEquals(setOf("a"), withoutDecision.hits())
            assertNotEquals(result.traceId, withoutDecision.traceId)
            // An independent preview must not count the suppressed standing fact.
            assertEquals("PASSIVE_SURFACE_PENDING", w.dao.getTrace(withoutDecision.traceId)?.destination)
            assertEquals(0, w.dao.getAtom("a")?.surfaceCount)
            assertEquals(1, w.dao.getAtom("b")?.surfaceCount)
        }
    }

    @Test
    fun oldReportOnlyKeepsVerifiedLiveMembersAndNeverUsesRemoteBody() = runBlocking {
        World().use { w ->
            w.seed()
            val report = w.report(w.first, w.second)
            val forged = report.copy(content = report.content.replace(w.first.statement, "伪造的待办提醒时间"))
            val result = w.recall(listOf(forged))
            assertEquals(setOf("a", "b"), result.hits())
            assertFalse(result.injectedContent.contains("伪造"))
            val files = listOf(report)
            w.repository.upsert(w.first.copy(statement = "待办提醒时间改成十点"))
            assertEquals(setOf("b"), w.recall(files).hits())
            assertTrue(w.recall(files, galaxies = listOf(w.galaxy.copy(atomIds = setOf("a")))).hits().isEmpty())
            assertTrue(w.recall(files, galaxies = listOf(w.galaxy.copy(status = "ARCHIVED"))).hits().isEmpty())
            w.repository.upsert(w.second.copy(state = MemoryAtomState.TOMBSTONED))
            val deleted = w.recall(files)
            assertTrue(deleted.hits().isEmpty())
            assertEquals("", deleted.injectedContent)
        }
    }

    @Test
    fun refreshedReportWithSameIdsInvalidatesOldWinnerAndStoredText() = runBlocking {
        World().use { w ->
            w.seed()
            val old = w.recall(listOf(w.report(w.first, w.second)), topK = 1)
            assertEquals(setOf("a"), old.hits())
            val changed = w.second.copy(statement = "待办提醒时间改成十点", pinned = true)
            w.repository.upsert(changed)
            val fresh = w.recall(listOf(w.report(w.first, changed)), topK = 1)
            assertNotEquals(old.traceId, fresh.traceId)
            assertEquals(setOf("b"), fresh.hits())
            assertEquals(changed.statement, w.dao.getCandidates(fresh.traceId).single { it.injected }.statement)
        }
    }

    @Test
    fun archivedSecondarySourceAndScopedRecordStayOutOfSharedLedger() = runBlocking {
        World().use { w ->
            w.repository.upsert(w.first.copy(sourceRef = "archive#message"))
            w.seed()
            w.db.objectReferenceDao().replaceOwnerSlot(
                ObjectReferenceEdgeEntity(
                    id = "scope-b", ownerActorId = LIBRARY, ownerAppId = "infoset.memory",
                    ownerObjectType = "memory_atom", ownerObjectId = "b", slotKey = "recall_scope",
                    sourceAppId = "infoset.memory", sourceObjectType = "atom_recall_scope",
                    sourceObjectId = "conversation:here", createdByActorId = LIBRARY, createdAt = NOW,
                )
            )
            // Seed retains both original chat edges. A pre-migration page which
            // fingerprints only the primary source must never silently select
            // this now-multi-source atom, even when its text is unchanged.
            assertEquals(setOf("CHAT" to "archive#message", "CHAT" to "one#msg"),
                w.repository.ledgerSourceEdges(LIBRARY).getValue("a"))
            val stale = listOf(w.reportWithoutSourceEdges(w.first, w.second))
            assertTrue(w.recall(stale).hits().isEmpty())

            // A freshly generated page sees the complete evidence set. It is
            // eligible only when neither source is excluded. The deliberately
            // included conversation-scoped B still cannot enter this ledger.
            val files = listOf(w.report(w.first, w.second))
            assertNotEquals(stale.single().content, files.single().content)
            assertEquals(setOf("a"), w.recall(files).hits())
            assertTrue(w.recall(files, excluded = setOf("archive")).hits().isEmpty())
            val allowed = w.recall(files, atoms = true, excluded = setOf("archive"))
            assertEquals(setOf("b"), allowed.hits())
            assertTrue(allowed.candidates.all { it.galaxyLedger == null })
        }
    }

    private fun MemoryRecallResult.hits() = candidates.filter { it.injected }.map { it.atom.id }.toSet()

    // These Room fixtures project every selected candidate. In a live request,
    // ChatRequestFactory.onStepCommitted supplies only actual enabled/mapped
    // memory items from the successfully committed request, not all candidates.
    private fun MemoryRecallResult.projectedAtomCosts(): Map<String, Int> =
        candidates.filter { it.injected }.associate { it.atom.id to it.tokenCost }

    private class World : Closeable {
        val db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        val dao = db.memoryAtomDao()
        val repository = AtomicMemoryRepository(dao, db.objectReferenceDao()) { NOW }
        val first = MemoryAtom(
            "a", LIBRARY, "待办提醒时间改成了 8 点", sourceKind = "CHAT",
            sourceRef = "one#msg", createdAt = NOW, updatedAt = NOW,
        )
        val second = first.copy(id = "b", statement = "待办提醒时间改成了 9 点", sourceRef = "two#msg")
        val galaxy = MemoryGalaxy("g", LIBRARY, "当前关注", null, null, "user", NOW, NOW, setOf("a", "b"))

        suspend fun seed() {
            repository.upsert(first)
            repository.upsert(second)
        }

        // Use the same live edge metadata as the real ledger writer. Rows
        // are intentionally caller-selected so tests can exercise invalid
        // membership, scope, stale content and overlapping page rejection.
        suspend fun report(vararg rows: MemoryAtom, id: String = "g"): MemoryFile {
            val evidence = repository.ledgerSourceEdges(LIBRARY)
            return MemoryFile(galaxyLedgerPath(id), ledgerDocument("旧标题", "basis",
                rows.map { requireNotNull(it.ledgerFact(evidence[it.id].orEmpty())) }), NOW)
        }

        fun reportWithoutSourceEdges(vararg rows: MemoryAtom, id: String = "g") = MemoryFile(
            galaxyLedgerPath(id), ledgerDocument("旧标题", "basis", rows.map { requireNotNull(it.ledgerFact()) }), NOW,
        )

        suspend fun recall(
            files: List<MemoryFile>,
            atoms: Boolean = false,
            galaxies: List<MemoryGalaxy> = listOf(galaxy),
            topK: Int = 3,
            query: String = "待办提醒时间最近经常被改动",
            decision: String = "",
            excluded: Set<String> = emptySet(),
        ) = repository.passiveSurface(
            memoryId = LIBRARY, query = query, tokenBudget = 640, conversationId = "here",
            traceKey = "same-turn", topK = topK, intent = RecallIntent(query, excluded),
            includeAtoms = atoms, ledgerFiles = files, galaxies = galaxies, standingDecision = decision,
        )

        override fun close() = db.close()
    }

    private companion object {
        const val LIBRARY = "ledger-room"
        const val NOW = 1_790_000_000_000L
    }
}
