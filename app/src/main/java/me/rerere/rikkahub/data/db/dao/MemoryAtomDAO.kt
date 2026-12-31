package me.rerere.rikkahub.data.db.dao

import me.rerere.rikkahub.data.model.recallVotes
import me.rerere.rikkahub.data.model.encodeVotes
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import me.rerere.rikkahub.data.db.entity.MemoryAtomEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallCandidateEntity
import me.rerere.rikkahub.data.db.entity.MemoryRecallTraceEntity
import me.rerere.rikkahub.data.model.MemoryAccessMode

@Dao
interface MemoryAtomDAO {
    @Query("SELECT * FROM memory_atom WHERE memory_id = :memoryId AND state != 'TOMBSTONED' ORDER BY pinned DESC, updated_at DESC, id")
    fun observeVisibleAtoms(memoryId: String): Flow<List<MemoryAtomEntity>>

    @Query("SELECT * FROM memory_atom WHERE memory_id = :memoryId AND (:after IS NULL OR id > :after) ORDER BY id LIMIT 128")
    suspend fun eventFactsPage(memoryId: String, after: String?): List<MemoryAtomEntity>


    @Query("SELECT * FROM memory_atom WHERE memory_id = :memoryId ORDER BY pinned DESC, updated_at DESC, id")
    fun observeAtoms(memoryId: String): Flow<List<MemoryAtomEntity>>

    @Query("SELECT * FROM memory_atom WHERE memory_id = :memoryId ORDER BY pinned DESC, updated_at DESC, id")
    suspend fun getAtoms(memoryId: String): List<MemoryAtomEntity>

    @Query(
        "SELECT id FROM memory_atom WHERE memory_id = :memoryId AND source_kind IS NOT 'MARKDOWN' " +
            "ORDER BY pinned DESC, updated_at DESC, id"
    )
    suspend fun syncAtomIds(memoryId: String): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM memory_atom WHERE source_kind = 'CHAT' AND source_ref IN (:refs))")
    suspend fun referencesArchiveBatch(refs: List<String>): Boolean

    @Query("SELECT * FROM memory_atom WHERE memory_id = :memoryId AND state != 'TOMBSTONED' AND id IN (:ids)")
    suspend fun visibleAtomsById(memoryId: String, ids: List<String>): List<MemoryAtomEntity>

    // Incoming relation checks need only relation metadata, never unrelated bodies.
    @Query("SELECT id, relations_json AS relationsJson FROM memory_atom WHERE memory_id = :memoryId AND state != 'TOMBSTONED' AND relations_json IS NOT NULL AND relations_json != '[]'")
    suspend fun relationMetadata(memoryId: String): List<AtomRelationMetadata>

    @Query("SELECT * FROM memory_atom WHERE id = :id")
    suspend fun getAtom(id: String): MemoryAtomEntity?

    @Query(
        "SELECT * FROM memory_atom WHERE memory_id = :memoryId " +
            "AND source_kind = :sourceKind AND source_ref = :sourceRef ORDER BY id"
    )
    suspend fun getAtomsBySource(memoryId: String, sourceKind: String, sourceRef: String): List<MemoryAtomEntity>

    @Query(
        "SELECT * FROM memory_atom WHERE source_kind = :sourceKind AND source_ref = :sourceRef ORDER BY memory_id, id"
    )
    suspend fun getAtomsBySourceAcrossMemories(
        sourceKind: String,
        sourceRef: String,
    ): List<MemoryAtomEntity>

    @Query(
        "SELECT * FROM memory_atom WHERE source_kind = :sourceKind " +
            "AND (source_ref = :conversationRef OR source_ref = :messageRef) ORDER BY id"
    )
    suspend fun getAtomsByChatSource(
        sourceKind: String,
        conversationRef: String,
        messageRef: String,
    ): List<MemoryAtomEntity>

    @Query(
        "UPDATE memory_atom SET state = :next WHERE id = :id AND state = :expected AND state != 'TOMBSTONED' " +
            "AND pinned = 0 AND updated_at = :updatedAt AND last_recalled_at IS :recalledAt " +
            "AND last_surfaced_at IS :surfacedAt"
    )
    suspend fun updateDormancy(
        id: String,
        expected: String,
        next: String,
        updatedAt: Long,
        recalledAt: Long?,
        surfacedAt: Long?,
    ): Int

    @Upsert
    suspend fun upsertAtom(atom: MemoryAtomEntity)

    @Upsert
    suspend fun upsertAtoms(atoms: List<MemoryAtomEntity>)

    @Query("SELECT id FROM memory_atom WHERE memory_id = :memoryId AND state = 'TOMBSTONED'")
    suspend fun tombstoneIds(memoryId: String): List<String>

    @Transaction
    suspend fun syncMarkdownAtoms(memoryId: String, incoming: List<MemoryAtomEntity>): List<MemoryAtomEntity> {
        val deleted = tombstoneIds(memoryId).toSet()
        val retained = incoming.filterNot { it.id in deleted }
        if (retained.isNotEmpty()) upsertAtoms(retained)
        return retained
    }

    @Query("DELETE FROM memory_atom WHERE id = :id")
    suspend fun deleteAtom(id: String)

    @Query("DELETE FROM memory_atom WHERE memory_id = :memoryId")
    suspend fun deleteAtoms(memoryId: String)

    @Query(
        "DELETE FROM memory_atom WHERE memory_id = :memoryId " +
            "AND source_kind = :sourceKind AND source_ref = :sourceRef"
    )
    suspend fun deleteAtomsBySource(memoryId: String, sourceKind: String, sourceRef: String)

    @Transaction
    suspend fun replaceSource(
        memoryId: String,
        sourceKind: String,
        sourceRef: String,
        atoms: List<MemoryAtomEntity>,
    ) {
        deleteAtomsBySource(memoryId, sourceKind, sourceRef)
        if (atoms.isNotEmpty()) upsertAtoms(atoms)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTrace(trace: MemoryRecallTraceEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCandidates(candidates: List<MemoryRecallCandidateEntity>)

    @Query(
        "UPDATE memory_atom SET recall_count = recall_count + 1, last_recalled_at = :recalledAt, " +
            "activation = MIN(1.0, activation + 0.05), " +
            "state = CASE WHEN state = 'DORMANT' THEN 'COOLING' ELSE state END WHERE state != 'TOMBSTONED' AND id IN (:atomIds)"
    )
    suspend fun markRecalled(atomIds: List<String>, recalledAt: Long)

    @Query(
        "UPDATE memory_atom SET surface_count = surface_count + 1, last_surfaced_at = :surfacedAt " +
            "WHERE state != 'TOMBSTONED' AND id IN (:atomIds)"
    )
    suspend fun markSurfaced(atomIds: List<String>, surfacedAt: Long)

    @Transaction
    suspend fun recordAccess(
        trace: MemoryRecallTraceEntity,
        candidates: List<MemoryRecallCandidateEntity>,
        injectedAtomIds: List<String>,
    ): Boolean {
        require(trace.mode != MemoryAccessMode.SIMULATION.name) {
            "SIMULATION recall results are in-memory only"
        }
        if (insertTrace(trace) == -1L) return false
        if (candidates.isNotEmpty()) insertCandidates(candidates)
        if (injectedAtomIds.isNotEmpty()) {
            if (trace.mode == MemoryAccessMode.PASSIVE_SURFACE.name) {
                if (trace.destination != "PASSIVE_SURFACE_PENDING") markSurfaced(injectedAtomIds, trace.createdAt)
            } else {
                markRecalled(injectedAtomIds, trace.createdAt)
            }
        }
        return true
    }

    @Query("UPDATE memory_recall_trace SET destination = 'PASSIVE_SURFACE', injected_tokens = :tokens, " +
        "injected_content = :content WHERE id = :traceId AND destination = 'PASSIVE_SURFACE_PENDING'")
    suspend fun confirmSurfaceTrace(traceId: String, tokens: Int, content: String): Int

    @Query("UPDATE memory_recall_candidate SET injected = 0, token_cost = 0 " +
        "WHERE trace_id = :traceId AND atom_id NOT IN (:actual)")
    suspend fun clearUnusedSurfaceCandidates(traceId: String, actual: List<String>)

    /** One durable compare-and-set per actual turn, not per preview or fallback. */
    @Transaction
    suspend fun confirmPassiveUse(traceId: String, actual: Map<String, Int>, at: Long): Boolean {
        if (actual.isEmpty()) return false
        val candidates = getCandidates(traceId).filter { it.injected && it.atomId in actual && it.statement.isNotBlank() }
        if (candidates.isEmpty()) return false
        val ids = candidates.map { it.atomId }
        if (confirmSurfaceTrace(traceId, ids.sumOf { actual.getValue(it).coerceAtLeast(0) },
                candidates.joinToString("\n") { it.statement }) != 1) return false
        clearUnusedSurfaceCandidates(traceId, ids)
        markSurfaced(ids, at)
        return true
    }

    @Transaction
    suspend fun recordAndReadAccess(
        trace: MemoryRecallTraceEntity,
        candidates: List<MemoryRecallCandidateEntity>,
        injectedAtomIds: List<String>,
    ): Pair<MemoryRecallTraceEntity, Set<String>> {
        val inserted = recordAccess(trace, candidates, injectedAtomIds)
        val stored = checkNotNull(getTrace(trace.id))
        val retained = if (inserted) {
            candidates.map { it.atomId }.toSet() - deletedCandidateIds(trace.id).toSet()
        } else {
            emptySet()
        }
        return stored to retained
    }

    @Transaction
    suspend fun recordRecall(
        trace: MemoryRecallTraceEntity,
        candidates: List<MemoryRecallCandidateEntity>,
        injectedAtomIds: List<String>,
    ): Boolean = recordAccess(trace, candidates, injectedAtomIds)

    @Query("SELECT * FROM memory_recall_trace WHERE memory_id = :memoryId ORDER BY created_at DESC LIMIT :limit")
    fun observeRecentTraces(memoryId: String, limit: Int = 20): Flow<List<MemoryRecallTraceEntity>>

    @Query("SELECT * FROM memory_recall_trace WHERE id = :traceId")
    suspend fun getTrace(traceId: String): MemoryRecallTraceEntity?

    @Query("DELETE FROM memory_recall_trace WHERE id = :traceId AND memory_id = :memoryId")
    suspend fun deleteTrace(memoryId: String, traceId: String): Int

    @Query("SELECT * FROM memory_recall_candidate WHERE trace_id = :traceId ORDER BY rank, atom_id")
    suspend fun getCandidates(traceId: String): List<MemoryRecallCandidateEntity>

    @Query(
        "SELECT atom_id FROM memory_recall_candidate WHERE trace_id = :traceId AND filtered_reason = 'SOURCE_DELETED'"
    )
    suspend fun deletedCandidateIds(traceId: String): List<String>

    @Query("SELECT atom_id FROM memory_recall_candidate WHERE trace_id = :traceId AND injected = 1")
    suspend fun getInjectedAtomIds(traceId: String): List<String>

    @Query(
        """
        SELECT *
        FROM memory_atom
        WHERE memory_id = :memoryId
          AND created_at >= :fromInclusive
          AND created_at <= :throughInclusive
        ORDER BY created_at, id
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun eventAtomsCreated(
        memoryId: String,
        fromInclusive: Long,
        throughInclusive: Long,
        limit: Int,
        offset: Int,
    ): List<MemoryAtomEntity>

    @Query(
        """
        SELECT trace.id AS trace_id,
               candidate.atom_id AS atom_id,
               candidate.injected AS injected,
               candidate.lexical_score AS lexical_score,
               COALESCE(candidate.relation_score, 0.0) AS relation_score,
               candidate.state_at_selection AS state_at_selection,
               trace.mode AS mode,
               trace.created_at AS created_at,
               trace.destination AS destination,
               trace.query AS trace_query,
               trace.conversation_id AS conversation_id
        FROM memory_recall_candidate candidate
        JOIN memory_recall_trace trace ON trace.id = candidate.trace_id
        WHERE trace.memory_id = :memoryId
          AND trace.created_at >= :fromInclusive
          AND trace.created_at <= :throughInclusive
          AND trace.destination != 'RECALL_INSPECTOR'
          AND candidate.injected = 1
        ORDER BY trace.created_at, trace.id, candidate.atom_id
        LIMIT :limit OFFSET :offset
        """
    )
    suspend fun eventRecallRows(
        memoryId: String,
        fromInclusive: Long,
        throughInclusive: Long,
        limit: Int,
        offset: Int,
    ): List<MemoryEventRecallRow>

    @Query(
        """
        SELECT candidate.atom_id AS atom_id, COUNT(*) AS recall_count
        FROM memory_recall_candidate candidate
        JOIN memory_recall_trace trace ON trace.id = candidate.trace_id
        WHERE trace.memory_id = :memoryId
          AND trace.created_at >= :since
          AND trace.destination != 'RECALL_INSPECTOR'
          AND candidate.injected = 1
        GROUP BY candidate.atom_id
        ORDER BY candidate.atom_id
        """
    )
    suspend fun recentInjectedRecallCounts(
        memoryId: String,
        since: Long,
    ): List<MemoryRecentRecallCountRow>

    @Query(
        """
        SELECT c1.atom_id AS atom_a, c2.atom_id AS atom_b, COUNT(*) AS co_count
        FROM memory_recall_candidate c1
        JOIN memory_recall_candidate c2
          ON c1.trace_id = c2.trace_id AND c1.atom_id < c2.atom_id
        JOIN memory_recall_trace trace ON trace.id = c1.trace_id
        WHERE trace.memory_id = :memoryId
          AND trace.created_at >= :since
          AND trace.destination != 'RECALL_INSPECTOR'
          AND c1.injected = 1
          AND c2.injected = 1
        GROUP BY c1.atom_id, c2.atom_id
        ORDER BY c1.atom_id, c2.atom_id
        """
    )
    suspend fun analyzerCoRecallPairs(memoryId: String, since: Long): List<MemoryRecallCoOccurrenceRow>

    @Query("UPDATE memory_recall_trace SET feedback = :feedback WHERE id = :traceId")
    suspend fun updateTraceFeedback(traceId: String, feedback: String)

    @Query("SELECT feedback FROM memory_recall_trace WHERE id = :traceId")
    suspend fun getTraceFeedback(traceId: String): String?

    @Query("UPDATE memory_atom SET positive_feedback_count = positive_feedback_count + 1 WHERE id IN (:atomIds)")
    suspend fun incrementPositiveFeedback(atomIds: List<String>)

    @Query("UPDATE memory_atom SET negative_feedback_count = negative_feedback_count + 1 WHERE id IN (:atomIds)")
    suspend fun incrementNegativeFeedback(atomIds: List<String>)

    @Query(
        "UPDATE memory_atom SET positive_feedback_count = MAX(0, positive_feedback_count - 1) " +
            "WHERE id IN (:atomIds)"
    )
    suspend fun decrementPositiveFeedback(atomIds: List<String>)

    @Query(
        "UPDATE memory_atom SET negative_feedback_count = MAX(0, negative_feedback_count - 1) " +
            "WHERE id IN (:atomIds)"
    )
    suspend fun decrementNegativeFeedback(atomIds: List<String>)

    @Transaction
    suspend fun recordFeedback(traceId: String, feedback: String) {
        val previous = getTraceFeedback(traceId)
        if (previous == feedback) return
        val ids = getInjectedAtomIds(traceId)
        val prior = previous.recallVotes(ids)
        val plus = ids.filter { prior[it] == "HELPFUL" }
        val minus = ids.filter { prior[it] != null && prior[it] != "HELPFUL" }
        if (plus.isNotEmpty()) decrementPositiveFeedback(plus)
        if (minus.isNotEmpty()) decrementNegativeFeedback(minus)
        if (ids.isNotEmpty()) {
            if (feedback == "HELPFUL") incrementPositiveFeedback(ids) else incrementNegativeFeedback(ids)
        }
        updateTraceFeedback(traceId, feedback)
    }

    @Transaction
    suspend fun markOffTopic(traceId: String, atomId: String, vote: String): String? {
        require(vote == "无关" || vote == "过度召回")
        val ids = getInjectedAtomIds(traceId)
        if (atomId !in ids) return null
        val prior = getTraceFeedback(traceId).recallVotes(ids).toMutableMap()
        val old = prior[atomId]
        if (old == vote) {
            prior.remove(atomId)
            decrementNegativeFeedback(listOf(atomId))
        } else {
            if (old == "HELPFUL") decrementPositiveFeedback(listOf(atomId))
            if (old == null || old == "HELPFUL") incrementNegativeFeedback(listOf(atomId))
            prior[atomId] = vote
        }
        return prior.encodeVotes().also { updateTraceFeedback(traceId, it) }
    }
}

data class MemoryRecallCoOccurrenceRow(
    @ColumnInfo("atom_a") val atomA: String,
    @ColumnInfo("atom_b") val atomB: String,
    @ColumnInfo("co_count") val count: Long,
)

data class MemoryEventRecallRow(
    @ColumnInfo("trace_id") val traceId: String,
    @ColumnInfo("atom_id") val atomId: String,
    val injected: Boolean,
    @ColumnInfo("lexical_score") val lexicalScore: Double,
    @ColumnInfo("relation_score") val relationScore: Double,
    @ColumnInfo("state_at_selection") val stateAtSelection: String?,
    val mode: String,
    @ColumnInfo("created_at") val createdAt: Long,
    val destination: String,
    @ColumnInfo("trace_query") val query: String,
    @ColumnInfo("conversation_id") val conversationId: String?,
)

data class MemoryRecentRecallCountRow(
    @ColumnInfo("atom_id") val atomId: String,
    @ColumnInfo("recall_count") val count: Int,
)

data class AtomRelationMetadata(val id: String, val relationsJson: String?)
