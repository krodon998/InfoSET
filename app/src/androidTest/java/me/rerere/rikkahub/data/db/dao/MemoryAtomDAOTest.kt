package me.rerere.rikkahub.data.db.dao

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.model.MemoryAccessMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MemoryAtomDAOTest {
    private lateinit var database: AppDatabase
    private lateinit var dao: MemoryAtomDAO

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        dao = database.memoryAtomDao()
    }

    @After
    fun tearDown() = database.close()

    @Test
    fun sparseAtomAndRecallAuditRoundTrip() = runBlocking {
        val atom = MemoryAtomEntity(
            id = "atom-1",
            memoryId = "memory",
            statement = "A stable sentence is enough",
            createdAt = 10,
            updatedAt = 10,
        )
        dao.upsertAtom(atom)
        assertNull(dao.getAtom(atom.id)!!.occurredAt)

        val passiveTrace = MemoryRecallTraceEntity(
            id = "trace-passive",
            memoryId = "memory",
            query = "stable sentence",
            createdAt = 20,
            tokenBudget = 200,
            injectedContent = atom.statement,
            injectedTokens = 8,
            destination = "PASSIVE_SURFACE",
            mode = MemoryAccessMode.PASSIVE_SURFACE.name,
        )
        val passiveCandidate = MemoryRecallCandidateEntity(
            traceId = passiveTrace.id,
            atomId = atom.id,
            rank = 1,
            statement = atom.statement,
            totalScore = 0.9,
            lexicalScore = 0.8,
            activationScore = 1.0,
            importanceScore = 0.5,
            injected = true,
            tokenCost = 8,
        )
        dao.recordAccess(passiveTrace, listOf(passiveCandidate), listOf(atom.id))

        val surfaced = dao.getAtom(atom.id)!!
        assertEquals(0, surfaced.recallCount)
        assertEquals(1, surfaced.surfaceCount)
        assertEquals(20L, surfaced.lastSurfacedAt)

        val pendingTrace = passiveTrace.copy(id = "provider-pending", destination = "PASSIVE_SURFACE_PENDING")
        dao.recordAccess(pendingTrace, listOf(passiveCandidate.copy(traceId = pendingTrace.id)), listOf(atom.id))
        assertEquals(1, dao.getAtom(atom.id)!!.surfaceCount)
        assertFalse(dao.confirmPassiveUse(pendingTrace.id, emptyMap(), 25))
        assertTrue(dao.confirmPassiveUse(pendingTrace.id, mapOf(atom.id to 8), 25))
        assertFalse(dao.confirmPassiveUse(pendingTrace.id, mapOf(atom.id to 8), 26))
        assertEquals(2, dao.getAtom(atom.id)!!.surfaceCount)

        val activeTrace = passiveTrace.copy(
            id = "trace-active",
            createdAt = 30,
            destination = "ACTIVE_RECALL",
            mode = MemoryAccessMode.ACTIVE_RECALL.name,
        )
        val activeCandidate = passiveCandidate.copy(traceId = activeTrace.id)
        dao.recordAccess(activeTrace, listOf(activeCandidate), listOf(atom.id))
        dao.recordFeedback(activeTrace.id, "HELPFUL")
        dao.recordFeedback(activeTrace.id, "HELPFUL")

        val recalled = dao.getAtom(atom.id)!!
        assertEquals(1, recalled.recallCount)
        assertEquals(30L, recalled.lastRecalledAt)
        assertEquals(2, recalled.surfaceCount)
        assertEquals(1, recalled.positiveFeedbackCount)
        assertEquals("HELPFUL", dao.getTrace(activeTrace.id)!!.feedback)
        assertEquals(MemoryAccessMode.PASSIVE_SURFACE.name, dao.getTrace(passiveTrace.id)!!.mode)
        assertEquals(activeCandidate.statement, dao.getCandidates(activeTrace.id).single().statement)

        // Reopen-time cleanup must also cover traces created by older app versions.
        val db = database.openHelper.writableDatabase
        dao.upsertAtom(recalled.copy(state = "TOMBSTONED", statement = "[removed]"))
        me.rerere.rikkahub.data.db.installMemoryRecallPrivacy(db)
        assertEquals("", dao.getTrace(activeTrace.id)!!.injectedContent)
        assertEquals("", dao.getCandidates(activeTrace.id).single().statement)
        assertEquals(0, dao.updateDormancy(atom.id, "ACTIVE", "COOLING", atom.updatedAt, 30L, 20L))
        org.junit.Assert.assertTrue(dao.syncMarkdownAtoms(atom.memoryId, listOf(atom)).isEmpty())
        assertEquals("[removed]", dao.getAtom(atom.id)!!.statement)

        val late = activeTrace.copy(id = "late")
        dao.recordAccess(late, listOf(activeCandidate.copy(traceId = late.id)), listOf(atom.id))
        assertEquals("", dao.getTrace(late.id)!!.injectedContent)
        assertNull(dao.getCandidates(late.id).single().sourceSummary)
        assertEquals(listOf(atom.id), dao.deletedCandidateIds(late.id))

        val live = atom.copy(id = "retained", statement = "retained body")
        dao.upsertAtom(live)
        val mixed = activeTrace.copy(id = "mixed", injectedContent = live.statement)
        dao.recordAccess(mixed, listOf(
            activeCandidate.copy(traceId = mixed.id, injected = false),
            activeCandidate.copy(traceId = mixed.id, atomId = live.id, statement = live.statement),
        ), listOf(live.id))
        assertEquals(live.statement, dao.getTrace(mixed.id)!!.injectedContent)
        dao.deleteAtom(live.id)
        assertEquals("", dao.getTrace(mixed.id)!!.injectedContent)
        assertEquals("", dao.getCandidates(mixed.id).single { it.atomId == live.id }.statement)
        me.rerere.rikkahub.data.db.installMemoryRecallPrivacy(db)
        assertEquals(0, dao.getTrace(mixed.id)!!.injectedTokens)

        assertEquals(0, dao.deleteTrace("other-memory", passiveTrace.id))
        assertEquals(1, dao.deleteTrace("memory", passiveTrace.id))
        assertNull(dao.getTrace(passiveTrace.id))
        assertEquals(0, dao.getCandidates(passiveTrace.id).size)
        assertEquals(activeTrace.id, dao.getTrace(activeTrace.id)?.id)
    }
}
