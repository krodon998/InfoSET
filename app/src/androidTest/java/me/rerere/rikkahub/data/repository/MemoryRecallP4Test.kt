package me.rerere.rikkahub.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.db.AppDatabase
import me.rerere.rikkahub.data.db.dao.MemoryAtomDAO
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.db.entity.ObjectReferenceEdgeEntity
import me.rerere.rikkahub.data.model.MemoryAccessMode
import me.rerere.rikkahub.data.model.MemoryAtom
import me.rerere.rikkahub.data.model.MemoryAtomState
import me.rerere.rikkahub.data.model.MemoryRecallFilterReason
import me.rerere.rikkahub.data.model.MemoryRecallFilters
import me.rerere.rikkahub.data.model.MemoryRecallResult
import me.rerere.rikkahub.data.model.RecallWeights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable

@RunWith(AndroidJUnit4::class)
class MemoryRecallP4Test {
    @Test
    fun r4_dormancyBoundariesPinnedTombstoneAndStrongWakeKeepSelectionState() = runBlocking {
        P4World().use { world ->
            world.seed()
            assertEquals(
                MemoryAtomState.ACTIVE,
                deriveDormancy(world.atom("before-45", NOW - 45L * DAY_MS + 1L), NOW),
            )
            assertEquals(
                MemoryAtomState.COOLING,
                deriveDormancy(world.atom("at-45", NOW - 45L * DAY_MS), NOW),
            )
            assertEquals(
                MemoryAtomState.COOLING,
                deriveDormancy(world.atom("before-120", NOW - 120L * DAY_MS + 1L), NOW),
            )
            assertEquals(
                MemoryAtomState.DORMANT,
                deriveDormancy(world.atom("at-120", NOW - 120L * DAY_MS), NOW),
            )
            assertEquals(
                MemoryAtomState.COOLING,
                deriveDormancy(
                    world.atom(
                        id = "pinned",
                        lastTouch = NOW - 200L * DAY_MS,
                        state = MemoryAtomState.COOLING,
                        pinned = true,
                    ),
                    NOW,
                ),
            )
            assertEquals(
                MemoryAtomState.TOMBSTONED,
                deriveDormancy(
                    world.atom(
                        id = "tombstone",
                        lastTouch = NOW - 5L * DAY_MS,
                        state = MemoryAtomState.TOMBSTONED,
                    ),
                    NOW,
                ),
            )

            val weak = world.repository.simulate(
                memoryId = MEMORY_ID,
                query = "dormant",
                tokenBudget = TOKEN_BUDGET,
            ).candidates.single { it.atom.id == DORMANT_ID }
            assertEquals(MemoryRecallFilterReason.DORMANT_WEAK_CUE, weak.filteredReason)

            val strong = world.repository.activeRecall(
                memoryId = MEMORY_ID,
                query = DORMANT_CUE,
                tokenBudget = TOKEN_BUDGET,
                destination = "P4_R4",
            )
            val candidate = strong.candidates.single { it.atom.id == DORMANT_ID }
            assertTrue(candidate.injected)
            assertEquals(MemoryAtomState.DORMANT, candidate.stateAtSelection)

            val stored = world.repository.candidates(strong.traceId).single { it.atomId == DORMANT_ID }
            assertEquals(MemoryAtomState.DORMANT.name, stored.stateAtSelection)
            assertEquals(
                candidate.relationScore,
                requireNotNull(stored.relationScore),
                0.0,
            )
            val after = requireNotNull(world.dao.getAtom(DORMANT_ID))
            assertEquals(MemoryAtomState.COOLING.name, after.state)
            assertEquals(1, after.recallCount)
        }
    }

    @Test
    fun r5_tenSimulationsHaveZeroPersistenceAndMatchRealRankingWithScopeAndFilters() = runBlocking {
        P4World().use { world ->
            world.seed()
            val atomBefore = world.dao.getAtoms(MEMORY_ID).sortedBy { it.id }
            val traceBefore = world.countRows("memory_recall_trace")
            val candidateBefore = world.countRows("memory_recall_candidate")

            repeat(10) {
                val result = world.repository.simulate(
                    memoryId = MEMORY_ID,
                    query = DORMANT_CUE,
                    tokenBudget = TOKEN_BUDGET,
                )
                assertEquals(MemoryAccessMode.SIMULATION, result.mode)
                assertTrue(result.traceId.startsWith("simulation:"))
                val dormant = result.candidates.single { it.atom.id == DORMANT_ID }
                assertTrue(dormant.injected)
                assertEquals(MemoryAtomState.DORMANT, dormant.stateAtSelection)
            }

            assertEquals(traceBefore, world.countRows("memory_recall_trace"))
            assertEquals(candidateBefore, world.countRows("memory_recall_candidate"))
            assertEquals(atomBefore, world.dao.getAtoms(MEMORY_ID).sortedBy { it.id })
            assertEquals(0L, world.simulationTraceRows())
            assertEquals(MemoryAtomState.DORMANT.name, world.dao.getAtom(DORMANT_ID)?.state)

            val filters = MemoryRecallFilters(
                sourceRef = "conversation-a",
                conversationRef = "conversation-a",
            )
            val withoutScope = world.repository.simulate(
                memoryId = MEMORY_ID,
                query = SCOPE_CUE,
                tokenBudget = TOKEN_BUDGET,
                filters = filters,
            )
            assertTrue(withoutScope.candidates.any { it.atom.id == SOURCE_VISIBLE_ID })
            assertFalse(withoutScope.candidates.any { it.atom.id == SOURCE_SCOPED_ID })
            assertFalse(withoutScope.candidates.any { it.atom.id == OTHER_SOURCE_ID })

            val scopeKeys = setOf("conversation:allowed")
            val simulated = world.repository.simulate(
                memoryId = MEMORY_ID,
                query = SCOPE_CUE,
                tokenBudget = TOKEN_BUDGET,
                filters = filters,
                topK = 3,
                threshold = 0.0,
                scopeKeys = scopeKeys,
            )
            val real = world.repository.activeRecall(
                memoryId = MEMORY_ID,
                query = SCOPE_CUE,
                tokenBudget = TOKEN_BUDGET,
                destination = "P4_RANKING_PARITY",
                filters = filters,
                topK = 3,
                threshold = 0.0,
                scopeKeys = scopeKeys,
            )

            assertEquals(simulated.injectedContent, real.injectedContent)
            assertEquals(simulated.toRankingSnapshot(), real.toRankingSnapshot())
            assertTrue(simulated.candidates.any { it.atom.id == SOURCE_SCOPED_ID })
        }
    }

    @Test
    fun r6_relationObservationMatchesEngineCandidateAndPersistedRow() = runBlocking {
        P4World().use { world ->
            world.seed()
            val result = world.repository.activeRecall(
                memoryId = MEMORY_ID,
                query = RELATION_CUE,
                tokenBudget = TOKEN_BUDGET,
                destination = "P4_R6",
                weights = RecallWeights(),
            )
            val related = result.candidates.single { it.atom.id == RELATED_ID }
            assertEquals(0.0, related.lexicalScore, 0.0)
            assertTrue(related.relationScore > 0.0)
            assertTrue(related.injected)

            val stored = world.repository.candidates(result.traceId).single { it.atomId == RELATED_ID }
            assertEquals(related.relationScore, requireNotNull(stored.relationScore), 0.0)
            assertEquals(related.stateAtSelection?.name, stored.stateAtSelection)
        }
    }

    @Test
    fun simulationPersistenceGuardRejectsEveryTransactionalRecallEntryPoint() = runBlocking {
        P4World().use { world ->
            world.seed()
            suspend fun rejected(id: String, call: suspend (MemoryRecallTraceEntity) -> Unit) {
                val trace = MemoryRecallTraceEntity(
                    id = id,
                    memoryId = MEMORY_ID,
                    query = "simulation",
                    createdAt = NOW,
                    tokenBudget = TOKEN_BUDGET,
                    injectedContent = "",
                    injectedTokens = 0,
                    destination = "RECALL_INSPECTOR",
                    mode = MemoryAccessMode.SIMULATION.name,
                )
                var threw = false
                try {
                    call(trace)
                } catch (_: IllegalArgumentException) {
                    threw = true
                }
                assertTrue(threw)
                assertNull(world.dao.getTrace(id))
            }

            rejected("simulation-record") { trace ->
                world.dao.recordRecall(trace, emptyList(), emptyList())
            }
            rejected("simulation-read") { trace ->
                world.dao.recordAndReadAccess(trace, emptyList(), emptyList())
            }
            assertEquals(0L, world.simulationTraceRows())
        }
    }

    private data class RankingCandidate(
        val atomId: String,
        val rank: Int,
        val totalScore: Double,
        val lexicalScore: Double,
        val activationScore: Double,
        val importanceScore: Double,
        val relationScore: Double,
        val stateAtSelection: MemoryAtomState?,
        val filteredReason: MemoryRecallFilterReason?,
        val injected: Boolean,
        val tokenCost: Int,
    )

    private fun MemoryRecallResult.toRankingSnapshot() = candidates.map { candidate ->
        RankingCandidate(
            atomId = candidate.atom.id,
            rank = candidate.rank,
            totalScore = candidate.totalScore,
            lexicalScore = candidate.lexicalScore,
            activationScore = candidate.activationScore,
            importanceScore = candidate.importanceScore,
            relationScore = candidate.relationScore,
            stateAtSelection = candidate.stateAtSelection,
            filteredReason = candidate.filteredReason,
            injected = candidate.injected,
            tokenCost = candidate.tokenCost,
        )
    }

    private class P4World : Closeable {
        val database: AppDatabase = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext,
            AppDatabase::class.java,
        ).allowMainThreadQueries().build()
        val dao: MemoryAtomDAO = database.memoryAtomDao()
        val repository = AtomicMemoryRepository(
            dao = dao,
            objectReferenceDao = database.objectReferenceDao(),
            clock = { NOW },
        )

        suspend fun seed() {
            listOf(
                atom(
                    id = DORMANT_ID,
                    lastTouch = NOW - 130L * DAY_MS,
                    state = MemoryAtomState.DORMANT,
                    statement = DORMANT_CUE,
                    activation = 0.42,
                ),
                atom(
                    id = RELATED_ID,
                    lastTouch = NOW,
                    statement = "quiet linked target",
                ),
                atom(
                    id = ANCHOR_ID,
                    lastTouch = NOW,
                    statement = RELATION_CUE,
                    relations = listOf(RELATED_ID),
                ),
                atom(
                    id = SOURCE_VISIBLE_ID,
                    lastTouch = NOW,
                    statement = SCOPE_CUE + " visible",
                    sourceRef = "conversation-a#message-a",
                ),
                atom(
                    id = SOURCE_SCOPED_ID,
                    lastTouch = NOW,
                    statement = SCOPE_CUE + " scoped",
                    sourceRef = "conversation-a#message-b",
                ),
                atom(
                    id = OTHER_SOURCE_ID,
                    lastTouch = NOW,
                    statement = SCOPE_CUE + " other",
                    sourceRef = "conversation-b#message-c",
                ),
            ).forEach { repository.upsert(it) }

            database.objectReferenceDao().replaceOwnerSlot(
                ObjectReferenceEdgeEntity(
                    id = "scope-" + SOURCE_SCOPED_ID,
                    ownerActorId = MEMORY_ID,
                    ownerAppId = "infoset.memory",
                    ownerObjectType = "memory_atom",
                    ownerObjectId = SOURCE_SCOPED_ID,
                    slotKey = "recall_scope",
                    sourceAppId = "infoset.memory",
                    sourceObjectType = "atom_recall_scope",
                    sourceObjectId = "conversation:allowed",
                    createdByActorId = MEMORY_ID,
                    createdAt = NOW,
                )
            )
        }

        fun atom(
            id: String,
            lastTouch: Long,
            state: MemoryAtomState = MemoryAtomState.ACTIVE,
            pinned: Boolean = false,
            statement: String = "fixture",
            relations: List<String> = emptyList(),
            sourceRef: String? = null,
            activation: Double = 1.0,
        ) = MemoryAtom(
            id = id,
            memoryId = MEMORY_ID,
            statement = statement,
            sourceKind = sourceRef?.let { AtomicMemoryRepository.CHAT_SOURCE },
            sourceRef = sourceRef,
            relations = relations,
            activation = activation,
            state = state,
            pinned = pinned,
            createdAt = lastTouch,
            updatedAt = lastTouch,
        )

        fun countRows(table: String): Long =
            database.openHelper.writableDatabase.query("SELECT COUNT(*) FROM " + table).use { cursor ->
                check(cursor.moveToFirst())
                cursor.getLong(0)
            }

        fun simulationTraceRows(): Long =
            database.openHelper.writableDatabase
                .query("SELECT COUNT(*) FROM memory_recall_trace WHERE mode = 'SIMULATION'")
                .use { cursor ->
                    check(cursor.moveToFirst())
                    cursor.getLong(0)
                }

        override fun close() {
            database.close()
        }
    }

    private companion object {
        const val MEMORY_ID = "p4-recall"
        const val DORMANT_ID = "p4-dormant"
        const val ANCHOR_ID = "p4-anchor"
        const val RELATED_ID = "p4-related"
        const val SOURCE_VISIBLE_ID = "p4-source-visible"
        const val SOURCE_SCOPED_ID = "p4-source-scoped"
        const val OTHER_SOURCE_ID = "p4-source-other"
        const val DORMANT_CUE = "dormant lighthouse exact cue"
        const val RELATION_CUE = "alpha signal"
        const val SCOPE_CUE = "scope parity cue"
        const val TOKEN_BUDGET = 4_000
        const val DAY_MS = 86_400_000L
        const val NOW = 1_800_000_000_000L
    }
}
